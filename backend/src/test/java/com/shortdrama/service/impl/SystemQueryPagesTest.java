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
                if (!sql.contains("GROUP BY d,kind,action")) return Collections.emptyList();
                Map<String,Object> row = new LinkedHashMap<>();
                row.put("d", today);
                row.put("action","BLOCKED");
                row.put("kind","AI_AGENT");
                row.put("c", 7L);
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
}
