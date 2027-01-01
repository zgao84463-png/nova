package com.shortdrama.service.impl;

import com.shortdrama.config.DemoDataSourceContext;
import com.shortdrama.config.SiteWorkspaceContext;
import com.shortdrama.service.MarketingRollupService;
import com.shortdrama.service.SubmittedCardPayment;
import com.shortdrama.utils.AdminTime;
import java.time.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.slf4j.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.*;
import org.springframework.transaction.support.TransactionTemplate;

/** Only additive receipts. No registrations, customer counts, ratios or retention are summed here. */
@Service
public class MarketingRollupServiceImpl implements MarketingRollupService {
    private static final Logger LOG=LoggerFactory.getLogger(MarketingRollupServiceImpl.class);
    private static final long REBUILD_MS=5*60_000L, MAX_AGE_MS=10*60_000L;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate publish;
    private final boolean enabled;
    private final Map<String,State> states=new ConcurrentHashMap<>();
    // A process may have been stopped for imports or re-attribution. Do not serve a
    // pre-start generation until a new worker has published one from current orders.
    private final long processStart=System.currentTimeMillis();
    private final class State {
        volatile boolean ready;
        volatile long requested, invalidated=processStart;
    }
    private State state() { return states.computeIfAbsent(SiteWorkspaceContext.current(), k -> new State()); }

    public MarketingRollupServiceImpl(JdbcTemplate jdbc, PlatformTransactionManager manager,
            @Value("${app.marketing.rollups.enabled:true}") boolean enabled) {
        this.jdbc=jdbc;
        this.enabled=enabled;
        publish=new TransactionTemplate(manager);
        publish.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        publish.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        publish.setTimeout(45);
    }

    private void prepare(State state) {
        jdbc.execute("CREATE TABLE IF NOT EXISTS studio_receipt_state ("+
            "id TINYINT PRIMARY KEY,cutoff DATE NULL,built BIGINT NOT NULL) ENGINE=InnoDB");
        jdbc.execute("CREATE TABLE IF NOT EXISTS studio_receipt_day ("+
            "currency CHAR(3) NOT NULL,receipt_day DATE NOT NULL,operator_id BIGINT NOT NULL,"+
            "active_minor BIGINT NOT NULL,all_minor BIGINT NOT NULL,"+
            "PRIMARY KEY(currency,receipt_day,operator_id),KEY ix_receipt_owner(currency,operator_id,receipt_day)) ENGINE=InnoDB");
        jdbc.update("INSERT IGNORE INTO studio_receipt_state(id,built) VALUES(1,0)");
        state.ready=true;
    }

    /** SiteWorkspaceScheduling already scopes each pass. No per-request tasks and no business-table writes. */
    @Override @Scheduled(initialDelayString="${app.marketing.rollups.start-ms:20000}",fixedDelay=60000)
    public void refresh() {
        if (!enabled || DemoDataSourceContext.isDemo()) return;
        State state=state();
        long now=Math.max(System.currentTimeMillis(),state.invalidated+1);
        if (state.ready && now-state.requested>30*60_000L) return;
        try {
            if (!state.ready) prepare(state);
            publish.executeWithoutResult(tx -> {
                LocalDate today=AdminTime.today();
                long previous=jdbc.queryForObject("SELECT IF(cutoff=?,built,0) FROM studio_receipt_state WHERE id=1 FOR UPDATE",Long.class,today);
                if (previous>state.invalidated && previous<=now && now-previous<REBUILD_MS) return;
                // Use a plain consistent SELECT. Neither payment nor attribution rows are locked.
                List<Map<String,Object>> rows=jdbc.queryForList(
                    "SELECT o.currency,"+AdminTime.sqlDay("o.paid_at")+" receipt_day,"+
                    "COALESCE(l.operator_id,0) owner_id,SUM(CASE WHEN "+SubmittedCardPayment.activePurchase("o")+
                    " THEN o.price_minor ELSE 0 END) active_minor,SUM(o.price_minor) all_minor"+
                    " FROM nova_payment_order o"+ManualAttributionServiceImpl.ORDER_JOINS+
                    " WHERE "+MarketingAnalyticsServiceImpl.REAL+" AND o.paid_at<?"+
                    " GROUP BY o.currency,receipt_day,owner_id LIMIT 50001",AdminTime.utcStart(today));
                if (rows.size()>50000) throw new IllegalStateException("Receipt rollup exceeds configured row budget");
                jdbc.update("DELETE FROM studio_receipt_day");
                if (!rows.isEmpty()) jdbc.batchUpdate(
                    "INSERT INTO studio_receipt_day(currency,receipt_day,operator_id,active_minor,all_minor) VALUES(?,?,?,?,?)",
                    rows,500,(ps,row)->{
                        ps.setString(1,(String)row.get("currency"));
                        ps.setObject(2,row.get("receipt_day"));
                        ps.setLong(3,number(row,"owner_id"));
                        ps.setLong(4,number(row,"active_minor"));
                        ps.setLong(5,number(row,"all_minor"));
                    });
                jdbc.update("UPDATE studio_receipt_state SET cutoff=?,built=? WHERE id=1",today,now);
                LOG.info("Receipt rollup prepared for {}: {} groups in {} ms",SiteWorkspaceContext.current(),
                    rows.size(),System.currentTimeMillis()-now);
            });
        } catch (RuntimeException e) {
            state.ready=false;
            LOG.warn("Receipt rollup unavailable for {}, using live queries ({})",SiteWorkspaceContext.current(),e.getClass().getSimpleName());
        }
    }

