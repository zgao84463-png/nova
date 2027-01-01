package com.shortdrama.service.impl;

import com.shortdrama.config.DemoDataSourceContext;
import com.shortdrama.config.SiteWorkspaceContext;
import com.shortdrama.service.*;
import com.shortdrama.utils.MarketingMetricAccess;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.LongSupplier;
import javax.annotation.PreDestroy;
import org.slf4j.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/** Temporary per-site CSV generation. No credentials, queries or CSVs on disk. */
@Service
public class MarketingExportServiceImpl implements MarketingExportService {
    private static final Logger LOG=LoggerFactory.getLogger(MarketingExportServiceImpl.class);
    static final long TTL=10*60_000L;
    private static final int MAX_FILE=4*1024*1024, MAX_BYTES=24*1024*1024, MAX_JOBS=48;
    private final MarketingAnalyticsService reports;
    private final OperatorPermissionService permissions;
    private final LongSupplier clock;
    private final ConcurrentMap<String,Queue> sites=new ConcurrentHashMap<>();

    @Autowired public MarketingExportServiceImpl(MarketingAnalyticsService reports,OperatorPermissionService permissions) {
        this(reports,permissions,System::currentTimeMillis);
    }
    MarketingExportServiceImpl(MarketingAnalyticsService reports,OperatorPermissionService permissions,LongSupplier clock) {
        this.reports=reports;
        this.permissions=permissions;
        this.clock=clock;
    }
    private static ResponseStatusException reject(HttpStatus http,String reason) {
        return new ResponseStatusException(http,reason);
    }
    private static final class Job {
        final String id=UUID.randomUUID().toString();
        final String session, kind, range;
        final MarketingScope scope;
        final long created;
        String status="queued", message="";
        long expires;
        byte[] bytes;
        Job(String session, MarketingScope scope, String kind, Map<String,String> q,long now) {
            this.session=session;
            this.scope=scope;
            this.kind=kind;
            this.created=now;
            String span=q.get("from")+"_"+q.get("to");
            range=span.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}_[0-9]{4}-[0-9]{2}-[0-9]{2}")?span:"";
        }
        boolean belongs(String session,MarketingScope scope) {
            return this.session.equals(session) && Objects.equals(this.scope,scope);
        }
        Map<String,Object> view() {
            Map<String,Object> item=new LinkedHashMap<>();
            item.put("id",id);
            item.put("kind",kind);
            item.put("range",range);
            item.put("createdAt",Instant.ofEpochMilli(created).toString());
            item.put("status",status);
            item.put("message",message);
            if (expires!=0) item.put("expiresAt",Instant.ofEpochMilli(expires).toString());
            return item;
        }
    }

    private final class Queue {
        final String site;
        final ThreadPoolExecutor worker;
        final LinkedHashMap<String,Job> jobs=new LinkedHashMap<>();
        int bytes;
        Queue(String site) {
            this.site=site;
            worker=new ThreadPoolExecutor(1,1,30,TimeUnit.SECONDS,new ArrayBlockingQueue<>(8),task->{
                Thread thread=new Thread(task,"marketing-export-"+site);
                thread.setDaemon(true);
                return thread;
            });
            worker.allowCoreThreadTimeOut(true);
        }
        synchronized void purge() {
            long now=clock.getAsLong();
            Iterator<Job> it=jobs.values().iterator();
            while (it.hasNext()) {
                Job job=it.next();
                if (job.expires==0 || job.expires>now) continue;
                if (job.bytes!=null) bytes-=job.bytes.length;
                it.remove();
            }
        }
        synchronized Map<String,Object> offer(Job job,Map<String,String> query) {
            purge();
            for (Job previous:jobs.values()) {
                if (previous.expires==0 && previous.kind.equals(job.kind) && previous.belongs(job.session,job.scope))
                    throw reject(HttpStatus.TOO_MANY_REQUESTS,"同类报表正在生成，请稍后再试");
            }
            if (jobs.size()>=MAX_JOBS || bytes>=MAX_BYTES)
                throw reject(HttpStatus.TOO_MANY_REQUESTS,"导出任务较多，请稍后重试");
            jobs.put(job.id,job);
            try {
                worker.execute(()->generate(job,query));
                return job.view();
            } catch (RejectedExecutionException busy) {
                jobs.remove(job.id);
                throw reject(HttpStatus.TOO_MANY_REQUESTS,"导出队列已满，请稍后重试");
            }
        }
        void generate(Job job, Map<String,String> query) {
            synchronized (this) {job.status="running";}
            try (SiteWorkspaceContext.Scope ignored=SiteWorkspaceContext.use(site)) {
                if (job.scope.operatorId!=null) permissions.require(job.scope.operatorId,"marketing.export");
                String csv="report".equals(job.kind) ? reports.export(query,job.scope) : reports.exportRoiSummary(query,job.scope);
                byte[] output=csv.getBytes(StandardCharsets.UTF_8);
                finish(job,output,"");
            } catch (ResponseStatusException e) {
                String reason=e.getStatus()==HttpStatus.BAD_REQUEST?e.getReason():"导出权限已变化，请刷新页面";
                finish(job,null,reason);
            } catch (RuntimeException e) {
                LOG.warn("Marketing export failed for {} ({})",site,e.getClass().getSimpleName());
                finish(job,null,"报表生成失败，请稍后重试");
            }
        }
        synchronized void finish(Job job,byte[] output,String reason) {
            purge();
            if (output!=null && output.length>MAX_FILE) {
                reason="文件超过 4 MB，请缩小日期范围或减少导出列";
                output=null;
            }
            if (output!=null && output.length+bytes>MAX_BYTES) {
                reason="导出空间暂满，请稍后重试";
                output=null;
            }
            if (output!=null) bytes+=output.length;
            job.expires=clock.getAsLong()+TTL;
            job.bytes=output;
            job.message=reason;
            job.status=output==null?"failed":"ready";
        }
        synchronized List<Map<String,Object>> list(String session,MarketingScope scope) {
            purge();
            List<Map<String,Object>> results=new ArrayList<>();
            for (Job job:jobs.values()) if(job.belongs(session,scope)) results.add(job.view());
            Collections.reverse(results);
            return results;
        }
        synchronized byte[] download(String session, MarketingScope scope, String id) {
            purge();
            Job job=jobs.get(id);
            if (job==null || !job.belongs(session,scope))
                throw reject(HttpStatus.NOT_FOUND,"导出已过期或不存在，请重新导出");
            if (job.bytes==null) throw reject(HttpStatus.CONFLICT,"文件尚未就绪");
            return job.bytes;
        }
    }

    private Queue current() {
        if (DemoDataSourceContext.isDemo()) throw reject(HttpStatus.FORBIDDEN,"演示后台不执行后台任务");
        return sites.computeIfAbsent(SiteWorkspaceContext.current(),Queue::new);
    }
    @Override public Map<String,Object> submit(String session, MarketingScope scope,String kind,Map<String,String> request) {
        if (!"report".equals(kind) && !"roi-summary".equals(kind)) throw reject(HttpStatus.BAD_REQUEST,"未知报表");
        if (request.size()>32 || request.entrySet().stream().anyMatch(e->
                e.getKey().length()>64 || e.getValue()==null || e.getValue().length()>1024))
            throw reject(HttpStatus.BAD_REQUEST,"导出参数过长或无效");
        Map<String,String> query=new LinkedHashMap<>(request);
        query.keySet().removeAll(Arrays.asList("snapshot","page","size","history"));
        if (!scope.revenue.allowsRenewals()) MarketingMetricAccess.check(query);
        return current().offer(new Job(session,scope,kind,query,clock.getAsLong()),query);
    }
    @Override public List<Map<String,Object>> list(String session,MarketingScope scope) {return current().list(session,scope);}
    @Override public byte[] download(String session,MarketingScope scope,String id) {return current().download(session,scope,id);}
    @Scheduled(fixedDelay=60000,initialDelay=60000) public void cleanup() {
        Queue queue=sites.get(SiteWorkspaceContext.current());
        if (queue!=null) queue.purge();
    }
    @PreDestroy public void shutdown() {
        for (Queue queue:sites.values()) queue.worker.shutdownNow();
    }
}
