package com.shortdrama;
import com.shortdrama.utils.TrafficValues;

import com.shortdrama.service.*;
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
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 本地 MySQL 回滚验证：跨链接去重、多像素隔离、支付日期、币种、投手、分页和权限；不发送广告事件。 */
@SpringBootTest(properties={"app.job-recovery-enabled=false","app.google-client-id=","app.google-client-secret=","app.billing.mode=mock","app.billing.mock-conversions-enabled=false","app.traffic.queue-enabled=false","app.traffic.delivery-enabled=false"})
@AutoConfigureMockMvc
@Transactional
class TrafficAnalyticsIntegrationTest {
    @Autowired TrafficAnalyticsService analytics;
    @Autowired TrafficService traffic;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;
    @Autowired com.shortdrama.config.BillingProperties billingProperties;
    @Autowired AdminUserService users;
    String operator,visitor,v1,v2,event,subject;
    long product,l1,l2;
    LocalDate date=LocalDate.of(2025,2,15);
    Map<String,String> filter;
    String uuid(){return TrafficValues.uuid();}
    long n(Map<String,Object> r,String key){return ((Number)r.get(key)).longValue();}
    @SuppressWarnings("unchecked") Map<String,Object> summary(Map<String,Object> r){return (Map<String,Object>)r.get("summary");}
    @SuppressWarnings("unchecked") List<Map<String,Object>> items(Map<String,Object> r){return (List<Map<String,Object>>)r.get("items");}
    @BeforeEach void setup(){
        operator="投手-"+uuid();visitor=uuid();subject="analytics-"+uuid();
        jdbc.update("INSERT INTO nova_ad_product(name,enabled) VALUES (?,TRUE)",operator);
        product=jdbc.queryForObject("SELECT id FROM nova_ad_product WHERE name=?",Long.class,operator);
        l1=link("甲");l2=link("乙");v1=visit(l1);v2=visit(l2);event=uuid();
        jdbc.update("INSERT INTO nova_ad_event(id,dedupe_key,event_name,visit_id,link_id,mode,created_at) VALUES (?,?,'ViewContent',?,?,'live',?)",event,uuid(),v1,l1,date.atTime(12,0));
        filter=new HashMap<>();filter.put("from",date.toString());filter.put("to",date.toString());filter.put("operator",operator);
    }
    long link(String suffix){String name=operator+suffix;jdbc.update("INSERT INTO nova_ad_link(traffic_id,name,platform,operator_name,account,product_id,drama_id,created_at) VALUES (?,?,'facebook',?,'account',?,1,?)","t"+uuid(),name,operator,product,date.atStartOfDay());return jdbc.queryForObject("SELECT id FROM nova_ad_link WHERE name=?",Long.class,name);}
    String visit(long link){String id=uuid();jdbc.update("INSERT INTO nova_ad_visit(id,visitor_id,link_id,params,source_url,ip,ua,created_at) VALUES (?,?,?,?,'https://example.test/','','',?)",id,visitor,link,"{\"campaign_id\":\"c1\",\"campaign_name\":\"Campaign one\",\"adset_id\":\"s1\",\"ad_id\":\"a1\"}",date.atTime(11,0));return id;}
    // Fixture inputs describe the reporting calendar; DATETIME storage remains UTC.
    String order(String mode,String currency,String status,LocalDateTime created,LocalDateTime paid){created=created.plusHours(7);if(paid!=null)paid=paid.plusHours(7);String id=uuid();jdbc.update("INSERT INTO nova_payment_order(id,subject,request_key,product_id,title,kind,price_minor,currency,coins,duration_hours,mode,status,created_at,expires_at,paid_at) VALUES (?,?,?,'analytics-test','套餐','COINS',500,?,500,0,?,?,?,?,?)",id,subject,uuid(),currency,mode,status,created,created.plusHours(1),paid);jdbc.update("INSERT INTO nova_ad_order(order_id,visit_id,created_at) VALUES (?,?,?)",id,v1,created);return id;}
    private void spend(long owner,int drama,LocalDate day,long amount) {
        jdbc.update("INSERT INTO nova_marketing_spend(operator_id,spend_day,dimension,resource_id,drama_id,currency,amount_minor,updated_at)"+
            " VALUES (?,?,'DRAMA',?,?,'USD',?,UTC_TIMESTAMP(3))",owner,day,String.valueOf(drama),drama,amount);
    }
    @Test void linkAgeUsesEachCreationInstantAndInclusiveReportEndInUtcMinusSeven() {
        LocalDateTime start=date.atTime(7,0);
        jdbc.update("UPDATE nova_ad_link SET created_at=? WHERE id=?",start.minusDays(2),l1);
        jdbc.update("UPDATE nova_ad_link SET created_at=? WHERE id=?",start.minusDays(2).minusSeconds(1),l2);
        filter.put("from",date.minusDays(10).toString());
        for(Map<String,Object> row:items(analytics.groups(filter))) {
            if(row.get("dimensionId").equals(String.valueOf(l1))) {
                assertEquals(2,n(row,"newDramaDays"));assertEquals(date.minusDays(2).toString(),row.get("linkCreatedDay"));
            } else assertFalse(row.containsKey("newDramaDays"));
        }
        filter.put("linkId",String.valueOf(l1));
        for(int age:new int[]{0,1,2,3,-1}) {
            jdbc.update("UPDATE nova_ad_link SET created_at=? WHERE id=?",start.minusDays(age),l1);
            assertEquals(age>=0&&age<=2?Long.valueOf(age):null,items(analytics.groups(filter)).get(0).get("newDramaDays"));
        }
        filter.put("to",date.plusDays(1).toString());
        assertEquals(0,n(items(analytics.groups(filter)).get(0),"newDramaDays"));
        filter.put("dimension","account");
        Map<String,Object> other=items(analytics.groups(filter)).get(0);
        assertFalse(other.containsKey("newDramaDays"));assertFalse(other.containsKey("dramaRoi"));
    }
    @Test void dramaRoiMatchesSpendOncePerOwnerDayAcrossAllLinksBeforePagination() {
        int drama=1974501;
        long a=901001,b=901002;
        jdbc.update("UPDATE nova_ad_link SET drama_id=?,operator_id=IF(id=?, ?, ?) WHERE id IN (?,?)",drama,l1,a,b,l1,l2);
        LocalDateTime t=date.atTime(12,0);
        order("stripe","USD","PAID",t.minusDays(1),t);
        String other=order("stripe","USD","PAID",t,t);
        jdbc.update("UPDATE nova_ad_order SET visit_id=? WHERE order_id=?",v2,other);
        String renewal=order("stripe","USD","PAID",t,t);
        jdbc.update("UPDATE nova_payment_order SET charge_type='RENEWAL' WHERE id=?",renewal);
        order("stripe_test","USD","PAID",t,t);order("mock","USD","PAID",t,t);order("stripe","EUR","PAID",t,t);
        order("stripe","USD","PAID",t,t.plusDays(1));
        spend(a,drama+1,date,100000);spend(a,drama,date.minusDays(1),100000);
        filter.put("dimension","link");filter.put("size","1");filter.put("linkId",String.valueOf(l1));
        assertEquals("MISSING",items(analytics.groups(filter)).get(0).get("dramaRoiState"));
        spend(a,drama,date,2000);
        Map<String,Object> partial=items(analytics.groups(filter)).get(0);
        assertEquals("PARTIAL",partial.get("dramaRoiState"));
        assertEquals(500,n(partial,"dramaRevenueMinor"));assertEquals(2000,n(partial,"dramaSpendMinor"));
        spend(b,drama,date,500);
        Map<String,Object> all=items(analytics.groups(filter)).get(0);
        assertEquals(1000,n(all,"dramaRevenueMinor"));assertEquals(2500,n(all,"dramaSpendMinor"));
        assertEquals("0.4000",all.get("dramaRoi").toString());assertEquals("CHECKED",all.get("dramaRoiState"));
        filter.remove("linkId");filter.put("page","999");
        assertEquals(all.get("dramaRoi"),items(analytics.groups(filter)).get(0).get("dramaRoi"));
        filter.put("dimension","drama");
        Map<String,Object> combined=items(analytics.groups(filter)).get(0);
        assertEquals(all.get("dramaRoi"),combined.get("dramaRoi"));assertFalse(combined.containsKey("newDramaDays"));
        filter.put("operatorId",String.valueOf(a));
        assertEquals("0.2500",items(analytics.groups(filter)).get(0).get("dramaRoi").toString());
        filter.put("currency","EUR");
        assertNull(items(analytics.groups(filter)).get(0).get("dramaRoi"));
    }
    @Test void todaysDramaRoiWaitsForClosedDayAndNeverBorrowsAccountSpend() {
        LocalDate today=com.shortdrama.utils.AdminTime.today();
        filter.put("from",today.toString());filter.put("to",today.toString());
        filter.put("linkId",String.valueOf(l1));
        jdbc.update("UPDATE nova_ad_visit SET created_at=? WHERE id=?",today.atTime(7,0),v1);
        jdbc.update("UPDATE nova_ad_link SET operator_id=901004,drama_id=1974503 WHERE id=?",l1);
        spend(901004,1974503,today,1500);
        Map<String,Object> pending=items(analytics.groups(filter)).get(0);
        assertEquals("TODAY",pending.get("dramaRoiState"));assertNull(pending.get("dramaRoi"));
        filter.put("from",date.toString());filter.put("to",date.toString());
        jdbc.update("INSERT INTO nova_marketing_spend(operator_id,spend_day,dimension,resource_id,currency,amount_minor,updated_at) VALUES (901004,?,'ACCOUNT','account','USD',8000,UTC_TIMESTAMP(3))",date);
        assertEquals("MISSING",items(analytics.groups(filter)).get(0).get("dramaRoiState"));
    }
    @Test void zeroCostDoesNotDivideAndPositiveCostWithoutReceiptsShowsZero() {
        jdbc.update("UPDATE nova_ad_link SET operator_id=901003,drama_id=1974502 WHERE id=?",l1);
        filter.put("linkId",String.valueOf(l1));
        spend(901003,1974502,date,0);
        Map<String,Object> zero=items(analytics.groups(filter)).get(0);
        assertEquals("ZERO",zero.get("dramaRoiState"));assertNull(zero.get("dramaRoi"));
        spend(901003,1974502,date.plusDays(1),600);
        filter.put("to",date.plusDays(1).toString());
        assertEquals("0.0000",items(analytics.groups(filter)).get(0).get("dramaRoi").toString());
    }
    private String attributedAccount(String kind, LocalDateTime utc, String first, String last) {
        String id=("EMAIL".equals(kind) ? "guest:" : "user:")+uuid();
        jdbc.update("INSERT INTO nova_user(subject,display_name,account_kind,created_at) VALUES (?,'fixture',?,FROM_UNIXTIME(?))",
            id,kind,utc.toEpochSecond(ZoneOffset.UTC));
        jdbc.update("INSERT INTO nova_ad_user(subject,first_visit,last_visit) VALUES (?,?,?)",id,first,last);
        return id;
    }
    @Test @SuppressWarnings("unchecked")
    void formalRegistrationsUseAccountTimeAndFirstTouchInsteadOfConversionEvents() {
        LocalDateTime start=date.atTime(7,0);
        jdbc.update("UPDATE nova_ad_visit SET created_at=? WHERE id=?",start.minusDays(1),v1);
        String email=attributedAccount("EMAIL",start,v1,v2);
        String google=attributedAccount("GOOGLE",start.plusDays(1).minusSeconds(1),v2,v2);
        String guest=attributedAccount("GUEST",start.plusHours(8),v1,v1);
        String old=attributedAccount("EMAIL",start.minusSeconds(1),v1,v2);
        attributedAccount("GOOGLE",start.plusDays(1),v1,v1);
        attributedAccount("GOOGLE",start.plusHours(1),v2,v2); // 首触点晚于注册
        for(String id:Arrays.asList(guest,email))
            jdbc.update("INSERT INTO nova_account_activity(subject,event_name,content_id,created_at) VALUES (?,'REGISTER','guest_checkout',?)",id,start.minusHours(2));
        for(String id:Arrays.asList(guest,old,old,google,google))
            jdbc.update("INSERT INTO nova_ad_event(id,dedupe_key,event_name,subject,visit_id,link_id,mode,created_at) VALUES (?,?,'CompleteRegistration',?,?,?,'live',?)",uuid(),uuid(),id,v2,l2,start.plusHours(6));
        jdbc.update("INSERT INTO nova_ad_event(id,dedupe_key,event_name,visit_id,link_id,mode,created_at) VALUES (?,?,'LoginPopupView',?,?,'live',?)",uuid(),uuid(),v2,l2,start.plusHours(6));
        Map<String,Object> result=analytics.report(filter);
        assertEquals(2,n(summary(result),"registrations"));
        assertEquals(1,n(summary(result),"loginPopupViews"));
        assertEquals(2,n(((List<Map<String,Object>>)result.get("trend")).get(0),"registrations"));
        filter.put("sort","registrations");
        List<Map<String,Object>> groups=items(analytics.groups(filter));
        assertEquals(2,groups.size());
        for(Map<String,Object> group:groups)assertEquals(1,n(group,"registrations"));
        filter.put("linkId",String.valueOf(l1));
        assertEquals(1,n(summary(analytics.report(filter)),"registrations"));
        filter.put("to",date.plusDays(1).toString());
        assertEquals(2,n(summary(analytics.report(filter)),"registrations"));
        filter.put("campaign_id","unrelated");
        assertEquals(0,n(summary(analytics.report(filter)),"registrations"));
    }
    @Test void guestCheckoutIsNotProofOfFormalSignupAndLateLoginCannotStealCredit(){
        LocalDateTime at=date.atTime(13,0);
        String id=attributedAccount("EMAIL",at,v1,v2);
        String key=uuid();
        jdbc.update("INSERT INTO nova_ad_event(id,dedupe_key,event_name,subject,visit_id,link_id,mode,content_id,created_at) VALUES (?,?,'CompleteRegistration',?,?,?,'live','guest_checkout',?)",key,"first:"+key,id,v1,l1,at.minusHours(1));
        jdbc.update("INSERT INTO nova_ad_first_conversion(subject,event_name,channel,event_id,occurred_at) VALUES (?,'CompleteRegistration','live',?,?)",id,key,at.minusHours(1));
        filter.put("linkId",String.valueOf(l1));
        assertEquals(0,n(summary(analytics.report(filter)),"registrations"));
        filter.put("linkId",String.valueOf(l2));
        assertEquals(1,n(summary(analytics.report(filter)),"registrations"));
        jdbc.update("UPDATE nova_ad_visit SET created_at=? WHERE id=?",at.plusSeconds(1),v2);
        assertEquals(0,n(summary(analytics.report(filter)),"registrations"));
        filter.remove("linkId");
        assertEquals(0,n(summary(analytics.report(filter)),"registrations"));
    }