    @Override public void invalidate() {
        if (!enabled || DemoDataSourceContext.isDemo()) return;
        State state=state();
        state.invalidated=System.currentTimeMillis();
        state.requested=state.invalidated;
    }

    private static long number(Map<String,Object> row,String name) {
        Number n=(Number)row.get(name);
        return n==null ? 0L : n.longValue();
    }

    /** Called within the report's read-only transaction, so publication cannot mix old and new rows. */
    @Override public History history(LocalDate from,LocalDate to,String currency,Long owner,boolean includeRenewals) {
        if (!enabled || DemoDataSourceContext.isDemo()) return null;
        State state=state();
        long now=System.currentTimeMillis();
        state.requested=now;
        if (!state.ready) return null;
        LocalDate today=AdminTime.today();
        try {
            Long built=jdbc.queryForObject("SELECT IF(cutoff=?,built,0) FROM studio_receipt_state WHERE id=1",Long.class,today);
            if (built==null || built<=state.invalidated || built>now || now-built>MAX_AGE_MS) return null;
            // Older daily totals cannot distinguish a repeated time pass from an active purchase.
            if (!includeRenewals && !jdbc.queryForList("SELECT 1 FROM nova_payment_order WHERE currency=? "+
                    "AND status='PAID' AND kind='TIME' AND mode NOT IN ('stripe','stripe_test','mock') "+
                    "AND paid_at<? LIMIT 1",currency,AdminTime.utcStart(today)).isEmpty()) return null;
            String filter=" WHERE currency=?"+(owner==null?"":" AND operator_id=?");
            // Both tables are already scoped to this currency. Bind it on each side so older
            // spend and receipt tables can keep their different MySQL text collations.
            LocalDate first=today.withDayOfMonth(1);
            List<Object> args=new ArrayList<>(Arrays.asList(first,first,currency,from,to,currency));
            if (owner!=null) args.add(owner);
            Map<String,Object> totals=jdbc.queryForMap("SELECT SUM(active_minor) allActive,"+
                "SUM(IF(receipt_day>=?,active_minor,0)) monthActive,"+
                "SUM(IF(receipt_day>=? AND "+MarketingAnalyticsServiceImpl.recordedSpend("studio_receipt_day.operator_id","receipt_day","?")+
                ",active_minor,0)) monthChecked,SUM(IF(receipt_day BETWEEN ? AND ?,"+
                (includeRenewals?"all_minor":"active_minor")+",0)) periodMinor FROM studio_receipt_day"+filter,args.toArray());
            args=new ArrayList<>(Collections.singletonList(currency));
            if (owner!=null) args.add(owner);
            args.add(from);args.add(to);
            List<Map<String,Object>> days=from.isBefore(today)?jdbc.queryForList(
                "SELECT operator_id,receipt_day day,CAST(operator_id AS CHAR) resource,active_minor revenueMinor"+
                " FROM studio_receipt_day"+filter+" AND receipt_day BETWEEN ? AND ? AND active_minor>0",args.toArray())
                :Collections.emptyList();
            return new History(today,Instant.ofEpochMilli(built),number(totals,"allActive"),number(totals,"monthActive"),number(totals,"monthChecked"),
                number(totals,"periodMinor"),days);
        } catch (DataAccessException failure) {
            state.ready=false;
            LOG.warn("Receipt rollup read failed for {}, using live queries",SiteWorkspaceContext.current());
            return null;
        }
    }
}
