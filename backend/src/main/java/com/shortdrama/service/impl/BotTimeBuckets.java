package com.shortdrama.service.impl;

import com.shortdrama.config.DemoDataSourceContext;
import com.shortdrama.config.SiteWorkspaceContext;
import com.shortdrama.utils.AdminTime;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/** Keep only closed-day numeric aggregates. No IPs, paths, user agents or event rows. */
final class BotTimeBuckets {
    private static final long TTL = TimeUnit.MINUTES.toNanos(5);
    private final JdbcTemplate jdbc;
    private final Map<String, History> bySite = new ConcurrentHashMap<>();
    private final AtomicLong generation = new AtomicLong();

    BotTimeBuckets(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    static final class Bucket {
        final LocalDate day;
        final long through;
        final Map<String, Long> counts = new LinkedHashMap<>();
        Bucket(Map<String,Object> row) {
            day = LocalDate.parse(row.get("d").toString());
            through = ((Number)row.get("last_id")).longValue();
            long total = ((Number)row.get("c")).longValue();
            long blocked = ((Number)row.get("blocked")).longValue();
            counts.put("total", total);
            counts.put("blocked", blocked);
            counts.put("allowed", total - blocked);
            for (String kind : BotTrafficServiceImpl.KINDS) {
                counts.put(kind, ((Number)row.get(kind)).longValue());
            }
        }

        void addTo(Map<String,Object> target) {
            counts.forEach((key, value) -> target.put(key, (Long)target.get(key) + value));
        }
    }

    private static final class History {
        final long revision, started;
        final LocalDate today;
        final List<Bucket> closed;
        History(long revision, LocalDate today, List<Bucket> closed) {
            this.revision = revision;
            this.started = System.nanoTime();
            this.today = today;
            this.closed = closed;
        }
    }

    void invalidate() {
        generation.incrementAndGet();
        bySite.remove(SiteWorkspaceContext.current());
    }

    List<Bucket> read(LocalDate from, LocalDate to, LocalDate today, boolean overview, boolean fresh) {
        LocalDate month = today.minusDays(29), yesterday = today.minusDays(1);
        boolean recent = overview && !from.isBefore(month) && !to.isAfter(today)
                && !DemoDataSourceContext.isDemo()
                && (!TransactionSynchronizationManager.isActualTransactionActive()
                    || TransactionSynchronizationManager.isCurrentTransactionReadOnly());
        String site = SiteWorkspaceContext.current();
        long revision = generation.get();
        History existing = recent && !fresh ? bySite.get(site) : null;
        if (existing != null && existing.revision == revision && existing.today.equals(today)
                && System.nanoTime() - existing.started < TTL) {
            // Always re-read the last two business days, including pending writes
            // that crossed the UTC-7 midnight boundary.
            List<Bucket> result = new ArrayList<>(existing.closed);
            result.addAll(group(yesterday, today, yesterday, today));
            return result;
        }
        List<Bucket> result = group(from, to, month, today);
        if (recent && generation.get() == revision) {
            List<Bucket> closed = new ArrayList<>();
            for (Bucket bucket : result) if (bucket.day.isBefore(yesterday)) closed.add(bucket);
            bySite.put(site, new History(revision, today, closed));
        }
        return result;
    }

    private List<Bucket> group(LocalDate from, LocalDate to, LocalDate recentDay, LocalDate today) {
        // One aggregation for all four periods and the chart. Skip any gap
        // between an older custom range and the latest thirty days.
        LocalDateTime start = AdminTime.utcStart(from), end = AdminTime.utcStart(to.plusDays(1));
        LocalDateTime recent = AdminTime.utcStart(recentDay), tomorrow = AdminTime.utcStart(today.plusDays(1));
        String window = "(created_at>=? AND created_at<?)";
        Object[] bounds;
        if (end.isBefore(recent) || start.isAfter(tomorrow)) {
            window += " OR " + window;
            bounds = new Object[]{start, end, recent, tomorrow};
        } else {
            bounds = new Object[]{start.isBefore(recent) ? start : recent, end.isAfter(tomorrow) ? end : tomorrow};
        }
        // A single date key avoids sorting two additional text columns for every event.
        // The only generated column names are from the fixed enum allowlist.
        StringBuilder grouped = new StringBuilder("SELECT ").append(AdminTime.sqlDay("created_at"))
                .append(" d, COUNT(*) c, MAX(id) last_id, SUM(action='BLOCKED') blocked");
        for (String kind : BotTrafficServiceImpl.KINDS) {
            grouped.append(",SUM(kind='").append(kind).append("') AS ").append(kind);
        }
        grouped.append(" FROM nova_bot_traffic WHERE ").append(window).append(" GROUP BY d");
        List<Bucket> buckets = new ArrayList<>();
        for (Map<String,Object> row : jdbc.queryForList(grouped.toString(), bounds)) buckets.add(new Bucket(row));
        return buckets;
    }
}