    @Test void allDetailTypesUseTheirAttributionVisitCountryAndKeepIpPrivate() throws Exception {
        jdbc.update("UPDATE nova_ad_visit SET country_code='US',ip='8.8.8.8' WHERE id=?",v1);
        order("stripe","USD","PAID",date.atTime(10,0),date.atTime(10,1));
        jdbc.update("INSERT INTO nova_ad_pixel(product_id,name,platform,pixel_code,secret) VALUES (?,?,'facebook','123456','private-token')",product,operator);
        long pixel=jdbc.queryForObject("SELECT id FROM nova_ad_pixel WHERE name=?",Long.class,operator);
        jdbc.update("INSERT INTO nova_ad_delivery(event_id,pixel_id,status,next_attempt,updated_at) VALUES (?,?,'SENT',?,?)",event,pixel,date.atTime(12,0),date.atTime(12,0));
        filter.put("linkId",String.valueOf(l1));
        for(String type:Arrays.asList("visits","events","orders","deliveries")){
            filter.put("type",type);List<Map<String,Object>> rows=items(analytics.details(filter));assertEquals(1,rows.size(),type);
            assertEquals("US",rows.get(0).get("country_code"),type);assertEquals("美国",rows.get(0).get("country"),type);
            assertFalse(rows.get(0).containsKey("ip"));assertFalse(rows.get(0).containsKey("ua"));assertFalse(rows.toString().contains("private-token"));
        }
        filter.put("linkId",String.valueOf(l2));filter.put("type","visits");
        Map<String,Object> old=items(analytics.details(filter)).get(0);assertNull(old.get("country_code"));assertEquals("未知",old.get("country"));
        MockHttpSession admin=new MockHttpSession();admin.setAttribute("NOVA_ADMIN_AUTH",true);
        mvc.perform(get("/api/admin/traffic/analytics/details").session(admin).param("type","visits").param("linkId",String.valueOf(l2)).param("from",date.toString()).param("to",date.toString()))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.items[0].country").value("未知"))
            .andExpect(jsonPath("$.data.items[0].country_code").doesNotExist()).andExpect(jsonPath("$.data.items[0].ip").doesNotExist());
    }
    @Test void deduplicatesVisitorsAndDoesNotMultiplyEventsByPixels(){
        for(int i=0;i<2;i++){String name=uuid();jdbc.update("INSERT INTO nova_ad_pixel(product_id,name,platform,pixel_code,secret) VALUES (?,?,'facebook','123456','private-token')",product,name);long pixel=jdbc.queryForObject("SELECT id FROM nova_ad_pixel WHERE name=?",Long.class,name);jdbc.update("INSERT INTO nova_ad_delivery(event_id,pixel_id,status,next_attempt,updated_at) VALUES (?,?,'SENT',?,?)",event,pixel,date.atTime(12,0),date.atTime(12,0));}
        Map<String,Object> report=analytics.report(filter),s=summary(report);assertEquals(2,n(s,"visits"));assertEquals(1,n(s,"visitors"));assertEquals(1,n(s,"views"));
        filter.put("dimension","operator");Map<String,Object> g=items(analytics.groups(filter)).get(0);assertEquals(operator,g.get("label"));assertEquals(2,n(g,"sent"));assertEquals(1,n(g,"views"));
        filter.put("type","events");assertEquals(1,n(analytics.details(filter),"total"));filter.put("type","deliveries");assertEquals(2,n(analytics.details(filter),"total"));
        assertFalse(analytics.details(filter).toString().contains("private-token"));
    }
    String charge(String mode,String currency,String status,String chargeType,String subscription,LocalDateTime created,LocalDateTime paid){
        created=created.plusHours(7);if(paid!=null)paid=paid.plusHours(7);
        String id=uuid();
        jdbc.update("INSERT INTO nova_payment_order(id,subject,request_key,product_id,title,kind,price_minor,currency,coins,duration_hours,mode,status,created_at,expires_at,paid_at,charge_type) VALUES (?,?,?,'analytics-test','套餐','TIME',500,?,0,168,?,?,?,?,?,?)",id,subject,uuid(),currency,mode,status,created,created.plusHours(1),paid,chargeType);
        if(subscription!=null&&!subscription.isEmpty()){
            if("RENEWAL".equals(chargeType))jdbc.update("INSERT INTO nova_stripe_invoice(id,subscription_id,order_id,billing_reason,period_end,created_at) VALUES (?,?,?,'subscription_cycle',?,?)", "in_"+id,subscription,id,created,created);
            else jdbc.update("INSERT INTO nova_stripe_checkout(order_id,session_id,subscription_id,customer_id,environment,created_at) VALUES (?,?,?,?, 'live',?)",id,"cs_"+id,subscription,"cus_"+id,created);
        }
        return id;
    }
    @SuppressWarnings("unchecked")
    Map<String,Object> renewalCycle(Map<String,Object> s,int cycle){
        for(Map<String,Object> item:(List<Map<String,Object>>)s.get("renewalSuccess"))if(((Number)item.get("cycle")).intValue()==cycle)return item;
        throw new AssertionError("missing renewal cycle "+cycle);
    }
    @Test void moneyUsesPaidDateAndSingleCurrencyAndExcludesMockPayments(){
        order("paypal","USD","PAID",date.minusDays(1).atTime(23,0),date.atTime(1,0));
        order("mock","USD","PAID",date.atTime(3,0),date.atTime(4,0));
        order("paypal","EUR","PAID",date.atTime(3,0),date.atTime(4,0));
        order("paypal","USD","PENDING",date.atTime(6,0),null);
        Map<String,Object> s=summary(analytics.report(filter));assertEquals(0,n(s,"orders"));assertEquals(1,n(s,"paidOrders"));assertEquals(500,n(s,"realRevenueMinor"));assertEquals(500,n(s,"revenueMinor"));assertEquals(1,n(s,"paidUsers"));
        filter.put("mode","mock");s=summary(analytics.report(filter));assertEquals(0,n(s,"orders"));assertEquals(1,n(s,"paidOrders"));assertEquals(500,n(s,"realRevenueMinor"));assertEquals(2,n(s,"visits"));
        filter.put("mode","all");filter.put("currency","EUR");s=summary(analytics.report(filter));assertEquals(1,n(s,"orders"));assertEquals(500,n(s,"revenueMinor"));
        filter.put("currency","USD");
        boolean previous=billingProperties.isMockConversionsEnabled();
        try {billingProperties.setMockConversionsEnabled(true);s=summary(analytics.report(filter));assertEquals(1,n(s,"paidOrders"));assertEquals(500,n(s,"revenueMinor"));assertEquals(1,n(s,"paidUsers"));}
        finally {billingProperties.setMockConversionsEnabled(previous);}
    }
    @Test void countsAttributedPaymentAttemptsOnceInReportsAndLinkStats(){
        order("stripe","USD","PENDING",date.atTime(8,0),null);
        String declined=order("stripe","USD","CANCELLED",date.atTime(9,0),null);
        order("stripe","USD","PAID",date.atTime(10,0),date.atTime(10,1));
        for(String event:Arrays.asList("payment_intent.payment_failed","charge.failed")){
            jdbc.update("INSERT INTO nova_payment_failure(dedupe_key,order_id,environment,source,stage,event_type,payment_intent_id,reason,advice,happened_at,created_at) VALUES (?,?,'live','STRIPE','INITIAL',?,'pi_test','test','test',?,?)",
                uuid(),declined,event,date.atTime(16,1),date.atTime(16,1));
        }
        filter.put("linkId",String.valueOf(l1));
        Map<String,Object> stats=summary(analytics.report(filter));
        assertEquals(2,n(stats,"orders"));
        assertEquals(1,n(stats,"checkoutUsers"));
        filter.put("type","orders");
        assertEquals(2,n(analytics.details(filter),"total"));
        Map<String,Object> link=traffic.links(date.toString(),date.toString(),"facebook",operator+"甲").get(0);
        assertEquals(2,n(link,"orders"));
        assertEquals(1,n(link,"checkoutUsers"));
    }
    private void checkoutExpired(String orderId,String environment){
        LocalDateTime at=date.atTime(18,0);
        jdbc.update("INSERT INTO nova_payment_failure(dedupe_key,order_id,environment,source,stage,event_type,code,currency,reason,advice,happened_at,created_at) "+
            "VALUES (?,?,?,'STRIPE','SESSION_EXPIRED','checkout.session.expired','checkout_expired','USD','fixture','fixture',?,?)",
            uuid(),orderId,environment,at,at);
    }
    @Test void checkoutExpiryAppearsOnceInTrafficOrdersAndLinkCountsWithoutAddingRevenue(){
        Map<String,Object> before=summary(analytics.report(filter));
        String paid=order("stripe","USD","PAID",date.atTime(8,0),date.atTime(8,1));
        String declined=order("stripe","USD","EXPIRED",date.atTime(9,0),null);
        jdbc.update("INSERT INTO nova_payment_failure(dedupe_key,order_id,environment,source,stage,event_type,payment_intent_id,reason,advice,happened_at,created_at) "+
            "VALUES (?,?,'live','STRIPE','INITIAL','payment_intent.payment_failed','pi_declined','fixture','fixture',?,?)",
            uuid(),declined,date.atTime(16,1),date.atTime(16,1));
        checkoutExpired(declined,"live");
        subject="analytics-"+uuid();
        String expired=order("stripe","USD","EXPIRED",date.atTime(10,0),null);
        checkoutExpired(expired,"live");
        checkoutExpired(expired,"live");
        subject="analytics-"+uuid();
        checkoutExpired(order("stripe","USD","EXPIRED",date.atTime(11,0),null),"test");
        order("stripe","USD","PENDING",date.atTime(12,0),null);
        order("stripe","USD","EXPIRED",date.atTime(13,0),null);

        filter.put("linkId",String.valueOf(l1));
        Map<String,Object> link=traffic.links(date.toString(),date.toString(),"facebook",operator+"甲").get(0);
        Map<String,Object> report=summary(analytics.report(filter));
        assertEquals(n(before,"firstChargeAttempts")+3,n(report,"firstChargeAttempts"));
        assertEquals(n(before,"firstChargePaid")+1,n(report,"firstChargePaid"));
        filter.put("initialPaymentsOnly","true");
        Map<String,Object> scoped=summary(analytics.report(filter));
        for(Map<String,Object> row:Arrays.asList(link,report,scoped)){
            assertEquals(3,n(row,"orders"));
            assertEquals(2,n(row,"checkoutUsers"));
            assertEquals(1,n(row,"paidOrders"));
            assertEquals(1,n(row,"paidUsers"));
            assertEquals(500,n(row,"revenueMinor"));
        }
        assertEquals(3,n(scoped,"firstChargeAttempts"));
        assertEquals(1,n(scoped,"firstChargePaid"));
        filter.put("type","orders");
        assertEquals(3,n(analytics.details(filter),"total"));
        filter.put("status","EXPIRED");
        Map<String,Object> expiredPage=analytics.details(filter);
        assertEquals(2,n(expiredPage,"total"));
        assertTrue(items(expiredPage).stream().anyMatch(r->declined.equals(r.get("id"))));
        Map<String,Object> row=items(expiredPage).stream().filter(r->expired.equals(r.get("id"))).findFirst().orElseThrow(AssertionError::new);
        assertEquals("checkout_expired",row.get("failure_code"));
        assertEquals(true,row.get("failure_expired"));
        assertEquals(2,n(row,"failure_records"));
        filter.remove("status");
        filter.put("dateField","paid");
        Map<String,Object> receipts=analytics.details(filter);
        assertEquals(1,n(receipts,"total"));
        assertEquals(paid,items(receipts).get(0).get("id"));
    }
    @Test void multipleReportsStayOnOneOrderWithExpiryLastAndNoRawBrowserText(){
        String failed=order("stripe","USD","CANCELLED",date.atTime(9,0),null);
        String paid=order("stripe","USD","PAID",date.atTime(10,0),date.atTime(10,1));
        jdbc.update("INSERT INTO nova_stripe_checkout(order_id,session_id,customer_id,environment,created_at) VALUES (?,?,?,'live',?)",failed,"cs_"+uuid(),"cus_"+uuid(),date.atTime(16,0));
        String[][] entries={
            {"BROWSER","paymentFailed","Your card does not support this type of purchase."},
            {"BROWSER","paymentFailed","Your card has been declined."},
            {"BROWSER","paymentFailed","Your card has been declined."},
            {"STRIPE","checkout_expired",""},
            {"STRIPE","card_declined",""},
            {"BROWSER","untrusted_custom_value","sensitive fixture"}
        };
        int minute=0;
        for(String[] row:entries){
            LocalDateTime at=date.atTime(16,++minute);
            jdbc.update("INSERT INTO nova_payment_failure(dedupe_key,order_id,subject,environment,source,stage,event_type,code,message,reason,advice,happened_at,created_at) VALUES (?,?,?,'live',?,'CONFIRM',?,?,?,'test','test',?,?)",uuid(),failed,subject,row[0],"BROWSER".equals(row[0])?"client.reported":"",row[1],row[2],at,at);
        }
        filter.put("type","orders");
        Map<String,Object> page=analytics.details(filter);
        assertEquals(2,n(page,"total"));
        List<Map<String,Object>> rows=items(page);
        assertEquals(2,rows.size());
        Map<String,Object> r=rows.stream().filter(o->failed.equals(o.get("id"))).findFirst().get();
        assertEquals(6,n(r,"failure_records"));
        assertEquals(true,r.get("failure_expired"));
        String reason=r.get("failure_reason_label").toString();
        assertTrue(reason.contains("银行卡不支持此类消费"));
        assertTrue(reason.contains("未核验"));
        assertEquals(reason.indexOf("银行卡被拒"),reason.lastIndexOf("银行卡被拒"));
        assertTrue(reason.indexOf("银行卡被拒")>=0 && reason.endsWith("（checkout_expired）"));
        assertFalse(r.toString().contains("sensitive fixture"));
        assertFalse(r.toString().contains("untrusted_custom_value"));
        assertEquals(0,n(rows.stream().filter(o->paid.equals(o.get("id"))).findFirst().get(),"failure_records"));
        filter.put("status","FAILED");assertEquals(1,n(analytics.details(filter),"total"));
    }
    @Test void orderDetailsExposeEmailResultAndActualFailureReason(){
        String failed=order("stripe","USD","CANCELLED",date.atTime(9,0),null);
        String paid=order("stripe","USD","PAID",date.atTime(10,0),date.atTime(10,1));
        jdbc.update("INSERT INTO nova_user(subject,display_name,email,account_kind,created_at) VALUES (?,'fixture','failed@example.com','EMAIL',UTC_TIMESTAMP(3))",subject);
        jdbc.update("INSERT INTO nova_payment_failure(dedupe_key,order_id,subject,environment,source,stage,event_type,code,decline_code,error_type,message,reason,advice,payment_intent_id,happened_at,created_at) VALUES (?,?,?,'live','STRIPE','INITIAL','payment_intent.payment_failed','card_declined','insufficient_funds','card_error','Your card was declined by the issuing bank.','declined','use another card','pi_test',?,?)",uuid(),failed,subject,date.atTime(9,1),date.atTime(9,1));
        filter.put("type","orders");
        List<Map<String,Object>> rows=items(analytics.details(filter));
        Map<String,Object> failedRow=rows.stream().filter(r->failed.equals(r.get("id"))).findFirst().orElseThrow(AssertionError::new);
        assertEquals("failed@example.com",failedRow.get("email"));
        assertEquals("FAILED",failedRow.get("result"));
        assertEquals("余额不足（insufficient_funds）",failedRow.get("failure_reason"));
        assertEquals("card_declined",failedRow.get("failure_code"));
        filter.put("status","SUCCESS");assertEquals(1,items(analytics.details(filter)).size());
        filter.put("status","FAILED");assertEquals(1,items(analytics.details(filter)).size());
    }
    @Test void countsAttributedRenewalOrdersByCreationAndPaymentDates() {
        order("stripe", "USD", "PAID", date.atTime(8, 0), date.atTime(8, 5));
        String paidToday = order("stripe", "USD", "PAID", date.minusDays(1).atTime(23, 50), date.atTime(8, 10));
        String submittedToday = order("stripe", "USD", "PAID", date.atTime(9, 0), date.plusDays(1).atTime(9, 5));
        String submittedAndPaidToday = order("stripe", "USD", "PAID", date.atTime(10, 0), date.atTime(10, 5));
        String mock = order("mock", "USD", "PAID", date.atTime(11, 0), date.atTime(11, 5));
        jdbc.update("UPDATE nova_payment_order SET charge_type='RENEWAL' WHERE id IN (?,?,?,?)",
            paidToday, submittedToday, submittedAndPaidToday, mock);

        Map<String,Object> stats = summary(analytics.report(filter));
        assertEquals(3, n(stats, "orders"));
        assertEquals(3, n(stats, "paidOrders"));
        assertEquals(1, n(stats, "paidUsers"));
        assertEquals(2, n(stats, "submittedRenewalOrders"));
        assertEquals(2, n(stats, "paidRenewalOrders"));
        assertEquals(1, n(stats, "paidRenewalUsers"));

        filter.put("initialPaymentsOnly", "true");
        stats = summary(analytics.report(filter));
        assertFalse(stats.containsKey("submittedRenewalOrders"));
        assertFalse(stats.containsKey("paidRenewalOrders"));
        assertFalse(stats.containsKey("paidRenewalUsers"));
        assertEquals(1,n(stats,"paidOrders"));
    }
    @Test void countsOriginalOrdersReachingEachSuccessThresholdOverAllInitiatedInvoices(){
        LocalDate day=LocalDate.of(2031,4,7);
        for(int i=0;i<100;i++){
            subject="analytics-"+uuid();
            String subscription="sub_"+uuid();
            if(i<80){
                LocalDateTime created=i==0?day.minusDays(1).atTime(23,59):day.atTime(8,0);
                String original=charge("stripe","USD","PAID","INITIAL",subscription,created,day.atTime(8,5));
                if(i<40)charge("stripe","USD","PAID","RENEWAL",subscription,day.plusDays(3).atTime(8,0),day.plusDays(3).atTime(8,1));
                if(i<30)charge("stripe","USD","PAID","RENEWAL",subscription,day.plusDays(7).atTime(8,0),day.plusDays(7).atTime(8,1));
                if(i==40)renewalFailure(original,subscription,"in_"+uuid(),day.plusDays(3).atTime(8,0));
            }else{
                String declined=charge("stripe","USD","EXPIRED","INITIAL",null,day.atTime(9,10),null);
                jdbc.update("INSERT INTO nova_payment_failure(dedupe_key,order_id,environment,source,stage,event_type,payment_intent_id,reason,advice,happened_at,created_at) VALUES (?,?,'live','STRIPE','INITIAL','payment_intent.payment_failed','pi_declined','test','test',?,?)",
                    uuid(),declined,day.atTime(16,11),day.atTime(16,11));
            }
        }
        charge("stripe","USD","EXPIRED","INITIAL",null,day.atTime(9,0),null);
        charge("mock","USD","PAID","INITIAL",null,day.atTime(9,30),day.atTime(9,40));
        charge("stripe_test","USD","PAID","INITIAL",null,day.atTime(9,30),day.atTime(9,40));
        charge("stripe","EUR","PAID","INITIAL",null,day.atTime(9,30),day.atTime(9,40));
        subject="analytics-"+uuid();
        String older="sub_"+uuid();
        charge("stripe","USD","PAID","INITIAL",older,day.minusDays(7).atTime(8,0),day.minusDays(7).atTime(8,1));
        charge("stripe","USD","PAID","RENEWAL",older,day.atTime(10,0),day.atTime(10,1));

        Map<String,String> rates=rateFilter(day);
        Map<String,Object> daily=summary(analytics.report(rates));
        assertEquals(100,n(daily,"firstChargeAttempts"));
        assertEquals(80,n(daily,"firstChargePaid"));
        assertEquals(1,n(renewalCycle(daily,1),"attempts"));
        assertEquals(1,n(renewalCycle(daily,1),"paid"));

        rates.put("to",day.plusDays(29).toString());
        Map<String,Object> monthly=summary(analytics.report(rates));
        assertEquals(100,n(monthly,"firstChargeAttempts"));
        assertEquals(80,n(monthly,"firstChargePaid"));
        assertEquals(72,n(renewalCycle(monthly,1),"attempts"));
        assertEquals(41,n(renewalCycle(monthly,1),"paid"));
        assertEquals(72,n(renewalCycle(monthly,2),"attempts"));
        assertEquals(30,n(renewalCycle(monthly,2),"paid"));
        assertEquals(72,n((Map<String,Object>)monthly.get("renewalOrders"),"attempts"));
        for(int cycle=3;cycle<=7;cycle++){
            assertEquals(72,n(renewalCycle(monthly,cycle),"attempts"));
            assertEquals(0,n(renewalCycle(monthly,cycle),"paid"));
        }

        rates.put("initialPaymentsOnly","true");
        assertFalse(summary(analytics.report(rates)).containsKey("renewalSuccess"));
    }

