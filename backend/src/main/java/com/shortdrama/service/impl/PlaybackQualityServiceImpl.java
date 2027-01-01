package com.shortdrama.service.impl;

import com.shortdrama.config.SiteWorkspaceContext;
import com.shortdrama.config.PlaybackQualitySchema;
import com.shortdrama.service.PlaybackQualityService;
import com.shortdrama.service.RevenueAccess;
import com.shortdrama.service.SubmittedCardPayment;
import com.shortdrama.service.PlaybackStartup;
import com.shortdrama.service.PlaybackStartup.Stage;
import com.shortdrama.service.PlaybackStartup.Outcome;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowCallbackHandler;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import static com.shortdrama.utils.TrafficValues.now;

@Service
public class PlaybackQualityServiceImpl implements PlaybackQualityService {
    private static final Logger LOG=LoggerFactory.getLogger(PlaybackQualityServiceImpl.class);
    private static final List<String> DIMS=Arrays.asList("channel","device","country","drama","link","operator");
    private static final String SELECT="SELECT channel,device,country,drama_id,link_id,operator_name,"+
        "playing_ms,frame_ms,blocked,failed,observed,stalled,cache_hit,created_at FROM nova_playback_quality "+
        "WHERE created_at>=? AND created_at<?";
    private final JdbcTemplate jdbc;
    private final Map<String,Snapshot> snapshots=new ConcurrentHashMap<>();
    public PlaybackQualityServiceImpl(JdbcTemplate jdbc) { this.jdbc=jdbc; }

    @Override public void start(String visit,Map<String,Object> link,String ua,String country) {
        String device=ua.contains("Android")?"Android":ua.matches(".*(iPhone|iPad|iPod).*")?"iOS":"其他";
        String channel=ua.contains("Instagram")?"Instagram":ua.contains("FBAV/")||ua.contains("FBAN/")||ua.contains("FB_IAB/")?
            "Facebook":Objects.toString(link.get("platform"),"其他").toLowerCase(Locale.ROOT)+" (链接)";
        try {
            jdbc.update("INSERT INTO nova_playback_quality(visit_id,created_at,link_id,drama_id,operator_name,channel,device,country) "+
                "VALUES(?,?,?,?,?,?,?,?)",visit,now(),link.get("id"),link.get("drama_id"),
                Objects.toString(link.get("operator_name"),"").trim().isEmpty()?"未分配":link.get("operator_name"),
                channel,device,country==null||country.isEmpty()?"未知":country);
        } catch(org.springframework.dao.DataAccessException e) {
            LOG.warn("Playback quality sample unavailable: {}",e.getClass().getSimpleName());
        }
    }

    // Reports can arrive out of order. Never erase an earlier signal or count one visit twice.
    @Override public void record(PlaybackStartup r) {
        Map<Stage,Integer> s=r.stages;
        Integer playing=s.get(Stage.PLAYING),frame=s.get(Stage.FRAME);
        boolean observed=playing!=null && s.getOrDefault(Stage.OBSERVED,-1)>=playing+10000;
        boolean stalled=playing!=null && s.getOrDefault(Stage.STALL,-1)>=playing+400;
        boolean failed=r.outcome==Outcome.CATALOG_ERROR||r.outcome==Outcome.MEDIA_ERROR||r.outcome==Outcome.STREAM_ERROR;
        Boolean hit=s.containsKey(Stage.CACHE_HIT)?Boolean.TRUE:s.containsKey(Stage.CACHE_MISS)?Boolean.FALSE:null;
        jdbc.update("UPDATE nova_playback_quality SET playing_ms=COALESCE(playing_ms,?),frame_ms=COALESCE(frame_ms,?),"+
            "blocked=blocked OR ?,failed=failed OR ?,observed=observed OR ?,stalled=stalled OR ?,"+
            "cache_hit=COALESCE(cache_hit,?) WHERE visit_id=? AND drama_id=?",
            playing,frame,s.containsKey(Stage.BLOCKED)||r.outcome==Outcome.AUTOPLAY_BLOCKED,failed,observed,stalled,hit,r.visitId,r.dramaId);
    }

