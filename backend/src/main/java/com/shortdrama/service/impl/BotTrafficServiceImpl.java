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
import org.springframework.web.server.ResponseStatusException;

@Service
public class BotTrafficServiceImpl implements BotTrafficService {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(BotTrafficServiceImpl.class);
    static final List<String> KINDS = Arrays.asList("AI_AGENT", "CRAWLER_FAKE", "CRAWLER_VERIFIED", "CRAWLER_UNVERIFIED");
    private static final String INSERT = "INSERT INTO nova_bot_traffic(created_at,action,kind,status,ip,country,method,host,path,ua) VALUES (?,?,?,?,?,?,?,?,?,?)";
    private final JdbcTemplate jdbc;
    private final int retentionDays;
    private final java.util.concurrent.ConcurrentMap<String,BlockingQueue<Object[]>> queues=new java.util.concurrent.ConcurrentHashMap<>();
    private final int capacity;
    private BlockingQueue<Object[]> queue(){return queues.computeIfAbsent(com.shortdrama.config.SiteWorkspaceContext.current(),key->new ArrayBlockingQueue<>(capacity));}
    private final java.util.concurrent.ConcurrentMap<String,AtomicLong[]> counters=new java.util.concurrent.ConcurrentHashMap<>();
    private AtomicLong[] counters(){return counters.computeIfAbsent(com.shortdrama.config.SiteWorkspaceContext.current(),key->new AtomicLong[]{new AtomicLong(),new AtomicLong()});}

    public BotTrafficServiceImpl(JdbcTemplate jdbc, @Value("${app.bot-traffic.retention-days:90}") int retentionDays,
                                 @Value("${app.bot-traffic.queue-capacity:20000}") int capacity) {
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
        return total;
    }

    private static LocalDate[] range(Map<String, String> f, int defaultDays) {
        LocalDate from, to;
        try {
            to = LocalDate.parse(f.getOrDefault("to", AdminTime.today().toString()));
            from = LocalDate.parse(f.getOrDefault("from", to.minusDays(defaultDays - 1).toString()));
        } catch (Exception e) { throw bad(); }
        if (to.isBefore(from) || from.plusDays(366).isBefore(to)) throw bad();
        return new LocalDate[]{from, to};
    }
    private static ResponseStatusException bad() { return new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid bot traffic query."); }

    private static Map<String, Object> zero() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("total", 0L); m.put("blocked", 0L); m.put("allowed", 0L);
        for (String k : KINDS) m.put(k, 0L);
        return m;
    }

    private Map<String, Object> counts(LocalDate from, LocalDate to) {
        Map<String, Object> m = zero();
        for (Map<String, Object> r : jdbc.queryForList("SELECT kind,action,COUNT(*) c FROM nova_bot_traffic WHERE created_at>=? AND created_at<? GROUP BY kind,action",
                AdminTime.utcStart(from), AdminTime.utcStart(to.plusDays(1)))) {
            long c = ((Number) r.get("c")).longValue();
            String kind = String.valueOf(r.get("kind"));
            if (m.containsKey(kind)) m.put(kind, (Long) m.get(kind) + c);
            String action = "BLOCKED".equals(r.get("action")) ? "blocked" : "allowed";
            m.put(action, (Long) m.get(action) + c); m.put("total", (Long) m.get("total") + c);
        }
        return m;
    }