    void renewalFailure(String original,String subscription,String invoice,LocalDateTime at){
        LocalDateTime utc=at.plusHours(7);
        jdbc.update("INSERT INTO nova_payment_failure(dedupe_key,order_id,subject,environment,source,stage,event_type,decline_code,reason,advice,invoice_id,subscription_id,amount_minor,currency,happened_at,created_at) VALUES (?,?,?,'live','STRIPE','RENEWAL','invoice.payment_failed','insufficient_funds','test','test',?,?,500,'USD',?,?)",uuid(),original,subject,invoice,subscription,utc,utc);
    }

    Map<String,String> rateFilter(LocalDate day){
        Map<String,String> values=new HashMap<>();
        values.put("from",day.toString());
        values.put("to",day.toString());
        return values;
    }

    @Test void countsEachInvoiceOnceAndRespectsTheEndOfTheSelectedDay(){
        LocalDate day=LocalDate.of(2032,4,7);
        String sub="sub_"+uuid();
        String original=charge("stripe","USD","PAID","INITIAL",null,day.atTime(8,0),day.atTime(8,1));
        jdbc.update("INSERT INTO nova_stripe_invoice(id,subscription_id,order_id,billing_reason,period_end,created_at) VALUES (?,?,?,'subscription_create',?,?)",
            "in_"+original,sub,original,day.plusDays(3).atTime(8,0),day.atTime(15,0));

        renewalFailure(original,sub,"in_"+uuid(),day.atTime(9,0));
        String invoice="in_"+uuid();
        renewalFailure(original,sub,invoice,day.atTime(10,0));
        renewalFailure(original,sub,invoice,day.atTime(10,5));
        String recovered=charge("stripe","USD","PAID","RENEWAL",sub,day.atTime(11,0),day.atTime(11,1));
        jdbc.update("UPDATE nova_stripe_invoice SET id=?,billing_reason='subscription_update' WHERE order_id=?",invoice,recovered);
        String legacy=charge("stripe","USD","PAID","RENEWAL",null,day.atTime(11,0),day.atTime(11,1));
        jdbc.update("UPDATE nova_payment_order SET request_key=? WHERE id=?",invoice,legacy);

        charge("stripe","USD","PAID","RENEWAL",sub,day.atTime(23,59),day.plusDays(1).atStartOfDay());
        charge("stripe","EUR","PAID","RENEWAL",sub,day.atTime(12,0),day.atTime(12,1));
        charge("stripe_test","USD","PAID","RENEWAL",sub,day.atTime(12,0),day.atTime(12,1));

        Map<String,Object> daily=summary(analytics.report(rateFilter(day)));
        assertEquals(2,n(renewalCycle(daily,1),"attempts"));
        assertEquals(1,n(renewalCycle(daily,1),"paid"));
        assertEquals(2,n(renewalCycle(daily,2),"attempts"));
        assertEquals(0,n(renewalCycle(daily,2),"paid"));
        assertEquals(2,n(renewalCycle(daily,3),"attempts"));
        Map<String,String> dates=rateFilter(day);
        dates.put("to",day.plusDays(1).toString());
        Map<String,Object> extended=summary(analytics.report(dates));
        assertEquals(1,n(renewalCycle(extended,1),"paid"));
        assertEquals(1,n(renewalCycle(extended,2),"paid"));
        assertEquals(0,n(renewalCycle(extended,3),"paid"));
        Map<String,Object> noFirstCharges=summary(analytics.report(rateFilter(day.plusDays(1))));
        assertEquals(0,n(noFirstCharges,"firstChargePaid"));
        assertEquals(1,n(renewalCycle(noFirstCharges,1),"attempts"));
        assertEquals(1,n(renewalCycle(noFirstCharges,1),"paid"));
        assertEquals(1,n(renewalCycle(noFirstCharges,2),"attempts"));
        assertEquals(0,n(renewalCycle(noFirstCharges,2),"paid"));
        assertEquals(1,n(renewalCycle(noFirstCharges,3),"attempts"));
        assertEquals(0,n(renewalCycle(noFirstCharges,3),"paid"));
    }