    private static class Stats {
        int visits,plays,blocked,failed,observed,stalled,cached,hits;
        final List<Integer> frames=new ArrayList<>();
        void add(java.sql.ResultSet r) throws java.sql.SQLException {
            visits++;
            if(r.getObject(7)!=null) plays++;
            if(r.getObject(8)!=null) frames.add(r.getInt(8));
            if(r.getBoolean(9)) blocked++;
            if(r.getBoolean(10)) failed++;
            if(r.getBoolean(11)||r.getBoolean(12)) observed++;
            if(r.getBoolean(12)) stalled++;
            if(r.getObject(13)!=null) {cached++; if(r.getBoolean(13)) hits++;}
        }
        Map<String,Object> summary(String label) {
            Collections.sort(frames);
            int n=frames.size();
            Map<String,Object> m=new LinkedHashMap<>();
            m.put("label",label);m.put("visits",visits);m.put("plays",plays);m.put("frames",n);
            m.put("median",n==0?null:(frames.get((n-1)/2)+frames.get(n/2))/2.0);
            m.put("p90",n==0?null:frames.get((int)Math.ceil(.9*n)-1));
            m.put("blocked",blocked);m.put("failed",failed);m.put("observed",observed);
            m.put("stalled",stalled);m.put("cached",cached);m.put("hits",hits);
            return m;
        }
        void evaluate(String label,Map<String,String> warnings) {
            if(visits<30) return;
            Map<String,Object> m=summary(label);
            threshold(warnings,label,"开播率",plays,visits,85,true);
            threshold(warnings,label,"加载失败率",failed,visits,2,false);
            threshold(warnings,label,"自动播放拦截率",blocked,visits,5,false);
            threshold(warnings,label,"前 10 秒卡顿率",stalled,observed,5,false);
            threshold(warnings,label,"首段缓存命中率",hits,cached,90,true);
            if(frames.size()>=30) {
                if((Double)m.get("median")>2500) warnings.put(label+" · 首帧中位数",m.get("median")+" ms > 2500 ms（"+frames.size()+" 次）");
                if((Integer)m.get("p90")>5000) warnings.put(label+" · 首帧 P90",m.get("p90")+" ms > 5000 ms（"+frames.size()+" 次）");
            }
        }
        void threshold(Map<String,String> warnings,String label,String metric,int count,int total,int limit,boolean low) {
            if(total>=30 && (low?count*100L<limit*(long)total:count*100L>limit*(long)total))
                warnings.put(label+" · "+metric,String.format(Locale.ROOT,"%.1f%% %s %d%%（%d/%d）",count*100.0/total,low?"<":">",limit,count,total));
        }
    }

    private static String display(LocalDateTime utc) {
        return utc.minusHours(7).format(DateTimeFormatter.ofPattern("MM-dd HH:mm"));
    }
    private static List<Map<String,Object>> summarize(Map<String,Stats> groups) {
        List<Map<String,Object>> list=new ArrayList<>();
        groups.forEach((k,v)->list.add(v.summary(k)));
        return list;
    }
    private void includeLinkNames(List<Map<String,Object>> groups) {
        // Only links in this site's authorized report. Keep the numeric ID as the group key.
        for(int offset=0;offset<groups.size();offset+=500) {
            List<Map<String,Object>> page=groups.subList(offset,Math.min(groups.size(),offset+500));
            Map<String,Map<String,Object>> byId=new HashMap<>();
            for(Map<String,Object> group:page)byId.put(String.valueOf(group.get("label")),group);
            String marks=String.join(",",Collections.nCopies(byId.size(),"?"));
            for(Map<String,Object> link:jdbc.queryForList(
                "SELECT id,name,operator_name,RIGHT(traffic_id,6) AS suffix,deleted FROM nova_ad_link WHERE id IN ("+marks+")",byId.keySet().toArray())){
                Map<String,Object> group=byId.get(String.valueOf(link.get("id")));
                if(group==null)continue;
                group.put("linkName",link.get("name"));group.put("operatorName",link.get("operator_name"));
                group.put("trafficSuffix",link.get("suffix"));
                group.put("linkDeleted",Boolean.TRUE.equals(link.get("deleted"))||"1".equals(String.valueOf(link.get("deleted"))));
            }
        }
    }
    @Override public Map<String,Object> report(Map<String,String> filters) {
        int minutes=Arrays.asList("15","60","1440","10080").contains(filters.get("minutes"))?
            Integer.parseInt(filters.get("minutes")):60;
        int step=minutes==15?1:minutes==60?5:minutes==1440?60:720;
        int group=Math.max(0,DIMS.indexOf(filters.get("group")));
        Map<String,Set<String>> choices=new LinkedHashMap<>();
        DIMS.forEach(k->choices.put(k,new TreeSet<>()));
        Stats total=new Stats();
        Map<String,Stats> groups=new TreeMap<>(),trend=new LinkedHashMap<>();
        // Let the startup timeout and the observation window finish before evaluating a visit.
        LocalDateTime end=now().minusSeconds(30).withNano(0),start=end.minusMinutes(minutes);
        for(int i=0;i<minutes;i+=step) trend.put(display(start.plusMinutes(i)),new Stats());
        jdbc.query(SELECT,(RowCallbackHandler) r->{
            boolean include=true;
            for(int i=0;i<DIMS.size();i++) {
                String k=DIMS.get(i),v=r.getString(i+1);
                choices.get(k).add(v);
                String filter=filters.getOrDefault(k,"");
                if(!filter.isEmpty()&&!filter.equals(v)) include=false;
            }
            if(!include) return;
            total.add(r);
            groups.computeIfAbsent(r.getString(group+1),k->new Stats()).add(r);
            long bucket=Duration.between(start,r.getObject(14,LocalDateTime.class)).toMinutes()/step;
            trend.get(display(start.plusMinutes(bucket*step))).add(r);
        },start,end);
        List<Map<String,Object>> rows=summarize(groups);
        if("link".equals(DIMS.get(group)))includeLinkNames(rows);
        rows.sort(Comparator.comparingInt(m->-(Integer)m.get("visits")));
        Map<String,Object> out=new LinkedHashMap<>();
        out.put("total",total.summary("全部"));out.put("groups",rows);out.put("trend",summarize(trend));
        out.put("options",choices);out.put("from",display(start));out.put("to",display(end));out.put("step",step);
        out.put("health",alerts());out.put("windowEnd",end.toEpochSecond(ZoneOffset.UTC));
        return out;
    }

