package com.shortdrama.service.impl;

import com.shortdrama.service.BotTrafficService;
import com.shortdrama.utils.AdminTime;
import com.shortdrama.utils.MetaBotTraffic;
import com.shortdrama.utils.TrafficValues;
import java.time.*;
import java.util.*;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.atomic.AtomicLong;
import javax.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class BotTrafficServiceImpl implements BotTrafficService {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(BotTrafficServiceImpl.class);
    static final List<String> KINDS = Arrays.asList("AI_AGENT", "CRAWLER_FAKE", "CRAWLER_VERIFIED", "CRAWLER_UNVERIFIED");
    private static final String INSERT = "INSERT INTO nova_bot_traffic(created_at,action,kind,status,ip,country,method,host,path,ua) VALUES (?,?,?,?,?,?,?,?,?,?)";
    private final JdbcTemplate jdbc;
    private final SystemQueryPages pages = new SystemQueryPages();
    private final BotTimeBuckets buckets;
    private final int retentionDays;
    private final java.util.concurrent.ConcurrentMap<String,BlockingQueue<Object[]>> queues=new java.util.concurrent.ConcurrentHashMap<>();
    private final int capacity;
    private BlockingQueue<Object[]> queue(){return queues.computeIfAbsent(com.shortdrama.config.SiteWorkspaceContext.current(),key->new ArrayBlockingQueue<>(capacity));}
    private final java.util.concurrent.ConcurrentMap<String,AtomicLong[]> counters=new java.util.concurrent.ConcurrentHashMap<>();
    private AtomicLong[] counters(){return counters.computeIfAbsent(com.shortdrama.config.SiteWorkspaceContext.current(),key->new AtomicLong[]{new AtomicLong(),new AtomicLong()});}

    public BotTrafficServiceImpl(JdbcTemplate jdbc, @Value("${app.bot-traffic.retention-days:90}") int retentionDays,
                                 @Value("${app.bot-traffic.queue-capacity:20000}") int capacity) {
        this.buckets = new BotTimeBuckets(jdbc);
        this.jdbc = jdbc; this.retentionDays = Math.max(7, Math.min(retentionDays, 3650));
        this.capacity = Math.max(100, capacity);
    }

    @Override public void record(MetaBotTraffic.Kind kind, HttpServletRequest request, int status) {
        try {
            if (kind == null || request == null || !MetaBotTraffic.excludedFromMeasurement(kind)) return;
            String ip = clip(request.getRemoteAddr(), 64);
            Object[] row = {TrafficValues.now(), MetaBotTraffic.blocked(kind) ? "BLOCKED" : "ALLOWED", kind.name(), status,
                ip, country(request, ip), clip(request.getMethod(), 10), clip(request.getServerName(), 128).toLowerCase(Locale.ROOT),
                clip(request.getRequestURI(), 512), clip(request.getHeader("User-Agent"), 512)};
            if (!queue().offer(row)) counters()[0].incrementAndGet();
        } catch (RuntimeException e) {
            counters()[0].incrementAndGet();
        }
    }

    /**
     * 国家只取 Cloudflare 的 CF-IPCountry，且仅当请求没有携带与容器 remoteAddr 不一致的 CF-Connecting-IP（直连源站伪造的典型特征）。
     * 只用于展示，不参与任何判定。
     */
    static String country(HttpServletRequest request, String ip) {
        String value = request.getHeader("CF-IPCountry");
        if (value == null || !value.trim().matches("[A-Za-z0-9]{2}")) return null;
        String connecting = request.getHeader("CF-Connecting-IP");
        if (connecting != null && !connecting.trim().isEmpty() && !connecting.trim().equalsIgnoreCase(ip)) return null;
        return value.trim().toUpperCase(Locale.ROOT);
    }

    @Override @Scheduled(initialDelay = 5000, fixedDelay = 2000) public synchronized int flush() {
        int written = 0;
        List<Object[]> batch = new ArrayList<>(500);
        while (written < 20000) {
            batch.clear(); queue().drainTo(batch, 500);
            if (batch.isEmpty()) break;
            try { jdbc.batchUpdate(INSERT, batch); written += batch.size(); }
            catch (RuntimeException e) {
                // 写库失败只丢弃本批并记日志，不重试、不影响请求。
                counters()[1].addAndGet(batch.size());
                log.warn("Bot traffic batch write failed ({} rows dropped): {}", batch.size(), e.getClass().getSimpleName());
                break;
            }
        }
        return written;
    }

    @Override @Scheduled(cron = "0 25 3 * * *", zone = "UTC") public int purge() {
        int total = 0;
        try {
            LocalDateTime cutoff = TrafficValues.now().minusDays(retentionDays);
            for (int i = 0; i < 400; i++) {
                int n = jdbc.update("DELETE FROM nova_bot_traffic WHERE created_at<? ORDER BY created_at LIMIT 5000", cutoff);
                total += n; if (n < 5000) break;
            }
        } catch (RuntimeException e) {
            log.warn("Bot traffic retention cleanup failed: {}", e.getClass().getSimpleName());
        }
        if (total > 0) buckets.invalidate();
        return total;
    }

    private static LocalDate[] range(Map<String, String> f, int defaultDays, LocalDate today) {
        LocalDate from, to;
        try {
            to = LocalDate.parse(f.getOrDefault("to", today.toString()));
            from = LocalDate.parse(f.getOrDefault("from", to.minusDays(defaultDays - 1).toString()));
        } catch (Exception e) { throw bad(); }
        if (to.isBefore(from) || to.toEpochDay() - from.toEpochDay() > 365) throw bad();
        return new LocalDate[]{from, to};
    }
    private static ResponseStatusException bad() { return new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid bot traffic query."); }

    private static Map<String, Object> zero() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("total", 0L); m.put("blocked", 0L); m.put("allowed", 0L);
        for (String k : KINDS) m.put(k, 0L);
        return m;
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String,Object> summary(Map<String,String> f) {
        LocalDate today = AdminTime.today();
        LocalDate[] r = range(f, 30, today);
        LocalDate week = today.minusDays(6), month = today.minusDays(29);
        LocalDateTime start = AdminTime.utcStart(r[0]), end = AdminTime.utcStart(r[1].plusDays(1));
        Map<String,Object> current = zero(), last7 = zero(), last30 = zero(), selected = zero();
        Map<LocalDate,Map<String,Object>> days = new LinkedHashMap<>();
        for (LocalDate day = r[0]; !day.isAfter(r[1]); day = day.plusDays(1)) {
            Map<String,Object> row = zero();
            row.put("day", day.toString());
            if (day.isAfter(today)) row.put("future", true);
            days.put(day, row);
        }

        boolean deferred = "overview".equals(f.get("view"));
        long through = 0;
        for (BotTimeBuckets.Bucket bucket : buckets.read(r[0], r[1], today, deferred, "1".equals(f.get("fresh")))) {
            LocalDate day = bucket.day;
            if (days.containsKey(day)) {
                bucket.addTo(days.get(day));
                bucket.addTo(selected);
                through = Math.max(through, bucket.through);
            }
            if (day.isBefore(month) || day.isAfter(today)) continue;
            bucket.addTo(last30);
            if (!day.isBefore(week)) bucket.addTo(last7);
            if (day.equals(today)) bucket.addTo(current);
        }

        Map<String,Object> out = new LinkedHashMap<>();
        out.put("today", current);
        out.put("last7", last7);
        out.put("last30", last30);
        out.put("range", selected);
        out.put("trend", new ArrayList<>(days.values()));
        // Preserve BIGINT precision in the browser. Detail drilldowns can exclude
        // records inserted after the overview without freezing manual searches.
        out.put("throughId", Long.toString(through));
        if (deferred) {
            out.put("ranksDeferred", true);
        } else {
            // Preserve the original complete response for clients that have not upgraded yet.
            out.put("topIps", rank("ip", start, end, through));
            out.put("topUas", rank("ua", start, end, through));
            out.put("topPaths", rank("path", start, end, through));
        }
        out.put("from", r[0].toString());
        out.put("to", r[1].toString());
        out.put("retentionDays", retentionDays);
        out.put("pending", queue().size());
        out.put("dropped", counters()[0].get());
        out.put("writeFailures", counters()[1].get());
        return out;
    }

    private static long limitId(String value) {
        if (value == null || !value.matches("[0-9]{1,19}")) throw bad();
        try { return Long.parseLong(value); }
        catch (NumberFormatException ex) { throw bad(); }
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String,Object> ranking(Map<String,String> f) {
        LocalDate[] r = range(f, 30, AdminTime.today());
        long through = limitId(f.get("throughId"));
        return Collections.singletonMap("items", rank(f.getOrDefault("by",""),
                AdminTime.utcStart(r[0]), AdminTime.utcStart(r[1].plusDays(1)), through));
    }

    private List<Map<String,Object>> rank(String dimension, LocalDateTime from, LocalDateTime until, long through) {
        // Select only a fixed SQL expression. Paths and UAs use the same byte
        // equality here and in the drilldown. Do not interpolate request values.
        String columns, group;
        switch (dimension) {
            case "ip": columns = "ip,MAX(country) country"; group = "ip"; break;
            case "ua": columns = "MIN(ua) ua"; group = "CAST(ua AS BINARY)"; break;
            case "path": columns = "MIN(path) path"; group = "CAST(path AS BINARY)"; break;
            default: throw bad();
        }
        if (through == 0) return Collections.emptyList();
        // The ID upper bound typically includes almost the entire table. For
        // IP grouping keep MySQL free to choose the IP/time or time index instead.
        String hint = "ip".equals(dimension) ? " IGNORE INDEX (PRIMARY)" : "";
        String sql = "SELECT " + columns + ", COUNT(*) total, SUM(action='BLOCKED') blocked,"
                + " SUM(action='ALLOWED') allowed, MAX(created_at) last_at FROM nova_bot_traffic" + hint
                + " WHERE created_at>=? AND created_at<? AND id<=? GROUP BY " + group
                + " ORDER BY total DESC," + group + " LIMIT 10";
        return AdminTime.utcRows(jdbc.queryForList(sql, from, until, through), "last_at");
    }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String,Object> search(Map<String,String> f) { return search(f, null); }

    @Override
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Map<String,Object> search(Map<String,String> f, String session) {
        LocalDate[] r = range(f, 1, AdminTime.today());
        int page, size;
        try {
            page = Integer.parseInt(f.getOrDefault("page", "1"));
            size = Integer.parseInt(f.getOrDefault("size", "20"));
        } catch (NumberFormatException e) { throw bad(); }
        StringBuilder where = new StringBuilder(" WHERE created_at>=? AND created_at<?");
        List<Object> args = new ArrayList<>(Arrays.asList(AdminTime.utcStart(r[0]), AdminTime.utcStart(r[1].plusDays(1))));
        String kind = f.getOrDefault("kind", "").trim();
        if ("BLOCKED".equals(kind) || "ALLOWED".equals(kind)) {
            where.append(" AND action=?");
            args.add(kind);
        } else if (KINDS.contains(kind)) {
            where.append(" AND kind=?");
            args.add(kind);
        } else if (!kind.isEmpty()) throw bad();

        String exact = f.getOrDefault("exact", "");
        if (!Arrays.asList("", "ip", "path", "q").contains(exact)) throw bad();
        for (String key : Arrays.asList("ip", "path", "q")) {
            String value = f.getOrDefault(key, "");
            boolean precise = key.equals(exact);
            if (!precise) value = value.trim();
            int max = key.equals("ip") ? 64 : precise ? 512 : 200;
            if (value.length() > max || (precise && value.isEmpty())) throw bad();
            if (value.isEmpty()) continue;
            String column = key.equals("q") ? "ua" : key;
            if (precise) {
                where.append(key.equals("ip") ? " AND ip=?" : " AND CAST(" + column + " AS BINARY)=CAST(? AS BINARY)");
                args.add(value);
            } else {
                where.append(" AND ").append(column).append(" LIKE ? ESCAPE '!'");
                args.add((key.equals("q") ? "%" : "") + like(value) + "%");
            }
        }
        String through = f.getOrDefault("throughId", "");
        if (!through.isEmpty()) {
            args.add(limitId(through));
            where.append(" AND id<=?");
        }
        return pages.query(session, f.get("snapshot"), page, size, where.toString(), args,
                () -> new SystemQueryPages.Counts(jdbc.queryForObject("SELECT COUNT(*) FROM nova_bot_traffic" + where, Long.class, args.toArray())),
                (clause, params) -> jdbc.queryForList("SELECT id,created_at,action,kind,status,ip,country,method,host,path,ua"
                        + " FROM nova_bot_traffic" + clause + " ORDER BY created_at DESC,id DESC LIMIT ? OFFSET ?", params));
    }

    private static String like(String value) { return value.replace("!", "!!").replace("%", "!%").replace("_", "!_"); }
    private static String clip(String value, int max) {
        if (value == null) return "";
        String v = value.replaceAll("[\\p{Cntrl}]", " ");
        return v.length() > max ? v.substring(0, max) : v;
    }
}