    @Test void countsSeparateOriginalOrdersOfOneUserAndOnlySuccessesInsideTheWindow() {
        LocalDate day=LocalDate.of(2032,6,7);
        String inRange="sub_"+uuid();
        String otherSubscriptionForSameUser="sub_"+uuid();
        String outOfRange="sub_"+uuid();
        for(String sub:Arrays.asList(inRange,otherSubscriptionForSameUser)){
            charge("stripe","USD","PAID","INITIAL",sub,day.minusDays(14).atTime(8,0),day.minusDays(14).atTime(8,1));
            charge("stripe","USD","PAID","RENEWAL",sub,day.minusDays(7).atTime(8,0),day.minusDays(7).atTime(8,1));
            charge("stripe","USD","PAID","RENEWAL",sub,day.atTime(8,0),day.atTime(8,1));
        }
        subject="analytics-"+uuid();
        charge("stripe","USD","PAID","RENEWAL",outOfRange,day.minusDays(1).atTime(8,0),day.minusDays(1).atTime(8,1));

        Map<String,Object> daily=summary(analytics.report(rateFilter(day)));
        assertEquals(2,n(renewalCycle(daily,1),"attempts"));
        assertEquals(2,n(renewalCycle(daily,1),"paid"));
        assertEquals(2,n(renewalCycle(daily,2),"attempts"));
        assertEquals(0,n(renewalCycle(daily,2),"paid"));
    }

