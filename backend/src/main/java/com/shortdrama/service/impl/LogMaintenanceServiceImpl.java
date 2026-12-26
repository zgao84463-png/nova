package com.shortdrama.service.impl;
import com.shortdrama.utils.TrafficValues;
import com.shortdrama.utils.AdminTime;
import com.shortdrama.config.SiteWorkspaceContext;

import com.shortdrama.service.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.annotation.PreDestroy;
import org.slf4j.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

/** 定时归档超过 7 个 UTC 日的日志，确认 R2 保存成功后按已归档 UUID 清理本地数据库。 */
@Service("logMaintenanceService")
public class LogMaintenanceServiceImpl implements LogMaintenanceService {
    private static final int LOCAL_DAYS=7;
    private static final Logger log=LoggerFactory.getLogger(LogMaintenanceServiceImpl.class);
    private final SystemLogService logs;private final JdbcTemplate jdbc;private final R2StorageService storage;private final ObjectMapper json;private final TransactionTemplate transaction;private final boolean enabled;
    private static LocalDateTime cutoff(LocalDate today){return today.minusDays(LOCAL_DAYS-1).atStartOfDay();}
    private final ConcurrentMap<String,State> states=new ConcurrentHashMap<>();
    private static class State {final AtomicBoolean running=new AtomicBoolean();volatile String lastRun="",lastError="",lastSuccess="";}
    private State state(){return states.computeIfAbsent(SiteWorkspaceContext.current(),key->new State());}
    private LogArchiveCodec codec(){return new LogArchiveCodec(logs.root(),json);}
    private final ExecutorService worker=Executors.newSingleThreadExecutor(r->{Thread t=new Thread(r,"log-archive-worker");t.setDaemon(true);return t;});
    public LogMaintenanceServiceImpl(SystemLogService logs,JdbcTemplate jdbc,R2StorageService storage,ObjectMapper json,PlatformTransactionManager manager,@Value("${app.logs.archive-enabled:true}") boolean enabled){this.logs=logs;this.jdbc=jdbc;this.storage=storage;this.json=json;this.transaction=new TransactionTemplate(manager);this.enabled=enabled;}
    @Override
    @Scheduled(cron="0 15 3 * * *",zone="UTC") public void scheduled(){if(logs.isActive()&&enabled)start();}
    @Override
    @Scheduled(initialDelay=30000,fixedDelay=3600000) public void recovery(){if(logs.isActive()&&enabled)start();}
    @Override
    public void start(){
        if(!enabled)throw new ResponseStatusException(HttpStatus.CONFLICT,"定时归档未启用");
        State state=state();if(!state.running.compareAndSet(false,true))return;
        try{worker.execute(SiteWorkspaceContext.capture(()->runSlice(state)));}
        catch(RejectedExecutionException e){state.running.set(false);throw e;}
    }
    // Requeue a bounded slice at the end so the smaller site is never starved.
    private void runSlice(State state){
        boolean queued=false;
        state.lastRun=TrafficValues.now().toString();
        try{
            int count=archiveExpired(LocalDate.now(ZoneOffset.UTC));
            state.lastSuccess=TrafficValues.now().toString();
            state.lastError="";
            if(count>=10000 && !worker.isShutdown()){
                worker.execute(SiteWorkspaceContext.capture(()->runSlice(state)));
                queued=true;
            }
        }catch(Exception ex){
            state.lastError=LogSanitizer.reason(ex);
            log.error("日志归档失败，本地数据保留，下一轮重试",ex);
        }finally{if(!queued)state.running.set(false);}
    }
    // The spool must also drain when R2 is temporarily unavailable.
    @Scheduled(initialDelay=45000,fixedDelay=30000)
    public void recoverPendingLogs(){
        if(!logs.isActive()||!enabled)return;
        try{logs.recoverSpool();}
        catch(Exception ex){log.error("日志补录未完成，保留未处理文件",ex);}
    }
    private List<Map<String,Object>> readBack(String key,String sha) throws Exception {
        Files.createDirectories(logs.root());
        if(!Files.isRegularFile(logs.root().resolve(".archive-key")))throw new IllegalStateException("归档密钥不存在");
        // The S3 file downloader requires a destination that does not exist yet.
        Path file=logs.root().resolve("read-"+TrafficValues.uuid()+".nlog");
        try{storage.download(key,file);return codec().decode(file,sha);}
        finally{Files.deleteIfExists(file);}
    }
    /** 每次最多归档 10000 条，分片 500 条；上传/校验/记账失败都不删除原始数据。 */
    @Override
    public int archiveExpired(LocalDate today) throws Exception {
        LocalDateTime cutoff=cutoff(today);int archived=0;
        while(archived<10000 && !worker.isShutdown()){
            List<Map<String,Object>> rows=jdbc.queryForList("SELECT * FROM nova_system_log WHERE created_at<? ORDER BY created_at,id LIMIT 500",cutoff);if(rows.isEmpty())break;
            LocalDate day=logDay(rows.get(0));
            // 每个归档只包含一个 UTC 日，便于日期查询；不删除读取之后新补录的日志。
            rows.removeIf(r->!logDay(r).equals(day));
            if(!Files.isRegularFile(logs.root().resolve(".archive-key")) && jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM nova_log_archive)",Integer.class)==1)throw new IllegalStateException("归档密钥文件丢失，请恢复备份，暂停归档以保护旧文件");
            String id=TrafficValues.uuid(),key="nova/log-archives/"+day+"/"+id+".nlog";Path file=codec().encode(AdminTime.utcRows(rows,"created_at"));
            try {String sha=LogArchiveCodec.sha256(file);long bytes=Files.size(file);storage.putLogArchive(key,file,sha);
                List<Map<String,Object>> verified=readBack(key,sha);
                if(verified.size()!=rows.size())throw new IllegalStateException("归档条数不一致");
                for(int i=0;i<rows.size();i++)if(!Objects.equals(rows.get(i).get("id"),verified.get(i).get("id")))
                    throw new IllegalStateException("归档日志编号不一致");
                transaction.execute(state->{jdbc.update("INSERT INTO nova_log_archive(id,log_day,record_count,bytes,sha256,r2_key,created_at) VALUES (?,?,?,?,?,?,?)",id,day,rows.size(),bytes,sha,key,TrafficValues.now());
                    List<Object> ids=new ArrayList<>();for(Map<String,Object> row:rows)ids.add(row.get("id"));int removed=jdbc.update("DELETE FROM nova_system_log WHERE id IN ("+String.join(",",Collections.nCopies(ids.size(),"?"))+")",ids.toArray());
                    if(removed!=ids.size())throw new IllegalStateException("归档清理数量异常，回滚本批");
                    return null;});
                archived+=rows.size();
            } finally {try{Files.deleteIfExists(file);}catch(Exception cleanupError){log.warn("日志归档临时文件清理失败",cleanupError);}}
        }return archived;
    }
    /** JDBC 版本可返回 LocalDateTime 或 Timestamp，DATETIME 的 UTC 日均从无时区值提取。 */
    private LocalDate logDay(Map<String,Object> row){return LocalDate.parse(row.get("created_at").toString().substring(0,10));}
    @Override
    public Map<String,Object> status(){State state=state();Map<String,Object> out=new LinkedHashMap<>();out.put("localDays",LOCAL_DAYS);out.put("r2Retention","长期保留");out.put("schedule","每日 20:15 UTC−7 / 积压连续处理 / 每小时重试");out.put("archiveEnabled",enabled);out.put("r2Enabled",storage.settings().get("enabled"));out.put("running",state.running.get());out.put("lastRun",state.lastRun);out.put("lastSuccess",state.lastSuccess);out.put("lastError",state.lastError);out.put("queued",logs.queued());long pending=jdbc.queryForObject("SELECT COUNT(*) FROM (SELECT 1 FROM nova_system_log WHERE created_at<? LIMIT 10001) p",Long.class,cutoff(LocalDate.now(ZoneOffset.UTC)));
        out.put("pendingArchive",Math.min(pending,10000));out.put("pendingArchiveCapped",pending>10000);out.put("archiveCount",jdbc.queryForObject("SELECT COUNT(*) FROM nova_log_archive",Long.class));return out;}
    @Override
    public Map<String,Object> archives(Map<String,String> values){
        TrafficAnalyticsService.Filter f=new TrafficAnalyticsService.Filter(values);
        // Archive files keep their existing UTC partitions; select every partition overlapping the UTC-7 dates.
        LocalDate first=AdminTime.utcStart(f.from).toLocalDate(),last=AdminTime.utcStart(f.to.plusDays(1)).minusNanos(1).toLocalDate();
        String where=" WHERE log_day>=? AND log_day<=?";
        long total=jdbc.queryForObject("SELECT COUNT(*) FROM nova_log_archive"+where,Long.class,first,last);
        int page=Pagination.current(f.page,f.size,total);
        List<Map<String,Object>> items=jdbc.queryForList("SELECT id,log_day,record_count,bytes,created_at FROM nova_log_archive"+where+" ORDER BY log_day DESC,id DESC LIMIT ? OFFSET ?",first,last,f.size,(page-1)*f.size);
        AdminTime.utcRows(items,"created_at");
        for(Map<String,Object> item:items){
            LocalDate day=LocalDate.parse(item.get("log_day").toString());
            item.put("coverageFrom",day.atStartOfDay().toInstant(ZoneOffset.UTC).toString());
            item.put("coverageUntil",day.plusDays(1).atStartOfDay().minusSeconds(1).toInstant(ZoneOffset.UTC).toString());
        }
        Map<String,Object> out=new LinkedHashMap<>();out.put("total",total);out.put("page",page);out.put("size",f.size);out.put("items",items);return out;
    }
    /** 归档通过后台验证权限后读取解密，不返回 CDN 链接或解密密钥。 */
    @Override
    public Map<String,Object> archivedDetail(String id,int page,int size,String query) throws Exception {
        Pagination.validate(page,size);List<Map<String,Object>> found=jdbc.queryForList("SELECT * FROM nova_log_archive WHERE id=?",id);if(found.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND,"归档不存在");Map<String,Object> archive=found.get(0);String key=archive.get("r2_key").toString();
        if(!key.matches("nova/log-archives/[0-9-]{10}/[a-f0-9]{32}\\.nlog"))throw new IllegalStateException("归档路径校验失败");
        if(storage.head(key).contentLength()>64*1024*1024)throw new IllegalStateException("归档超出大小限制");
        if(query.length()>250)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"搜索词过长");
        List<Map<String,Object>> rows=readBack(key,archive.get("sha256").toString());
        String keyword=query.trim().toLowerCase(Locale.ROOT);if(!keyword.isEmpty())rows.removeIf(r->!r.toString().toLowerCase(Locale.ROOT).contains(keyword));int current=Pagination.current(page,size,rows.size());Map<String,Object> out=new LinkedHashMap<>();out.put("total",rows.size());out.put("page",current);out.put("size",size);out.put("items",rows.subList((current-1)*size,Math.min(current*size,rows.size())));return out;
    }
    @Override
    @PreDestroy public void close(){worker.shutdown();}
}