    private static class Snapshot {
        LocalDateTime time;
        int visits;
        Map<String,String> pending=new LinkedHashMap<>(),active=new LinkedHashMap<>();
    }
    /** On-demand only. Join the visit's own recorded events, never attribute a later visit
     * by account alone. A purchase must also have a real, settled, active-purchase order. */
    @Override public Map<String,Object> funnel(Map<String,String> filters, RevenueAccess revenue){
        int minutes=Arrays.asList("15","60","1440","10080").contains(filters.get("minutes"))?
            Integer.parseInt(filters.get("minutes")):60;
        LocalDateTime latest=now().minusSeconds(30).withNano(0),end=latest;
        String until=filters.getOrDefault("windowEnd","");
        if(until.matches("[0-9]{1,10}")){
            LocalDateTime requested=LocalDateTime.ofEpochSecond(Long.parseLong(until),0,ZoneOffset.UTC);
            if(!requested.isAfter(latest)&&!requested.isBefore(latest.minusMinutes(15)))end=requested;
        }
        LocalDateTime start=end.minusMinutes(minutes);
        List<Object> args=new ArrayList<>(Arrays.asList(start,end));
        StringBuilder where=new StringBuilder(" WHERE q.created_at>=? AND q.created_at<?");
        String[] fields={"channel","device","country","drama_id","link_id","operator_name"};
        for(int i=0;i<DIMS.size();i++){
            String value=filters.getOrDefault(DIMS.get(i),"");
            if(!value.isEmpty()){
                if ("link_id".equals(fields[i]) || "drama_id".equals(fields[i])) {
                    // Keep the old exact-string semantics for non-canonical numbers.
                    long id;
                    try { id=Long.parseLong(value); }
                    catch(NumberFormatException invalid){ where.append(" AND 1=0"); continue; }
                    if (!Long.toString(id).equals(value)){ where.append(" AND 1=0"); continue; }
                    where.append(" AND q.").append(fields[i]).append("=?");
                    args.add(id);
                } else {
                    where.append(" AND BINARY q.").append(fields[i]).append("=BINARY ?");
                    args.add(value);
                }
            }
        }
        // Older event tables use unicode_ci, while newly created quality tables default
        // to 0900_ai_ci. Convert only the smaller, time-filtered side, leaving the indexed
        // event column untouched. Read the current site's metadata (also works in demo).
        String collation=PlaybackQualitySchema.visitCollation(jdbc);
        String sql="SELECT bucket,COUNT(*) visits,SUM(played) plays,SUM(episode2) episode2,SUM(episode3) episode3,"+
            "SUM(paywall) paywalls,SUM(checkout) checkouts,SUM(paid) paid FROM ("+
            "SELECT q.visit_id,CASE WHEN q.playing_ms IS NULL THEN 4 WHEN q.frame_ms IS NULL THEN 3 "+
            "WHEN q.frame_ms<=2500 THEN 0 WHEN q.frame_ms<=5000 THEN 1 ELSE 2 END bucket,"+
            "q.playing_ms IS NOT NULL played,"+
            "MAX(CASE WHEN e.event_name='ViewContent' AND e.content_id=CONCAT(q.drama_id,':2') THEN 1 ELSE 0 END) episode2,"+
            "MAX(CASE WHEN e.event_name='ViewContent' AND e.content_id=CONCAT(q.drama_id,':3') THEN 1 ELSE 0 END) episode3,"+
            "MAX(CASE WHEN e.event_name='PaywallView' THEN 1 ELSE 0 END) paywall,"+
            "MAX(CASE WHEN e.event_name='InitiateCheckout' THEN 1 ELSE 0 END) checkout,"+
            "MAX(CASE WHEN e.event_name='Purchase' AND o.mode NOT IN ('mock','stripe_test') AND "+
            SubmittedCardPayment.SETTLED+" AND "+SubmittedCardPayment.activePurchase("o")+" THEN 1 ELSE 0 END) paid "+
            "FROM nova_playback_quality q LEFT JOIN nova_ad_event e ON e.visit_id=q.visit_id COLLATE "+collation+" AND e.link_id=q.link_id "+
            "AND e.mode='live' AND e.event_name IN ('ViewContent','PaywallView','InitiateCheckout','Purchase') "+
            TrafficAnalyticsServiceImpl.visibleEvents(!revenue.allowsRenewals())+
            " LEFT JOIN nova_payment_order o ON e.event_name='Purchase' AND o.id=e.order_id "+
            where+" GROUP BY q.visit_id,q.drama_id,q.playing_ms,q.frame_ms) by_visit GROUP BY bucket ORDER BY bucket";
        List<Map<String,Object>> rows=jdbc.queryForList(sql,args.toArray());
        Map<String,Object> out=new LinkedHashMap<>();
        out.put("groups",rows);out.put("from",display(start));out.put("to",display(end));
        Map<String,Long> total=new LinkedHashMap<>();
        for(String field:Arrays.asList("visits","plays","episode2","episode3","paywalls","checkouts","paid")){
            long sum=0;
            for(Map<String,Object> row:rows)sum+=((Number)row.get(field)).longValue();
            total.put(field,sum);
        }
        out.put("total",total);
        return out;
    }