    @Test void groupsByOriginalOrderAndKeepsUnlinkedInvoicesInTotals() {
        LocalDate day=LocalDate.of(2032,7,7);
        LocalDateTime time=day.atTime(9,0);
        String parent=charge("stripe","USD","PAID","INITIAL",null,time.minusDays(5),time.minusDays(5));
        for(int i=0;i<2;i++){
            String sub="sub_"+uuid();
            jdbc.update("INSERT INTO nova_stripe_subscription(id,order_id,subject,customer_id,environment,status,updated_at) VALUES (?,?,?,?,'live','active',?)",
                sub,parent,subject,"cus_"+parent,time);
            charge("stripe","USD","PAID","RENEWAL",sub,time,time);
        }
        charge("stripe","USD","PAID","RENEWAL",null,time,time);
        Map<String,Object> result=summary(analytics.report(rateFilter(day)));
        assertEquals(3,n((Map<String,Object>)result.get("renewalOrders"),"paid"));
        assertEquals(1,n(result,"unclassifiedRenewalOrders"));
        for(int cycle=1;cycle<=3;cycle++) {
            assertEquals(3,n(renewalCycle(result,cycle),"attempts"));
            assertEquals(cycle<=2?1:0,n(renewalCycle(result,cycle),"paid"));
        }
    }

