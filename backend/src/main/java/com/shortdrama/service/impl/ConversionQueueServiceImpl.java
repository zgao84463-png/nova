package com.shortdrama.service.impl;

import com.shortdrama.service.ConversionQueueService;
import com.shortdrama.utils.TrafficValues;
import java.time.LocalDateTime;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class ConversionQueueServiceImpl implements ConversionQueueService {
    private final JdbcTemplate jdbc;
    private final boolean enabled,delivery;
    private final int batch;
    public ConversionQueueServiceImpl(JdbcTemplate jdbc,
            @Value("${app.traffic.queue-enabled:true}") boolean enabled,
            @Value("${app.traffic.delivery-enabled:true}") boolean delivery,
            @Value("${app.traffic.batch-size:20}") int batch) {
        this.jdbc=jdbc;this.enabled=enabled;this.delivery=delivery;this.batch=Math.max(1,Math.min(50,batch));
    }

    // Bound both index scans before joining events or sorting the combined candidates.
    private static final String CANDIDATES="(SELECT id,event_id,next_attempt FROM nova_ad_delivery "+
        "WHERE status=? AND next_attempt<=? ORDER BY next_attempt,id LIMIT 100)";
    @Override public List<Long> due() {
        LocalDateTime now=TrafficValues.now();
        List<Map<String,Object>> candidates=jdbc.queryForList("SELECT d.id,e.event_name FROM ("+
            CANDIDATES+" UNION ALL "+CANDIDATES+") d LEFT JOIN nova_ad_event e ON e.id=d.event_id "+
            "ORDER BY d.next_attempt,d.id","PENDING",now,"RETRY",now);
        // Reserve up to a quarter for purchases. The rest is oldest due first.
        Deque<Long> purchases=new ArrayDeque<>();
        Deque<Long> all=new ArrayDeque<>();
        for(Map<String,Object> row:candidates){
            long id=((Number)row.get("id")).longValue();
            all.add(id);
            if("Purchase".equals(row.get("event_name")))purchases.add(id);
        }
        Set<Long> result=new LinkedHashSet<>();
        while(!all.isEmpty()&&result.size()<batch){
            // Start with the oldest item even if the time budget only permits one send.
            if(result.size()%4==1 && !purchases.isEmpty()){
                while(!purchases.isEmpty()&&result.contains(purchases.peek()))purchases.remove();
                if(!purchases.isEmpty()){result.add(purchases.remove());continue;}
            }
            result.add(all.remove());
        }
        return new ArrayList<>(result);
    }

    @Override public Map<String,Object> health() {
        LocalDateTime now=TrafficValues.now();
        Map<String,Object> out=new LinkedHashMap<>();
        out.put("queueEnabled",enabled);out.put("deliveryEnabled",delivery);out.put("batch",batch);
        out.putAll(jdbc.queryForMap("SELECT COUNT(*) queued,"+
            "COUNT(CASE WHEN next_attempt<=? THEN 1 END) due,"+
            "COUNT(CASE WHEN status='RETRY' THEN 1 END) retries,"+
            "GREATEST(0,COALESCE(TIMESTAMPDIFF(SECOND,MIN(next_attempt),?),0)) oldestSeconds "+
            "FROM nova_ad_delivery WHERE status IN ('PENDING','RETRY')",now,now));
        out.put("sending",jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_delivery WHERE status='SENDING'",Long.class));
        out.put("groups",jdbc.queryForList("SELECT COALESCE(p.platform,'unknown') platform,COALESCE(e.event_name,'unknown') eventName,"+
            "COUNT(*) samples,COUNT(CASE WHEN d.status='SENT' THEN 1 END) sent,"+
            "COUNT(CASE WHEN d.status='FAILED' THEN 1 END) failed,"+
            "COUNT(CASE WHEN d.status='RETRY' THEN 1 END) retrying,"+
            "ROUND(AVG(CASE WHEN d.status='SENT' THEN GREATEST(0,TIMESTAMPDIFF(SECOND,e.created_at,d.updated_at)) END),1) meanSeconds "+
            "FROM (SELECT id,event_id,pixel_id,status,updated_at FROM nova_ad_delivery ORDER BY id DESC LIMIT 1000) d "+
            "LEFT JOIN nova_ad_event e ON e.id=d.event_id LEFT JOIN nova_ad_pixel p ON p.id=d.pixel_id "+
            "GROUP BY p.platform,e.event_name ORDER BY failed DESC,retrying DESC,samples DESC,platform,eventName"));
        return out;
    }
}