    @Override public Map<String, Object> summary(Map<String, String> f) {
        LocalDate[] r = range(f, 30);
        LocalDate today = AdminTime.today();
        Object start = AdminTime.utcStart(r[0]), end = AdminTime.utcStart(r[1].plusDays(1));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("today", counts(today, today));
        out.put("last7", counts(today.minusDays(6), today));
        out.put("last30", counts(today.minusDays(29), today));
        out.put("range", counts(r[0], r[1]));
        Map<String, Map<String, Object>> days = new LinkedHashMap<>();
        for (LocalDate d = r[0]; !d.isAfter(r[1]); d = d.plusDays(1)) {
            Map<String, Object> row = zero(); row.put("day", d.toString()); if (d.isAfter(today)) row.put("future", true); days.put(d.toString(), row);
        }
        for (Map<String, Object> x : jdbc.queryForList("SELECT " + AdminTime.sqlDay("created_at") + " d,kind,action,COUNT(*) c FROM nova_bot_traffic WHERE created_at>=? AND created_at<? GROUP BY d,kind,action", start, end)) {
            Map<String, Object> row = days.get(String.valueOf(x.get("d")));
            if (row == null) continue;
            long c = ((Number) x.get("c")).longValue();
            String kind = String.valueOf(x.get("kind")), action = "BLOCKED".equals(x.get("action")) ? "blocked" : "allowed";
            if (row.containsKey(kind)) row.put(kind, (Long) row.get(kind) + c);
            row.put(action, (Long) row.get(action) + c); row.put("total", (Long) row.get("total") + c);
        }
        out.put("trend", new ArrayList<>(days.values()));
        String top = " COUNT(*) total,SUM(action='BLOCKED') blocked,SUM(action='ALLOWED') allowed,MAX(created_at) last_at FROM nova_bot_traffic WHERE created_at>=? AND created_at<? GROUP BY ";
        out.put("topIps", AdminTime.utcRows(jdbc.queryForList("SELECT ip,MAX(country) country," + top + "ip ORDER BY total DESC,ip LIMIT 10", start, end), "last_at"));
        out.put("topUas", AdminTime.utcRows(jdbc.queryForList("SELECT ua," + top + "ua ORDER BY total DESC,ua LIMIT 10", start, end), "last_at"));
        out.put("topPaths", AdminTime.utcRows(jdbc.queryForList("SELECT path," + top + "path ORDER BY total DESC,path LIMIT 10", start, end), "last_at"));
        out.put("from", r[0].toString()); out.put("to", r[1].toString());
        out.put("retentionDays", retentionDays); out.put("pending", queue().size()); out.put("dropped", counters()[0].get()); out.put("writeFailures", counters()[1].get());
        return out;
    }

    @Override public Map<String, Object> search(Map<String, String> f) {
        LocalDate[] r = range(f, 1);
        int page, size;
        try { page = Integer.parseInt(f.getOrDefault("page", "1")); size = Integer.parseInt(f.getOrDefault("size", "20")); } catch (Exception e) { throw bad(); }
        if (page < 1 || page > 100000 || size < 1 || size > 100) throw bad();
        StringBuilder where = new StringBuilder(" WHERE created_at>=? AND created_at<?");
        List<Object> args = new ArrayList<>(Arrays.asList(AdminTime.utcStart(r[0]), AdminTime.utcStart(r[1].plusDays(1))));
        String kind = f.getOrDefault("kind", "").trim(), ip = f.getOrDefault("ip", "").trim(), q = f.getOrDefault("q", "").trim(), path = f.getOrDefault("path", "").trim();
        if (ip.length() > 64 || q.length() > 200 || path.length() > 200) throw bad();
        if ("BLOCKED".equals(kind) || "ALLOWED".equals(kind)) { where.append(" AND action=?"); args.add(kind); }
        else if (KINDS.contains(kind)) { where.append(" AND kind=?"); args.add(kind); }
        else if (!kind.isEmpty()) throw bad();
        if (!ip.isEmpty()) { where.append(" AND ip LIKE ? ESCAPE '!'"); args.add(like(ip) + "%"); }
        if (!q.isEmpty()) { where.append(" AND ua LIKE ? ESCAPE '!'"); args.add("%" + like(q) + "%"); }
        if (!path.isEmpty()) { where.append(" AND path LIKE ? ESCAPE '!'"); args.add(like(path) + "%"); }
        long total = jdbc.queryForObject("SELECT COUNT(*) FROM nova_bot_traffic" + where, Long.class, args.toArray());
        page = Math.min(page, Math.max(1, (int) ((total + size - 1) / size)));
        args.add(size); args.add((page - 1) * size);
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT id,created_at,action,kind,status,ip,country,method,host,path,ua FROM nova_bot_traffic" + where + " ORDER BY created_at DESC,id DESC LIMIT ? OFFSET ?", args.toArray());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", AdminTime.utcRows(rows, "created_at")); out.put("total", total); out.put("page", page); out.put("size", size);
        return out;
    }

    private static String like(String value) { return value.replace("!", "!!").replace("%", "!%").replace("_", "!_"); }
    private static String clip(String value, int max) {
        if (value == null) return "";
        String v = value.replaceAll("[\\p{Cntrl}]", " ");
        return v.length() > max ? v.substring(0, max) : v;
    }
}
