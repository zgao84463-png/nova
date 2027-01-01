package com.shortdrama;

import com.shortdrama.service.*;
import com.shortdrama.utils.AdminTime;
import com.fasterxml.jackson.databind.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

@SpringBootTest(properties={"app.job-recovery-enabled=false","app.google-client-id=","app.google-client-secret=","app.logs.enabled=false","app.logs.archive-enabled=false","app.traffic.queue-enabled=false","app.traffic.delivery-enabled=false"})
@AutoConfigureMockMvc @Transactional
class MarketingAnalyticsIntegrationTest {
    private static MarketingScope audience(Long owner) {
        return owner==null ? MarketingScope.ADMIN : MarketingScope.operator(owner);
    }
    @Autowired MarketingSpendEntryService entries;@Autowired MarketingAnalyticsService service;@Autowired JdbcTemplate jdbc;@Autowired MockMvc mvc;@Autowired ObjectMapper json;
    @Autowired AdminCatalogService catalog;@Autowired OperatorService operators;@Autowired AdminAccessService access;
    @Autowired org.springframework.transaction.PlatformTransactionManager transactionManager;
    long a,b,linkA,linkB;int drama,other;String user,foreign,account,marker;MockHttpSession owner,admin;LocalDate day=AdminTime.today().minusDays(400);
    String uuid(){return UUID.randomUUID().toString().replace("-","");}
    Map<String,Object> m(Object... v){Map<String,Object> out=new LinkedHashMap<>();for(int i=0;i<v.length;i+=2)out.put(v[i].toString(),v[i+1]);return out;}
    long operator(String suffix){String name=marker+suffix;operators.save(null,m("username",name,"name",name,"password","test-only-password","enabled",true,"permissions",Arrays.asList("marketing.view","marketing.entry","marketing.returns","marketing.export","my-traffic.view","my-traffic.details")));return jdbc.queryForObject("SELECT id FROM nova_ad_operator WHERE username=?",Long.class,name);}
    long link(long who,int d){String name=uuid();jdbc.update("INSERT INTO nova_ad_link(traffic_id,name,platform,account,operator_name,product_id,drama_id,operator_id,created_at) VALUES (?,?,'facebook',?,'',1,?,?,UTC_TIMESTAMP(3))",name,name,account,d,who);return jdbc.queryForObject("SELECT id FROM nova_ad_link WHERE traffic_id=?",Long.class,name);}
    String customer(long link,LocalDateTime utc){String s="roi:"+uuid(),visit=uuid();jdbc.update("INSERT INTO nova_user(subject,display_name,email,avatar,created_at) VALUES (?,'ROI fixture','','',FROM_UNIXTIME(?))",s,utc.toEpochSecond(ZoneOffset.UTC));jdbc.update("INSERT INTO nova_ad_visit(id,visitor_id,link_id,params,source_url,ip,ua,created_at) VALUES (?,?,?,'{}','','','',?)",visit,uuid(),link,utc);jdbc.update("INSERT INTO nova_ad_user(subject,first_visit,last_visit) VALUES (?,?,?)",s,visit,visit);service.captureUser(s);return s;}
    String pay(String s,int amount,int days,String mode,String cur){
        String id=uuid();LocalDateTime at=AdminTime.utcStart(day.plusDays(days)).plusHours(1);
        jdbc.update("INSERT INTO nova_payment_order(id,subject,request_key,product_id,title,kind,price_minor,currency,coins,duration_hours,mode,status,created_at,expires_at,paid_at) VALUES (?,?,?,'roi-fixture','ROI test','COINS',?,?,0,0,?,'PAID',?,?,?)",id,s,uuid(),amount,cur,mode,at,at.plusHours(1),at);
        jdbc.update("INSERT INTO nova_ad_order(order_id,visit_id,created_at) SELECT ?,last_visit,? FROM nova_ad_user WHERE subject=?",id,at,s);
        return id;
    }
    Map<String,Object> spend(long who,String dimension,String amount){return m("operatorId",who,"dimension",dimension,"accountId",account,"dramaId",drama,"amount",amount,"day",day.toString(),"currency","USD");}
    Map<String,String> q(){Map<String,String> q=new HashMap<>();q.put("from",day.toString());q.put("to",day.toString());q.put("operatorId",String.valueOf(a));q.put("dimension","OPERATOR");return q;}
    JsonNode report(Long scope) throws Exception{return json.valueToTree(service.report(q(),audience(scope)));}
    @BeforeEach void setup(){marker="roi"+uuid();a=operator("a");b=operator("b");account="same-"+uuid();drama=TestCatalogFixture.create(catalog,jdbc,uuid(),"ROI drama");other=TestCatalogFixture.create(catalog,jdbc,uuid(),"Foreign drama");linkA=link(a,drama);linkB=link(b,other);user=customer(linkA,AdminTime.utcStart(day).plusMinutes(1));foreign=customer(linkB,AdminTime.utcStart(day).plusMinutes(1));owner=new MockHttpSession();access.login(marker+"a","test-only-password",owner);admin=new MockHttpSession();admin.setAttribute("NOVA_ADMIN_AUTH",true);}
    @Test void dashboardSharesAnExactDailyLedgerAcrossTables() throws Exception {
        pay(user,2350,0,"stripe","USD");
        pay(user,880,1,"stripe","USD");
        pay(user,760,3,"mock","USD");
        String renewal=pay(user,1810,2,"stripe","USD");
        jdbc.update("UPDATE nova_payment_order SET charge_type='RENEWAL' WHERE id=?",renewal);
        for(Long owner:Arrays.asList(null,a,b))for(String dimension:Arrays.asList("OPERATOR","ACCOUNT")){
            Map<String,String> params=q();
            params.remove("operatorId");
            params.put("dimension",dimension);
            params.put("to",day.plusDays(4).toString());
            params.put("size","100");
            for (String currency:Arrays.asList("USD","EUR")) {
                params.put("currency",currency);
                params.put("dashboard","1");
                JsonNode dashboard=json.valueToTree(service.report(params,audience(owner)));
                JsonNode standalone=json.valueToTree(service.roiSummary(params,audience(owner)));
                JsonNode daily=dashboard.path("roiDaily");
                assertEquals(standalone.path("items"),daily.path("items"));
                assertEquals(standalone.path("summary"),daily.path("summary"));
                assertEquals(standalone.path("total"),daily.path("total"));
                assertTrue(dashboard.path("thresholds").has("profitRoi"));
            }
        }
        Map<String,String> query=q();
        query.remove("operatorId");query.put("size","1");query.put("dashboard","1");
        Map<String,Object> first=service.page(query,MarketingScope.ADMIN,admin.getId());
        assertTrue(first.containsKey("roiDaily"));
        assertNotNull(first.get("snapshot"));
        query.put("snapshot",first.get("snapshot").toString());
        query.put("page","2");query.put("hasDaily","1");
        Map<String,Object> second=service.page(query,MarketingScope.ADMIN,admin.getId());
        assertEquals(first.get("snapshot"),second.get("snapshot"));
        assertFalse(second.containsKey("roiDaily"));
        query.remove("hasDaily");
        assertTrue(service.page(query,MarketingScope.ADMIN,admin.getId()).containsKey("roiDaily"));
        query.put("hasDaily","1");
        assertTrue(service.page(query,MarketingScope.ADMIN,"different-session").containsKey("roiDaily"));
        query.put("dimension","DRAMA");
        assertFalse(service.page(query,MarketingScope.ADMIN,admin.getId()).containsKey("roiDaily"));
    }

    @Test void pagesShareOneScopedSnapshotUntilExplicitRefreshOrMutation() throws Exception {
        Map<String,String> query=q();
        query.remove("operatorId");query.put("size","1");
        String session=admin.getId();
        JsonNode one=json.valueToTree(service.page(query,MarketingScope.ADMIN,session));
        assertTrue(one.path("total").asInt()>=2);
        String snapshot=one.path("snapshot").asText();
        assertFalse(snapshot.isEmpty());
        query.put("page","2");query.put("snapshot",snapshot);
        JsonNode two=json.valueToTree(service.page(query,MarketingScope.ADMIN,session));
        assertEquals(snapshot,two.path("snapshot").asText());
        assertEquals(one.get("summary"),two.get("summary"));
        assertNotEquals(one.at("/items/0/operatorId"),two.at("/items/0/operatorId"));
        assertNotEquals(snapshot,service.page(query,MarketingScope.ADMIN,"other").get("snapshot"));
        assertNotEquals(snapshot,service.page(query,MarketingScope.operator(a),session).get("snapshot"));
        Map<String,Object> staffPage=service.page(query,MarketingScope.staff(21),session);
        assertNotEquals(snapshot,staffPage.get("snapshot"));
        assertTrue(json.valueToTree(staffPage).at("/summary/totalRoi").isMissingNode());
        assertTrue(json.valueToTree(staffPage).at("/overview/totalRechargeMinor").isMissingNode());
        query.put("currency","CAD");
        assertNotEquals(snapshot,service.page(query,MarketingScope.ADMIN,session).get("snapshot"));
        query.remove("currency");
        query.remove("snapshot");
        assertNotEquals(snapshot,service.page(query,MarketingScope.ADMIN,session).get("snapshot"));
        query.put("snapshot",snapshot);
        mvc.perform(post("/api/admin/marketing/spend").session(admin).with(csrf())
           .contentType("application/json").content(json.writeValueAsString(spend(a,"ACCOUNT","12"))))
           .andExpect(status().isOk());
        assertNotEquals(snapshot,service.page(query,MarketingScope.ADMIN,session).get("snapshot"));
    }
    @Test void guestCheckoutCorrectsExistingCohortsAndNewCapturesWithoutMovingAttribution() throws Exception {
        jdbc.update("UPDATE nova_user SET account_kind='GUEST',created_at=FROM_UNIXTIME(?) WHERE subject=?",AdminTime.epochStart(day.minusDays(2)),user);
        jdbc.update("UPDATE nova_marketing_cohort SET cohort_day=? WHERE subject=?",day.minusDays(2),user);
        for(int i=0;i<2;i++)jdbc.update("INSERT INTO nova_account_activity(subject,event_name,content_id,created_at) VALUES (?,'REGISTER','guest_checkout',?)",user,AdminTime.utcStart(day.plusDays(i)));
        pay(user,2990,0,"stripe","USD");
        pay(user,2990,0,"stripe","USD");
        JsonNode stats=report(null).path("summary");
        assertEquals(1,stats.path("customers").asInt());
        assertEquals(5980,stats.path("sameDayRevenueMinor").asLong());
        assertEquals(5980,stats.path("lifetimeRevenueMinor").asLong());
        assertEquals(1,report(a).at("/summary/customers").asInt());
        jdbc.update("DELETE FROM nova_marketing_cohort WHERE subject=?",user);
        service.captureUser(user);
        assertEquals(day.toString(),jdbc.queryForObject("SELECT cohort_day FROM nova_marketing_cohort WHERE subject=?",String.class,user));
    }
    @Test void independentLedgersOverwriteAndNeverDoubleCount() throws Exception {
        service.saveSpend(spend(a,"ACCOUNT","100"),MarketingScope.operator(a));service.saveSpend(spend(a,"DRAMA","60"),MarketingScope.operator(a));service.saveSpend(spend(a,"DRAMA","40"),MarketingScope.operator(a));
        assertEquals(10000,report(a).at("/summary/spendMinor").asLong());
        Map<String,String> q=q();q.put("dimension","ACCOUNT");
        assertEquals(10000,json.valueToTree(service.report(q,MarketingScope.operator(a))).at("/summary/spendMinor").asLong());
        q.put("dimension","DRAMA");
        JsonNode detail=json.valueToTree(service.report(q,MarketingScope.ADMIN));
        assertEquals(4000,detail.at("/summary/spendMinor").asLong());
        for(String path:Arrays.asList("/summary/firstRoi","/summary/totalRoi","/items/0/firstRoi","/trend/0/firstRoi","/comparison/0/firstRoi")){
            JsonNode value=detail.at(path);
            assertTrue(value.isNull()||value.isMissingNode(),path);
        }
        assertEquals(10000,json.valueToTree(service.roiSummary(q,MarketingScope.operator(a))).at("/summary/spendMinor").asLong());
    }
    @Test void dramaOnlySpendNeverBecomesAccountRoi(){
        service.saveSpend(spend(a,"DRAMA","78.91"),MarketingScope.operator(a));
        pay(user,500,0,"stripe","USD");
        JsonNode result=json.valueToTree(service.report(q(),MarketingScope.operator(a)));
        assertEquals(500,result.at("/summary/firstRevenueMinor").asLong());
        assertEquals(0,result.at("/summary/spendMinor").asLong());
        assertEquals("MISSING",result.at("/summary/health").asText());
        assertEquals(0,result.at("/overview/totalSpendMinor").asLong());
        assertFalse(service.exportRoiSummary(q(),MarketingScope.operator(a)).contains("78.91"));
        service.saveSpend(spend(a,"ACCOUNT","20"),MarketingScope.operator(a));
        assertTrue(service.exportRoiSummary(q(),MarketingScope.operator(a)).contains("20.00"));
        assertEquals(.25,json.valueToTree(service.report(q(),MarketingScope.operator(a))).at("/summary/firstRoi").asDouble(),.00001);
        Map<String,String> single=q();single.put("dramaId",String.valueOf(drama));
        assertEquals(0,json.valueToTree(service.roiSummary(single,MarketingScope.operator(a))).at("/summary/spendMinor").asLong());
    }
    @Test void sameAccountIdsAndForgedOwnerNeverCrossTenants() throws Exception {
        service.saveSpend(spend(a,"ACCOUNT","10"),MarketingScope.operator(a));service.saveSpend(spend(b,"ACCOUNT","99"),MarketingScope.operator(b));Map<String,String> q=q();q.put("dimension","ACCOUNT");q.put("operatorId",String.valueOf(b));assertEquals(1000,json.valueToTree(service.report(q,MarketingScope.operator(a))).at("/summary/spendMinor").asLong());
        Map<String,Object> forged=spend(b,"ACCOUNT","20");service.saveSpend(forged,MarketingScope.operator(a));assertEquals(9900,jdbc.queryForObject("SELECT amount_minor FROM nova_marketing_spend WHERE operator_id=?",Long.class,b));
    }
    @Test void dailyRechargeIncludesAllManualPaymentsAndExcludesTestPayments() throws Exception {
        service.saveSpend(spend(a,"ACCOUNT","10"),MarketingScope.operator(a));pay(user,999,0,"mock","USD");pay(user,888,0,"stripe_test","USD");pay(user,0,0,"stripe","USD");String first=pay(user,500,0,"stripe","USD");pay(user,300,0,"stripe","USD");pay(user,700,3,"stripe","USD");
        // 同时间按 ID 稳定选择第一笔，不依赖 INITIAL/RENEWAL 标签。
        jdbc.update("UPDATE nova_payment_order SET paid_at=DATE_ADD(paid_at,INTERVAL 1 SECOND) WHERE subject=? AND id<>? AND mode='stripe' AND price_minor=300",user,first);
        JsonNode r=report(a);assertEquals(800,r.at("/summary/firstRevenueMinor").asLong());assertEquals(800,r.at("/summary/return365Minor").asLong());assertEquals(.8,r.at("/summary/firstRoi").asDouble(),.00001);
    }
    @Autowired AdminOrderService adminOrder;
    @Autowired TrafficAnalyticsService trafficReport;
    @Autowired TrafficService trafficService;
    @Autowired AdminSearchService search;

