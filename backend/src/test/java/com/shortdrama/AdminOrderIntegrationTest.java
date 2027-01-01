package com.shortdrama;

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
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oidcLogin;

/** 本地 MySQL 回滚验证，不创建权益、真实付款或广告回传。 */
@SpringBootTest(properties={"app.job-recovery-enabled=false","app.google-client-id=","app.google-client-secret=","app.traffic.queue-enabled=false","app.traffic.delivery-enabled=false"})
@AutoConfigureMockMvc
@Transactional
class AdminOrderIntegrationTest {
    @Autowired AdminOrderService service;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;
    @Test void timingsRequireAdminAndExposeOnlyAggregateValues() throws Exception {
        String url="/api/admin/orders/checkout-timings";
        mvc.perform(get(url)).andExpect(status().isForbidden());
        MockHttpSession session=new MockHttpSession();
        session.setAttribute("NOVA_ADMIN_AUTH",true);
        mvc.perform(get(url).session(session)).andExpect(status().isOk())
          .andExpect(jsonPath("$.data.test").value(false)).andExpect(jsonPath("$.data.total.count").isNumber());
        mvc.perform(get(url).session(session).param("test","true")).andExpect(jsonPath("$.data.test").value(true));
    }
    String subject,email;
    final LocalDate day=LocalDate.of(2025,2,15);
    Map<String,String> filter;
    String id(){return UUID.randomUUID().toString().replace("-","");}
    long n(Map<String,Object> m,String key){return ((Number)m.get(key)).longValue();}
    @SuppressWarnings("unchecked") Map<String,Object> summary(){return (Map<String,Object>)service.report(filter,RevenueAccess.ADMIN).get("summary");}
    @SuppressWarnings("unchecked") List<Map<String,Object>> rows(){return (List<Map<String,Object>>)service.orders(filter,RevenueAccess.ADMIN).get("items");}
    @BeforeEach void setup(){subject="order-stats-"+id();email=subject+"@example.test";
        jdbc.update("INSERT INTO nova_user(subject,display_name,email,account_kind,created_at) VALUES (?,?,?,'EMAIL',FROM_UNIXTIME(?))",subject,subject,email,day.atStartOfDay().toEpochSecond(ZoneOffset.UTC));
        filter=new HashMap<>();filter.put("subject",subject);filter.put("from",day.toString());filter.put("to",day.toString());filter.put("timezone","UTC");
    }
    String order(String kind,String mode,String currency,String status,int amount,LocalDateTime created,LocalDateTime paid){
        String id=id();jdbc.update("INSERT INTO nova_payment_order(id,subject,request_key,product_id,title,kind,price_minor,currency,coins,duration_hours,mode,status,created_at,expires_at,paid_at) VALUES (?,?,?,'test-stats','统计测试',?,?,?,500,0,?,?,?,?,?)",id,subject,id(),kind,amount,currency,mode,status,created,LocalDate.of(2099,1,1).atStartOfDay(),paid);return id;
    }
    @Autowired AdminSearchService search;