    @Test void reconcilesFilteredSettlementsWithSiteInvoicesAndDistinctParents() {
        String sub="sub_"+uuid();
        LocalDateTime time=date.atTime(8,0);
        String parent=charge("stripe","USD","PAID","INITIAL",sub,time.minusDays(7),time.minusDays(7));
        String late=charge("stripe","USD","PAID","RENEWAL",sub,time,time);
        renewalFailure(parent,sub,"in_"+late,date.minusDays(1).atTime(23,59));
        renewalFailure(parent,sub,"in_"+late,time.minusMinutes(1));
        String current=charge("stripe","USD","PAID","RENEWAL",sub,time,time);
        String other=charge("stripe","USD","PAID","RENEWAL",sub,time,time);
        String duplicate=charge("stripe","USD","PAID","RENEWAL",null,time,time);
        jdbc.update("UPDATE nova_payment_order SET request_key=? WHERE id=?","in_"+current,duplicate);
        for(String id:Arrays.asList(late,current,duplicate,other))
            jdbc.update("INSERT INTO nova_ad_order(order_id,visit_id,created_at) VALUES (?,?,?)",id,id.equals(other)?v2:v1,time);
        charge("stripe","USD","PAID","RENEWAL",null,time,time);
        renewalFailure(parent,sub,"in_"+uuid(),time);
        filter.put("linkId",String.valueOf(l1));
        Map<String,Object> stats=summary(analytics.report(filter));
        Map<String,Object> breakdown=(Map<String,Object>)stats.get("renewalBreakdown");
        assertEquals(3,n(stats,"paidRenewalOrders"));
        assertEquals(1,n(breakdown,"selectedPrior"));
        assertEquals(1,n(breakdown,"selectedCurrent"));
        assertEquals(1,n(breakdown,"priorPaid"));
        assertEquals(4,n((Map<String,Object>)stats.get("renewalOrders"),"attempts"));
        assertEquals(3,n((Map<String,Object>)stats.get("renewalOrders"),"paid"));
        assertEquals(1,n(breakdown,"unlinkedPaid"));
        assertEquals(1,n(breakdown,"repeatPaid"));
        assertEquals(1,n(renewalCycle(stats,2),"paid"));
        assertEquals(0,n(renewalCycle(stats,3),"paid"));
        filter.remove("linkId");
        stats=summary(analytics.report(filter));
        assertEquals(2,n((Map<String,Object>)stats.get("renewalBreakdown"),"selectedCurrent"));
        filter.put("initialPaymentsOnly","true");
        assertFalse(summary(analytics.report(filter)).containsKey("renewalBreakdown"));
    }

    @Test void reportsLaterRecoveryOnlyForTheOriginalAttemptWindow() {
        LocalDate day=LocalDate.of(2032,5,7);
        String sub="sub_"+uuid();
        String original=charge("stripe","USD","PAID","INITIAL",sub,day.minusDays(7).atTime(9,0),day.minusDays(7).atTime(9,1));
        String invoice="in_"+uuid();
        renewalFailure(original,sub,invoice,day.atTime(23,59));
        String recovered=charge("stripe","USD","PAID","RENEWAL",sub,day.plusDays(1).atTime(0,1),day.plusDays(1).atTime(0,1));
        jdbc.update("UPDATE nova_stripe_invoice SET id=? WHERE order_id=?",invoice,recovered);
        assertEquals(0,n(renewalCycle(summary(analytics.report(rateFilter(day))),1),"paid"));
        Map<String,Object> next=summary(analytics.report(rateFilter(day.plusDays(1))));
        assertEquals(0,n(renewalCycle(next,1),"attempts"));
        assertEquals(1,n((Map<String,Object>)next.get("renewalBreakdown"),"priorPaid"));

        Map<String,String> dates=rateFilter(day);
        dates.put("to",day.plusDays(1).toString());
        Map<String,Object> brief=summary(analytics.report(dates));
        assertEquals(1,n(renewalCycle(brief,1),"attempts"));
        assertEquals(1,n(renewalCycle(brief,1),"paid"));
    }

