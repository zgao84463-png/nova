package com.shortdrama.service.impl;

import com.shortdrama.utils.AdminTime;
import com.shortdrama.service.Pagination;
import com.shortdrama.service.WatchAnalyticsService;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.context.annotation.DependsOn;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@DependsOn("watchSchemaInitializer")
@Transactional(readOnly = true)
public class WatchAnalyticsServiceImpl implements WatchAnalyticsService {
    private final JdbcTemplate jdbc;
    private static final String STATE = "CASE WHEN w.ended_at IS NOT NULL THEN w.exit_reason WHEN w.updated_at<DATE_SUB(UTC_TIMESTAMP(3),INTERVAL 2 MINUTE) THEN 'INTERRUPTED' WHEN w.last_event='PAUSE' THEN 'PAUSED' ELSE 'PLAYING' END";
    private static final String METRICS = "COUNT(*) AS sessions,COUNT(DISTINCT w.subject) AS viewers,COALESCE(SUM(w.watched_seconds),0) AS watchedSeconds," +
        "COALESCE(AVG(w.watched_seconds),0) AS averageSeconds,COALESCE(SUM(w.exit_reason='ENDED'),0) AS completed," +
        "COALESCE(SUM(w.ended_at IS NOT NULL AND w.exit_reason NOT IN ('ENDED','EPISODE_CHANGE')),0) AS exits," +
        "COALESCE(SUM(w.duration_seconds>0 AND w.max_position_seconds>=w.duration_seconds*0.95),0) AS reached95," +
        "COALESCE(AVG(CASE WHEN w.ended_at IS NOT NULL AND w.exit_reason NOT IN ('ENDED','EPISODE_CHANGE') THEN w.position_seconds END),0) AS averageExitPosition," +
        "AVG(CASE WHEN w.ended_at IS NOT NULL AND w.exit_reason NOT IN ('ENDED','EPISODE_CHANGE') AND w.duration_seconds>0 THEN LEAST(1,w.position_seconds/w.duration_seconds)*100 END) AS averageExitPercent";
    public WatchAnalyticsServiceImpl(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override public Map<String,Object> report(Map<String,String> filters) {
        Query q = new Query(filters);
        Map<String,Object> out = new LinkedHashMap<>();
        out.put("summary", jdbc.queryForMap("SELECT " + METRICS + q.sql, q.args.toArray()));
        out.put("trend", jdbc.queryForList("SELECT DATE_FORMAT(DATE_SUB(w.started_at,INTERVAL 7 HOUR),'%Y-%m-%d') AS day," + METRICS + q.sql + " GROUP BY DATE_FORMAT(DATE_SUB(w.started_at,INTERVAL 7 HOUR),'%Y-%m-%d') ORDER BY day", q.args.toArray()));
        out.put("states", jdbc.queryForList("SELECT " + STATE + " AS state,COUNT(*) AS total" + q.sql + " GROUP BY state ORDER BY total DESC,state", q.args.toArray()));
        String bucket = "CASE WHEN w.duration_seconds<=0 THEN 'UNKNOWN' WHEN w.position_seconds/w.duration_seconds<0.25 THEN '0-25' WHEN w.position_seconds/w.duration_seconds<0.5 THEN '25-50' WHEN w.position_seconds/w.duration_seconds<0.75 THEN '50-75' WHEN w.position_seconds/w.duration_seconds<0.95 THEN '75-95' ELSE '95-100' END";
        out.put("exitPositions", jdbc.queryForList("SELECT " + bucket + " AS bucket,COUNT(*) AS total" + q.sql + " AND w.ended_at IS NOT NULL AND w.exit_reason NOT IN ('ENDED','EPISODE_CHANGE') GROUP BY bucket ORDER BY bucket", q.args.toArray()));
        out.put("collectedSince", AdminTime.isoUtc(jdbc.queryForObject("SELECT MIN(received_at) FROM nova_watch_session", Object.class)));
        out.put("timezone",AdminTime.ZONE);
        out.put("from", q.from.toString()); out.put("to", q.to.toString());
        return out;
    }

    @Override public Map<String,Object> groups(Map<String,String> filters) {
        Query q = new Query(filters);
        String dimension = value(filters,"dimension");
        if (dimension.isEmpty()) dimension = "drama";
        if (!Arrays.asList("drama","episode").contains(dimension)) throw bad("分组维度无效");
        String columns = "w.drama_id AS dramaId,d.title AS dramaTitle";
        String group = " GROUP BY w.drama_id,d.title";
        if ("episode".equals(dimension)) { columns += ",w.episode_number AS episode"; group += ",w.episode_number"; }
        String sort = value(filters,"sort");
        Map<String,String> sorts = new HashMap<>();
        sorts.put("sessions","sessions DESC"); sorts.put("viewers","viewers DESC"); sorts.put("watched","watchedSeconds DESC"); sorts.put("exits","exits DESC"); sorts.put("completion","completed/NULLIF(sessions,0) DESC");
        if (!sort.isEmpty() && !sorts.containsKey(sort)) throw bad("排序方式无效");
        String order = sorts.getOrDefault(sort,"sessions DESC") + ",w.drama_id" + ("episode".equals(dimension) ? ",w.episode_number" : "");
        long total = jdbc.queryForObject("SELECT COUNT(*) FROM (SELECT w.drama_id" + q.sql + group + ") grouped", Long.class, q.args.toArray());
        int[] page = pagination(filters,total);
        List<Object> args = new ArrayList<>(q.args); args.add(page[1]); args.add((page[0]-1)*page[1]);
        return page(jdbc.queryForList("SELECT " + columns + "," + METRICS + q.sql + group + " ORDER BY " + order + " LIMIT ? OFFSET ?", args.toArray()),total,page);
    }

    @Override public Map<String,Object> sessions(Map<String,String> filters) {
        Query q = new Query(filters);
        String sort = value(filters,"sort");
        Map<String,String> sorts = new HashMap<>();
        sorts.put("started","w.started_at DESC"); sorts.put("exit","COALESCE(w.ended_at,w.occurred_at) DESC"); sorts.put("watched","w.watched_seconds DESC");
        if (!sort.isEmpty() && !sorts.containsKey(sort)) throw bad("排序方式无效");
        long total = jdbc.queryForObject("SELECT COUNT(*)" + q.sql,Long.class,q.args.toArray());
        int[] page = pagination(filters,total);
        List<Object> args = new ArrayList<>(q.args); args.add(page[1]); args.add((page[0]-1)*page[1]);
        String select = "SELECT w.id,w.subject,u.display_name AS name,u.email,u.account_kind AS accountKind,w.drama_id AS dramaId,d.title AS dramaTitle,w.episode_number AS episode,w.position_seconds AS position,w.duration_seconds AS duration,w.watched_seconds AS watchedSeconds,w.started_at AS startedAt,w.ended_at AS exitedAt,w.occurred_at AS lastSeenAt," + STATE + " AS state";
        return page(AdminTime.utcRows(jdbc.queryForList(select + q.sql + " ORDER BY " + sorts.getOrDefault(sort,"w.started_at DESC") + ",w.id DESC LIMIT ? OFFSET ?",args.toArray()),"startedAt","exitedAt","lastSeenAt"),total,page);
    }

    private static class Query {
        final List<Object> args = new ArrayList<>();
        final LocalDate from,to;
        String sql = " FROM nova_watch_session w JOIN nova_user u ON u.subject=w.subject JOIN nova_drama d ON d.id=w.drama_id WHERE w.started_at>=? AND w.started_at<?";
        Query(Map<String,String> filters) {
            LocalDate today = AdminTime.today();
            try {
                from = value(filters,"from").isEmpty() ? today.minusDays(29) : LocalDate.parse(value(filters,"from"));
                to = value(filters,"to").isEmpty() ? today : LocalDate.parse(value(filters,"to"));
            } catch (java.time.format.DateTimeParseException e) { throw bad("日期格式无效"); }
            if (from.getYear()<1970 || to.getYear()>2100 || to.isBefore(from) || ChronoUnit.DAYS.between(from,to)>365) throw bad("查询日期需在一年内，且结束日期不能早于开始日期");
            args.add(AdminTime.utcStart(from)); args.add(AdminTime.utcStart(to.plusDays(1)));
            for (String key : Arrays.asList("dramaId","episode")) if (!value(filters,key).isEmpty()) {
                int n = integer(value(filters,key),0); if (n<1) throw bad("剧集编号无效");
                sql += " AND " + ("dramaId".equals(key) ? "w.drama_id" : "w.episode_number") + "=?"; args.add(n);
            }
            String kind = value(filters,"accountKind");
            if (!kind.isEmpty()) { if (!Arrays.asList("GUEST","EMAIL","GOOGLE").contains(kind)) throw bad("账户类型无效"); sql += " AND u.account_kind=?"; args.add(kind); }
            String state = value(filters,"state");
            if (!state.isEmpty()) {
                if (!Arrays.asList("PLAYING","PAUSED","INTERRUPTED","CLOSE","EPISODE_CHANGE","DRAMA_CHANGE","ENDED","PAGE_LEAVE","BACKGROUND","LOGOUT","IDENTITY_CHANGE","RELOAD","ERROR").contains(state)) throw bad("离开方式无效");
                sql += " AND (" + STATE + ")=?"; args.add(state);
            }
            String q = value(filters,"q"); if (q.length()>255) throw bad("关键词过长");
            if (!q.isEmpty()) { sql += " AND (LOCATE(?,u.display_name)>0 OR LOCATE(?,u.email)>0 OR LOCATE(?,CONVERT(w.subject USING utf8mb4))>0 OR LOCATE(?,d.title)>0 OR EXISTS (SELECT 1 FROM nova_catalog_chinese_title t WHERE t.drama_id=d.id AND BINARY t.source_title=BINARY d.title AND t.chinese_title<>'' AND LOCATE(?,t.chinese_title)>0))"; for(int i=0;i<5;i++)args.add(q); }
        }
    }
    private static Map<String,Object> page(List<Map<String,Object>> items,long total,int[] page) { Map<String,Object> result = new LinkedHashMap<>(); result.put("items",items);result.put("total",total);result.put("page",page[0]);result.put("size",page[1]);return result; }
    private static int[] pagination(Map<String,String> filters,long total) { int p=integer(value(filters,"page"),1),s=integer(value(filters,"size"),20);Pagination.validate(p,s);return new int[]{Pagination.current(p,s,total),s}; }
    private static int integer(String value,int fallback) { try { return value.isEmpty()?fallback:Integer.parseInt(value); } catch(NumberFormatException e) { throw bad("数字格式无效"); } }
    private static String value(Map<String,String> filters,String key) { return Objects.toString(filters.get(key),"").trim(); }
    private static ResponseStatusException bad(String message) { return new ResponseStatusException(HttpStatus.BAD_REQUEST,message); }
}
