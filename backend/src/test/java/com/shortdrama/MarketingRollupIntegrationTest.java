package com.shortdrama;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.shortdrama.service.*;
import com.shortdrama.utils.AdminTime;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(properties={"app.job-recovery-enabled=false","app.google-client-id=","app.google-client-secret=",
    "app.logs.enabled=false","app.logs.archive-enabled=false","app.traffic.queue-enabled=false",
    "app.traffic.delivery-enabled=false","app.marketing.rollups.start-ms=3600000"})
class MarketingRollupIntegrationTest {
    private static MarketingScope audience(Long owner) {
        return owner==null ? MarketingScope.ADMIN : MarketingScope.operator(owner);
    }
    @Autowired MarketingRollupService rollups;
    @Autowired org.springframework.transaction.PlatformTransactionManager transactionManager;
    @Autowired MarketingAnalyticsService reports;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    String id=UUID.randomUUID().toString().replace("-","");
    LocalDate today=AdminTime.today();
    LocalDateTime start=AdminTime.utcStart(today);
    long owner;
    String visit="v"+id.substring(1);
    String order(int amount,String currency,LocalDateTime at,String charge,String mode,boolean assigned) {
        String order=UUID.randomUUID().toString().replace("-","");
        jdbc.update("INSERT INTO nova_payment_order(id,subject,request_key,product_id,title,kind,price_minor,currency,"+
            "coins,duration_hours,mode,status,created_at,expires_at,paid_at,charge_type) "+
            "VALUES(?,?,?,'rollup-test','Receipt','COINS',?,?,0,0,?,'PAID',?,?,?,?)",
            order,id,order,amount,currency,mode,at,at.plusHours(1),at,charge);
        if(assigned)jdbc.update("INSERT INTO nova_ad_order(order_id,visit_id,created_at) VALUES(?,?,?)",order,visit,at);
        return order;
    }
    @BeforeEach void init() {
        jdbc.update("INSERT INTO nova_user(subject,display_name,email,avatar,created_at) VALUES (?,'Receipt fixture','','',?)",id,start.minusDays(6));
        jdbc.update("INSERT INTO nova_ad_link(traffic_id,name,platform,account,operator_name,product_id,drama_id,created_at) "+
            "VALUES(?,?,'facebook','rollup','','1',1,UTC_TIMESTAMP(3))",id,id);
        long link=jdbc.queryForObject("SELECT id FROM nova_ad_link WHERE traffic_id=?",Long.class,id);
        owner=10000000+link;
        jdbc.update("UPDATE nova_ad_link SET operator_id=? WHERE id=?",owner,link);
        jdbc.update("INSERT INTO nova_ad_visit(id,visitor_id,link_id,params,source_url,ip,ua,created_at) VALUES(?,?,?,'{}','','','',?)",visit,id,link,start.minusDays(5));
        order(103,"USD",start.minusDays(2),"INITIAL","stripe",true);
        order(107,"USD",start.minusSeconds(1),"INITIAL","stripe",true);
        order(233,"USD",start,"INITIAL","stripe",true);
        order(389,"USD",start.minusDays(2),"RENEWAL","stripe",true);
        order(401,"USD",start.minusDays(1),"INITIAL","stripe_test",true);
        order(509,"EUR",start.minusDays(1),"INITIAL","stripe",true);
        order(601,"USD",start.minusDays(1),"INITIAL","stripe",false);
        // Force publication in this disposable schema, independently of the previous test's clock.
        rollups.invalidate();
        rollups.refresh();
        jdbc.update("UPDATE studio_receipt_state SET built=0 WHERE id=1");
        rollups.refresh();
    }
    @AfterEach void cleanup() {
        jdbc.update("DELETE FROM nova_ad_order WHERE visit_id=?",visit);
        jdbc.update("DELETE FROM nova_payment_order WHERE subject=?",id);
        jdbc.update("DELETE FROM nova_ad_visit WHERE id=?",visit);
        jdbc.update("DELETE FROM nova_ad_link WHERE traffic_id=?",id);
        jdbc.update("DELETE FROM nova_user WHERE subject=?",id);
        rollups.invalidate();
    }
    Map<String,String> query(int first,int last,String currency) {
        Map<String,String> q=new HashMap<>();
        q.put("from",today.plusDays(first).toString());
        q.put("to",today.plusDays(last).toString());
        q.put("currency",currency);
        q.put("operatorId",String.valueOf(owner));
        return q;
    }
    void compare(Map<String,String> q,Long scope) {
        q.remove("history");
        ObjectNode expected=json.valueToTree(reports.report(q,audience(scope)));
        ObjectNode expectedRoi=json.valueToTree(reports.roiSummary(q,audience(scope)));
        q.put("history","daily");
        ObjectNode actual=json.valueToTree(reports.report(q,audience(scope)));
        ObjectNode actualRoi=json.valueToTree(reports.roiSummary(q,audience(scope)));
        assertNotNull(actual.remove("historyAsOf"));
        assertNotNull(actualRoi.remove("historyAsOf"));
        expected.remove("generatedAt");
        actual.remove("generatedAt");
        assertEquals(expected,actual);
        assertEquals(expectedRoi,actualRoi);
    }
    @Test void repeatedTimePassIsPrivateEvenWhenLegacyReceiptsHaveBeenRolledUp() {
        String first=order(100,"GBP",start.minusDays(2),"INITIAL","paypal",true);
        String second=order(250,"GBP",start.minusDays(1),"INITIAL","paypal",true);
        jdbc.update("UPDATE nova_payment_order SET kind='TIME' WHERE id IN (?,?)",first,second);
        jdbc.update("UPDATE studio_receipt_state SET built=0 WHERE id=1");
        rollups.refresh();
        Map<String,String> q=query(-3,0,"GBP");
        q.put("history","daily");
        assertEquals(350,json.valueToTree(reports.report(q,MarketingScope.ADMIN)).at("/summary/periodRevenueMinor").asLong());
        for (MarketingScope scope:Arrays.asList(MarketingScope.operator(owner),MarketingScope.staff(3))) {
            ObjectNode data=json.valueToTree(reports.report(q,scope));
            assertEquals(100,data.at("/summary/periodRevenueMinor").asLong());
            assertEquals(100,data.at("/summary/firstRevenueMinor").asLong());
            assertEquals(100,data.at("/overview/totalRecoveryMinor").asLong());
        }
    }