    @Test void legacyCycleInvoicesNeverBecomeActivePurchasesInOtherReports(){
        String first=pay(user,500,0,"stripe","USD");
        String sub=retentionSub(user,first,"live","active",false,false);
        for(String reason:Arrays.asList("subscription_cycle","subscription_update")){
            String id=addRenewal(user,sub,700,0);
            jdbc.update("UPDATE nova_payment_order SET charge_type='INITIAL' WHERE id=?",id);
            jdbc.update("UPDATE nova_stripe_invoice SET billing_reason=? WHERE order_id=?",reason,id);
        }
        Map<String,String> q=q();q.put("mode","live");q.put("subject",user);
        JsonNode admin=json.valueToTree(adminOrder.report(q,RevenueAccess.ADMIN)).get("summary");
        assertEquals(500,admin.get("dailyRechargeRevenueMinor").asLong());
        assertEquals(1,admin.get("dailyRechargeOrders").asInt());
        assertEquals(1,admin.get("dailyRechargeUsers").asInt());
        q.put("purchaseType","ACTIVE");q.put("dateField","paid");
        assertEquals(first,json.valueToTree(adminOrder.orders(q,RevenueAccess.ADMIN)).at("/items/0/id").asText());
        assertEquals(1,json.valueToTree(adminOrder.orders(q,RevenueAccess.ADMIN)).get("total").asInt());
        q.put("purchaseType","AUTOMATIC");
        assertEquals(2,json.valueToTree(adminOrder.orders(q,RevenueAccess.ADMIN)).get("total").asInt());
        assertEquals(1900,admin.get("revenueMinor").asLong());
        assertEquals(2,admin.get("renewalOrders").asInt());
        assertEquals(2,admin.get("cardRenewalPaid").asInt());
        assertEquals(1,admin.get("cardSubmittedPaidOrders").asInt());
        q.put("purchaseType","RENEWAL");
        assertEquals(2,json.valueToTree(adminOrder.orders(q,RevenueAccess.ADMIN)).get("total").asInt());
        JsonNode totals=json.valueToTree(trafficReport.report(q())).get("summary");
        assertEquals(2,totals.get("paidRenewalOrders").asInt());
        assertEquals(1900,totals.get("revenueMinor").asLong());
        q.put("initialPaymentsOnly","true");
        assertEquals(500,json.valueToTree(trafficReport.report(q)).at("/summary/revenueMinor").asLong());
    }
    @Test void paidDayMatchesOperatorPanelAcrossMidnightRebuysAndInvoiceCycles() throws Exception {
        String first=pay(user,500,0,"stripe","USD");
        jdbc.update("UPDATE nova_payment_order SET created_at=?,paid_at=? WHERE id=?",
            AdminTime.utcStart(day).minusSeconds(1),AdminTime.utcStart(day),first);
        pay(user,300,0,"stripe","USD");
        String sub=retentionSub(user,first,"live","active",false,false);
        String cycle=addRenewal(user,sub,700,0);
        jdbc.update("UPDATE nova_payment_order SET charge_type='INITIAL' WHERE id=?",cycle);
        pay(user,888,0,"mock","USD");
        pay(user,111,0,"stripe_test","USD");
        pay(user,222,0,"stripe","EUR");
        pay(foreign,900,0,"stripe","USD");
        String late=pay(user,600,0,"stripe","USD");
        jdbc.update("UPDATE nova_payment_order SET paid_at=? WHERE id=?",AdminTime.utcStart(day.plusDays(1)),late);
        Map<String,String> query=q();query.put("batchBasis","PAID");
        query.put("initialPaymentsOnly","true");
        JsonNode panel=json.valueToTree(trafficReport.report(query)).path("summary");
        JsonNode daily=json.valueToTree(service.heatmap(query,MarketingScope.ADMIN)).at("/items/0");
        assertEquals(800,panel.get("revenueMinor").asLong());
        assertEquals(2,panel.get("paidOrders").asInt());
        assertEquals(1,panel.get("paidUsers").asInt());
        JsonNode selected=report(a).path("summary");
        assertEquals(panel.get("paidUsers").asLong(),selected.get("periodPaidUsers").asLong());
        assertEquals(panel.get("paidOrders").asLong(),selected.get("periodPaidOrders").asLong());
        assertEquals(panel.get("revenueMinor").asLong(),selected.get("periodRevenueMinor").asLong());
        assertEquals(panel.get("revenueMinor").asLong(),daily.at("/cells/0/revenueMinor").asLong());
        assertEquals(1,daily.get("paidCustomers").asInt());
        assertEquals(2,daily.get("paidOrders").asInt());
        assertEquals(800,json.valueToTree(service.paymentCustomers(query,MarketingScope.ADMIN)).at("/items/0/revenueMinor").asLong());
        query.put("dayFrom","0");query.put("dayTo","0");
        JsonNode detail=json.valueToTree(service.payments(query,MarketingScope.ADMIN));
        assertEquals(800,detail.at("/summary/revenueMinor").asLong());
        assertTrue(detail.at("/items/0/order_created_at").asText().endsWith("Z"));
        assertEquals(marker+"a",detail.at("/items/0/operator_name").asText());
        assertFalse(detail.at("/items/0/traffic_id").asText().isEmpty());
        assertEquals(2,detail.path("total").asInt());
        query.put("dateField","paid");query.put("type","orders");
        assertEquals(2,json.valueToTree(trafficReport.details(query)).path("total").asInt());
        query.put("operatorId",String.valueOf(b));query.put("initialPaymentsOnly","false");
        JsonNode mine=json.valueToTree(service.heatmap(query,MarketingScope.operator(a))).at("/items/0");
        assertEquals(800,mine.at("/cells/0/revenueMinor").asLong());
        assertFalse(mine.has("paidCustomers"));
        assertFalse(mine.has("paidOrders"));
        assertEquals(800,report(a).at("/summary/firstRevenueMinor").asLong());
        query=q();query.put("initialPaymentsOnly","true");
        JsonNode link=json.valueToTree(trafficService.linksPage(query)).at("/items/0");
        assertEquals(800,link.path("revenueMinor").asLong());
        assertEquals(2,link.path("paidOrders").asInt());
        query.put("currency","EUR");
        assertEquals(222,json.valueToTree(trafficService.linksPage(query)).at("/items/0/revenueMinor").asLong());
    }

