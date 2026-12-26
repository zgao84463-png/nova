package com.shortdrama.service.impl;

import com.shortdrama.utils.AdminTime;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.junit.jupiter.api.Assertions.*;

class SystemQueryPagesTest {
    private final AtomicLong clock = new AtomicLong();
    private final SystemQueryPages pages = new SystemQueryPages(clock::get);
    private final AtomicInteger counts = new AtomicInteger();
    private final List<Integer> skips = new ArrayList<>();

    private Map<String,Object> page(String session, String token, int page, int size, int available) {
        return pages.query(session, token, page, size, " WHERE created_at>=?",
            Collections.singletonList(AdminTime.utcStart(AdminTime.today())),
            () -> {
                counts.incrementAndGet();
                return new SystemQueryPages.Counts(available);
            }, (clause, args) -> {
                int offset = (int)args[args.length - 1];
                skips.add(offset);
                int start = ((page-1) * size > available - 1 ? 0 : (page-1) * size);
                List<Map<String,Object>> rows = new ArrayList<>();
                for (int i = start; i < Math.min(available, start + size); i++) {
                    Map<String,Object> row = new LinkedHashMap<>();
                    row.put("id", 99999 - i);
                    row.put("created_at", AdminTime.utcStart(AdminTime.today()));
                    rows.add(row);
                }
                return rows;
            });
    }

    @Test void adjacentPagesSeekWithoutOffsetsAndRefreshNeverSharesCounts() {
        String token = (String)page("one", null, 1, 20, 700).get("snapshot");
        for (int i = 2; i <= 30; i++) assertEquals(token, page("one", token, i, 20, 700).get("snapshot"));
        assertEquals(1, counts.get());
        assertTrue(skips.stream().allMatch(skip -> skip == 0));
        page("one", token, 32, 20, 700);
        assertEquals(20, skips.get(skips.size()-1).intValue());
        page("one", null, 1, 20, 710);
        assertEquals(2, counts.get());
        assertNull(page(null, token, 1, 20, 710).get("snapshot"));
        assertEquals(3, counts.get());
    }

    @Test void staleAndEvictedBookmarksRecountWithoutOpeningTheOldWindow() {
        String token = (String)page("one", null, 1, 2, 4).get("snapshot");
        clock.set(TimeUnit.SECONDS.toNanos(60));
        String fresh = (String)page("one", token, 2, 2, 6).get("snapshot");
        assertNotEquals(token, fresh);
        assertEquals(2, counts.get());
        for (int i=0; i<129; i++) page("two", null, 1, 2, 10);
        int before = counts.get();
        page("one", fresh, 2, 2, 10);
        assertEquals(before+1, counts.get());
    }

    @Test void removedRowsCauseOneFreshCountAndEmptyPagesSkipSelect() {
        String token = (String)page("one", null, 1, 20, 26).get("snapshot");
        Map<String,Object> result = page("one", token, 2, 20, 0);
        assertEquals(2, counts.get());
        assertEquals(2, skips.size());
        assertEquals(1, result.get("page"));
        assertEquals(0L, result.get("total"));
        assertNull(result.get("snapshot"));
    }

    @Test void aggregateQueryCoversOverlappingDaysOnlyOnceAndSkipsEmptyRanks() {
        List<String> queries = new ArrayList<>();
        List<Integer> bindings = new ArrayList<>();
        LocalDate today = AdminTime.today();
        JdbcTemplate db = new JdbcTemplate() {
            @Override public List<Map<String,Object>> queryForList(String sql, Object... args) {
                queries.add(sql);
                bindings.add(args.length);
                if (!sql.endsWith(" GROUP BY d")) return Collections.emptyList();
                Map<String,Object> row = new LinkedHashMap<>();
                row.put("d", today);
                row.put("c", 7L);
                row.put("blocked", 7L);
                for (String kind : BotTrafficServiceImpl.KINDS) row.put(kind, kind.equals("AI_AGENT") ? 7L : 0L);
                row.put("last_id", 9007199254740993L);
                return Collections.singletonList(row);
            }
        };
        BotTrafficServiceImpl bots = new BotTrafficServiceImpl(db, 90, 100);
        Map<String,Object> summary = bots.summary(Collections.emptyMap());
        assertEquals(4, queries.size());
        assertEquals(2, bindings.get(0).intValue());
        assertEquals("9007199254740993", summary.get("throughId"));
        assertEquals(summary.get("range"), summary.get("last30"));
        Map<String,String> earlier = new HashMap<>();
        earlier.put("from", today.minusDays(70).toString());
        earlier.put("to", today.minusDays(60).toString());
        Map<String,Object> empty = bots.summary(earlier);
        assertEquals(5, queries.size());
        assertEquals(4, bindings.get(4).intValue());
        assertEquals("0", empty.get("throughId"));
        assertEquals(summary.get("today"), empty.get("today"));
    }
    @Test void quickOverviewReusesCompletedDaysOnlyAndExplicitRefreshReadsEverything() {
        List<Object[]> bounds = new ArrayList<>();
        LocalDate today = AdminTime.today();
        JdbcTemplate db = new JdbcTemplate() {
            @Override public List<Map<String,Object>> queryForList(String sql, Object... args) {
                assertTrue(sql.endsWith(" GROUP BY d"));
                bounds.add(args);
                List<Map<String,Object>> result = new ArrayList<>();
                for (int age : new int[]{29,7,2,1,0}) {
                    LocalDate d = today.minusDays(age);
                    if (AdminTime.utcStart(d).isBefore((java.time.LocalDateTime)args[0])) continue;
                    Map<String,Object> row = new LinkedHashMap<>();
                    row.put("d", d);
                    row.put("last_id", 100L - age);
                    long count = age < 2 ? bounds.size() : 10L;
                    row.put("c", count);
                    row.put("blocked", count);
                    for (String kind : BotTrafficServiceImpl.KINDS) row.put(kind, kind.equals("AI_AGENT") ? count : 0L);
                    result.add(row);
                }
                return result;
            }
        };
        BotTrafficServiceImpl bots = new BotTrafficServiceImpl(db, 90, 200);
        Map<String,String> query = new HashMap<>();
        query.put("view", "overview");
        Map<String,Object> cold = bots.summary(query);
        assertEquals(1, bounds.size());
        assertEquals(32L, ((Map<?,?>)cold.get("range")).get("total"));
        assertEquals(AdminTime.utcStart(today.minusDays(29)), bounds.get(0)[0]);
        query.put("from", today.minusDays(6).toString());
        Map<String,Object> warm = bots.summary(query);
        assertEquals(2, bounds.size());
        assertEquals(AdminTime.utcStart(today.minusDays(1)), bounds.get(1)[0]);
        assertEquals(14L, ((Map<?,?>)warm.get("range")).get("total"));
        assertEquals(34L, ((Map<?,?>)warm.get("last30")).get("total"));
        query.put("fresh", "1");
        bots.summary(query);
        assertEquals(AdminTime.utcStart(today.minusDays(29)), bounds.get(2)[0]);
    }
}