    @Test void exactParityAcrossDatesScopesAndCurrencies() {
        for (int[] days:new int[][]{{-3,-1},{-2,0},{-1,1},{0,0},{-365,0}}) {
            for (String currency:Arrays.asList("USD","EUR")) {
                Map<String,String> q=query(days[0],days[1],currency);
                // Tomorrow is outside the reporting calendar on the last day of a month.
                if(today.plusDays(days[1]).isAfter(today.withDayOfMonth(today.lengthOfMonth()))) {
                    assertThrows(org.springframework.web.server.ResponseStatusException.class,()->reports.roiSummary(q,MarketingScope.ADMIN));
                    q.put("to",today.toString());
                }
                compare(q,null);
                q.remove("operatorId");
                compare(q,null);
                compare(q,owner);
            }
        }
        MarketingRollupService.History admin=rollups.history(today.minusDays(4),today,"USD",owner,true);
        assertEquals(599,admin.period);
        assertEquals(210,admin.allActive);
        assertEquals(210,rollups.history(today.minusDays(4),today,"USD",owner,false).period);
        Map<String,String> range=query(-3,0,"USD");
        range.put("history","daily");
        ObjectNode staff=json.valueToTree(reports.report(range,MarketingScope.staff(19)));
        assertTrue(staff.has("historyAsOf"));
        assertEquals(443,staff.at("/summary/periodRevenueMinor").asLong());
        assertTrue(staff.at("/summary/totalRoi").isMissingNode());
        assertTrue(staff.at("/overview/totalRechargeMinor").isMissingNode());
        ObjectNode scoped=json.valueToTree(reports.report(range,MarketingScope.operator(owner)));
        assertTrue(scoped.has("historyAsOf"));
        assertEquals(1,scoped.at("/summary/periodPaidUsers").asLong());
        assertEquals(3,scoped.at("/summary/periodPaidOrders").asLong());
        assertEquals(443,scoped.at("/summary/periodRevenueMinor").asLong());
    }
    @Test void historyAndTodayMeetOnceAtTheCutoffEvenOutsideTheSelectedDates() {
        order(151,"USD",start,"RENEWAL","stripe",true);
        Map<String,String> q=query(-5,-4,"USD");
        compare(q,null);
        ObjectNode report=json.valueToTree(reports.report(q,MarketingScope.ADMIN));
        assertTrue(report.has("historyAsOf"));
        assertEquals(983,report.at("/overview/totalRechargeMinor").asLong());
        assertEquals(5,report.at("/overview/totalPaidOrders").asLong());
        assertEquals(1,report.at("/overview/totalPaidUsers").asLong());
        assertEquals(1,report.at("/overview/monthPaidUsers").asLong());
        assertEquals(2+(today.getDayOfMonth()>1?1:0)+(today.getDayOfMonth()>2?2:0),report.at("/overview/monthPaidOrders").asLong());
        int expectedMonth=384+(today.getDayOfMonth()>1?107:0)+(today.getDayOfMonth()>2?492:0);
        assertEquals(expectedMonth,report.at("/overview/monthRechargeMinor").asLong());
        assertEquals(443,report.at("/overview/totalRecoveryMinor").asLong());
        assertEquals(0,report.at("/summary/periodRevenueMinor").asLong());
        ObjectNode operator=json.valueToTree(reports.report(q,MarketingScope.operator(owner)));
        assertFalse(operator.path("overview").has("totalRechargeMinor"));
        assertFalse(operator.path("overview").has("monthRechargeMinor"));
        assertEquals(3,operator.at("/overview/totalPaidOrders").asLong());
        assertEquals(1,operator.at("/overview/totalPaidUsers").asLong());
    }
    @Test void mixedCurrencyCollationsKeepTheHistoryPathAndCurrencyIsolation() {
        // Session-local shadows reproduce two existing MySQL collations without changing either table.
        new org.springframework.transaction.support.TransactionTemplate(transactionManager).executeWithoutResult(tx -> {
            jdbc.execute("CREATE TEMPORARY TABLE studio_receipt_day (receipt_day DATE,operator_id BIGINT,"+
                "currency CHAR(3) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci,active_minor BIGINT,all_minor BIGINT)");
            try {
                jdbc.execute("CREATE TEMPORARY TABLE nova_marketing_spend (spend_day DATE,operator_id BIGINT,"+
                    "currency CHAR(3) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci,dimension VARCHAR(12))");
                LocalDate paid=today.minusDays(1);
                jdbc.update("INSERT INTO studio_receipt_day VALUES (?,?,'USD',300,900),(?,?,'EUR',125,150),(?,?,'USD',25,45)",
                    paid,owner,paid,owner,paid,owner+1);
                jdbc.update("INSERT INTO nova_marketing_spend VALUES (?,?,'USD','ACCOUNT')",paid,owner);
                MarketingRollupService.History admin=rollups.history(paid,today,"USD",null,true);
                assertNotNull(admin);
                assertEquals(945,admin.period);
                assertEquals(today.getDayOfMonth()>1?300:0,admin.monthChecked);
                MarketingRollupService.History operator=rollups.history(paid,today,"USD",owner,false);
                assertNotNull(operator);
                assertEquals(300,operator.period);
                MarketingRollupService.History otherCurrency=rollups.history(paid,today,"EUR",owner,true);
                assertNotNull(otherCurrency);
                assertEquals(150,otherCurrency.period);
                assertEquals(0,otherCurrency.monthChecked);
            } finally {
                jdbc.execute("DROP TEMPORARY TABLE IF EXISTS nova_marketing_spend,studio_receipt_day");
            }
        });
    }
    @Test void coldStartReconcilesHistoricalImportsEvenIfPreviousGenerationIsFresh() {
        order(701,"USD",start.minusDays(1),"INITIAL","stripe",true);
        MarketingRollupService next = new com.shortdrama.service.impl.MarketingRollupServiceImpl(jdbc,transactionManager,true);
        assertNull(next.history(today.minusDays(3),today,"USD",owner,true));
        next.refresh();
        MarketingRollupService.History h=next.history(today.minusDays(3),today,"USD",owner,true);
        assertNotNull(h);
        assertEquals(911,h.allActive);
        assertEquals(1300,h.period);
    }
    @Test void lateHistoryIsAlwaysOnLiveRefreshAndExports() {
        Map<String,String> q=query(-3,0,"USD");
        q.put("history","daily");
        order(700,"USD",start.minusDays(1),"INITIAL","stripe",true);
        assertEquals(443,json.valueToTree(reports.report(q,MarketingScope.ADMIN)).at("/summary/firstRevenueMinor").asLong());
        String csv=reports.export(q,MarketingScope.ADMIN), roi=reports.exportRoiSummary(q,MarketingScope.ADMIN);
        q.remove("history");
        assertEquals(1143,json.valueToTree(reports.report(q,MarketingScope.ADMIN)).at("/summary/firstRevenueMinor").asLong());
        assertEquals(csv,reports.export(q,MarketingScope.ADMIN));
        assertTrue(csv.indexOf(today.toString()) < csv.indexOf(today.minusDays(1).toString()));
        assertTrue(csv.indexOf(today.minusDays(1).toString()) < csv.indexOf(today.minusDays(2).toString()));
        assertEquals(roi,reports.exportRoiSummary(q,MarketingScope.ADMIN));
        q.put("history","daily");
        q.put("accountId","rollup");
        assertFalse(reports.report(q,MarketingScope.ADMIN).containsKey("historyAsOf"));
        q.remove("accountId");
        rollups.invalidate();
        assertFalse(reports.report(q,MarketingScope.ADMIN).containsKey("historyAsOf"));
        rollups.refresh();
        assertEquals(1143,json.valueToTree(reports.report(q,MarketingScope.ADMIN)).at("/summary/firstRevenueMinor").asLong());
        jdbc.update("UPDATE studio_receipt_state SET built=1 WHERE id=1");
        assertFalse(reports.roiSummary(q,MarketingScope.ADMIN).containsKey("historyAsOf"));
    }
}
