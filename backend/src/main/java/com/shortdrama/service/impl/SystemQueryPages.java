package com.shortdrama.service.impl;

import com.shortdrama.config.DemoDataSourceContext;
import com.shortdrama.config.SiteWorkspaceContext;
import com.shortdrama.service.Pagination;
import com.shortdrama.utils.AdminTime;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * Short-lived counts and index positions for descending (created_at, id) lists.
 * The controller authenticates every request. No rows or response bodies are cached.
 * Each service owns its own bounded instance. Querying without a token is always live.
 */
final class SystemQueryPages {
    private static final int MAX_WINDOWS = 128, MAX_MARKS = 40;
    private static final long TTL = TimeUnit.SECONDS.toNanos(60);
    private final Map<String, Window> windows = new LinkedHashMap<>();
    private final LongSupplier clock;

    SystemQueryPages() { this(System::nanoTime); }
    SystemQueryPages(LongSupplier clock) { this.clock = clock; }

    static final class Counts {
        final long total;
        final Map<String, Object> metadata;
        Counts(long total) { this(total, Collections.emptyMap()); }
        Counts(long total, Map<String,Object> metadata) {
            this.total = total;
            this.metadata = metadata;
        }
    }

    interface Reader {
        List<Map<String,Object>> rows(String where, Object[] params);
    }

    private static final class Position {
        final Object time, id;
        final boolean inclusive;
        Position(Map<String,Object> row, boolean inclusive) {
            this.time = row.get("created_at");
            this.id = row.get("id");
            this.inclusive = inclusive;
        }
    }

    private static final class Window {
        final List<Object> scope;
        final long start;
        final String token = UUID.randomUUID().toString();
        final Counts counts;
        final NavigableMap<Integer, Position> marks = new TreeMap<>();
        Window(List<Object> scope, long start, Counts counts) {
            this.scope = scope;
            this.start = start;
            this.counts = counts;
        }
        synchronized Map.Entry<Integer,Position> seek(int offset) { return marks.floorEntry(offset); }
        synchronized void mark(int offset, List<Map<String,Object>> rows) {
            // Reopening a visited page starts at its first actual row. Newer arrivals
            // cannot push the last row of the preceding page into the next page.
            marks.put(offset, new Position(rows.get(0), true));
            marks.putIfAbsent(offset + rows.size(), new Position(rows.get(rows.size()-1), false));
            while (marks.size() > MAX_MARKS) marks.remove(marks.higherKey(marks.firstKey()));
        }
    }

    private synchronized Window find(String token, List<Object> scope) {
        long now = clock.getAsLong();
        windows.values().removeIf(window -> now - window.start >= TTL);
        Window hit = token == null ? null : windows.get(token);
        return hit != null && hit.scope.equals(scope) ? hit : null;
    }

    private synchronized void remember(Window window) {
        if (windows.size() >= MAX_WINDOWS) windows.remove(windows.keySet().iterator().next());
        windows.put(window.token, window);
    }

    Map<String,Object> query(String session, String token, int page, int size,
            String where, List<Object> args, Supplier<Counts> count, Reader reader) {
        Pagination.validate(page, size);
        List<Object> scope = Arrays.asList(SiteWorkspaceContext.current(), DemoDataSourceContext.isDemo(),
                session, where, new ArrayList<>(args));
        Window cached = session == null ? null : find(token, scope);
        for (;;) {
            Counts stats = cached == null ? count.get() : cached.counts;
            int current = Pagination.current(page, size, stats.total);
            int offset = (current - 1) * size;
            Map.Entry<Integer,Position> mark = cached == null ? null : cached.seek(offset);
            if (cached != null && mark == null) {
                // A direct entry on a later page has no bookmark before it.
                cached = null;
                continue;
            }
            List<Object> params = new ArrayList<>(args);
            String clause = where;
            int skip = offset;
            if (mark != null) {
                Position p = mark.getValue();
                clause += " AND (created_at < ? OR (created_at = ? AND id " + (p.inclusive ? "<=" : "<") + " ?))";
                Collections.addAll(params, p.time, p.time, p.id);
                skip -= mark.getKey();
            }
            Collections.addAll(params, size, skip);
            List<Map<String,Object>> rows = stats.total == 0 ? Collections.emptyList() : reader.rows(clause, params.toArray());
            if (cached != null && rows.size() != Math.min(size, stats.total - offset)) {
                // Archival or retention may remove rows. Recount once in this read transaction.
                synchronized (this) { windows.remove(cached.token); }
                cached = null;
                continue;
            }
            Map<String,Object> result = new LinkedHashMap<>(stats.metadata);
            result.put("total", stats.total);
            result.put("page", current);
            result.put("size", size);
            if (session != null && stats.total > size && !rows.isEmpty()) {
                Window window = cached == null ? new Window(scope, clock.getAsLong(), stats) : cached;
                window.mark(offset, rows);
                if (cached == null) remember(window);
                result.put("snapshot", window.token);
            }
            result.put("items", AdminTime.utcRows(rows, "created_at"));
            return result;
        }
    }
}
