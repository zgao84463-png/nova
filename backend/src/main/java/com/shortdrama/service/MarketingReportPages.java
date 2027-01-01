package com.shortdrama.service;

import com.shortdrama.config.DemoDataSourceContext;
import com.shortdrama.config.SiteWorkspaceContext;
import com.shortdrama.utils.AdminTime;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import org.springframework.stereotype.Component;

/**
 * Short-lived point-in-time report. Only a subsequent page of this exact request
 * can reuse it. A refresh, export, missing token, eviction or node change recomputes.
 * The HTTP controller always authenticates and checks scope before entering here.
 */
@Component
public final class MarketingReportPages {
    private static final long TTL=TimeUnit.SECONDS.toNanos(60);
    private static final int MAX_ROWS=12000, MAX_ENTRIES=48;
    private final LinkedHashMap<String,Snapshot> cache=new LinkedHashMap<>();
    private final LongSupplier clock;
    private int rows;
    private long generation;
    public MarketingReportPages(){this(System::nanoTime);}
    MarketingReportPages(LongSupplier clock){this.clock=clock;}

    private static final class Snapshot {
        final List<Object> key;
        final long started;
        final List<Map<String,Object>> items;
        final Map<String,Object> metadata;
        Snapshot(List<Object> key,long started,List<Map<String,Object>> items,Map<String,Object> metadata){
            this.key=key;this.started=started;this.items=items;this.metadata=metadata;
        }
    }

    public static List<Object> key(String session,MarketingScope scope,Map<String,String> query){
        Map<String,String> filters=new TreeMap<>(query);
        filters.remove("snapshot");filters.remove("hasDaily");filters.remove("page");filters.remove("size");
        return Arrays.asList(SiteWorkspaceContext.current(),DemoDataSourceContext.isDemo(),session,scope,AdminTime.today(),filters);
    }
    public synchronized long generation(){return generation;}
    public synchronized void invalidate(){
        generation++;cache.clear();rows=0;
    }
    private void purge(long now,int needed){
        Iterator<Snapshot> it=cache.values().iterator();
        while(it.hasNext()){
            Snapshot s=it.next();
            if(now-s.started<TTL && rows+needed<=MAX_ROWS && (needed==0||cache.size()<MAX_ENTRIES))break;
            rows-=s.items.size();it.remove();
        }
    }
    public synchronized Map<String,Object> find(String token,List<Object> key,int page,int size){
        if(token==null)return null;
        purge(clock.getAsLong(),0);
        Snapshot s=cache.get(token);
        return s==null||!s.key.equals(key)?null:page(s.items,s.metadata,page,size);
    }
    public synchronized Map<String,Object> remember(long expected,List<Object> key,List<Map<String,Object>> items,
                                                   Map<String,Object> metadata,int page,int size){
        if(key!=null && expected==generation && items.size()>size && items.size()<=MAX_ROWS){
            long now=clock.getAsLong();
            purge(now,items.size());
            String id=UUID.randomUUID().toString();
            metadata.put("snapshot",id);
            cache.put(id,new Snapshot(key,now,items,metadata));
            rows+=items.size();
        }
        return page(items,metadata,page,size);
    }
    private static Map<String,Object> page(List<Map<String,Object>> items,Map<String,Object> metadata,int page,int size){
        int from=Math.min(items.size(),(page-1)*size);
        Map<String,Object> result=new LinkedHashMap<>(metadata);
        result.put("items",items.subList(from,Math.min(items.size(),from+size)));
        result.put("total",items.size());result.put("page",page);result.put("pageSize",size);
        return result;
    }
}