    @Test @SuppressWarnings("unchecked")
    void guestFirstCheckoutDefinesRegistrationAcrossReportsAndFilters(){
        jdbc.update("UPDATE nova_user SET account_kind='GUEST' WHERE subject=?",subject);
        filter.put("timezone","UTC-07:00");
        Map<String,Object> before=service.report(filter,RevenueAccess.ADMIN);
        Map<String,String> lookup=new HashMap<>();
        lookup.put("q",subject);
        lookup.put("from",day.toString());
        lookup.put("to",day.toString());
        assertEquals(0,n(search.users(lookup,RevenueAccess.ADMIN),"total"));
        String event="INSERT INTO nova_account_activity(subject,event_name,content_id,created_at) VALUES (?,'REGISTER','guest_checkout',?)";
        jdbc.update(event,subject,day.atTime(7,0));
        jdbc.update(event,subject,day.plusDays(1).atTime(7,0));
        order("TIME","stripe","USD","PAID",2990,day.atTime(7,1),day.atTime(7,2));
        order("TIME","stripe","USD","PAID",2990,day.plusDays(1).atTime(6,57),day.plusDays(1).atTime(6,59));
        order("TIME","stripe","USD","PAID",100,day.plusDays(1).atTime(7,0),day.plusDays(1).atTime(7,5));
        filter.put("registeredFrom",day.toString());
        filter.put("registeredTo",day.toString());
        filter.put("registrationTiming","FIRST_DAY");
        assertEquals(2,rows().size());
        assertEquals("2025-02-15T07:00:00Z",rows().get(0).get("registered_at"));
        Map<String,Object> stats=summary();
        assertEquals(2,n(stats,"firstDayPaidOrders"));
        assertEquals(1,n(stats,"firstDayPaidUsers"));
        assertEquals(5980,n(stats,"firstDayRevenueMinor"));
        assertEquals(5980,n(stats,"revenueMinor"));
        assertEquals(1,n(search.users(lookup,RevenueAccess.ADMIN),"total"));
        assertEquals("2025-02-15T07:00:00Z",((List<Map<String,Object>>)search.users(lookup,RevenueAccess.ADMIN).get("items")).get(0).get("registered_at"));
        filter.put("registrationTiming","AFTER_FIRST_DAY");
        assertEquals(0,rows().size());
        filter.put("to",day.plusDays(1).toString());
        assertEquals(1,rows().size());
        jdbc.update("UPDATE nova_user SET account_kind='EMAIL',created_at=FROM_UNIXTIME(?) WHERE subject=?",
            day.plusDays(3).atStartOfDay().toEpochSecond(ZoneOffset.UTC),subject);
        assertEquals(2,n(summary(),"firstDayPaidOrders"));
        assertEquals(n((Map<String,Object>)before.get("lifetime"),"users")+1,
            n((Map<String,Object>)service.report(filter,RevenueAccess.ADMIN).get("lifetime"),"users"));
        jdbc.update("UPDATE nova_user SET created_at=FROM_UNIXTIME(?) WHERE subject=?",
            day.minusDays(2).atStartOfDay().toEpochSecond(ZoneOffset.UTC),subject);
        assertTrue(rows().isEmpty());
    }