    @Test void operatorLogCountsRespectFiltersAndDeduplicateAcrossDatesAndPages() throws Exception {
        pay(user,100,0,"stripe","USD");
        pay(user,200,1,"stripe","USD");
        pay(foreign,300,0,"stripe","USD");
        String secondAccount="log-"+uuid();
        long another=link(a,other);
        jdbc.update("UPDATE nova_ad_link SET account=? WHERE id=?",secondAccount,another);
        pay(customer(another,AdminTime.utcStart(day)),400,0,"stripe","USD");
        Map<String,String> query=q();
        query.put("operatorId",String.valueOf(b));
        query.put("to",day.plusDays(1).toString());
        query.put("size","1");
        JsonNode first=json.valueToTree(service.page(query,MarketingScope.operator(a),owner.getId()));
        assertEquals(2,first.at("/summary/periodPaidUsers").asInt());
        assertEquals(3,first.at("/summary/periodPaidOrders").asInt());
        assertEquals(700,first.at("/summary/periodRevenueMinor").asInt());
        query.put("snapshot",first.get("snapshot").asText());
        query.put("page","2");
        assertEquals(first.path("summary"),json.valueToTree(service.page(query,MarketingScope.operator(a),owner.getId())).path("summary"));
        query.put("accountId",account);
        JsonNode one=json.valueToTree(service.page(query,MarketingScope.operator(a),owner.getId()));
        assertEquals(1,one.at("/summary/periodPaidUsers").asInt());
        assertEquals(2,one.at("/summary/periodPaidOrders").asInt());
        assertEquals(3,one.at("/overview/totalPaidOrders").asInt());
        query.put("dramaId",Integer.toString(other));
        JsonNode none=json.valueToTree(service.report(query,MarketingScope.operator(a)));
        assertEquals(0,none.at("/summary/periodPaidUsers").asInt(-1));
        assertEquals(0,none.at("/summary/periodPaidOrders").asInt(-1));
        assertFalse(report(null).path("summary").has("periodPaidUsers"));
        mvc.perform(get("/api/admin/marketing/report").session(owner).param("operatorId",String.valueOf(b))
            .param("from",day.toString()).param("to",day.toString()).param("dramaId",Integer.toString(other)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.summary.periodPaidUsers").value(1))
            .andExpect(jsonPath("$.data.summary.periodPaidOrders").value(1))
            .andExpect(jsonPath("$.data.summary.periodRevenueMinor").value(400));
    }

    @Test void signupUsesVerifiedTouchAcrossPanelsAndDoesNotMoveAcquisitionOrPayment() throws Exception {
        LocalDateTime at=AdminTime.utcStart(day).plusHours(2);
        jdbc.update("UPDATE nova_user SET account_kind='EMAIL',created_at=FROM_UNIXTIME(?) WHERE subject=?",at.toEpochSecond(ZoneOffset.UTC),user);
        jdbc.update("UPDATE nova_user SET account_kind='GOOGLE' WHERE subject=?",foreign);
        String first=jdbc.queryForObject("SELECT first_visit FROM nova_ad_user WHERE subject=?",String.class,user);
        String signup=uuid(),after=uuid(),event=uuid();
        jdbc.update("INSERT INTO nova_ad_visit(id,visitor_id,link_id,params,source_url,ip,ua,created_at) SELECT ?,visitor_id,?,'{}','','','',? FROM nova_ad_visit WHERE id=?",signup,linkB,at.minusMinutes(1),first);
        jdbc.update("INSERT INTO nova_ad_visit(id,visitor_id,link_id,params,source_url,ip,ua,created_at) SELECT ?,visitor_id,?,'{}','','','',? FROM nova_ad_visit WHERE id=?",after,linkA,at.plusSeconds(1),first);
        jdbc.update("UPDATE nova_ad_user SET last_visit=? WHERE subject=?",after,user);
        jdbc.update("INSERT INTO nova_ad_event(id,dedupe_key,event_name,subject,visit_id,link_id,mode,content_id,created_at) VALUES (?,?,'CompleteRegistration',?,?,?,'live','email',?)",event,"first:"+event,user,first,linkA,at);
        jdbc.update("INSERT INTO nova_ad_first_conversion(subject,event_name,channel,event_id,occurred_at) VALUES (?,'CompleteRegistration','live',?,?)",user,event,at);
        pay(user,500,1,"stripe","USD");
        Map<String,String> query=q();query.put("batchBasis","PAID");
        assertEquals(0,json.valueToTree(trafficReport.report(query)).at("/summary/registrations").asInt());
        assertEquals(0,report(a).at("/summary/customers").asInt());
        query.put("operatorId",String.valueOf(b));
        assertEquals(2,report(b).at("/summary/customers").asInt());
        assertEquals(2,json.valueToTree(trafficReport.report(query)).at("/summary/registrations").asInt());
        assertEquals(2,json.valueToTree(service.heatmap(query,MarketingScope.operator(b))).at("/items/0/registrations").asInt());
        assertEquals(2,json.valueToTree(trafficService.linksPage(query)).at("/items/0/registrations").asInt());
        JsonNode found=json.valueToTree(search.users(Collections.singletonMap("q",user),RevenueAccess.ADMIN)).at("/items/0");
        assertEquals(marker+"b",found.path("registration_operator_name").asText());
        assertEquals(1,found.path("registration_inferred").asInt());
        assertEquals(marker+"a",found.path("owner_name").asText());
        assertEquals(first,jdbc.queryForObject("SELECT visit_id FROM nova_ad_event WHERE id=?",String.class,event));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_delivery WHERE event_id=?",Integer.class,event));
        query=q();query.put("batchBasis","ACQUISITION");
        assertEquals(500,json.valueToTree(service.heatmap(query,MarketingScope.ADMIN)).at("/items/0/cells/1/revenueMinor").asLong());
        jdbc.update("UPDATE nova_ad_event SET dedupe_key=?,visit_id=?,link_id=? WHERE id=?","first:reg2:"+event,signup,linkB,event);
        assertEquals(2,report(b).at("/summary/customers").asInt());
        assertEquals(0,json.valueToTree(search.users(Collections.singletonMap("q",user),RevenueAccess.ADMIN)).at("/items/0/registration_inferred").asInt());
        jdbc.update("UPDATE nova_ad_first_conversion SET event_id=? WHERE subject=?",uuid(),user);
        assertEquals(0,report(a).at("/summary/customers").asInt());
        assertEquals(1,report(b).at("/summary/customers").asInt());
    }
    @Test void nextDayFirstPaymentReturnsToTheOriginalOrderDate() throws Exception {
        String order=pay(user,500,1,"stripe","USD");
        jdbc.update("UPDATE nova_payment_order SET created_at=? WHERE id=?",AdminTime.utcStart(day),order);
        assertEquals(0,report(a).at("/summary/firstRevenueMinor").asLong());
        assertEquals(500,report(a).at("/summary/return365Minor").asLong());
        assertEquals(500,json.valueToTree(service.returns(q(),MarketingScope.operator(a))).at("/items/1/revenueMinor").asLong());
    }
    @Test void roiFollowsTheOrderLinkEvenWhenTheCustomerBelongsToAnotherOperator() throws Exception{
        String paid=pay(user,2990,0,"stripe","USD");
        String otherVisit=jdbc.queryForObject("SELECT first_visit FROM nova_ad_user WHERE subject=?",String.class,foreign);
        jdbc.update("UPDATE nova_ad_order SET visit_id=? WHERE order_id=?",otherVisit,paid);
        jdbc.update("UPDATE nova_ad_link SET account=? WHERE id=?",account+"-order",linkB);
        service.saveSpend(spend(a,"ACCOUNT","100"),MarketingScope.operator(a));
        Map<String,Object> otherSpend=spend(b,"ACCOUNT","100");
        otherSpend.put("dramaId",other);
        otherSpend.put("accountId",account+"-order");
        service.saveSpend(otherSpend,MarketingScope.operator(b));
        Map<String,String> first=q();
        Map<String,String> second=q();second.put("operatorId",String.valueOf(b));
        JsonNode firstReport=json.valueToTree(service.report(first,MarketingScope.ADMIN));
        JsonNode secondReport=json.valueToTree(service.report(second,MarketingScope.ADMIN));
        assertEquals(0,firstReport.at("/summary/firstRevenueMinor").asLong());
        assertEquals(0,firstReport.at("/summary/return365Minor").asLong());
        assertEquals(2990,secondReport.at("/summary/return365Minor").asLong());
        assertEquals(0,report(a).at("/summary/return365Minor").asLong());
        assertEquals(2990,report(b).at("/summary/return365Minor").asLong());
        assertEquals(0,firstReport.at("/summary/lifetimeRevenueMinor").asLong());
        assertEquals(2990,secondReport.at("/summary/firstRevenueMinor").asLong());
        assertEquals(2990,secondReport.at("/summary/periodRevenueMinor").asLong());
        assertEquals(2990,secondReport.at("/summary/lifetimeRevenueMinor").asLong());
        assertEquals(.299,secondReport.at("/summary/totalRoi").asDouble(),.00001);
        assertEquals(2990,secondReport.at("/overview/totalRecoveryMinor").asLong());
        second.put("dimension","ACCOUNT");second.put("accountId",account+"-order");
        assertEquals(2990,json.valueToTree(service.roiSummary(second,MarketingScope.operator(b))).at("/summary/windows/0/revenueMinor").asLong());
        second.put("accountId",account);
        assertEquals(0,json.valueToTree(service.roiSummary(second,MarketingScope.operator(b))).at("/summary/windows/0/revenueMinor").asLong());
    }
    @Test void dailyRechargeKeepsCurrenciesSeparate() throws Exception {pay(user,500,0,"stripe","EUR");String usd=pay(user,800,0,"stripe","USD");jdbc.update("UPDATE nova_payment_order SET paid_at=DATE_ADD(paid_at,INTERVAL 1 SECOND) WHERE id=?",usd);assertEquals(800,report(a).at("/summary/firstRevenueMinor").asLong());assertEquals(800,report(a).at("/summary/return365Minor").asLong());}
    @Test void dailyRoiIncludesOlderCustomersAndUnattributedPaymentsOnPaymentDay() throws Exception {
        pay(user,100,0,"stripe","USD");
        pay(user,500,1,"stripe","USD");
        pay(user,300,1,"stripe","USD");
        String automatic=pay(user,900,1,"stripe","USD");
        jdbc.update("UPDATE nova_payment_order SET charge_type='RENEWAL' WHERE id=?",automatic);
        pay(user,1000,1,"stripe_test","USD");pay(user,1000,1,"mock","USD");
        String unpaid=pay(user,1000,1,"stripe","USD");
        jdbc.update("UPDATE nova_payment_order SET status='PENDING',paid_at=NULL WHERE id=?",unpaid);
        pay("unattributed-"+uuid(),250,1,"stripe","USD");
        String edge=pay(user,50,1,"stripe","USD");
        jdbc.update("UPDATE nova_payment_order SET paid_at=? WHERE id=?",AdminTime.utcStart(day.plusDays(2)).minusNanos(1000000),edge);
        String outside=pay(user,60,1,"stripe","USD");
        jdbc.update("UPDATE nova_payment_order SET paid_at=? WHERE id=?",AdminTime.utcStart(day.plusDays(2)),outside);
        Map<String,String> values=q();values.put("from",day.plusDays(1).toString());values.put("to",day.plusDays(1).toString());
        JsonNode scoped=json.valueToTree(service.roiSummary(values,MarketingScope.operator(a)));
        assertEquals(850,scoped.at("/items/0/windows/0/revenueMinor").asLong());
        assertEquals(0,scoped.at("/items/0/customers").asLong());
        assertEquals(850,json.valueToTree(service.report(values,MarketingScope.operator(a))).at("/summary/firstRevenueMinor").asLong());
        values.remove("operatorId");
        assertEquals(1100,json.valueToTree(service.roiSummary(values,MarketingScope.ADMIN)).at("/summary/windows/0/revenueMinor").asLong());
        assertEquals(1100,json.valueToTree(service.report(values,MarketingScope.ADMIN)).at("/summary/firstRevenueMinor").asLong());
        values.put("operatorId","0");
        assertEquals(250,json.valueToTree(service.roiSummary(values,MarketingScope.ADMIN)).at("/items/0/windows/0/revenueMinor").asLong());
        assertEquals(250,json.valueToTree(service.report(values,MarketingScope.ADMIN)).at("/summary/firstRevenueMinor").asLong());
    }
    @Test void pendingFailedAndTestPaymentsDoNotGenerateRevenue() throws Exception {String pending=pay(user,500,0,"stripe","USD");jdbc.update("UPDATE nova_payment_order SET status='FAILED' WHERE id=?",pending);pay(user,500,0,"stripe_test","USD");assertEquals(0,report(a).at("/summary/return365Minor").asLong());JsonNode roi=report(a).at("/summary/firstRoi");assertTrue(roi.isNull()||roi.isMissingNode());}
    @Test void recoveryCountsManualRepurchasesButExcludesAutomaticRenewalsAndUnpaidTestOrders() throws Exception {
        Map<String,String> all=q();all.remove("operatorId");
        long baseline=json.valueToTree(service.report(all,MarketingScope.ADMIN)).at("/overview/totalRecoveryMinor").asLong();
        pay(user,200,0,"stripe","USD");pay(user,300,2,"stripe","USD");
        String renewal=pay(user,900,3,"stripe","USD");jdbc.update("UPDATE nova_payment_order SET charge_type='RENEWAL' WHERE id=?",renewal);
        pay(user,999,0,"mock","USD");pay(user,999,0,"stripe_test","USD");pay(user,999,0,"stripe","EUR");
        String failed=pay(user,999,0,"stripe","USD"),pending=pay(user,999,0,"stripe","USD");jdbc.update("UPDATE nova_payment_order SET status='FAILED' WHERE id=?",failed);jdbc.update("UPDATE nova_payment_order SET status='CREATED' WHERE id=?",pending);
        pay(foreign,777,0,"stripe","USD");
        assertEquals(500,report(a).at("/overview/totalRecoveryMinor").asLong());assertEquals(0,report(a).at("/overview/monthRecoveryMinor").asLong());
        Map<String,String> forged=q();forged.put("operatorId",String.valueOf(b));assertEquals(500,json.valueToTree(service.report(forged,MarketingScope.operator(a))).at("/overview/totalRecoveryMinor").asLong());
        assertEquals(baseline+1277,json.valueToTree(service.report(all,MarketingScope.ADMIN)).at("/overview/totalRecoveryMinor").asLong());
    }
    @Test void adminRechargeIncludesEachSettledOrderOnceAndLeavesOperatorReceiptsPrivate() throws Exception {
        Map<String,String> all=q();all.remove("operatorId");
        long before=json.valueToTree(service.report(all,MarketingScope.ADMIN)).at("/overview/totalRechargeMinor").asLong();
        String first=pay(user,500,0,"stripe","USD");
        pay(user,300,0,"stripe","USD");
        String subscription=retentionSub(user,first,"live","active",false,false);
        addRenewal(user,subscription,700,0);
        String oldCycle=addRenewal(user,subscription,200,1);
        jdbc.update("UPDATE nova_payment_order SET charge_type='INITIAL' WHERE id=?",oldCycle);
        String failed=addRenewal(user,subscription,1000,1);
        jdbc.update("UPDATE nova_payment_order SET status='FAILED' WHERE id=?",failed);
        String pending=pay(user,999,0,"stripe","USD");
        jdbc.update("UPDATE nova_payment_order SET status='PENDING',paid_at=NULL WHERE id=?",pending);
        pay(user,990,0,"mock","USD");pay(user,980,0,"stripe_test","USD");pay(user,970,0,"stripe","EUR");
        pay(foreign,110,0,"stripe","USD");
        JsonNode mine=report(null);
        assertEquals(1700,mine.at("/overview/totalRechargeMinor").asLong());
        assertEquals(1,mine.at("/overview/totalPaidUsers").asLong());
        assertEquals(4,mine.at("/overview/totalPaidOrders").asLong());
        assertEquals(0,mine.at("/overview/monthPaidOrders").asLong());
        assertEquals(800,mine.at("/overview/totalRecoveryMinor").asLong());
        assertEquals(800,mine.at("/summary/firstRevenueMinor").asLong());
        assertEquals(before+1810,json.valueToTree(service.report(all,MarketingScope.ADMIN)).at("/overview/totalRechargeMinor").asLong());
        Map<String,String> unrelated=q();unrelated.put("accountId","another-account");
        assertEquals(1700,json.valueToTree(service.report(unrelated,MarketingScope.ADMIN)).at("/overview/totalRechargeMinor").asLong());
        mvc.perform(get("/api/admin/marketing/report").session(owner).param("operatorId",String.valueOf(b)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.overview.totalRecoveryMinor").value(800))
            .andExpect(jsonPath("$.data.overview.totalPaidUsers").value(1))
            .andExpect(jsonPath("$.data.overview.totalPaidOrders").value(2))
            .andExpect(jsonPath("$.data.overview.totalRechargeMinor").doesNotExist())
            .andExpect(jsonPath("$.data.overview.monthRechargeMinor").doesNotExist());
    }

    @Test void monthlyRecoveryUsesPaymentDateAndUtcMinusSevenMonthBoundary() throws Exception {
        LocalDateTime start=AdminTime.utcStart(AdminTime.today().withDayOfMonth(1));
        String previous=pay(user,100,0,"stripe","USD"),first=pay(user,200,0,"stripe","USD"),repeat=pay(user,300,0,"stripe","USD"),renewal=pay(user,900,0,"stripe","USD"),future=pay(user,999,0,"stripe","USD");
        jdbc.update("UPDATE nova_payment_order SET paid_at=? WHERE id=?",start.minusSeconds(1),previous);
        jdbc.update("UPDATE nova_payment_order SET paid_at=? WHERE id=?",start,first);jdbc.update("UPDATE nova_payment_order SET paid_at=? WHERE id=?",start.plusSeconds(1),repeat);
        jdbc.update("UPDATE nova_payment_order SET paid_at=?,charge_type='RENEWAL' WHERE id=?",start,renewal);
        jdbc.update("UPDATE nova_payment_order SET paid_at=DATE_ADD(UTC_TIMESTAMP(3),INTERVAL 1 DAY) WHERE id=?",future);
        JsonNode r=report(a);assertEquals(600,r.at("/overview/totalRecoveryMinor").asLong());assertEquals(500,r.at("/overview/monthRecoveryMinor").asLong());
        assertEquals(500,r.at("/overview/monthFirstRevenueMinor").asLong());
        JsonNode cards=report(null).path("overview");
        assertEquals(1500,cards.path("totalRechargeMinor").asLong());
        assertEquals(1400,cards.path("monthRechargeMinor").asLong());
        assertEquals(4,cards.path("totalPaidOrders").asLong());
        assertEquals(3,cards.path("monthPaidOrders").asLong());
        assertEquals(1,cards.path("totalPaidUsers").asLong());
        assertEquals(1,cards.path("monthPaidUsers").asLong());
        assertEquals(500,cards.path("monthFirstRevenueMinor").asLong());
        assertEquals(0,cards.path("monthCheckedRevenueMinor").asLong());
        assertTrue(cards.path("monthRoi").isNull() || cards.path("monthRoi").isMissingNode());
    }
    @Test void overviewCountsUsersOnceAcrossAccountsAndCountsEverySettledOrder() throws Exception {
        LocalDateTime first=AdminTime.utcStart(AdminTime.today().withDayOfMonth(1));
        String secondUser=customer(linkA,first.minusDays(4));
        String thirdUser=customer(linkA,first.minusDays(4));
        String lastMonth=pay(thirdUser,900,0,"stripe","USD");
        String current=pay(user,200,0,"stripe","USD");
        String repeat=pay(user,300,0,"stripe","USD");
        String cycle=pay(secondUser,700,0,"stripe","USD");
        jdbc.update("UPDATE nova_payment_order SET paid_at=? WHERE id=?",first.minusNanos(1000000),lastMonth);
        jdbc.update("UPDATE nova_payment_order SET paid_at=? WHERE id IN (?,?)",first,current,repeat);
        jdbc.update("UPDATE nova_payment_order SET paid_at=?,charge_type='RENEWAL' WHERE id=?",first,cycle);
        long otherLink=link(a,other);
        jdbc.update("UPDATE nova_ad_link SET account=? WHERE id=?",account+"-extra",otherLink);
        String another=customer(otherLink,first.minusDays(4));
        jdbc.update("UPDATE nova_ad_order SET visit_id=(SELECT last_visit FROM nova_ad_user WHERE subject=?) WHERE order_id=?",another,repeat);
        Map<String,String> query=q();query.put("accountId",account);query.put("dashboard","1");
        JsonNode cards=json.valueToTree(service.report(query,MarketingScope.ADMIN)).path("overview");
        assertEquals(2100,cards.path("totalRechargeMinor").asLong());
        assertEquals(3,cards.path("totalPaidUsers").asLong());
        assertEquals(4,cards.path("totalPaidOrders").asLong());
        assertEquals(1200,cards.path("monthRechargeMinor").asLong());
        assertEquals(2,cards.path("monthPaidUsers").asLong());
        assertEquals(3,cards.path("monthPaidOrders").asLong());
        JsonNode limited=json.valueToTree(service.report(query,MarketingScope.operator(a))).path("overview");
        assertEquals(2,limited.path("totalPaidUsers").asLong());
        assertEquals(3,limited.path("totalPaidOrders").asLong());
        assertEquals(1,limited.path("monthPaidUsers").asLong());
        assertEquals(2,limited.path("monthPaidOrders").asLong());
        assertEquals(500,limited.path("monthRecoveryMinor").asLong());
        assertFalse(limited.has("monthRechargeMinor"));
    }
    @Test void addingRenewalsDoesNotIncreaseTheCheckedMonthlyRoi() throws Exception {
        LocalDate yesterday=AdminTime.today().minusDays(1);
        Map<String,Object> entry=spend(a,"ACCOUNT","10.00");entry.put("day",yesterday.toString());
        service.saveSpend(entry,MarketingScope.operator(a));
        String initial=pay(user,400,0,"stripe","USD");
        jdbc.update("UPDATE nova_payment_order SET paid_at=? WHERE id=?",AdminTime.utcStart(yesterday),initial);
        JsonNode before=report(null).path("overview");
        String renewal=pay(user,600,0,"stripe","USD");
        jdbc.update("UPDATE nova_payment_order SET paid_at=?,charge_type='RENEWAL' WHERE id=?",AdminTime.utcStart(yesterday),renewal);
        JsonNode after=report(null).path("overview");
        assertEquals(1000,after.path("totalRechargeMinor").asLong());
        assertEquals(400,after.path("totalRecoveryMinor").asLong());
        for(String key:Arrays.asList("monthCheckedRevenueMinor","monthCheckedSpendMinor","monthRoi","monthRecoveryMinor","monthFirstRevenueMinor"))
            assertEquals(before.path(key),after.path(key),key);
        if (AdminTime.today().getDayOfMonth()>1) {
            assertEquals(1000,after.path("monthRechargeMinor").asLong());
            assertEquals(400,after.path("monthCheckedRevenueMinor").asLong());
            assertEquals(.4,after.path("monthRoi").asDouble(),.00001);
        }
    }
    @Test void operatorRevenueIncludesRepeatPurchasesButNeverRenewals() throws Exception {
        String first=pay(user,500,0,"stripe","USD");
        pay(user,300,0,"stripe","USD");
        String sub=retentionSub(user,first,"live","active",false,false);
        addRenewal(user,sub,700,0);
        String mislabeled=addRenewal(user,sub,200,0);
        jdbc.update("UPDATE nova_payment_order SET charge_type='INITIAL' WHERE id=?",mislabeled);
        Map<String,String> query=q();
        query.put("batchBasis","ACQUISITION");
        query.put("initialPaymentsOnly","false");
        JsonNode summary=json.valueToTree(service.report(query,MarketingScope.operator(a))).get("summary");
        for(String key:Arrays.asList("firstRevenueMinor","sameDayRevenueMinor","periodRevenueMinor","return365Minor"))
            assertEquals(800,summary.path(key).asLong(),key);
        assertEquals(800,json.valueToTree(service.heatmap(query,MarketingScope.operator(a))).at("/items/0/cells/0/revenueMinor").asLong());
        assertEquals(1700,json.valueToTree(service.heatmap(query,MarketingScope.ADMIN)).at("/items/0/cells/0/revenueMinor").asLong());
        assertEquals(800,json.valueToTree(service.returns(query,MarketingScope.operator(a))).get("return365Minor").asLong());
        query.put("columns","return365Minor");
        String csv=service.export(query,MarketingScope.operator(a));
        assertTrue(csv.contains("800"));
        assertFalse(csv.contains("总充 ROI") || csv.contains("续订") || csv.contains("续费"));
        assertFalse(service.exportRoiSummary(query,MarketingScope.operator(a)).contains("续订"));
        JsonNode report=json.valueToTree(service.report(query,MarketingScope.operator(a)));
        assertEquals(2,report.at("/overview/totalPaidOrders").asLong());
        assertEquals(1,report.at("/overview/totalPaidUsers").asLong());
        assertFalse(report.path("overview").has("totalRechargeMinor"));
        assertFalse(report.path("overview").has("monthRechargeMinor"));
        assertTrue(service.export(query,MarketingScope.ADMIN).contains("总充 ROI"));
    }
    @Test void return365IncludesDayZeroAnd364ButNot365AndFillsZeros() throws Exception {
        String first=pay(user,100,0,"stripe","USD");
        String sub=retentionSub(user,first,"live","active",false,false);
        addRenewal(user,sub,200,364);
        addRenewal(user,sub,400,365);
        JsonNode operatorCurve=json.valueToTree(service.returns(q(),MarketingScope.operator(a)));
        assertEquals(100,operatorCurve.path("return365Minor").asLong());
        assertEquals(100,report(a).at("/summary/return365Minor").asLong());
        JsonNode r=json.valueToTree(service.returns(q(),MarketingScope.ADMIN));
        assertEquals(365,r.path("items").size());assertEquals(300,r.path("return365Minor").asLong());
        assertEquals(0,r.at("/items/1/revenueMinor").asLong());assertEquals(300,r.at("/items/364/cumulativeMinor").asLong());
        assertEquals(700,report(null).at("/summary/lifetimeRevenueMinor").asLong());
    }
    @Test void transferSeparatesCurrentRevenueFromSpendAndMatchingAcquisitionSnapshots() throws Exception {
        service.saveSpend(spend(a,"ACCOUNT","100"),MarketingScope.operator(a));
        pay(user,13000,0,"stripe","USD");
        Map<String,String> target=q();target.put("operatorId",String.valueOf(b));
        operators.assign(linkA,b,a);
        JsonNode sourceSummary=report(null).path("summary");
        JsonNode targetSummary=json.valueToTree(service.report(target,MarketingScope.ADMIN)).path("summary");
        assertEquals(10000,sourceSummary.path("spendMinor").asLong());
        assertEquals(0,sourceSummary.path("firstRevenueMinor").asLong());
        assertEquals(13000,sourceSummary.path("return365Minor").asLong());
        assertEquals(13000,targetSummary.path("firstRevenueMinor").asLong());
        assertEquals(0,targetSummary.path("return365Minor").asLong());
        jdbc.update("DELETE FROM nova_marketing_cohort WHERE subject=?",user);
        assertEquals(13000,json.valueToTree(service.report(target,MarketingScope.ADMIN)).at("/summary/return365Minor").asLong());
        operators.assign(linkA,a,b);
        assertEquals(13000,report(null).at("/summary/firstRevenueMinor").asLong());
        assertEquals(13000,report(null).at("/summary/return365Minor").asLong());
    }
    @Test void snapshotDoesNotMoveWithLinkReassignmentOrAccountRename() throws Exception {pay(user,500,0,"stripe","USD");jdbc.update("UPDATE nova_ad_link SET operator_id=?,account='changed',drama_id=? WHERE id=?",b,other,linkA);service.captureUser(user);service.initializeHistory();assertEquals(500,report(a).at("/summary/return365Minor").asLong());assertEquals(a,jdbc.queryForObject("SELECT operator_id FROM nova_marketing_cohort WHERE subject=?",Long.class,user));}
    @Test void utcMinusSevenCreationBoundaryIsIndependentOfSessionTimeZone() {
        String before=customer(linkA,AdminTime.utcStart(day).minusSeconds(1)),after=customer(linkA,AdminTime.utcStart(day));assertEquals(day.minusDays(1).toString(),jdbc.queryForObject("SELECT cohort_day FROM nova_marketing_cohort WHERE subject=?",String.class,before));assertEquals(day.toString(),jdbc.queryForObject("SELECT cohort_day FROM nova_marketing_cohort WHERE subject=?",String.class,after));
    }
    @Test void paidAtBoundaryUsesUtcMinusSeven() throws Exception {String p=pay(user,500,0,"stripe","USD");jdbc.update("UPDATE nova_payment_order SET paid_at=? WHERE id=?",AdminTime.utcStart(day).minusSeconds(1),p);assertEquals(0,report(a).at("/summary/firstRevenueMinor").asLong());assertEquals(0,report(a).at("/summary/return365Minor").asLong());}
    @Test void historyBackfillIsIdempotentIncludingGuestOrderAttribution() {
        pay(user,500,0,"stripe","USD");jdbc.update("DELETE FROM nova_ad_user WHERE subject=?",user);jdbc.update("DELETE FROM nova_marketing_cohort WHERE subject=?",user);service.initializeHistory();service.initializeHistory();assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_marketing_cohort WHERE subject=?",Integer.class,user));
    }
    @Test void guestMergeKeepsCanonicalOwnerAndCreationDateWithoutDoubleCounting() throws Exception {
        String target="roi:"+uuid();jdbc.update("INSERT INTO nova_user(subject,display_name,email,avatar,created_at) VALUES (?,'Canonical','','',FROM_UNIXTIME(?))",target,AdminTime.utcStart(day.plusDays(1)).toEpochSecond(ZoneOffset.UTC));pay(user,500,1,"stripe","USD");jdbc.update("UPDATE nova_payment_order SET subject=? WHERE subject=?",target,user);service.mergeSubject(user,target);assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_marketing_cohort WHERE subject=?",Integer.class,user));assertEquals(day.plusDays(1).toString(),jdbc.queryForObject("SELECT cohort_day FROM nova_marketing_cohort WHERE subject=?",String.class,target));assertEquals(a,jdbc.queryForObject("SELECT operator_id FROM nova_marketing_cohort WHERE subject=?",Long.class,target));
        service.mergeSubject(target,foreign);assertEquals(b,jdbc.queryForObject("SELECT operator_id FROM nova_marketing_cohort WHERE subject=?",Long.class,foreign));
    }
    @Test void administratorSeesLifetimeAndOnlyActiveNotCancelledLiveRetention() throws Exception {
        String order=pay(user,500,0,"stripe","USD");jdbc.update("INSERT INTO nova_stripe_subscription(id,order_id,subject,customer_id,environment,status,period_end,cancel_at_period_end,updated_at) VALUES (?,?,?,'customer','live','active',DATE_ADD(UTC_TIMESTAMP(),INTERVAL 30 DAY),FALSE,UTC_TIMESTAMP(3))",uuid(),order,user);assertEquals(1,report(null).at("/summary/retainedCustomers").asInt());jdbc.update("UPDATE nova_stripe_subscription SET cancel_at_period_end=TRUE WHERE subject=?",user);assertEquals(0,report(null).at("/summary/retainedCustomers").asInt());
    }
    @Test void operatorResponsesAndExportOmitAdminMetrics() throws Exception {
        pay(user,500,0,"stripe","USD");String all=json.writeValueAsString(service.report(q(),MarketingScope.operator(a)))+json.writeValueAsString(service.returns(q(),MarketingScope.operator(a)))+service.export(q(),MarketingScope.operator(a));
        for(String field:Arrays.asList("totalRoi","retainedCustomers","lifetimeRevenueMinor",foreign,marker+"b"))assertFalse(all.contains(field),field);
    }
    @Test void sensitiveRequestsAreRejectedWithExactMessageOnAllRoutes() throws Exception {
        for(String route:Arrays.asList("/api/admin/marketing/report","/api/admin/marketing/returns","/api/admin/marketing/export","/api/admin/operator/analytics/report"))for(String metric:Arrays.asList("totalRoi","retainedCustomers","总充ROI","totalRechargeMinor","month_recharge_minor","本月总充值"))mvc.perform(get(route).session(owner).param("metric",metric)).andExpect(status().isForbidden()).andExpect(jsonPath("$.msg").value("该指标为管理员后台专属数据，您无查看权限"));
        mvc.perform(get("/api/admin/marketing/payments").session(owner)).andExpect(status().isForbidden());mvc.perform(get("/api/admin/marketing/payments").session(admin).param("from",day.toString()).param("to",day.toString())).andExpect(status().isOk());
    }
    @Test void writesRequireCsrfAndActiveVerifiedSession() throws Exception {
        String body=json.writeValueAsString(spend(a,"DRAMA","10"));mvc.perform(post("/api/admin/marketing/spend").session(owner).contentType("application/json").content(body)).andExpect(status().isForbidden());mvc.perform(post("/api/admin/marketing/spend").with(csrf()).contentType("application/json").content(body)).andExpect(status().isForbidden());
        mvc.perform(post("/api/admin/marketing/spend").session(owner).with(csrf()).contentType("application/json").content(body)).andExpect(status().isOk()).andExpect(jsonPath("$.data.report.summary.spendMinor").value(1000));jdbc.update("UPDATE nova_ad_operator SET session_version=session_version+1 WHERE id=?",a);mvc.perform(get("/api/admin/marketing/report").session(owner)).andExpect(status().isForbidden());
    }
    @Test void unrelatedDramaAndSettingsCannotBeModifiedByOperator() throws Exception {
        Map<String,Object> v=spend(a,"DRAMA","10");v.put("dramaId",other);mvc.perform(post("/api/admin/marketing/spend").session(owner).with(csrf()).contentType("application/json").content(json.writeValueAsString(v))).andExpect(status().isForbidden());mvc.perform(put("/api/admin/marketing/settings").session(owner).with(csrf()).contentType("application/json").content("{}")).andExpect(status().isForbidden());
    }
    @Test void invalidAmountsDatesAndCurrencyAreRejected() {
        for(String amount:Arrays.asList("-1","1.001","NaN","Infinity","100000001","")){Map<String,Object> v=spend(a,"ACCOUNT",amount);assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service.saveSpend(v,MarketingScope.operator(a)),amount);}
        Map<String,Object> v=spend(a,"ACCOUNT","10");v.put("day",AdminTime.today().plusDays(1).toString());assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service.saveSpend(v,MarketingScope.operator(a)));v.put("day",day.toString());v.put("currency","JPY");assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service.saveSpend(v,MarketingScope.operator(a)));
    }
    @Test void historicalOverwriteRecomputesRoiImmediately() throws Exception {
        pay(user,500,0,"stripe","USD");service.saveSpend(spend(a,"ACCOUNT","10"),MarketingScope.operator(a));assertEquals(.5,report(a).at("/summary/firstRoi").asDouble(),.0001);service.saveSpend(spend(a,"ACCOUNT","2"),MarketingScope.operator(a));assertEquals(2.5,report(a).at("/summary/firstRoi").asDouble(),.0001);
    }
    @Test void thresholdsAndAbnormalRevenueAreAppliedWithoutInfinity() throws Exception {
        service.saveSettings(m("profitRoi","1","watchBand","0.1","lowRoi","0.2","zeroRevenue","1","highSpend","10"));pay(user,500,0,"stripe","USD");
        assertEquals("消耗未录但有大额回款",report(a).at("/items/0/alerts/0").asText());
        service.saveSpend(spend(a,"ACCOUNT","0"),MarketingScope.operator(a));
        assertEquals("零消耗但有大额回款",report(a).at("/items/0/alerts/0").asText());service.saveSpend(spend(a,"ACCOUNT","100"),MarketingScope.operator(a));assertEquals("LOSS",report(a).at("/items/0/health").asText());assertEquals("高消耗、当日充值 ROI 异常偏低",report(a).at("/items/0/alerts/0").asText());
    }
    @Test void comparisonPaginationAndCsvFormulaProtection() throws Exception {
        service.saveSpend(spend(a,"ACCOUNT","10"),MarketingScope.operator(a));Map<String,Object> v=spend(a,"ACCOUNT","20");v.put("accountId","=CMD()");service.saveSpend(v,MarketingScope.operator(a));Map<String,String> q=q();q.put("dimension","ACCOUNT");q.put("size","1");q.put("sort","spend");JsonNode r=json.valueToTree(service.report(q,MarketingScope.operator(a)));assertEquals(2,r.path("total").asInt());assertEquals(1,r.path("items").size());assertEquals(2000,r.at("/items/0/spendMinor").asLong());assertTrue(service.export(q,MarketingScope.operator(a)).contains("'=CMD()"));
    }
    @Test void exactEmptyAccountBatchDoesNotIncludeOtherAccounts() throws Exception {
        pay(user,100,0,"stripe","USD");String unmarked=customer(linkA,AdminTime.utcStart(day));jdbc.update("UPDATE nova_marketing_cohort SET account_id='' WHERE subject=?",unmarked);pay(unmarked,200,0,"stripe","USD");Map<String,String> q=q();q.put("dimension","ACCOUNT");q.put("exactResource","1");q.put("resourceId","");assertEquals(200,json.valueToTree(service.returns(q,MarketingScope.operator(a))).path("return365Minor").asLong());assertEquals(1,json.valueToTree(service.payments(q,MarketingScope.ADMIN)).path("total").asInt());
    }
    @Test void curvePaymentsAndExportKeepOwnerScopeAndCurrency() throws Exception {
        pay(user,100,0,"stripe","USD");pay(user,200,0,"stripe","EUR");pay(foreign,999,0,"stripe","USD");Map<String,String> q=q();q.put("operatorId",String.valueOf(b));assertEquals(100,json.valueToTree(service.returns(q,MarketingScope.operator(a))).path("return365Minor").asLong());String csv=service.export(q,MarketingScope.operator(a));assertFalse(csv.contains(marker+"b"));assertFalse(csv.contains("999"));assertEquals(1,json.valueToTree(service.payments(q,MarketingScope.ADMIN)).path("total").asInt());
    }
    @Test void previousDayComparisonAndCumulativeUseSameLedgerOnly() throws Exception {
        Map<String,Object> yesterday=spend(a,"ACCOUNT","10");yesterday.put("day",day.minusDays(1).toString());service.saveSpend(yesterday,MarketingScope.operator(a));service.saveSpend(spend(a,"ACCOUNT","15"),MarketingScope.operator(a));service.saveSpend(spend(a,"DRAMA","90"),MarketingScope.operator(a));JsonNode r=report(a);assertEquals(.5,r.at("/items/0/spendChange").asDouble(),.0001);assertEquals(2500,r.at("/items/0/cumulativeSpendMinor").asLong());assertEquals(2500,r.at("/summary/cumulativeSpendMinor").asLong());
    }
    @Test void roiSummaryOnlyCountsSameDayFirstRealPaymentAndExcludesRenewals() throws Exception {
        service.saveSpend(spend(a,"ACCOUNT","100"),MarketingScope.operator(a));
        String initial=pay(user,250,0,"stripe","USD");jdbc.update("UPDATE nova_payment_order SET paid_at=DATE_SUB(paid_at,INTERVAL 1 SECOND) WHERE id=?",initial);
        for(int n:new int[]{0,1,2,3,7,15,30,31}){String p=pay(user,100,n,"stripe","USD");jdbc.update("UPDATE nova_payment_order SET charge_type='RENEWAL' WHERE id=?",p);}
        pay(user,900,0,"mock","USD");pay(user,900,0,"stripe_test","USD");pay(user,900,0,"stripe","EUR");String failed=pay(user,900,0,"stripe","USD");jdbc.update("UPDATE nova_payment_order SET status='FAILED' WHERE id=?",failed);
        JsonNode r=json.valueToTree(service.roiSummary(q(),MarketingScope.operator(a)));assertEquals(1,r.path("days").size());assertEquals(250,r.at("/items/0/windows/0/revenueMinor").asLong());assertEquals(.025,r.at("/items/0/windows/0/roi").asDouble(),.00001);
    }
    @Test void roiSummaryUsesUtcMinusSevenWindowEndAndNoPreAcquisitionRevenue() {
        String before=pay(user,100,0,"stripe","USD"),end=pay(user,200,1,"stripe","USD"),next=pay(user,400,2,"stripe","USD");
        jdbc.update("UPDATE nova_payment_order SET paid_at=? WHERE id=?",AdminTime.utcStart(day).minusSeconds(1),before);
        jdbc.update("UPDATE nova_payment_order SET paid_at=? WHERE id=?",AdminTime.utcStart(day.plusDays(2)).minusSeconds(1),end);
        jdbc.update("UPDATE nova_payment_order SET paid_at=? WHERE id=?",AdminTime.utcStart(day.plusDays(2)),next);
        JsonNode r=json.valueToTree(service.roiSummary(q(),MarketingScope.operator(a)));assertEquals(0,r.at("/items/0/windows/0/revenueMinor").asLong());assertEquals(1,r.at("/items/0/windows").size());
    }
    @Test void roiSummaryScopesForgedOwnerAndSharedAccountOnBothEndpoints() throws Exception {
        service.saveSpend(spend(a,"ACCOUNT","10"),MarketingScope.operator(a));service.saveSpend(spend(b,"ACCOUNT","90"),MarketingScope.operator(b));pay(user,100,0,"stripe","USD");pay(foreign,9999,0,"stripe","USD");
        mvc.perform(get("/api/admin/marketing/roi-summary").session(owner).param("from",day.toString()).param("to",day.toString()).param("dimension","ACCOUNT").param("operatorId",String.valueOf(b))).andExpect(status().isOk()).andExpect(jsonPath("$.data.summary.spendMinor").value(1000)).andExpect(jsonPath("$.data.summary.windows[0].revenueMinor").value(100));
        Map<String,String> q=q();q.put("operatorId",String.valueOf(b));q.put("dimension","ACCOUNT");String csv=service.exportRoiSummary(q,MarketingScope.operator(a));assertFalse(csv.contains("99.99"));assertFalse(csv.contains("totalRoi"));assertFalse(csv.contains("retainedCustomers"));
        for(String route:Arrays.asList("/api/admin/marketing/roi-summary","/api/admin/marketing/roi-summary/export")){
            mvc.perform(get(route)).andExpect(status().isForbidden());mvc.perform(get(route).session(owner).param("metric","totalRoi")).andExpect(status().isForbidden()).andExpect(jsonPath("$.msg").value("该指标为管理员后台专属数据，您无查看权限"));
        }
    }
    @Test void roiSummaryUsesSeparateLedgersAndNeverAveragesPercentages() {
        service.saveSpend(spend(a,"DRAMA","10"),MarketingScope.operator(a));Map<String,Object> otherSpend=spend(b,"DRAMA","90");otherSpend.put("dramaId",other);service.saveSpend(otherSpend,MarketingScope.operator(b));service.saveSpend(spend(a,"ACCOUNT","999"),MarketingScope.operator(a));service.saveSpend(spend(b,"ACCOUNT","0"),MarketingScope.operator(b));pay(user,1000,0,"stripe","USD");pay(foreign,1000,0,"stripe","USD");
        Map<String,String> q=q();q.remove("operatorId");JsonNode r=json.valueToTree(service.roiSummary(q,MarketingScope.ADMIN));assertEquals(99900,r.at("/summary/spendMinor").asLong());assertEquals(.02,r.at("/summary/windows/0/roi").asDouble(),.00001);
        q.put("dimension","ACCOUNT");assertEquals(99900,json.valueToTree(service.roiSummary(q,MarketingScope.ADMIN)).at("/summary/spendMinor").asLong());q.put("dimension","OPERATOR");assertEquals(99900,json.valueToTree(service.roiSummary(q,MarketingScope.ADMIN)).at("/summary/spendMinor").asLong());
    }
    @Test void roiSummaryMaturityOnlyIncludesEndedAcquisitionDates() {
        LocalDate yesterday=AdminTime.today().minusDays(1);day=yesterday;
        jdbc.update("UPDATE nova_marketing_cohort SET cohort_day=? WHERE subject=?",day,user);
        service.saveSpend(spend(a,"ACCOUNT","10"),MarketingScope.operator(a));pay(user,500,0,"stripe","USD");
        JsonNode r=json.valueToTree(service.roiSummary(q(),MarketingScope.operator(a)));assertTrue(r.at("/items/0/windows/0/mature").asBoolean());assertEquals(500,r.at("/summary/windows/0/revenueMinor").asLong());
        jdbc.update("UPDATE nova_marketing_cohort SET cohort_day=? WHERE subject=?",AdminTime.today(),user);day=AdminTime.today();
        assertFalse(json.valueToTree(service.roiSummary(q(),MarketingScope.operator(a))).at("/items/0/windows/0/mature").asBoolean());
    }
    @Test void checkedOnlyRoiKeepsTodayAndHistoricalGapsOutOfProfitAndExports() throws Exception {
        day=AdminTime.today().minusDays(3);
        Map<String,String> query=q();
        query.put("dashboard","1");
        query.put("to",AdminTime.today().toString());
        service.saveSpend(spend(a,"ACCOUNT","50"),MarketingScope.operator(a));
        pay(user,3500,0,"stripe","USD");
        day=day.plusDays(2);
        service.saveSpend(spend(a,"ACCOUNT","50"),MarketingScope.operator(a));
        pay(user,3500,0,"stripe","USD");
        String pending=pay(user,6000,0,"stripe","USD");
        for(boolean today:new boolean[]{true,false}){
            jdbc.update("UPDATE nova_payment_order SET paid_at=? WHERE id=?",AdminTime.utcStart(today?AdminTime.today():day.minusDays(1)),pending);
            for(Long scope:Arrays.asList(null,a)){
                JsonNode report=json.valueToTree(service.report(query,audience(scope)));
                JsonNode daily=json.valueToTree(service.roiSummary(query,audience(scope)));
                assertEquals(daily.path("summary"),report.at("/roiDaily/summary"));
                assertEquals(daily.path("items"),report.at("/roiDaily/items"));
                assertEquals(13000,report.at("/summary/firstRevenueMinor").asLong());
                assertEquals(7000,report.at("/summary/checkedRevenueMinor").asLong());
                assertEquals(6000,report.at(today?"/summary/todayRevenueMinor":"/summary/missingRevenueMinor").asLong());
                assertEquals(2,report.at("/summary/checkedDays").asInt());
                int recordedDays=0;
                for(JsonNode point:report.path("trend"))if(point.path("spendRecorded").asBoolean())recordedDays++;
                assertEquals(2,recordedDays);
                assertEquals(today?0:1,report.at("/freshness/missingSpendBatches").asInt());
                assertEquals(today?"LOSS":"MISSING",report.at("/summary/health").asText());
                assertEquals(.7,report.at("/summary/firstRoi").asDouble(),.00001);
                assertEquals(.7,report.at("/comparison/0/firstRoi").asDouble(),.00001);
                assertEquals(.7,daily.at("/summary/windows/0/roi").asDouble(),.00001);
                String csv=service.exportRoiSummary(query,audience(scope));
                assertTrue(csv.contains("70.00%") && csv.contains("130.00") && csv.contains(today?"统计中":"历史未录"));
                assertFalse(csv.contains("130.00%"));
            }
        }
        day=day.minusDays(1);
        service.saveSpend(spend(a,"ACCOUNT","0"),MarketingScope.operator(a));
        JsonNode after=json.valueToTree(service.report(query,MarketingScope.operator(a)));
        assertEquals("ZERO",after.at("/roiDaily/items/1/spendState").asText());
        assertTrue(after.at("/trend/1/spendRecorded").asBoolean());
        assertEquals(0,after.at("/trend/1/spendMinor").asLong());
        assertEquals(1.3,after.at("/summary/firstRoi").asDouble(),.00001);
        assertEquals(1.3,after.at("/comparison/0/firstRoi").asDouble(),.00001);
        assertTrue(service.exportRoiSummary(query,MarketingScope.operator(a)).contains("130.00%"));
    }
    @Test void changedAccountAttributionCannotConsumeAnotherAccountsSpend(){
        service.saveSpend(spend(a,"ACCOUNT","50"),MarketingScope.operator(a));
        pay(user,3500,0,"stripe","USD");
        Map<String,String> query=q();
        query.put("dimension","ACCOUNT");
        query.put("dashboard","1");
        jdbc.update("UPDATE nova_ad_link SET account=? WHERE id=?",account+"-reassigned",linkA);
        JsonNode report=json.valueToTree(service.report(query,MarketingScope.operator(a)));
        JsonNode daily=json.valueToTree(service.roiSummary(query,MarketingScope.operator(a)));
        assertEquals("PARTIAL",daily.at("/items/0/spendState").asText());
        assertEquals(daily.path("summary"),report.at("/roiDaily/summary"));
        assertEquals(3500,report.at("/summary/firstRevenueMinor").asLong());
        assertEquals(3500,report.at("/summary/missingRevenueMinor").asLong());
        assertEquals(0,report.at("/summary/checkedRevenueMinor").asLong());
        assertEquals(0,report.at("/summary/firstRoi").asDouble(),.00001);
        assertEquals("MISSING",report.at("/summary/health").asText());
    }
    @Test void aSecondOperatorsMissingSpendIsNotCoveredByTheFirstOperatorsLedger(){
        Map<String,String> query=q();
        query.remove("operatorId");
        query.put("dashboard","1");
        service.saveSpend(spend(a,"ACCOUNT","50"),MarketingScope.operator(a));
        pay(user,3500,0,"stripe","USD");
        pay(foreign,6000,0,"stripe","USD");
        for(String dimension:Arrays.asList("OPERATOR","ACCOUNT")){
            query.put("dimension",dimension);
            JsonNode report=json.valueToTree(service.report(query,MarketingScope.ADMIN));
            JsonNode daily=json.valueToTree(service.roiSummary(query,MarketingScope.ADMIN));
            assertEquals("PARTIAL",daily.at("/items/0/spendState").asText());
            assertEquals(daily.path("summary"),report.at("/roiDaily/summary"));
            assertEquals(9500,report.at("/summary/firstRevenueMinor").asLong());
            assertEquals(3500,report.at("/summary/checkedRevenueMinor").asLong());
            assertEquals(.7,report.at("/summary/firstRoi").asDouble(),.00001);
            assertEquals(.7,report.at("/trend/0/firstRoi").asDouble(),.00001);
            assertEquals(.7,daily.at("/summary/windows/0/roi").asDouble(),.00001);
            assertEquals("MISSING",report.at("/summary/health").asText());
        }
    }
    @Test void roiSummaryZeroSpendRetainsRevenueButNeverInfinityAndExportIncludesAllPages() {
        service.saveSpend(spend(a,"ACCOUNT","0"),MarketingScope.operator(a));
        pay(user,500,0,"stripe","USD");Map<String,Object> v=spend(a,"ACCOUNT","10");v.put("day",day.plusDays(1).toString());service.saveSpend(v,MarketingScope.operator(a));
        Map<String,String> q=q();q.put("to",day.plusDays(1).toString());q.put("size","1");JsonNode r=json.valueToTree(service.roiSummary(q,MarketingScope.operator(a)));assertEquals(2,r.path("total").asInt());assertEquals(1,r.path("items").size());assertEquals(.5,r.at("/summary/windows/0/roi").asDouble(),.00001);
        q.put("page","2");r=json.valueToTree(service.roiSummary(q,MarketingScope.operator(a)));assertTrue(r.at("/items/0/windows/0/roi").isNull()||r.at("/items/0/windows/0/roi").isMissingNode());assertEquals(500,r.at("/items/0/windows/0/revenueMinor").asLong());String csv=service.exportRoiSummary(q,MarketingScope.operator(a));assertTrue(csv.contains(day.toString()));assertTrue(csv.contains(day.plusDays(1).toString()));assertTrue(csv.contains("5.00"));assertTrue(csv.contains("50.00%"));
    }
    @Test void roiSummaryResourceAndCurrencyFiltersApplyToIncomeAndSpendTogether() {
        service.saveSpend(spend(a,"ACCOUNT","10"),MarketingScope.operator(a));String first=pay(user,100,0,"stripe","USD"),eur=pay(user,700,0,"stripe","EUR");jdbc.update("UPDATE nova_payment_order SET paid_at=DATE_ADD(paid_at,INTERVAL 1 SECOND) WHERE id=?",eur);Map<String,Object> v=spend(a,"ACCOUNT","20");v.put("currency","EUR");service.saveSpend(v,MarketingScope.operator(a));
        Map<String,String> q=q();q.put("currency","EUR");JsonNode r=json.valueToTree(service.roiSummary(q,MarketingScope.operator(a)));assertEquals(2000,r.at("/summary/spendMinor").asLong());assertEquals(700,r.at("/summary/windows/0/revenueMinor").asLong());q.put("exactResource","1");q.put("resourceId",String.valueOf(other));assertEquals(0,json.valueToTree(service.roiSummary(q,MarketingScope.operator(a))).path("total").asInt());
    }
    @Test void roiSummaryHistoricalOverwriteRecomputesAndFutureDatedOrdersAreExcluded() {
        service.saveSpend(spend(a,"ACCOUNT","10"),MarketingScope.operator(a));String p=pay(user,500,0,"stripe","USD");assertEquals(.5,json.valueToTree(service.roiSummary(q(),MarketingScope.operator(a))).at("/summary/windows/0/roi").asDouble(),.00001);service.saveSpend(spend(a,"ACCOUNT","20"),MarketingScope.operator(a));assertEquals(.25,json.valueToTree(service.roiSummary(q(),MarketingScope.operator(a))).at("/summary/windows/0/roi").asDouble(),.00001);
        day=AdminTime.today();jdbc.update("UPDATE nova_marketing_cohort SET cohort_day=? WHERE subject=?",day,user);jdbc.update("UPDATE nova_payment_order SET paid_at=DATE_ADD(UTC_TIMESTAMP(3),INTERVAL 1 DAY) WHERE id=?",p);assertEquals(0,json.valueToTree(service.roiSummary(q(),MarketingScope.operator(a))).at("/items/0/windows/0/revenueMinor").asLong());
    }
    Map<String,Object> batch(String total,String previous,String amount){return batchFor(a,total,previous,amount);}
    Map<String,Object> batchFor(long who,String total,String previous,String amount){
        JsonNode entry=json.valueToTree(entries.entry(Collections.singletonMap("day",day.toString()),who));
        Map<String,Object> row=m("accountId",account,"total",total,"previousTotal",previous,"expectedTotalMinor",null,"expectedPreviousMinor",null);
        Map<String,Object> show=m("dramaId",drama,"accountId",account,"amount",amount,"expectedAmountMinor",null);
        for(JsonNode r:entry.path("accounts"))if(r.path("accountId").asText().equals(account)){
            if(r.hasNonNull("totalMinor"))row.put("expectedTotalMinor",r.get("totalMinor").asLong());
            if(r.hasNonNull("previousMinor"))row.put("expectedPreviousMinor",r.get("previousMinor").asLong());
        }
        for(JsonNode r:entry.path("dramas"))if(r.path("dramaId").asInt()==drama)
            show.put("expectedAmountMinor",r.get("amountMinor").asLong());
        return m("operatorId",b,"day",day.toString(),"accounts",Collections.singletonList(row),"dramas",Collections.singletonList(show));
    }
    Map<String,Object> accountPatch(String id,String total,Long expected,Long previous){
        return m("operatorId",a,"day",day.toString(),"dramas",Collections.emptyList(),"accounts",Collections.singletonList(
            m("accountId",id,"originalAccountId",id,"total",total,"expectedTotalMinor",expected,"expectedPreviousMinor",previous)));
    }
    @Test void legacyDailyAmountIsNotOverwrittenByFirstCumulativeEntry() throws Exception {
        Map<String,Object> draft=batch("130","100","0");
        draft.put("dramas",Collections.emptyList());
        // A legacy write arriving after the form opened must also be detected.
        service.saveSpend(spend(a,"ACCOUNT","35"),MarketingScope.operator(a));
        jdbc.update("UPDATE nova_marketing_spend SET updated_at='2020-01-01 00:00:00' WHERE operator_id=? AND dimension='ACCOUNT'",a);
        org.springframework.web.server.ResponseStatusException failure=assertThrows(
            org.springframework.web.server.ResponseStatusException.class,()->entries.save(draft,a));
        assertEquals(org.springframework.http.HttpStatus.CONFLICT,failure.getStatus());
        assertTrue(failure.getReason().contains("35.00 USD"));
        assertTrue(failure.getReason().contains(day.toString()));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_marketing_account_total WHERE operator_id=?",Integer.class,a));
        assertEquals(3500,report(a).at("/summary/spendMinor").asLong());
        Map<String,Object> matching=batch("135","100","0");
        matching.put("dramas",Collections.emptyList());
        entries.save(matching,a);
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_marketing_spend WHERE operator_id=? AND "+
            "amount_minor=3500 AND updated_at='2020-01-01 00:00:00'",Integer.class,a));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service.saveSpend(spend(a,"ACCOUNT","40"),MarketingScope.operator(a)));
        assertEquals(3500,report(a).at("/summary/spendMinor").asLong());
    }
    @Test void backfillingPreviousDailyLedgerRequiresAnExactBaselineDifference() throws Exception {
        LocalDate previous=day;
        service.saveSpend(spend(a,"ACCOUNT","20"),MarketingScope.operator(a));
        day=previous.plusDays(1);
        assertEquals(org.springframework.http.HttpStatus.CONFLICT,assertThrows(org.springframework.web.server.ResponseStatusException.class,
            ()->entries.save(batch("145","120","0"),a)).getStatus());
        day=previous.minusDays(1);
        entries.save(batch("100","85","15"),a);
        day=previous.plusDays(1);
        Map<String,Object> mismatch=batch("145","119","25");
        mvc.perform(post("/api/admin/marketing/spend-batch").session(owner).with(csrf()).contentType("application/json")
            .content(json.writeValueAsString(mismatch))).andExpect(status().isConflict());
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_marketing_account_total WHERE operator_id=? AND spend_day>=?",Integer.class,a,previous));
        entries.save(batch("145","120","25"),a);
        assertEquals(2500,report(a).at("/summary/spendMinor").asLong());
        assertEquals(2000,jdbc.queryForObject("SELECT amount_minor FROM nova_marketing_spend WHERE operator_id=? AND spend_day=? AND dimension='ACCOUNT'",Long.class,a,previous));
        assertFalse(jdbc.queryForObject("SELECT is_baseline FROM nova_marketing_account_total WHERE operator_id=? AND spend_day=?",Boolean.class,a,previous));
    }
    @Test void concurrentDifferentAccountEditsKeepBothChangesInEitherOrder() throws Exception {
        for(boolean adminFirst:new boolean[]{true,false}){
            String x="AD-X-"+adminFirst,y="AD-Y-"+adminFirst;
            entries.save(m("operatorId",a,"day",day.toString(),"dramas",Collections.emptyList(),"accounts",Arrays.asList(
                m("accountId",x,"total","1050","previousTotal","1000"),m("accountId",y,"total","530","previousTotal","500"))),a);
            Map<String,Object> adminEdit=accountPatch(x,"1065",105000L,100000L),buyerEdit=accountPatch(y,"540",53000L,50000L);
            entries.save(adminFirst?adminEdit:buyerEdit,adminFirst?null:Long.valueOf(a));
            JsonNode result=json.valueToTree(entries.save(adminFirst?buyerEdit:adminEdit,adminFirst?Long.valueOf(a):null));
            assertEquals(10500,result.get("accountSpendMinor").asLong());
            assertEquals(10500,report(a).at("/summary/spendMinor").asLong());
            day=day.plusDays(3);
        }
    }
    @Test void staleAccountOrDramaRejectsEntirePatchAndRequiresFreshValues() throws Exception {
        entries.save(batch("120","100","20"),a);
        Map<String,Object> stale=batch("124","100","24");
        Map<String,Object> staleDrama=batch("120","100","30");
        staleDrama.put("accounts",Collections.emptyList());
        entries.save(accountPatch(account,"125",12000L,10000L),null);
        mvc.perform(post("/api/admin/marketing/spend-batch").session(owner).with(csrf())
            .contentType("application/json").content(json.writeValueAsString(stale))).andExpect(status().isConflict());
        JsonNode saved=json.valueToTree(entries.entry(Collections.singletonMap("day",day.toString()),a));
        assertEquals(12500,saved.at("/accounts/0/totalMinor").asLong());
        assertEquals(2000,saved.at("/dramas/0/amountMinor").asLong());
        entries.save(batch("126","100","31"),a);
        mvc.perform(post("/api/admin/marketing/spend-batch").session(owner).with(csrf())
            .contentType("application/json").content(json.writeValueAsString(staleDrama))).andExpect(status().isConflict());
        Map<String,Object> unversioned=m("operatorId",a,"day",day.toString(),"dramas",Collections.emptyList(),"accounts",
            Collections.singletonList(m("accountId",account,"originalAccountId",account,"total","120")));
        mvc.perform(post("/api/admin/marketing/spend-batch").session(admin).with(csrf())
            .contentType("application/json").content(json.writeValueAsString(unversioned))).andExpect(status().isConflict());
        assertEquals(2600,report(a).at("/summary/spendMinor").asLong());
    }
    @Test void changedPreviousTotalInvalidatesDraftEvenWithoutExplicitCorrection() throws Exception {
        entries.save(batch("120","100","20"),a);
        Map<String,Object> draft=accountPatch(account,"135",12000L,10000L);
        entries.save(correction("120","95",10000,"20"),a);
        mvc.perform(post("/api/admin/marketing/spend-batch").session(admin).with(csrf())
            .contentType("application/json").content(json.writeValueAsString(draft))).andExpect(status().isConflict());
        entries.save(accountPatch(account,"135",12000L,9500L),null);
        assertEquals(4000,report(a).at("/summary/spendMinor").asLong());
    }
    @Test void firstCumulativeEntryRequiresPreviousDayBaselineAndKeepsOwner() {
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->entries.save(batch("120","","15"),a));
        JsonNode result=json.valueToTree(entries.save(batch("120","100","15"),a));assertEquals(2000,result.path("accountSpendMinor").asLong());assertEquals(1500,result.path("dramaSpendMinor").asLong());assertEquals(500,result.path("differenceMinor").asLong());
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_marketing_account_total WHERE operator_id=?",Integer.class,b));
        assertEquals(10000,jdbc.queryForObject("SELECT total_minor FROM nova_marketing_account_total WHERE operator_id=? AND spend_day=?",Long.class,a,day.minusDays(1)));
        assertEquals(2000,json.valueToTree(service.report(q(),MarketingScope.operator(a))).at("/summary/spendMinor").asLong());
    }
    @Test void historicalCumulativeCorrectionRecalculatesNextDayAndRejectsDecreases() {
        entries.save(batch("120","100","20"),a);LocalDate first=day;day=day.plusDays(1);entries.save(batch("150","0","30"),a);
        day=first;entries.save(batch("125","999","25"),a);
        assertEquals(2500,jdbc.queryForObject("SELECT amount_minor FROM nova_marketing_spend WHERE operator_id=? AND spend_day=? AND dimension='ACCOUNT'",Long.class,a,day.plusDays(1)));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->entries.save(batch("151","100","20"),a));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->entries.save(batch("99","100","20"),a));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service.saveSpend(spend(a,"ACCOUNT","1"),MarketingScope.operator(a)));
    }
    @Test void changingSavedAccountIdCarriesHistoryAndKeepsOtherOperatorSeparate() throws Exception {
        entries.save(batch("120","100","20"),a);
        Map<String,Object> otherOwner=batchFor(b,"920","900","20");
        otherOwner.put("dramas",Collections.emptyList());
        entries.save(otherOwner,b);
        LocalDate first=day;
        day=day.plusDays(1);
        entries.save(batch("150","0","30"),a);
        day=first;
        String replacement=account+"-corrected";
        Map<String,Object> rename=batch("125","","25");
        rename.put("accounts",Collections.singletonList(m("accountId",replacement,"originalAccountId",account,"total","125","expectedTotalMinor",12000,"expectedPreviousMinor",10000)));
        String body=json.writeValueAsString(rename);
        mvc.perform(post("/api/admin/marketing/spend-batch").session(owner).with(csrf())
            .contentType("application/json").content(body))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.accountSpendMinor").value(2500))
            .andExpect(jsonPath("$.data.entry.accounts[0].accountId").value(replacement))
            .andExpect(jsonPath("$.data.entry.dramas[0].accountId").value(replacement));
        assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM nova_marketing_account_total WHERE operator_id=? AND account_id=?",Integer.class,a,replacement));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_marketing_spend WHERE operator_id=? AND account_id=?",Integer.class,a,account));
        assertEquals(2500,jdbc.queryForObject("SELECT amount_minor FROM nova_marketing_spend WHERE operator_id=? AND spend_day=? AND dimension='ACCOUNT' AND resource_id=?",Long.class,a,first.plusDays(1),replacement));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM nova_marketing_account_total WHERE operator_id=? AND account_id=?",Integer.class,b,account));
        mvc.perform(post("/api/admin/marketing/spend-batch").session(owner).with(csrf())
            .contentType("application/json").content(body)).andExpect(status().isConflict());
    }
    @Test void changingSavedAccountIdRejectsDestinationWithExistingLedger(){
        entries.save(batch("120","100","20"),a);
        String existing=account+"-existing";
        Map<String,Object> setup=batch("350","300","0");
        setup.put("accounts",Collections.singletonList(m("accountId",existing,"total","350","previousTotal","300")));
        setup.put("dramas",Collections.emptyList());
        entries.save(setup,a);
        Map<String,Object> rename=batch("125","","25");
        rename.put("accounts",Collections.singletonList(m("accountId",existing,"originalAccountId",account,"total","125","expectedTotalMinor",12000,"expectedPreviousMinor",10000)));
        org.springframework.web.server.ResponseStatusException failure=assertThrows(org.springframework.web.server.ResponseStatusException.class,()->entries.save(rename,a));
        assertEquals(org.springframework.http.HttpStatus.CONFLICT,failure.getStatus());
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM nova_marketing_account_total WHERE operator_id=? AND account_id=?",Integer.class,a,account));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM nova_marketing_account_total WHERE operator_id=? AND account_id=?",Integer.class,a,existing));
    }
    @Test void deletingAccountSuggestionPersistsForCurrentOperatorAndKeepsSavedSpend() throws Exception {
        String path="/api/admin/marketing/spend-entry";
        entries.save(batch("120","100","20"),a);
        Map<String,Object> theirs=batchFor(b,"920","900","20");
        theirs.put("dramas",Collections.emptyList());
        entries.save(theirs,b);
        mvc.perform(get(path).session(owner).param("day",day.toString()))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.historyAccounts[0]").value(account));
        mvc.perform(delete(path).session(owner).param("accountId",account))
            .andExpect(status().isForbidden());
        for(int attempt=0;attempt<2;attempt++){
            mvc.perform(delete(path).session(owner).with(csrf()).param("accountId",account).param("operatorId",String.valueOf(b)))
                .andExpect(status().isOk());
        }
        mvc.perform(get(path).session(owner).param("day",day.toString()))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.historyAccounts").isEmpty())
            .andExpect(jsonPath("$.data.accounts[0].accountId").value(account))
            .andExpect(jsonPath("$.data.accounts[0].totalMinor").value(12000));
        mvc.perform(get(path).session(admin).param("operatorId",String.valueOf(b)).param("day",day.toString()))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.historyAccounts[0]").value(account));
        entries.save(batch("125","100","25"),a);
        assertEquals(2500,jdbc.queryForObject("SELECT amount_minor FROM nova_marketing_spend WHERE operator_id=? AND spend_day=? AND dimension='ACCOUNT'",Long.class,a,day));
        assertTrue(((List<?>)entries.entry(Collections.singletonMap("day",day.toString()),a).get("historyAccounts")).isEmpty());
    }
    Map<String,Object> correction(String total,String previous,long expected,String dramaAmount){
        Map<String,Object> v=batch(total,previous,dramaAmount);
        v.put("accounts",Collections.singletonList(m("accountId",account,"total",total,"previousTotal",previous,"correctPrevious",true,"expectedPreviousMinor",expected,"expectedTotalMinor",((List<Map<String,Object>>)v.get("accounts")).get(0).get("expectedTotalMinor"))));return v;
    }
    @Test void missingPreviousDayShowsLatestOlderTotalWithoutChangingTheLedger() throws Exception {
        LocalDate original=day;
        entries.save(batch("120","100","20"),a);
        Map<String,Object> theirs=batchFor(b,"920","900","20");
        theirs.put("dramas",Collections.emptyList());
        entries.save(theirs,b);
        day=original.plusDays(4);
        String path="/api/admin/marketing/spend-entry";
        mvc.perform(get(path).session(owner).param("day",day.toString()).param("operatorId",String.valueOf(b)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.accounts").isEmpty())
            .andExpect(jsonPath("$.data.priorTotals[0].accountId").value(account))
            .andExpect(jsonPath("$.data.priorTotals[0].day").value(original.toString()))
            .andExpect(jsonPath("$.data.priorTotals[0].totalMinor").value(12000));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM nova_marketing_account_total WHERE operator_id=? AND account_id=?",Integer.class,a,account));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->entries.save(batch("160","119","20"),a));
        entries.save(batch("160","120","20"),a);
        mvc.perform(get(path).session(owner).param("day",day.toString()))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.accounts[0].previousMinor").value(12000))
            .andExpect(jsonPath("$.data.priorTotals").isEmpty());
        assertEquals(4000,jdbc.queryForObject("SELECT amount_minor FROM nova_marketing_spend WHERE operator_id=? AND spend_day=? AND dimension='ACCOUNT'",Long.class,a,day));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_marketing_spend WHERE operator_id=? AND spend_day>? AND spend_day<? AND dimension='ACCOUNT'",Integer.class,a,original,day));
    }
    @Test void incorrectInitialBaselineCanBeCorrectedWithoutCreatingBaselineDaySpend() {
        entries.save(batch("396.85","396.85","0"),a);
        JsonNode corrected=json.valueToTree(entries.save(correction("396.85","211.21",39685,"0"),a));
        assertEquals(18564,corrected.path("accountSpendMinor").asLong());assertEquals(0,corrected.path("dramaSpendMinor").asLong());
        assertEquals(21121,jdbc.queryForObject("SELECT total_minor FROM nova_marketing_account_total WHERE operator_id=? AND spend_day=?",Long.class,a,day.minusDays(1)));
        assertTrue(jdbc.queryForObject("SELECT is_baseline FROM nova_marketing_account_total WHERE operator_id=? AND spend_day=?",Boolean.class,a,day.minusDays(1)));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_marketing_spend WHERE operator_id=? AND spend_day=?",Integer.class,a,day.minusDays(1)));
    }
    @Test void correctingActualPreviousTotalRecomputesThreeAdjacentLedgerDays() {
        LocalDate first=day;entries.save(batch("120","100","20"),a);day=first.plusDays(1);entries.save(batch("150","0","30"),a);day=first.plusDays(2);entries.save(batch("180","0","30"),a);
        day=first.plusDays(1);entries.save(correction("155","125",12000,"30"),a);
        for(LocalDate d:Arrays.asList(first,first.plusDays(1),first.plusDays(2)))assertEquals(d.equals(first.plusDays(1))?3000:2500,jdbc.queryForObject("SELECT amount_minor FROM nova_marketing_spend WHERE operator_id=? AND spend_day=? AND dimension='ACCOUNT'",Long.class,a,d));
        assertEquals(2000,jdbc.queryForObject("SELECT amount_minor FROM nova_marketing_spend WHERE operator_id=? AND spend_day=? AND dimension='DRAMA'",Long.class,a,first));
    }
    @Test void baselineCorrectionRejectsStaleOrMissingExpectedValue() throws Exception {
        entries.save(batch("120","100","20"),a);
        mvc.perform(post("/api/admin/marketing/spend-batch").session(owner).with(csrf()).contentType("application/json").content(json.writeValueAsString(correction("120","90",9900,"20")))).andExpect(status().isConflict());
        Map<String,Object> v=correction("120","90",10000,"20");((List<Map<String,Object>>)v.get("accounts")).get(0).remove("expectedPreviousMinor");
        mvc.perform(post("/api/admin/marketing/spend-batch").session(owner).with(csrf()).contentType("application/json").content(json.writeValueAsString(v))).andExpect(status().isConflict());
        assertEquals(10000,jdbc.queryForObject("SELECT total_minor FROM nova_marketing_account_total WHERE operator_id=? AND spend_day=?",Long.class,a,day.minusDays(1)));
    }
    @Test void correctionKeepsSharedAccountIdIsolatedToLoggedInOperator() throws Exception {
        entries.save(batch("120","100","20"),a);Map<String,Object> theirs=batchFor(b,"900","800","0");theirs.put("dramas",Collections.emptyList());entries.save(theirs,b);
        mvc.perform(post("/api/admin/marketing/spend-batch").session(owner).with(csrf()).contentType("application/json").content(json.writeValueAsString(correction("120","90",10000,"20")))).andExpect(status().isOk()).andExpect(jsonPath("$.data.accountSpendMinor").value(3000));
        assertEquals(80000,jdbc.queryForObject("SELECT total_minor FROM nova_marketing_account_total WHERE operator_id=? AND spend_day=?",Long.class,b,day.minusDays(1)));
    }
    @Test void correctionStillRejectsNegativeExcessPrecisionAndInconsistentPreviousTotal() {
        entries.save(batch("120","100","20"),a);
        for(String previous:Arrays.asList("-1","1.001","121"))assertThrows(org.springframework.web.server.ResponseStatusException.class,()->entries.save(correction("120",previous,10000,"20"),a));
    }
    @Test void actualPreviousDayCannotBeCorrectedWithoutItsOwnPredecessor() {
        entries.save(batch("120","100","20"),a);LocalDate first=day;day=day.plusDays(1);entries.save(batch("150","0","30"),a);
        jdbc.update("DELETE FROM nova_marketing_account_total WHERE operator_id=? AND spend_day=?",a,first.minusDays(1));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->entries.save(correction("150","110",12000,"30"),a));
    }
    @Test void baselineCorrectionCannotCrossAnEarlierKnownCumulativeValue() {
        entries.save(batch("120","100","20"),a);
        jdbc.update("INSERT INTO nova_marketing_account_total(operator_id,account_id,spend_day,currency,total_minor,is_baseline,updated_at) VALUES (?,?,?,'USD',9500,TRUE,UTC_TIMESTAMP(3))",a,account,day.minusDays(2));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->entries.save(correction("120","90",10000,"20"),a));
    }
    @Test void rejectedCorrectionRollsBackBaselineAndAllLedgerUpdatesTogether() {
        LocalDate first=day;entries.save(batch("120","100","20"),a);day=day.plusDays(1);entries.save(batch("150","0","30"),a);day=first;
        org.springframework.transaction.support.TransactionTemplate tx=new org.springframework.transaction.support.TransactionTemplate(transactionManager);
        tx.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_NESTED);
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->tx.execute(status->entries.save(correction("151","90",10000,"20"),a)));
        assertEquals(10000,jdbc.queryForObject("SELECT total_minor FROM nova_marketing_account_total WHERE operator_id=? AND spend_day=?",Long.class,a,day.minusDays(1)));
        assertEquals(12000,jdbc.queryForObject("SELECT total_minor FROM nova_marketing_account_total WHERE operator_id=? AND spend_day=?",Long.class,a,day));
        assertEquals(2000,jdbc.queryForObject("SELECT amount_minor FROM nova_marketing_spend WHERE operator_id=? AND spend_day=? AND dimension='ACCOUNT'",Long.class,a,day));
        assertEquals(3000,jdbc.queryForObject("SELECT amount_minor FROM nova_marketing_spend WHERE operator_id=? AND spend_day=? AND dimension='ACCOUNT'",Long.class,a,day.plusDays(1)));
    }
    @Test void batchEndpointsEnforceCsrfScopeAndDramaOwnership() throws Exception {
        String body=json.writeValueAsString(batch("120","100","20"));
        mvc.perform(post("/api/admin/marketing/spend-batch").session(owner).contentType("application/json").content(body)).andExpect(status().isForbidden());
        mvc.perform(post("/api/admin/marketing/spend-batch").with(csrf()).contentType("application/json").content(body)).andExpect(status().isForbidden());
        mvc.perform(post("/api/admin/marketing/spend-batch").session(owner).with(csrf()).contentType("application/json").content(body)).andExpect(status().isOk()).andExpect(jsonPath("$.data.accountSpendMinor").value(2000));
        mvc.perform(get("/api/admin/marketing/spend-entry").session(owner).param("operatorId",String.valueOf(b)).param("day",day.toString())).andExpect(status().isOk()).andExpect(jsonPath("$.data.operatorId").value(a));
        Map<String,Object> invalid=batch("120","100","20");invalid.put("dramas",Collections.singletonList(m("dramaId",other,"amount","20")));
        mvc.perform(post("/api/admin/marketing/spend-batch").session(owner).with(csrf()).contentType("application/json").content(json.writeValueAsString(invalid))).andExpect(status().isForbidden());
    }
    @Test void batchRejectsDuplicatesPrecisionAndFutureDates() {
        Map<String,Object> v=batch("1.001","0","0");assertThrows(org.springframework.web.server.ResponseStatusException.class,()->entries.save(v,a));
        v.put("accounts",Arrays.asList(m("accountId",account,"total","10","previousTotal","0"),m("accountId",account,"total","10","previousTotal","0")));assertThrows(org.springframework.web.server.ResponseStatusException.class,()->entries.save(v,a));
        v.put("day",AdminTime.today().toString());assertThrows(org.springframework.web.server.ResponseStatusException.class,()->entries.save(v,a));
    }
    @Test void reportFreshnessDistinguishesUnrecordedAndExplicitZeroSpend() {
        JsonNode before=json.valueToTree(service.report(q(),MarketingScope.operator(a)));assertEquals(1,before.at("/freshness/missingSpendBatches").asInt());assertFalse(before.at("/items/0/spendRecorded").asBoolean());
        service.saveSpend(spend(a,"ACCOUNT","0"),MarketingScope.operator(a));JsonNode after=json.valueToTree(service.report(q(),MarketingScope.operator(a)));assertEquals(0,after.at("/freshness/missingSpendBatches").asInt());assertTrue(after.at("/items/0/spendRecorded").asBoolean());assertFalse(after.at("/freshness/lastSpendUpdatedAt").asText().isEmpty());assertTrue(after.has("generatedAt"));
    }
    @Test void comparisonUsesFullRangeWeightedRoiAndOwnerIsolation() {
        service.saveSpend(spend(a,"ACCOUNT","10"),MarketingScope.operator(a));pay(user,500,0,"stripe","USD");LocalDate first=day;day=day.plusDays(1);service.saveSpend(spend(a,"ACCOUNT","90"),MarketingScope.operator(a));
        String second=customer(linkA,AdminTime.utcStart(day).plusHours(1));pay(second,1500,0,"stripe","USD");Map<String,String> query=q();query.put("from",first.toString());query.put("size","1");
        JsonNode report=json.valueToTree(service.report(query,MarketingScope.operator(a)));assertEquals(1,report.path("items").size());assertEquals(1,report.path("comparison").size());assertEquals(10000,report.at("/comparison/0/spendMinor").asLong());assertEquals(.2,report.at("/comparison/0/firstRoi").asDouble(),.00001);assertFalse(report.toString().contains(foreign));
    }
    @Test void acquisitionAndOrderViewsReconcileWithDetailAndRenewalRounds() {
        service.saveSpend(spend(a,"ACCOUNT","10"),MarketingScope.operator(a));
        String first=pay(user,500,2,"stripe","USD");
        String sid=retentionSub(user,first,"live","active",false,false);
        addRenewal(user,sid,600,3);
        addRenewal(user,sid,1200,365);
        pay(user,100,-1,"stripe","USD");
        pay(foreign,500,2,"stripe","USD");
        Map<String,String> query=q();
        query.put("batchBasis","ACQUISITION");
        JsonNode row=json.valueToTree(service.heatmap(query,MarketingScope.ADMIN)).at("/items/0");
        assertEquals(1100,row.at("/cells/1/revenueMinor").asInt());
        assertEquals(3,row.get("paybackDay").asInt());
        assertFalse(row.has("missingSpendMinor"));
        assertEquals(1,row.get("paidOrders").asInt());
        assertEquals(1100,json.valueToTree(service.renewalInsights(query)).at("/summary/revenueMinor").asInt());
        assertEquals(1,json.valueToTree(service.paymentCustomers(query,MarketingScope.ADMIN)).get("paidOrders").asInt());
        query.put("dayFrom","1");query.put("dayTo","3");query.put("receiptType","ALL");
        JsonNode detail=json.valueToTree(service.payments(query,MarketingScope.ADMIN));
        assertEquals(500,detail.at("/summary/initialMinor").asInt());
        assertEquals(600,detail.at("/summary/renewalMinor").asInt());
        assertEquals(1100,detail.at("/summary/revenueMinor").asInt());
        query.put("batchBasis","ORDER");
        query.put("from",day.plusDays(2).toString());query.put("to",day.plusDays(2).toString());
        row=json.valueToTree(service.heatmap(query,MarketingScope.ADMIN)).at("/items/0");
        assertEquals(500,row.at("/cells/0/revenueMinor").asInt());
        assertFalse(row.has("missingSpendMinor"));
        assertFalse(row.get("spendRecorded").asBoolean());
        assertFalse(row.has("paybackDay"));
        assertEquals(2300,json.valueToTree(service.renewalInsights(query)).at("/summary/revenueMinor").asInt());
        query.put("dayFrom","0");query.put("dayTo","0");
        assertEquals(500,json.valueToTree(service.payments(query,MarketingScope.ADMIN)).at("/summary/revenueMinor").asInt());
        jdbc.update("UPDATE nova_marketing_cohort SET account_id='' WHERE subject=?",user);
        assertEquals(row,json.valueToTree(service.heatmap(query,MarketingScope.ADMIN)).at("/items/0"));
        assertFalse(row.has("unassignedMinor"));
        query.put("batchBasis","INVALID");
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service.heatmap(query,MarketingScope.ADMIN));
    }
    @Test void heatmapUsesDailySpendWithoutMatchingOrDuplicatingReceiptsByAdAccount() {
        service.saveSpend(spend(a,"ACCOUNT","10"),MarketingScope.operator(a));
        Map<String,Object> another=spend(a,"ACCOUNT","20");
        another.put("accountId",account+"-other");
        service.saveSpend(another,MarketingScope.operator(a));
        pay(user,1500,0,"stripe","USD");
        String second=customer(linkA,AdminTime.utcStart(day).plusMinutes(10));
        pay(second,1750,0,"stripe","USD");
        pay(foreign,900,0,"stripe","USD");
        jdbc.update("UPDATE nova_marketing_cohort SET account_id='' WHERE subject=?",user);
        jdbc.update("UPDATE nova_marketing_cohort SET account_id=? WHERE subject=?",account+"-absent",second);
        jdbc.update("UPDATE nova_ad_link SET account='' WHERE id=?",linkA);
        for(String basis:Arrays.asList("ORDER","ACQUISITION","PAID")){
            Map<String,String> query=q();
            query.put("batchBasis",basis);
            JsonNode row=json.valueToTree(service.heatmap(query,MarketingScope.ADMIN)).at("/items/0");
            assertEquals(3000,row.get("spendMinor").asLong());
            assertEquals(3250,row.at("/cells/0/revenueMinor").asLong());
            assertEquals(0,row.get("paybackDay").asInt());
            assertEquals(2,row.get("paidOrders").asInt());
            assertFalse(row.has("unassignedMinor")||row.has("missingSpendMinor"));
            query.put("dayFrom","0");query.put("dayTo","0");query.put("receiptType","ALL");
            JsonNode detail=json.valueToTree(service.payments(query,MarketingScope.ADMIN));
            assertEquals(3250,detail.at("/summary/revenueMinor").asLong());
            assertEquals(2,detail.path("items").size());
            for(JsonNode receipt:detail.path("items"))assertFalse(receipt.has("account_id"));
        }
    }
    @Test void heatmapSplitsDay21And22WithoutGapsOrOverlaps(){
        day=AdminTime.today().minusDays(40);
        service.saveSpend(spend(a,"ACCOUNT","100"),MarketingScope.operator(a));
        service.saveSpend(spend(a,"DRAMA","30"),MarketingScope.operator(a));
        String first=pay(user,500,0,"stripe","USD");
        String sub=retentionSub(user,first,"live","active",false,false);
        for(int age:new int[]{14,15,21,22,30,31})addRenewal(user,sub,age*100,age);
        JsonNode result=json.valueToTree(service.heatmap(q(),MarketingScope.ADMIN));
        int next=0;
        for(JsonNode w:result.path("windows")){
            assertEquals(next,w.get("from").asInt());
            next=w.get("to").asInt()+1;
        }
        assertEquals(365,next);
        assertEquals(10,result.path("windows").size());
        assertEquals(10000,result.at("/items/0/spendMinor").asLong());
        assertEquals(1400,result.at("/items/0/cells/3/revenueMinor").asLong());
        assertEquals(3600,result.at("/items/0/cells/4/revenueMinor").asLong());
        assertEquals(5200,result.at("/items/0/cells/5/revenueMinor").asLong());
        assertEquals(3100,result.at("/items/0/cells/6/revenueMinor").asLong());
        for(int i:new int[]{4,5}){
            JsonNode cell=result.at("/items/0/cells/"+i);
            Map<String,String> query=q();
            query.put("dayFrom",cell.path("from").asText());
            query.put("dayTo",cell.path("to").asText());
            JsonNode detail=json.valueToTree(service.payments(query,MarketingScope.ADMIN));
            assertEquals(2,detail.path("total").asInt());
            assertEquals(cell.path("revenueMinor").asLong(),detail.at("/summary/revenueMinor").asLong());
        }
    }
    @Test void heatmapUsesRealPaymentsAndPreservesFutureAndPendingWindows() {
        day=AdminTime.today().minusDays(2);jdbc.update("UPDATE nova_marketing_cohort SET cohort_day=? WHERE subject=?",day,user);service.saveSpend(spend(a,"ACCOUNT","10"),MarketingScope.operator(a));
        String first=pay(user,500,0,"stripe","USD");
        LocalDateTime firstPaidAt=AdminTime.utcStart(day).plusHours(2);
        jdbc.update("UPDATE nova_payment_order SET paid_at=? WHERE id=?",firstPaidAt,first);
        String later=pay(user,900,1,"stripe","USD");
        String previous=pay(user,200,-1,"stripe","USD");
        String renewal=addRenewal(user,retentionSub(user,first,"live","active",false,false),700,1);
        addRenewal(user,retentionSub(user,later,"live","active",false,false),800,2);
        addRenewal(user,retentionSub(user,previous,"live","active",false,false),600,0);
        pay(user,9999,0,"mock","USD");
        JsonNode result=json.valueToTree(service.heatmap(q(),MarketingScope.operator(a)));assertEquals(500,result.at("/items/0/cells/0/revenueMinor").asLong());assertEquals(0,result.at("/items/0/cells/1/revenueMinor").asLong());
        assertEquals(700,json.valueToTree(service.heatmap(q(),MarketingScope.ADMIN)).at("/items/0/cells/1/revenueMinor").asLong());assertFalse(result.at("/items/0/cells/1/mature").asBoolean());assertTrue(result.at("/items/0/cells/2/future").asBoolean());assertTrue(result.at("/items/0/cells/2/revenueMinor").isMissingNode()||result.at("/items/0/cells/2/revenueMinor").isNull());assertFalse(result.toString().contains("retainedCustomers"));
        assertEquals(500,json.valueToTree(service.returns(q(),MarketingScope.operator(a))).path("return365Minor").asLong());
        assertEquals(500,json.valueToTree(service.report(q(),MarketingScope.operator(a))).at("/summary/return365Minor").asLong());
        JsonNode payments=json.valueToTree(service.payments(q(),MarketingScope.ADMIN)).path("items");
        assertEquals(2,payments.size());assertEquals(renewal,payments.at("/0/id").asText());assertEquals(first,payments.at("/1/id").asText());
        Map<String,String> window=q();
        window.put("dayFrom","1");window.put("dayTo","3");
        JsonNode detail=json.valueToTree(service.payments(window,MarketingScope.ADMIN));
        assertEquals(1,detail.path("total").asInt());
        assertEquals(1,detail.at("/summary/customers").asInt());
        assertEquals(700,detail.at("/summary/revenueMinor").asLong());
        assertEquals(renewal,detail.at("/items/0/id").asText());
        assertEquals("RENEWAL",detail.at("/items/0/charge_type").asText());
        assertEquals(firstPaidAt.toInstant(ZoneOffset.UTC).toString(),detail.at("/items/0/first_paid_at").asText());
        assertEquals("",detail.at("/items/0/email").asText(""));
        assertFalse(payments.at("/0").has("email"));
        jdbc.update("UPDATE nova_user SET email=? WHERE subject=?","account@example.com",user);
        assertEquals("account@example.com",json.valueToTree(service.payments(window,MarketingScope.ADMIN)).at("/items/0/email").asText());
        window.put("dayFrom","0");window.put("dayTo","0");
        assertEquals(0,json.valueToTree(service.payments(window,MarketingScope.ADMIN)).path("total").asInt());
        window.put("dayTo","365");
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service.payments(window,MarketingScope.ADMIN));
        Map<String,String> forged=q();forged.put("operatorId",String.valueOf(b));assertEquals(result.path("items"),json.valueToTree(service.heatmap(forged,MarketingScope.operator(a))).path("items"));
    }

    @Test void heatmapPaymentCountsAndCustomerDetailsIncludeOnlyPaidOriginalOrders() throws Exception {
        String first=pay(user,500,0,"stripe","USD");
        String another=pay(user,900,0,"stripe","USD");
        jdbc.update("UPDATE nova_payment_order SET paid_at=DATE_ADD(paid_at,INTERVAL 1 HOUR) WHERE id=?",another);
        String subscription=retentionSub(user,first,"live","canceled",false,true);
        addRenewal(user,subscription,700,2);
        String mislabelled=addRenewal(user,subscription,300,0);
        jdbc.update("UPDATE nova_payment_order SET charge_type='INITIAL' WHERE id=?",mislabelled);
        String second=customer(linkA,AdminTime.utcStart(day).plusMinutes(2));
        pay(second,600,0,"stripe","USD");
        pay(foreign,1200,0,"stripe","USD");
        pay(customer(linkA,AdminTime.utcStart(day)),1000,0,"mock","USD");
        pay(customer(linkA,AdminTime.utcStart(day)),1000,0,"stripe","EUR");
        jdbc.update("UPDATE nova_user SET email=? WHERE subject=?","customer@example.com",user);

        Map<String,String> query=q();
        JsonNode row=json.valueToTree(service.heatmap(query,MarketingScope.ADMIN)).at("/items/0");
        assertEquals(2,row.path("paidCustomers").asInt());
        assertEquals(3,row.path("paidOrders").asInt());
        assertEquals(700,row.at("/cells/1/revenueMinor").asLong());
        JsonNode operatorRow=json.valueToTree(service.heatmap(query,MarketingScope.operator(a))).at("/items/0");
        assertFalse(operatorRow.has("paidCustomers"));
        assertFalse(operatorRow.has("paidOrders"));
        query.put("size","1");
        JsonNode firstPage=json.valueToTree(service.paymentCustomers(query,MarketingScope.ADMIN));
        assertEquals(2,firstPage.path("total").asInt());
        assertEquals(3,firstPage.path("paidOrders").asInt());
        assertEquals(1,firstPage.path("items").size());
        assertEquals(user,firstPage.at("/items/0/subject").asText());
        assertEquals(2,firstPage.at("/items/0/orders").asInt());
        assertEquals(1400,firstPage.at("/items/0/revenueMinor").asLong());
        assertEquals("customer@example.com",firstPage.at("/items/0/email").asText());
        query.put("page","3");
        JsonNode lastPage=json.valueToTree(service.paymentCustomers(query,MarketingScope.ADMIN));
        assertEquals(2,lastPage.path("page").asInt());
        assertEquals(second,lastPage.at("/items/0/subject").asText());
        mvc.perform(get("/api/admin/marketing/payment-customers").session(owner).param("from",day.toString()).param("to",day.toString()))
            .andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/marketing/payment-customers").session(admin).param("from",day.toString()).param("to",day.plusDays(1).toString()))
            .andExpect(status().isBadRequest());
    }

    private String addRenewal(String subject,String subscription,int amount,int days) {
        String order=pay(subject,amount,days,"stripe","USD");
        jdbc.update("UPDATE nova_payment_order SET charge_type='RENEWAL' WHERE id=?",order);
        jdbc.update("INSERT INTO nova_stripe_invoice(id,subscription_id,order_id,billing_reason,period_end,created_at) VALUES (?,?,?,'subscription_cycle',UTC_TIMESTAMP(3),UTC_TIMESTAMP(3))",uuid(),subscription,order);
        return order;
    }
    @Test void adminRenewalRoundsArePerSubscriptionAndCustomersAreDistinct() {
        String first=pay(user,500,0,"stripe","USD"),second=pay(user,600,1,"stripe","USD"),sid1="sub_"+uuid(),sid2="sub_"+uuid();
        for(String[] values:Arrays.asList(new String[]{sid1,first},new String[]{sid2,second}))jdbc.update("INSERT INTO nova_stripe_subscription(id,order_id,subject,customer_id,environment,status,period_end,cancel_at_period_end,updated_at) VALUES (?,?,?,'customer','live','active',DATE_ADD(UTC_TIMESTAMP(),INTERVAL 30 DAY),FALSE,UTC_TIMESTAMP(3))",values[0],values[1],user);
        String renewal1=pay(user,700,3,"stripe","USD"),renewal2=pay(user,800,8,"stripe","USD");int n=0;
        for(String order:Arrays.asList(renewal1,renewal2)){jdbc.update("UPDATE nova_payment_order SET charge_type='RENEWAL' WHERE id=?",order);jdbc.update("INSERT INTO nova_stripe_invoice(id,subscription_id,order_id,billing_reason,period_end,created_at) VALUES (?,?,?,'subscription_cycle',UTC_TIMESTAMP(3),UTC_TIMESTAMP(3))",uuid(),n++==0?sid1:sid2,order);}
        JsonNode result=json.valueToTree(service.renewalInsights(q()));assertEquals(2,result.at("/summary/subscriptions").asLong());assertEquals(1,result.at("/summary/customers").asLong());assertEquals(1,result.at("/summary/retainedCustomers").asLong());assertEquals(2600,result.at("/summary/revenueMinor").asLong());assertEquals(2,result.at("/rounds/0/subscriptions").asInt());assertEquals(1,result.at("/rounds/1/round").asInt());assertEquals(2,result.at("/rounds/1/subscriptions").asInt());assertEquals(2,result.path("rounds").size());
    }
    String retentionSub(String subject,String order,String environment,String status,boolean canceled,boolean expired){
        String id="sub_"+uuid();jdbc.update("INSERT INTO nova_stripe_subscription(id,order_id,subject,customer_id,environment,status,period_end,cancel_at_period_end,updated_at) VALUES (?,?,?,'retention-fixture',?,?,?, ?,UTC_TIMESTAMP(3))",id,order,subject,environment,status,AdminTime.utcStart(AdminTime.today().plusDays(expired?-1:30)),canceled);return id;
    }
    @Test void paidTrialingCustomersAreRetainedAcrossAdminViewsAndDeduplicated() {
        String paid=pay(user,500,0,"stripe","USD");retentionSub(user,paid,"live","trialing",false,false);retentionSub(user,paid,"live","active",false,false);
        String foreignPaid=pay(foreign,500,0,"stripe","USD");retentionSub(foreign,foreignPaid,"live","trialing",false,false);
        Map<String,String> query=q();JsonNode report=json.valueToTree(service.report(query,MarketingScope.ADMIN));assertEquals(1,report.at("/summary/retainedCustomers").asLong());assertEquals(1,report.at("/items/0/retainedCustomers").asLong());
        assertEquals(1,json.valueToTree(service.returns(query,MarketingScope.ADMIN)).path("retainedCustomers").asLong());
        assertEquals(1,json.valueToTree(service.renewalInsights(query)).at("/summary/retainedCustomers").asLong());
        assertFalse(json.valueToTree(service.report(query,MarketingScope.operator(a))).path("summary").has("retainedCustomers"));
        query.remove("operatorId");assertEquals(2,json.valueToTree(service.report(query,MarketingScope.ADMIN)).at("/summary/retainedCustomers").asLong());
    }
    @Test void trialingRetentionStillRequiresRealPaymentLiveEnvironmentAndNotCanceled() {
        String paid=pay(user,500,0,"stripe","USD");retentionSub(user,paid,"live","trialing",true,false);retentionSub(user,paid,"live","active",false,true);retentionSub(user,paid,"test","trialing",false,false);
        for(String status:Arrays.asList("canceled","past_due","unpaid","paused","incomplete","incomplete_expired"))retentionSub(user,paid,"live",status,false,false);
        String unpaid=customer(linkA,AdminTime.utcStart(day).plusHours(1));String mock=pay(unpaid,500,0,"mock","USD");retentionSub(unpaid,mock,"live","trialing",false,false);
        for(JsonNode view:Arrays.asList(json.valueToTree(service.report(q(),MarketingScope.ADMIN)).path("summary"),json.valueToTree(service.returns(q(),MarketingScope.ADMIN)),json.valueToTree(service.renewalInsights(q())).path("summary")))assertEquals(0,view.path("retainedCustomers").asLong());
        retentionSub(user,paid,"live","trialing",false,false);assertEquals(1,json.valueToTree(service.report(q(),MarketingScope.ADMIN)).at("/summary/retainedCustomers").asLong());
    }
    @Test void paidTrialingRetentionDoesNotExpireBeforeStripeBillingClockAcrossAllViews() {
        String paid=pay(user,500,0,"stripe","USD");
        String sid=retentionSub(user,paid,"live","trialing",false,true);
        Object paidEnd=jdbc.queryForObject("SELECT period_end FROM nova_stripe_subscription WHERE id=?",Object.class,sid);
        for(boolean missingPaidEnd:Arrays.asList(false,true)) {
            if(missingPaidEnd)jdbc.update("UPDATE nova_stripe_subscription SET period_end=NULL WHERE id=?",sid);
            retentionSub(user,paid,"live","trialing",false,true);
            for(JsonNode view:Arrays.asList(json.valueToTree(service.report(q(),MarketingScope.ADMIN)).path("summary"),json.valueToTree(service.returns(q(),MarketingScope.ADMIN)),json.valueToTree(service.renewalInsights(q())).path("summary")))assertEquals(1,view.path("retainedCustomers").asLong());
            assertEquals(missingPaidEnd?null:paidEnd,jdbc.queryForObject("SELECT period_end FROM nova_stripe_subscription WHERE id=?",Object.class,sid));
        }
        jdbc.update("UPDATE nova_stripe_subscription SET cancel_at_period_end=TRUE WHERE subject=?",user);
        assertEquals(0,json.valueToTree(service.report(q(),MarketingScope.ADMIN)).at("/summary/retainedCustomers").asLong());
        jdbc.update("UPDATE nova_stripe_subscription SET cancel_at_period_end=FALSE,status='past_due' WHERE subject=?",user);
        assertEquals(0,json.valueToTree(service.report(q(),MarketingScope.ADMIN)).at("/summary/retainedCustomers").asLong());
        assertEquals("PAID",jdbc.queryForObject("SELECT status FROM nova_payment_order WHERE id=?",String.class,paid));
    }
    @Test void newInsightsAndColumnSelectionRespectServerPermissions() throws Exception {
        mvc.perform(get("/api/admin/marketing/renewal-insights").session(owner)).andExpect(status().isForbidden()).andExpect(jsonPath("$.msg").value("该指标为管理员后台专属数据，您无查看权限"));
        mvc.perform(get("/api/admin/marketing/export").session(owner).param("columns","day,totalRoi")).andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/marketing/heatmap")).andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/marketing/heatmap").session(owner).param("from",day.toString()).param("to",day.toString())).andExpect(status().isOk());
        Map<String,String> query=q();query.put("columns","day,firstRoi");String csv=service.export(query,MarketingScope.operator(a));assertTrue(csv.startsWith("\uFEFF\"day\",\"firstRoi\""));assertFalse(csv.contains("retainedCustomers"));query.put("columns","unknown");assertThrows(org.springframework.web.server.ResponseStatusException.class,()->service.export(query,MarketingScope.ADMIN));
    }
    @Test void monthDefaultsOverviewAndMonthEndRespectOwnerScope() {
        day=AdminTime.today().minusDays(1);service.saveSpend(spend(a,"DRAMA","10"),MarketingScope.operator(a));service.saveSpend(spend(a,"ACCOUNT","999"),MarketingScope.operator(a));
        Map<String,Object> foreignSpend=spend(b,"DRAMA","90");foreignSpend.put("dramaId",other);service.saveSpend(foreignSpend,MarketingScope.operator(b));
        Map<String,Object> opts=service.options(a);assertEquals(AdminTime.today().withDayOfMonth(AdminTime.today().lengthOfMonth()).toString(),opts.get("defaultTo"));
        JsonNode r=json.valueToTree(service.report(Collections.emptyMap(),MarketingScope.operator(a)));assertEquals("OPERATOR",r.path("dimension").asText());assertEquals(99900,r.at("/overview/totalSpendMinor").asLong());assertFalse(r.toString().contains("totalRoi"));
    }

}