    @Test void countsLaterSuccessCyclesAndRecoversTheSubscriptionFromLegacyRecords(){
        LocalDate day=LocalDate.of(2033,4,7);
        String subscription="sub_"+uuid();
        String original=charge("stripe","USD","PAID","INITIAL",null,day.atTime(7,0),day.atTime(7,1));
        jdbc.update("INSERT INTO nova_stripe_subscription(id,order_id,subject,customer_id,environment,status,updated_at) VALUES (?,?,?,?,'live','active',?)",
            subscription,original,subject,"cus_"+original,day.atTime(14,1));
        for(int cycle=1;cycle<=7;cycle++){
            charge("stripe","USD","PAID","RENEWAL",subscription,day.atTime(8+cycle,0),day.atTime(8+cycle,1));
        }
        String legacyInvoice="in_"+uuid();
        renewalFailure(original,subscription,legacyInvoice,day.atTime(16,0));
        String legacy=charge("stripe","USD","PAID","RENEWAL",null,day.atTime(16,30),day.atTime(16,31));
        jdbc.update("UPDATE nova_payment_order SET request_key=? WHERE id=?",legacyInvoice,legacy);
        Map<String,Object> result=summary(analytics.report(rateFilter(day)));
        for(int cycle=1;cycle<=8;cycle++){
            assertEquals(8,n(renewalCycle(result,cycle),"attempts"));
            assertEquals(1,n(renewalCycle(result,cycle),"paid"));
        }
    }
    @Test void projectsPaybackFromAttributedOrdersAndMatureRenewals(){
        LocalDate day=LocalDate.of(2024,5,1);
        LocalDateTime historical=day.minusDays(28).atTime(9,0);
        List<String> historicalRenewals=new ArrayList<>();
        for(int i=0;i<20;i++){
            String subscription="sub_"+uuid();
            forecastFirstOrder(subscription,historical);
            historicalRenewals.add(charge("stripe","CAD","PAID","RENEWAL",subscription,historical.plusDays(3),historical.plusDays(3)));
        }
        forecastFirstOrder("sub_"+uuid(),day.atTime(9,0));
        forecastFirstOrder("sub_"+uuid(),day.minusDays(1).atTime(10,0));
        String resource=uuid();
        jdbc.update("INSERT INTO nova_marketing_spend(operator_id,spend_day,dimension,resource_id,currency,amount_minor,updated_at) VALUES (0,?,'ACCOUNT',?,'CAD',1000,?)",
            day,resource,day.atStartOfDay());
        Map<String,String> dates=rateFilter(day);
        dates.put("currency","CAD");
        dates.put("from",day.minusDays(1).toString());
        Map<String,Object> result=summary(analytics.report(dates));
        @SuppressWarnings("unchecked")
        Map<String,Object> payback=(Map<String,Object>)result.get("paybackForecast");
        assertEquals("ESTIMATED",payback.get("status"));
        assertEquals(500,n(payback,"initialRevenueMinor"));
        assertEquals(1000,n(payback,"spendMinor"));
        assertEquals(1,n(payback,"subscriptionOrders"));
        assertEquals(20,n(payback,"sampleOrders"));
        assertEquals(3,n(payback,"days"));
        assertEquals(1000,n(payback,"projectedRevenueMinor"));

        jdbc.update("UPDATE nova_marketing_spend SET amount_minor=1100 WHERE resource_id=?",resource);
        payback=(Map<String,Object>)summary(analytics.report(dates)).get("paybackForecast");
        assertEquals("EXTRAPOLATED",payback.get("status"));
        assertEquals(28,n(payback,"horizonDays"));
        assertEquals(34,n(payback,"days"));
        assertEquals(1000,n(payback,"projectedRevenueMinor"));
        List<Map<String,Object>> curve=(List<Map<String,Object>>)payback.get("curve");
        Map<String,Object> last=curve.get(curve.size()-1);
        assertEquals(34,n(last,"days"));
        assertEquals(true,last.get("extrapolated"));
        assertTrue(((Number)last.get("roi")).doubleValue()>=1);

        for(String id:historicalRenewals)jdbc.update("UPDATE nova_payment_order SET mode='stripe_test' WHERE id=?",id);
        payback=(Map<String,Object>)summary(analytics.report(dates)).get("paybackForecast");
        assertEquals("NO_RECENT_RENEWAL",payback.get("status"));
        assertNull(payback.get("days"));

        dates.put("initialPaymentsOnly","true");
        assertFalse(summary(analytics.report(dates)).containsKey("paybackForecast"));
    }

    private void forecastFirstOrder(String subscription,LocalDateTime paid){
        String original=charge("stripe","CAD","PAID","INITIAL",subscription,paid,paid);
        jdbc.update("INSERT INTO nova_stripe_subscription(id,order_id,subject,customer_id,environment,status,updated_at) VALUES (?,?,?,?,'live','active',?)",
            subscription,original,subject,"cus_"+original,paid.plusHours(7));
        jdbc.update("INSERT INTO nova_ad_order(order_id,visit_id,created_at) VALUES (?,?,?)",original,v1,paid.plusHours(7));
    }

    @Test void historyDateBoundariesDimensionFiltersAndPagination(){
        jdbc.update("UPDATE nova_ad_link SET deleted=TRUE,enabled=FALSE WHERE id=?",l2);
        String extra=visit(l1);jdbc.update("UPDATE nova_ad_visit SET created_at=? WHERE id=?",date.plusDays(1).atTime(7,0),extra);
        filter.put("campaign_id","c1");filter.put("dimension","link");filter.put("size","1");
        Map<String,Object> first=analytics.groups(filter);assertEquals(2,n(first,"total"));filter.put("page","2");Map<String,Object> second=analytics.groups(filter);assertNotEquals(items(first).get(0).get("dimensionId"),items(second).get(0).get("dimensionId"));
        filter.put("page","999");assertEquals(2,n(analytics.groups(filter),"page"));
        filter.put("campaign_id","' OR 1=1 --");assertEquals(0,n(analytics.groups(filter),"total"));
        filter.put("campaign_id","c1");assertEquals(2,n(summary(analytics.report(filter)),"visits"));
        filter.put("linkId",String.valueOf(l2));assertEquals(1,n(summary(analytics.report(filter)),"visits"));
        assertEquals(1,n(traffic.linksPage(date.toString(),date.toString(),"",operator,1,1),"total"));
    }
    @Test void validationAndAdminOnlyQueries() throws Exception {
        for(String path:Arrays.asList("options","report","groups","details"))mvc.perform(get("/api/admin/traffic/analytics/"+path)).andExpect(status().isForbidden());
        MockHttpSession admin=new MockHttpSession();admin.setAttribute("NOVA_ADMIN_AUTH",true);
        mvc.perform(get("/api/admin/traffic/analytics/report").session(admin).param("operator",operator).param("from",date.toString()).param("to",date.toString())).andExpect(status().isOk()).andExpect(jsonPath("$.data.summary.visitors").value(1));
        mvc.perform(get("/api/admin/traffic/analytics/groups").session(admin).param("size","101")).andExpect(status().isBadRequest());
        filter.put("dimension","operator; DROP TABLE x");assertThrows(ResponseStatusException.class,()->analytics.groups(filter));
        filter.remove("dimension");filter.put("from","2020-01-01");assertThrows(ResponseStatusException.class,()->analytics.report(filter));
        mvc.perform(get("/api/admin/jobs-page").session(admin).param("size","0")).andExpect(status().isBadRequest());
    }
    @Test void paginationCanReachActivityOlderThanPrevious100RowLimit(){
        jdbc.update("INSERT INTO nova_user(subject,display_name,email,avatar,status,created_at) VALUES (?,?,'','', 'ACTIVE',?)",subject,"分页用户",date.atStartOfDay());
        for(int i=0;i<105;i++)jdbc.update("INSERT INTO nova_account_activity(subject,event_name,content_id,created_at) VALUES (?,'PLAY',?,?)",subject,String.valueOf(i),date.atTime(12,0));
        Map<String,Object> last=users.activityPage(subject,6,20,RevenueAccess.ADMIN);assertEquals(105,n(last,"total"));assertEquals(5,items(last).size());assertEquals("0",items(last).get(4).get("content_id"));
        assertEquals(5,items(users.activityPage(subject,3,50,RevenueAccess.ADMIN)).size());
    }