    @Test @SuppressWarnings("unchecked")
    void guestCountsOnceOnActivationDayOnly(){
        jdbc.update("UPDATE nova_user SET account_kind='GUEST' WHERE subject=?",subject);
        filter.put("timezone","UTC-07:00");
        Map<String,Object> before=service.report(filter,RevenueAccess.ADMIN);
        LocalDate today=LocalDate.now(ZoneOffset.ofHours(-7));
        for(int i=0;i<2;i++)jdbc.update("INSERT INTO nova_account_activity(subject,event_name,content_id,created_at) VALUES (?,'REGISTER','guest_checkout',?)",subject,today.atTime(7,i));
        Map<String,Object> after=service.report(filter,RevenueAccess.ADMIN);
        for(int i=0;i<2;i++){
            assertEquals(n(((List<Map<String,Object>>)before.get("comparison")).get(i),"newUsers")+(i==0?1:0),
                n(((List<Map<String,Object>>)after.get("comparison")).get(i),"newUsers"));
        }
        assertEquals(n((Map<String,Object>)before.get("lifetime"),"users")+1,n((Map<String,Object>)after.get("lifetime"),"users"));
    }
    @Test void usesPaidTimeForRevenueAndCreationCohortForSuccessRate(){
        order("TIME","paypal","USD","PAID",999,day.minusDays(1).atTime(1,0),day.minusDays(1).atTime(2,0));
        order("TIME","paypal","USD","PAID",1999,day.minusDays(1).atTime(23,0),day.atTime(1,0));
        order("COINS","mock","USD","PAID",499,day.atTime(2,0),day.atTime(3,0));
        String expired=order("COINS","mock","USD","PENDING",499,day.atTime(4,0),null);jdbc.update("UPDATE nova_payment_order SET expires_at=? WHERE id=?",day.atTime(4,30),expired);
        order("COINS","mock","USD","PENDING",499,day.atTime(5,0),null);
        order("COINS","mock","USD","CANCELLED",499,day.atTime(6,0),null);
        order("COINS","paypal","EUR","PAID",1000,day.atTime(7,0),day.atTime(8,0));
        Map<String,Object> s=summary();assertEquals(1,n(s,"totalOrders"));assertEquals(1,n(s,"cohortPaidOrders"));assertEquals(2,n(s,"paidOrders"));assertEquals(2498,n(s,"revenueMinor"));assertEquals(499,n(s,"mockRevenueMinor"));assertEquals(1999,n(s,"liveRevenueMinor"));assertEquals(1,n(s,"firstDayOrders"));assertEquals(1,n(s,"firstDayPaidOrders"));assertEquals(499,n(s,"firstDayRevenueMinor"));assertEquals(1,n(s,"renewalOrders"));
        filter.put("mode","mock");assertEquals(499,n(summary(),"revenueMinor"));filter.put("mode","live");assertEquals(1999,n(summary(),"revenueMinor"));filter.put("currency","EUR");assertEquals(1000,n(summary(),"revenueMinor"));
    }
    @Test void effectiveExpiryPaginationAndLiteralSearchAreConsistent(){
        order("COINS","mock","USD","PENDING",499,day.atTime(1,0),null);
        String expired=order("COINS","mock","USD","PENDING",499,day.atTime(2,0),null);jdbc.update("UPDATE nova_payment_order SET expires_at=? WHERE id=?",day.atTime(2,30),expired);
        order("COINS","mock","USD","CANCELLED",499,day.atTime(3,0),null);
        filter.put("status","EXPIRED");assertEquals(1,n(service.orders(filter,RevenueAccess.ADMIN),"total"));assertEquals("EXPIRED",rows().get(0).get("status"));
        filter.put("status","PENDING");assertEquals(1,n(service.orders(filter,RevenueAccess.ADMIN),"total"));
        filter.put("status","UNPAID");filter.put("size","1");filter.put("page","999");assertEquals(3,n(service.orders(filter,RevenueAccess.ADMIN),"total"));assertEquals(3,n(service.orders(filter,RevenueAccess.ADMIN),"page"));
        filter.put("email",email);assertEquals(3,n(service.orders(filter,RevenueAccess.ADMIN),"total"));
        filter.put("email","%_'");assertEquals(0,n(service.orders(filter,RevenueAccess.ADMIN),"total"));filter.put("email","' OR 1=1 --");assertEquals(0,n(service.orders(filter,RevenueAccess.ADMIN),"total"));
    }
    @Test void purchaseTypeFiltersTheSameSubscriptionTypesShownInTheList(){
        order("TIME","paypal","USD","PAID",999,day.minusDays(1).atTime(2,0),day.minusDays(1).atTime(2,1));
        String repeat=order("TIME","paypal","USD","PAID",999,day.atTime(1,0),day.atTime(1,1));
        order("COINS","stripe","USD","PAID",499,day.atTime(2,0),day.atTime(2,1));
        String initial=order("COINS","stripe","USD","PENDING",499,day.atTime(3,0),null);
        jdbc.update("UPDATE nova_payment_order SET checkout_type='SUBSCRIPTION' WHERE id=?",initial);
        String renewal=order("COINS","stripe","USD","PAID",499,day.atTime(4,0),day.atTime(4,1));
        jdbc.update("UPDATE nova_payment_order SET charge_type='RENEWAL' WHERE id=?",renewal);

        assertEquals(4,n(service.orders(filter,RevenueAccess.ADMIN),"total"));
        filter.put("purchaseType","SUBSCRIPTION");
        assertEquals(1,n(service.orders(filter,RevenueAccess.ADMIN),"total"));
        assertEquals(initial,rows().get(0).get("id"));
        assertEquals("SUBSCRIPTION",rows().get(0).get("purchase_type"));
        filter.put("status","PAID");
        assertEquals(0,n(service.orders(filter,RevenueAccess.ADMIN),"total"));
        filter.put("purchaseType","RENEWAL");
        assertEquals(2,n(service.orders(filter,RevenueAccess.ADMIN),"total"));
        assertEquals(renewal,rows().get(0).get("id"));
        assertEquals(repeat,rows().get(1).get("id"));
        assertTrue(rows().stream().allMatch(row->"RENEWAL".equals(row.get("purchase_type"))));
        filter.put("size","1");filter.put("page","2");
        assertEquals(repeat,rows().get(0).get("id"));
        assertEquals(3,n(summary(),"paidOrders"));
    }
    @Test void filtersRegistrationDayUsingOrderCreationAcrossUtcMinusSevenMidnight() {
        jdbc.update("UPDATE nova_user SET created_at=FROM_UNIXTIME(?) WHERE subject=?",
            day.atTime(6, 45).toEpochSecond(ZoneOffset.UTC), subject);
        String sameDay = order("TIME", "stripe", "USD", "PAID", 499, day.atTime(6, 59), day.atTime(7, 15));
        String laterDay = order("TIME", "stripe", "USD", "PAID", 499, day.atTime(7, 1), day.atTime(7, 20));
        order("TIME", "stripe", "USD", "PENDING", 499, day.atTime(8, 0), null);
        filter.put("timezone", "UTC-07:00");
        filter.put("dateField", "paid");
        filter.put("status", "PAID");
        filter.put("purchaseType", "SUBSCRIPTION");
        assertEquals(2, n(service.orders(filter,RevenueAccess.ADMIN), "total"));
        filter.put("registrationTiming", "FIRST_DAY");
        assertEquals(1, n(service.orders(filter,RevenueAccess.ADMIN), "total"));
        assertEquals(sameDay, rows().get(0).get("id"));
        filter.put("registrationTiming", "AFTER_FIRST_DAY");
        assertEquals(1, n(service.orders(filter,RevenueAccess.ADMIN), "total"));
        assertEquals(laterDay, rows().get(0).get("id"));
        assertEquals(2, n(summary(), "paidOrders"));
        jdbc.update("DELETE FROM nova_user WHERE subject=?", subject);
        assertEquals(0, n(service.orders(filter,RevenueAccess.ADMIN), "total"));
        filter.remove("registrationTiming");
        assertEquals(2, n(service.orders(filter,RevenueAccess.ADMIN), "total"));
    }
    @Test void firstDayPaidUsersAreDistinctAndCoinsRevenueExcludesRenewals(){
        order("COINS","stripe","USD","PAID",499,day.atTime(1,0),day.atTime(1,1));
        order("TIME","stripe","USD","PAID",799,day.atTime(2,0),day.atTime(2,1));
        String renewal=order("COINS","stripe","USD","PAID",2990,day.atTime(3,0),day.atTime(3,1));
        jdbc.update("UPDATE nova_payment_order SET charge_type='RENEWAL' WHERE id=?",renewal);
        order("COINS","stripe","USD","PAID",599,day.minusDays(1).atTime(23,30),day.atTime(4,0));
        Map<String,Object> stats=summary();
        assertEquals(3,n(stats,"firstDayPaidOrders"));
        assertEquals(1,n(stats,"firstDayPaidUsers"));
        assertEquals(1098,n(stats,"coinsRevenueMinor"));
        assertEquals(2990,n(stats,"renewalRevenueMinor"));
    }
    @Test void dailyRechargeIncludesRepeatPurchasesButExcludesOnlyAutomaticRenewals(){
        order("COINS","stripe","USD","PAID",1000,day.minusDays(2).atStartOfDay(),day.atTime(1,0));
        String initial=order("TIME","stripe","USD","PAID",2000,day.minusDays(1).atStartOfDay(),day.atTime(2,0));
        String repeat=order("TIME","stripe","USD","PAID",3000,day.atTime(3,0),day.atTime(3,1));
        jdbc.update("UPDATE nova_payment_order SET checkout_type='SUBSCRIPTION' WHERE id IN (?,?)",initial,repeat);
        String automatic=order("TIME","stripe","USD","PAID",4999,day.atTime(4,0),day.atTime(4,1));
        jdbc.update("UPDATE nova_payment_order SET charge_type='RENEWAL' WHERE id=?",automatic);
        order("TIME","stripe","USD","PENDING",8000,day.atTime(5,0),null);
        order("COINS","stripe","USD","PAID",7000,day.minusDays(1).atStartOfDay(),day.plusDays(1).atStartOfDay());
        order("COINS","stripe","EUR","PAID",9000,day.atTime(6,0),day.atTime(6,1));
        order("TIME","mock","USD","PAID",600,day.atTime(7,0),day.atTime(7,1));
        order("TIME","mock","USD","PAID",700,day.atTime(8,0),day.atTime(8,1));
        filter.put("mode","live");
        assertEquals(10999,n(summary(),"revenueMinor"));
        assertEquals(6000,n(summary(),"dailyRechargeRevenueMinor"));
        filter.put("kind","TIME");assertEquals(5000,n(summary(),"dailyRechargeRevenueMinor"));
        filter.put("mode","mock");assertEquals(1300,n(summary(),"dailyRechargeRevenueMinor"));
        filter.remove("kind");filter.put("mode","all");assertEquals(7300,n(summary(),"dailyRechargeRevenueMinor"));
        filter.put("operator","no-such-operator");assertEquals(0,n(summary(),"dailyRechargeRevenueMinor"));
    }
    @Test void checkoutExpiryAloneNeverCountsAsAPaymentSubmission() {
        String abandoned=order("COINS","stripe","USD","EXPIRED",499,day.atTime(9,0),null);
        jdbc.update("INSERT INTO nova_stripe_checkout(order_id,session_id,customer_id,environment,created_at) VALUES (?,?,?,'live',?)",
            abandoned,"cs_"+id(),"cus_"+id(),day.atTime(9,0));
        failure(abandoned,"STRIPE","SESSION_EXPIRED","checkout.session.expired","");
        jdbc.update("UPDATE nova_payment_failure SET code='checkout_expired' WHERE order_id=?",abandoned);
        Map<String,Object> empty=summary();
        assertEquals(1,n(empty,"totalOrders"));
        assertEquals(1,n(empty,"firstDayOrders"));
        assertEquals(0,n(empty,"paidUsers"));
        assertEquals(0,n(empty,"revenueMinor"));
        assertEquals(0,n(empty,"cardSubmittedOrders"));
        assertEquals(0,n(empty,"cardSubmittedPaidOrders"));
        assertEquals(1,rows().size());

        String declined=order("TIME","stripe","USD","EXPIRED",499,day.atTime(10,0),null);
        failure(declined,"STRIPE","INITIAL","payment_intent.payment_failed","pi_declined");
        failure(declined,"STRIPE","SESSION_EXPIRED","checkout.session.expired","");
        String recovered=order("COINS","stripe","USD","PAID",499,day.atTime(11,0),day.atTime(14,0));
        failure(recovered,"STRIPE","INITIAL","charge.failed","pi_retry");
        failure(recovered,"STRIPE","INITIAL","payment_intent.payment_failed","pi_retry");
        Map<String,Object> mixed=summary();
        assertEquals(3,n(mixed,"totalOrders"));
        assertEquals(3,n(mixed,"firstDayOrders"));
        assertEquals(1,n(mixed,"paidUsers"));
        assertEquals(1,n(mixed,"paidOrders"));
        assertEquals(2,n(mixed,"cardSubmittedOrders"));
        assertEquals(1,n(mixed,"cardSubmittedPaidOrders"));
        assertEquals(499,n(mixed,"revenueMinor"));
        assertEquals(3,rows().size());
    }
    @Test void rateCountsOnlyOrdersWithVerifiedCardSubmissions() {
        order("COINS","stripe","USD","PAID",499,day.atTime(8,0),day.plusDays(1).atTime(8,1));
        String declined=order("TIME","stripe","USD","EXPIRED",499,day.atTime(9,0),null);
        failure(declined,"STRIPE","INITIAL","payment_intent.payment_failed","pi_declined");
        failure(declined,"STRIPE","INITIAL","charge.failed","pi_declined");
        String authenticating=order("TIME","stripe","USD","PENDING",499,day.atTime(10,0),null);
        failure(authenticating,"STRIPE","INITIAL","invoice.payment_action_required","pi_pending");
        String abandoned=order("COINS","stripe","USD","EXPIRED",499,day.atTime(11,0),null);
        jdbc.update("INSERT INTO nova_stripe_checkout(order_id,session_id,customer_id,environment,created_at) VALUES (?,'cs_abandoned','cus_abandoned','live',?)",abandoned,day.atTime(11,0));
        failure(abandoned,"STRIPE","SESSION_EXPIRED","checkout.session.expired","");
        failure(abandoned,"BROWSER","CONFIRM","client.reported","");
        failure(abandoned,"STRIPE","INITIAL","invoice.payment_failed","pi_missingcard");
        String renewal=order("TIME","stripe","USD","PAID",499,day.atTime(12,0),day.atTime(12,1));
        jdbc.update("UPDATE nova_payment_order SET charge_type='RENEWAL' WHERE id=?",renewal);
        jdbc.update("INSERT INTO nova_stripe_invoice(id,subscription_id,order_id,billing_reason,period_end,created_at) VALUES ('in_recovered','sub_sample',?,'subscription_cycle',?,?)",renewal,day.plusDays(7).atStartOfDay(),day.atTime(12,0));
        renewalFailure(declined,"in_recovered", day.atTime(11,0));
        renewalFailure(declined,"in_unpaid", day.atTime(11,1));
        renewalFailure(declined,"in_unpaid", day.atTime(11,2));
        String browserDeclined=order("TIME","stripe","USD","EXPIRED",499,day.atTime(12,30),null);
        jdbc.update("INSERT INTO nova_stripe_checkout(order_id,session_id,customer_id,environment,created_at) VALUES (?,'cs_declined','cus_declined','live',?)",browserDeclined,day.atTime(12,30));
        jdbc.update("INSERT INTO nova_payment_failure(dedupe_key,order_id,environment,source,stage,event_type,code,reason,advice,happened_at,created_at) VALUES (?,?,'live','BROWSER','CONFIRM','client.reported','paymentFailed','test','test',?,?)",
            id(),browserDeclined,day.atTime(12,31),day.atTime(12,31));
        order("COINS","mock","USD","PAID",499,day.atTime(13,0),day.atTime(13,1));
        Map<String,Object> metrics=summary();
        assertEquals(7,n(metrics,"totalOrders"));
        assertEquals(7,n(metrics,"firstDayOrders"));
        assertEquals(2,n(metrics,"paidOrders"));
        assertEquals(4,n(metrics,"cardSubmittedOrders"));
        assertEquals(1,n(metrics,"cardSubmittedPaidOrders"));
        assertEquals(2,n(metrics,"cardRenewalAttempts"));
        assertEquals(1,n(metrics,"cardRenewalPaid"));
        filter.put("orderId",renewal);
        assertEquals(0,n(summary(),"cardSubmittedOrders"));
        assertEquals(0,n(summary(),"cardSubmittedPaidOrders"));
        filter.remove("orderId");
        filter.put("mode","mock");
        assertEquals(0,n(summary(),"cardSubmittedOrders"));
    }
    private void failure(String orderId,String source,String stage,String type,String intent) {
        jdbc.update("INSERT INTO nova_payment_failure(dedupe_key,order_id,environment,source,stage,event_type,payment_intent_id,reason,advice,happened_at,created_at) VALUES (?,?,'live',?,?,?,?, 'test','test',?,?)",
            id(),orderId,source,stage,type,intent,day.atTime(13,10),day.atTime(13,10));
    }
    private void renewalFailure(String originalOrder,String invoice,LocalDateTime attemptedAt) {
        jdbc.update("INSERT INTO nova_payment_failure(dedupe_key,order_id,environment,source,stage,event_type,code,error_type,reason,advice,invoice_id,subscription_id,currency,amount_minor,happened_at,created_at) VALUES (?,?,'live','STRIPE','RENEWAL','invoice.payment_failed','card_declined','card_error','test','test',?,'sub_sample','USD',499,?,?)",
            id(),originalOrder,invoice,attemptedAt,attemptedAt);
    }
    @Test void chinaDayBoundariesAndRegistrationTimestampsUseEpoch(){
        jdbc.update("UPDATE nova_user SET created_at=FROM_UNIXTIME(?) WHERE subject=?",day.minusDays(1).atTime(20,0).toEpochSecond(ZoneOffset.UTC),subject);
        order("COINS","mock","USD","PAID",499,day.minusDays(1).atTime(21,0),day.minusDays(1).atTime(22,0));
        order("COINS","mock","USD","PAID",999,day.atTime(16,0),day.atTime(16,0));
        filter.put("timezone","Asia/Shanghai");filter.put("registeredFrom",day.toString());filter.put("registeredTo",day.toString());
        Map<String,Object> s=summary();assertEquals(1,n(s,"paidOrders"));assertEquals(499,n(s,"firstDayRevenueMinor"));assertEquals(1,n(s,"totalOrders"));assertEquals(day.minusDays(1).atTime(20,0).toInstant(ZoneOffset.UTC).toString(),rows().get(0).get("registered_at"));
    }
    @Test void preservesUnattributedAndHistoricalUsersAndFiltersOperator(){
        String order=order("COINS","mock","USD","PAID",499,day.atTime(1,0),day.atTime(2,0));
        filter.put("platform","organic");assertEquals(1,n(service.orders(filter,RevenueAccess.ADMIN),"total"));
        filter.put("operator","not-present");assertEquals(0,n(summary(),"paidOrders"));filter.remove("operator");
        jdbc.update("DELETE FROM nova_user WHERE subject=?",subject);assertEquals(1,n(service.orders(filter,RevenueAccess.ADMIN),"total"));assertEquals(order,rows().get(0).get("id"));assertEquals(499,n(summary(),"revenueMinor"));
    }
    @Test void attributedOrdersMatchHistoricalOperatorWithoutDuplication(){
        String name=id();jdbc.update("INSERT INTO nova_ad_product(name,enabled) VALUES (?,TRUE)",name);
        long product=jdbc.queryForObject("SELECT id FROM nova_ad_product WHERE name=?",Long.class,name);
        jdbc.update("INSERT INTO nova_ad_link(traffic_id,name,platform,operator_name,product_id,drama_id,deleted,enabled,created_at) VALUES (?,?,'facebook',?,?,1,TRUE,FALSE,?)","t"+id(),name,name,product,day.atStartOfDay());
        long link=jdbc.queryForObject("SELECT id FROM nova_ad_link WHERE name=?",Long.class,name);String visit=id();
        jdbc.update("INSERT INTO nova_ad_visit(id,visitor_id,link_id,params,source_url,ip,ua,created_at) VALUES (?,?,?,'{}','https://example.test/','','',?)",visit,id(),link,day.atTime(1,0));
        String paid=order("COINS","mock","USD","PAID",499,day.atTime(2,0),day.atTime(3,0));
        jdbc.update("INSERT INTO nova_ad_order(order_id,visit_id,created_at) VALUES (?,?,?)",paid,visit,day.atTime(2,0));
        filter.put("operator",name);filter.put("platform","facebook");assertEquals(1,n(service.orders(filter,RevenueAccess.ADMIN),"total"));assertEquals(499,n(summary(),"revenueMinor"));assertEquals(name,rows().get(0).get("operator_name"));
        filter.put("platform","organic");assertEquals(0,n(service.orders(filter,RevenueAccess.ADMIN),"total"));
    }
    @Test void invalidFiltersFailAndOnlyAdminsMayReadFinancialData() throws Exception {
        for(String key:Arrays.asList("page","size","status","timezone","currency","from","mode","dateField","purchaseType","registrationTiming")){Map<String,String> invalid=new HashMap<>(filter);invalid.put(key,"invalid");assertThrows(ResponseStatusException.class,()->service.orders(invalid,RevenueAccess.ADMIN));}
        for(String path:Arrays.asList("/api/admin/orders","/api/admin/orders/report","/api/admin/orders/options")){
            mvc.perform(get(path)).andExpect(status().isForbidden());mvc.perform(get(path).with(oidcLogin())).andExpect(status().isForbidden());
        }
        MockHttpSession session=new MockHttpSession();session.setAttribute("NOVA_ADMIN_AUTH",Boolean.TRUE);
        mvc.perform(get("/api/admin/orders").session(session).param("subject",subject).param("from",day.toString()).param("to",day.toString())).andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(0));
    }
}