    @Override public Map<String,Object> alerts() {
        Snapshot s=snapshots.getOrDefault(SiteWorkspaceContext.current(),new Snapshot());
        Map<String,Object> out=new LinkedHashMap<>();
        out.put("checked",s.time==null?null:display(s.time));
        out.put("stale",s.time==null||s.time.isBefore(now().minusMinutes(11)));
        out.put("visits",s.visits);out.put("active",s.active);
        return out;
    }
    @Override @Scheduled(initialDelay=60000,fixedDelay=300000)
    public synchronized void check() {
        // SiteWorkspaceScheduling already dispatches exactly one pass per website.
        // Running a second loop here would count one failing window twice.
        String site=SiteWorkspaceContext.current();
        Snapshot next=new Snapshot(),prev=snapshots.get(site);
        next.time=now();
        LocalDateTime end=next.time.minusSeconds(30);
        Stats total=new Stats();
        Map<String,Stats> groups=new TreeMap<>();
        jdbc.query(SELECT,(RowCallbackHandler) r->{
            total.add(r);
            String key="剧 "+r.getString(4)+" · "+r.getString(1)+" / "+r.getString(2);
            groups.computeIfAbsent(key,k->new Stats()).add(r);
        },end.minusMinutes(30),end);
        next.visits=total.visits;
        total.evaluate("全站推广",next.pending);
        groups.forEach((key,value)->value.evaluate(key,next.pending));
        if(prev!=null && !prev.time.isBefore(next.time.minusMinutes(11))) {
            next.pending.forEach((key,value)->{
                if(prev.pending.containsKey(key)) next.active.put(key,value);
            });
        }
        snapshots.put(site,next);
        jdbc.update("DELETE FROM nova_playback_quality WHERE created_at<? LIMIT 5000",end.minusDays(8));
    }
}