    @Autowired ManualAttributionService manual;
    @Autowired AdminSearchService adminSearch;
    @Test void manualAttributionIsAuditedAndNeverCreatesAdClicks() throws Exception {
        String user=uuid();
        jdbc.update("INSERT INTO nova_ad_operator(username,name,password_hash,created_at) VALUES (?,?,'local-only',UTC_TIMESTAMP(3))",user,operator);
        long op=jdbc.queryForObject("SELECT id FROM nova_ad_operator WHERE username=?",Long.class,user);
        jdbc.update("UPDATE nova_ad_link SET operator_id=? WHERE id=?",op,l1);
        jdbc.update("INSERT INTO nova_user(subject,display_name,account_kind,created_at) VALUES (?,'fixture','EMAIL',FROM_UNIXTIME(?))",subject,date.atTime(9,0).toEpochSecond(ZoneOffset.UTC));
        String id=order("stripe","USD","PAID",date.atTime(10,0),date.atTime(10,1));
        jdbc.update("DELETE FROM nova_ad_order WHERE order_id=?",id);
        Map<String,String> params=new HashMap<>();params.put("q",subject);params.put("attribution","missing");
        assertEquals(1,n(adminSearch.users(params,RevenueAccess.ADMIN),"total"));
        String site=manual.preview(subject).get("site").toString();
        mvc.perform(get("/api/admin/attribution").param("subject",subject)).andExpect(status().isForbidden());
        manual.assign(subject,op,1,1,"人工核对",site);
        assertEquals(0,n(adminSearch.users(params,RevenueAccess.ADMIN),"total"));
        params.put("attribution","manual");
        assertEquals("manual",items(adminSearch.users(params,RevenueAccess.ADMIN)).get(0).get("attribution"));
        filter.put("operatorId",Long.toString(op));filter.put("platform","manual");
        Map<String,Object> totals=summary(analytics.report(filter));
        assertEquals(1,n(totals,"registrations"));
        assertEquals(0,n(totals,"visits"));
        assertEquals(1,n(totals,"paidOrders"));
        assertEquals(500,n(totals,"revenueMinor"));
        filter.put("type","orders");
        assertEquals(id,items(analytics.details(filter)).get(0).get("id"));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_event WHERE subject=?",Integer.class,subject));
        assertEquals(op,jdbc.queryForObject("SELECT operator_id FROM nova_marketing_cohort WHERE subject=?",Long.class,subject));
        String real=order("stripe","USD","PAID",date.atTime(11,0),date.atTime(11,1));
        assertEquals(1,n(summary(analytics.report(filter)),"paidOrders"));
        assertEquals(v1,jdbc.queryForObject("SELECT visit_id FROM nova_ad_order WHERE order_id=?",String.class,real));
        assertThrows(ResponseStatusException.class,()->manual.assign(subject,op,1,2,"不能重复",site));

        // A later unlinked order inherits the manual owner; the real click above keeps its own link.
        String expired=charge("stripe","USD","EXPIRED","INITIAL",null,date.atTime(10,30),null);
        checkoutExpired(expired,"live");
        filter.put("initialPaymentsOnly","true");
        Map<String,Object> manualTotals=summary(analytics.report(filter));
        assertEquals(2,n(manualTotals,"orders"));
        assertEquals(1,n(manualTotals,"checkoutUsers"));
        assertEquals(2,n(manualTotals,"firstChargeAttempts"));
        assertEquals(1,n(manualTotals,"firstChargePaid"));
        assertEquals(1,n(manualTotals,"paidOrders"));
        assertEquals(500,n(manualTotals,"revenueMinor"));
        filter.put("status","EXPIRED");
        Map<String,Object> manualExpired=analytics.details(filter);
        assertEquals(1,n(manualExpired,"total"));
        assertEquals(expired,items(manualExpired).get(0).get("id"));
    }
    @Test void rememberOnlyServerValidatedVisitsAndPreserveFirstTouch(){
        jdbc.update("INSERT INTO nova_ad_visitor(id,first_visit,last_visit,consent,updated_at) VALUES (?,?,?,TRUE,UTC_TIMESTAMP(3))",visitor,v1,v2);
        manual.rememberVisit(subject,v1);
        manual.rememberVisit(subject,v2);
        assertEquals(v1,jdbc.queryForObject("SELECT first_visit FROM nova_ad_user WHERE subject=?",String.class,subject));
        assertEquals(v2,jdbc.queryForObject("SELECT last_visit FROM nova_ad_user WHERE subject=?",String.class,subject));
        jdbc.update("UPDATE nova_ad_visitor SET consent=FALSE WHERE id=?",visitor);
        manual.rememberVisit(subject,v1);
        assertEquals(v2,jdbc.queryForObject("SELECT last_visit FROM nova_ad_user WHERE subject=?",String.class,subject));
    }

    @Test void pendingAuthenticationIsNotTerminalAndPaidRetryKeepsAttemptHistory(){
        String id=order("stripe","USD","PENDING",date.atTime(9,0),null);
        jdbc.update("UPDATE nova_payment_order SET expires_at=UTC_TIMESTAMP()+INTERVAL 1 HOUR WHERE id=?",id);
        jdbc.update("INSERT INTO nova_payment_failure(dedupe_key,order_id,subject,environment,source,stage,event_type,code,decline_code,error_type,message,reason,advice,payment_intent_id,happened_at,created_at) VALUES (?,?,?,'live','STRIPE','INITIAL','invoice.payment_action_required','authentication_required','','card_error','','fixture','fixture','pi_test',?,?)",
            uuid(),id,subject,date.atTime(16,1),date.atTime(16,1));
        filter.put("type","orders");filter.put("id",id);
        filter.put("status","FAILED");assertEquals(0,n(analytics.details(filter),"total"));
        filter.put("status","REQUIRES_ACTION");
        assertEquals("REQUIRES_ACTION",items(analytics.details(filter)).get(0).get("result"));
        jdbc.update("UPDATE nova_payment_order SET expires_at=UTC_TIMESTAMP()-INTERVAL 1 HOUR WHERE id=?",id);
        assertEquals(0,n(analytics.details(filter),"total"));
        filter.put("status","EXPIRED");assertEquals(1,n(analytics.details(filter),"total"));
        jdbc.update("UPDATE nova_payment_order SET status='PAID',paid_at=? WHERE id=?",date.atTime(16,4),id);
        assertEquals(0,n(analytics.details(filter),"total"));
        filter.put("status","SUCCESS");
        Map<String,Object> paid=analytics.details(filter);
        assertEquals(1,n(paid,"total"));assertEquals(1,n(items(paid).get(0),"failure_records"));
        assertEquals("SUCCESS",items(paid).get(0).get("result"));
    }
}
