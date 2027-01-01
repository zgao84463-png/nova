package com.shortdrama;

import com.shortdrama.service.*;
import com.shortdrama.config.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import java.time.*;
import java.util.concurrent.*;
import com.shortdrama.controller.BillingController;
import org.springframework.dao.DeadlockLoserDataAccessException;
import org.springframework.transaction.annotation.Propagation;
import java.nio.charset.StandardCharsets;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.test.util.ReflectionTestUtils;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;

/** Real MySQL transactions and web security, with Stripe API substituted; no external payments or pixels. */
@SpringBootTest(properties={"app.job-recovery-enabled=false","app.google-client-id=","app.google-client-secret=","app.billing.mode=stripe_test",
    "app.stripe.secret-key=sk_test_123456789012345678901234567890","app.stripe.publishable-key=pk_test_123456789012345678901234567890","app.stripe.webhook-secret=whsec_123456789012345678901234567890"})
@AutoConfigureMockMvc
@Transactional
class StripeBillingIntegrationTest {
    @Autowired PaymentFailureService failures;
    @Autowired SiteWebhookService siteWebhook;
    private BillingController confirmation() {
        AccountIdentityService identity=mock(AccountIdentityService.class);
        when(identity.purchaseSubject()).thenReturn(subject);
        return new BillingController(billing,identity,null);
    }
    private void cleanupPayment(String product,String eventId) {
        jdbc.update("DELETE FROM nova_stripe_event WHERE id=?",eventId);
        jdbc.update("DELETE FROM nova_stripe_invoice WHERE order_id=?",oid);
        jdbc.update("DELETE FROM nova_stripe_subscription WHERE order_id=?",oid);
        jdbc.update("DELETE FROM nova_stripe_checkout WHERE order_id=?",oid);
        jdbc.update("DELETE FROM nova_stripe_customer WHERE subject=?",subject);
        jdbc.update("DELETE FROM nova_coin_ledger WHERE subject=?",subject);
        jdbc.update("DELETE FROM nova_account_activity WHERE subject=?",subject);
        jdbc.update("DELETE FROM nova_payment_order WHERE subject=?",subject);
        jdbc.update("DELETE FROM nova_wallet WHERE subject=?",subject);
        jdbc.update("DELETE FROM nova_billing_product WHERE id=?",product);
    }
    @RepeatedTest(10) @Transactional(propagation=Propagation.NOT_SUPPORTED)
    void parallelConfirmationsAndWebhookGrantExactlyOnce() throws Exception {
        String product=create("COINS").get("product_id").toString();
        String eventId="evt_"+oid;
        ExecutorService pool=Executors.newFixedThreadPool(3);
        try {
            session.put("status","complete");session.put("payment_status","paid");
            BillingController controller=confirmation();
            CyclicBarrier start=new CyclicBarrier(3);
            Callable<String> browser=()->{
                start.await(5,TimeUnit.SECONDS);
                return ((Map)controller.capture(oid).get("data")).get("status").toString();
            };
            Future<String> a=pool.submit(browser),b=pool.submit(browser);
            Future<String> callback=pool.submit(()->{
                start.await(5,TimeUnit.SECONDS);deliver(eventId);return "done";
            });
            assertEquals("PAID",a.get(15,TimeUnit.SECONDS));
            assertEquals("PAID",b.get(15,TimeUnit.SECONDS));
            assertEquals("done",callback.get(15,TimeUnit.SECONDS));
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_stripe_invoice WHERE order_id=?",Integer.class,oid));
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_account_activity WHERE subject=? AND event_name='PAYMENT'",Integer.class,subject));
            assertEquals(700L,jdbc.queryForObject("SELECT coins FROM nova_wallet WHERE subject=?",Long.class,subject));
        } finally {
            pool.shutdownNow();pool.awaitTermination(10,TimeUnit.SECONDS);
            cleanupPayment(product,eventId);
        }
    }
    @Test @Transactional(propagation=Propagation.NOT_SUPPORTED)
    void deadlockAfterSubscriptionWriteRollsBackBeforeRetry() throws Exception {
        String product=create("TIME").get("product_id").toString();
        String eventId="evt_"+oid;
        try {
            session.put("status","complete");session.put("payment_status","paid");
            java.util.concurrent.atomic.AtomicInteger calls=new java.util.concurrent.atomic.AtomicInteger();
            doAnswer(call->{
                assertEquals(Integer.valueOf(java.sql.Connection.TRANSACTION_READ_COMMITTED),
                    org.springframework.transaction.support.TransactionSynchronizationManager.getCurrentTransactionIsolationLevel());
                if(calls.incrementAndGet()==1) throw new DeadlockLoserDataAccessException("simulated victim",null);
                return invoice;
            }).when(api).request(eq("GET"),eq("/v1/invoices/in_first"),anyMap(),nullable(String.class));
            BillingController controller=confirmation();
            assertEquals("PAID",((Map)controller.capture(oid).get("data")).get("status"));
            assertEquals(2,calls.get());
            assertEquals("PAID",((Map)controller.capture(oid).get("data")).get("status"));
            assertEquals(2,calls.get());
            calls.set(0);
            byte[] bytes=event(eventId,"invoice.paid",invoice);
            String sig=signature(bytes,Instant.now().getEpochSecond());
            siteWebhook.receive(bytes,sig);siteWebhook.receive(bytes,sig);
            assertEquals(2,calls.get());
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_stripe_event WHERE id=?",Integer.class,eventId));
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_account_activity WHERE subject=? AND event_name='PAYMENT'",Integer.class,subject));
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_stripe_subscription WHERE order_id=? AND entitlement_until IS NOT NULL",Integer.class,oid));
        } finally {cleanupPayment(product,eventId);}
    }

    @Autowired JdbcTemplate jdbc;@Autowired BillingService billing;@Autowired StripeBillingService stripe;@Autowired StripeProperties config;
    @Autowired MockMvc mvc;@Autowired ObjectMapper json;@MockBean StripeClient api;
    @Autowired BillingProperties billingConfig;@Autowired AdminOrderService orders;
    @Autowired org.springframework.transaction.PlatformTransactionManager transactionManager;
    Integer firstDays,secondDays;int repeatDays=3,vipHours=168;boolean failSchedule;Map<String,Object> schedule;
    String subject,oid,expectedCheckoutAmount="499",productCheckoutType="DEFAULT";Map<String,Object> session,sub,invoice,pi;
    boolean cachedLegacyCheckout;
    String expandedCustomerEmail;
    static Map<String,Object> m(Object... a){Map<String,Object> r=new LinkedHashMap<>();for(int i=0;i<a.length;i+=2)r.put(a[i].toString(),a[i+1]);return r;}
    @BeforeEach void setup(){
        ReflectionTestUtils.setField(stripe,"renewalClockStartEpoch",0L);
        ReflectionTestUtils.setField(stripe,"renewalClockEndEpoch",Long.MAX_VALUE);
        subject="stripe-it-"+UUID.randomUUID();jdbc.update("UPDATE nova_stripe_settings SET enabled=TRUE,default_checkout_type='SUBSCRIPTION' WHERE id=1");
        when(api.request(anyString(),anyString(),anyMap(),nullable(String.class))).thenAnswer(call->{
            String method=call.getArgument(0),path=call.getArgument(1);Map<String,String> form=call.getArgument(2);
            if(path.equals("/v1/customers"))return m("id","cus_test","livemode",false);
            if(path.equals("/v1/customers/cus_test")){
                if("POST".equals(method))expandedCustomerEmail=form.get("email");
                return m("id","cus_test","livemode",false,"email",expandedCustomerEmail==null?"":expandedCustomerEmail);
            }
            if(path.equals("/v1/coupons"))return m("id","coupon_first","livemode",false,"amount_off",Long.parseLong(form.get("amount_off")),"duration","once");
            if(path.equals("/v1/checkout/sessions")){assertEquals("custom",form.get("ui_mode"));assertEquals("en",form.get("locale"));assertEquals("card",form.get("payment_method_types[0]"));assertEquals("never",form.get("wallet_options[link][display]"));assertEquals(expectedCheckoutAmount,form.get("line_items[0][price_data][unit_amount]"));if(cachedLegacyCheckout&&form.containsKey("expand[]"))throw new StripeFailureException("Cached checkout","idempotency_error","","idempotency_error","","",400);return checkoutFixture(form);}
            if(path.equals("/v1/checkout/sessions/cs_test/expire")){session.put("status","expired");return session;}
            if(path.equals("/v1/checkout/sessions/cs_test"))return checkoutFixture(form);
            if(path.equals("/v1/subscriptions/sub_test")){if(method.equals("POST"))sub.put("cancel_at_period_end",true);return sub;}
            if(path.startsWith("/v1/invoices/"))return invoice;
            if(path.equals("/v1/prices")&&method.equals("POST"))return m("id","price_"+form.get("recurring[interval_count]"),"livemode",false,"unit_amount",Long.parseLong(form.get("unit_amount")),"currency","usd","recurring",m("interval","day","interval_count",Long.parseLong(form.get("recurring[interval_count]"))));
            if(path.equals("/v1/subscription_schedules")){if(schedule==null)schedule=m("id","sub_sched_test","livemode",false,"subscription","sub_test","status","active","metadata",m(),"current_phase",m("start_date",sub.get("start_date")));sub.put("schedule","sub_sched_test");return schedule;}
            if(path.equals("/v1/subscription_schedules/sub_sched_test/release")){sub.remove("schedule");return m("id","sub_sched_test","livemode",false,"status","released");}
            if(path.equals("/v1/subscription_schedules/sub_sched_test")){
                if(method.equals("POST")){if(failSchedule)throw new IllegalStateException("Test Stripe schedule unavailable");List<Map<String,Object>> phases=new ArrayList<>();for(int i=0;i<3;i++){String pre="phases["+i+"]";Map<String,Object> phase=m("start_date",Long.parseLong(form.get(pre+"[start_date]")),"end_date",Long.parseLong(form.get(pre+"[end_date]")),"items",Arrays.asList(m("price",form.get(pre+"[items][0][price]"),"quantity",1)));if("true".equals(form.get(pre+"[trial]")))phase.put("trial_end",phase.get("end_date"));if(form.containsKey(pre+"[billing_cycle_anchor]"))phase.put("billing_cycle_anchor",form.get(pre+"[billing_cycle_anchor]"));phases.add(phase);}schedule.put("metadata",m("order_id",oid,"origin","nova"));schedule.put("phases",phases);}return schedule;
            }
            if(path.equals("/v1/prices/price_test"))return m("unit_amount",499,"currency","usd","recurring",m("interval","day","interval_count",3));
            if(path.equals("/v1/payment_intents/pi_test"))return pi;
            throw new AssertionError(path);
        });
    }
    private Map<String,Object> checkoutFixture(Map<String,String> form){
        if(expandedCustomerEmail==null||!"customer".equals(form.get("expand[]")))return session;
        Map<String,Object> expanded=new LinkedHashMap<>(session);
        expanded.put("customer",m("id","cus_test","email",expandedCustomerEmail,"livemode",false));
        return expanded;
    }
    @Test void checkoutUsesExpandedEmailOnCreationAndReuse(){
        expandedCustomerEmail="checkout-fixture@example.test";
        create("COINS");
        Map<String,Object> result=billing.checkout(subject,oid);
        assertEquals(expandedCustomerEmail,result.get("email"));
        assertEquals(true,result.get("emailLocked"));
        verify(api).request(eq("POST"),eq("/v1/checkout/sessions"),argThat(f->"customer".equals(f.get("expand[]"))),eq("nova-checkout-"+oid));
        verify(api).request(eq("GET"),eq("/v1/checkout/sessions/cs_test"),eq(Collections.singletonMap("expand[]","customer")),isNull());
        verify(api,never()).request(eq("GET"),eq("/v1/customers/cus_test"),anyMap(),isNull());
    }
    @Test void novaGuestUsesOneStripeAliasAndKeepsSiteIdentity() {
        jdbc.update("INSERT INTO nova_user(subject,display_name,email,account_kind) VALUES (?,'Guest','','GUEST')",subject);
        create("COINS");

        Map<String,Object> checkout=billing.checkout(subject,oid);
        String email=(String)checkout.get("email");
        assertTrue(email.matches("guest-[a-f0-9]{32}@checkout\\.nova\\.invalid"));
        assertEquals(true,checkout.get("emailLocked"));
        verify(api,times(1)).request(eq("POST"),eq("/v1/customers/cus_test"),eq(Collections.singletonMap("email",email)),isNull());
        assertEquals("",jdbc.queryForObject("SELECT email FROM nova_user WHERE subject=?",String.class,subject));

        jdbc.update("UPDATE nova_user SET email='returning@example.test',account_kind='EMAIL' WHERE subject=?",subject);
        Map<String,Object> signedInCheckout=billing.checkout(subject,oid);
        assertEquals("returning@example.test",signedInCheckout.get("email"));
        assertEquals(true,signedInCheckout.get("emailLocked"));
    }
    @Test void checkoutRecoversSessionCachedWithLegacyParameters(){
        cachedLegacyCheckout=true;
        create("COINS");
        verify(api,times(2)).request(eq("POST"),eq("/v1/checkout/sessions"),anyMap(),eq("nova-checkout-"+oid));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_stripe_checkout WHERE order_id=?",Integer.class,oid));
    }
    Map<String,Object> create(String kind){return create(kind,null,"");}
    Map<String,Object> create(String kind,Integer displayPrice,String displayUnit){return create(kind,displayPrice,displayUnit,null);}
    Map<String,Object> create(String kind,Integer displayPrice,String displayUnit,Integer first){
        String pid="stripe-it-"+UUID.randomUUID().toString().substring(0,8);BillingService.Product p=new BillingService.Product();
        p.title="Stripe test plan";p.kind=kind;p.priceMinor=499;p.coins=kind.equals("COINS")?700:0;p.bonusCoins=kind.equals("COINS")?100:0;p.durationHours=kind.equals("TIME")?vipHours:0;p.billingInterval="day";p.intervalCount=repeatDays;p.firstRenewalDays=firstDays;p.secondRenewalDays=secondDays;
        p.displayPriceMinor=displayPrice;p.displayPriceUnit=displayUnit;
        p.initialPriceMinor=first;
        p.checkoutType=productCheckoutType;
        billing.saveProduct(pid,p);Map<String,Object> order=billing.createOrder(subject,pid,UUID.randomUUID().toString());oid=order.get("id").toString();
        long now=Instant.now().getEpochSecond();
        session=m("id","cs_test","livemode",false,"client_secret","cs_test_secret_12345678901234567890","status","open","payment_status","unpaid","customer","cus_test","subscription","sub_test","client_reference_id",oid,"metadata",m("order_id",oid,"origin","nova"),"amount_total",499,"currency","usd","expires_at",now+1900,"payment_intent","pi_test");
        sub=m("id","sub_test","livemode",false,"customer","cus_test","status","active","cancel_at_period_end",false,"metadata",m("order_id",oid,"origin","nova"),"latest_invoice","in_first","start_date",now,"items",m("data",Arrays.asList(m("price",m("id","price_first","product","prod_test","unit_amount",499,"currency","usd","recurring",m("interval","day","interval_count",3))))));
        invoice=invoice("in_first","subscription_create",now+3*86400);pi=m("id","pi_test","livemode",false,"status","succeeded","amount_received",499,"currency","usd","customer","cus_test","metadata",m("order_id",oid,"origin","nova"));
        if(first!=null){
            session.put("amount_total",first);pi.put("amount_received",first);for(String k:Arrays.asList("amount_paid","amount_due","total"))invoice.put(k,first);
            List<Map<String,Object>> lines=(List<Map<String,Object>>)((Map)invoice.get("lines")).get("data");
            if(first<499)lines.get(0).put("discount_amounts",Arrays.asList(m("amount",499-first)));
            if(first>499){lines=new ArrayList<>(lines);lines.add(m("amount",first-499,"quantity",1,"price",m("unit_amount",first-499,"currency","usd")));((Map)invoice.get("lines")).put("data",lines);}
        }
        billing.checkout(subject,oid);return order;
    }
    Map<String,Object> invoice(String id,String reason,long end){return m("id",id,"livemode",false,"subscription","sub_test","status","paid","paid",true,"customer","cus_test","amount_paid",499,"amount_due",499,"total",499,"currency","usd","billing_reason",reason,"lines",m("has_more",false,"data",Arrays.asList(m("amount",499,"quantity",1,"proration",false,"period",m("start",end-3*86400,"end",end),"price",m("unit_amount",499,"currency","usd","recurring",m("interval","day","interval_count",3))))));}
    byte[] event(String eid,String type,Map<String,Object> object) throws Exception{return json.writeValueAsBytes(m("id",eid,"type",type,"livemode",false,"data",m("object",object)));}
    String signature(byte[] body,long timestamp) throws Exception{Mac mac=Mac.getInstance("HmacSHA256");mac.init(new SecretKeySpec(config.getWebhookSecret().getBytes(StandardCharsets.UTF_8),"HmacSHA256"));mac.update((timestamp+".").getBytes(StandardCharsets.UTF_8));StringBuilder hex=new StringBuilder();for(byte b:mac.doFinal(body))hex.append(String.format("%02x",b&255));return "t="+timestamp+",v1="+hex;}
    void deliver(String eid) throws Exception{byte[] body=event(eid,"invoice.paid",invoice);stripe.webhook(body,signature(body,Instant.now().getEpochSecond()));}
    Map<String,Object> phaseInvoice(String id,int startDay,int days){long start=((Number)sub.get("start_date")).longValue()+startDay*86400L;Map<String,Object> result=invoice(id,startDay==0?"subscription_create":"subscription_cycle",start+days*86400L);Map<String,Object> line=(Map<String,Object>)((List)((Map)result.get("lines")).get("data")).get(0);line.put("period",m("start",start,"end",start+days*86400L));line.put("price",m("unit_amount",499,"currency","usd","recurring",m("interval","day","interval_count",days)));return result;}
    long enableClock(String kind,Integer initial){
        firstDays=3;secondDays=7;repeatDays=7;create(kind,null,"",initial);
        long start=Instant.parse("2026-11-07T12:34:56Z").getEpochSecond();sub.put("start_date",start);
        Map<String,Object> line=(Map<String,Object>)((List)((Map)invoice.get("lines")).get("data")).get(0);line.put("period",m("start",start,"end",start+3*86400L));
        ReflectionTestUtils.setField(stripe,"renewalClockStartEpoch",start);
        return Instant.parse("2026-11-11T08:00:00Z").getEpochSecond();
    }
    Map<String,Object> clockInvoice(String id,long start,int days){
        Map<String,Object> result=phaseInvoice(id,1,days);result.put("billing_reason","subscription_update");
        Map<String,Object> line=(Map<String,Object>)((List)((Map)result.get("lines")).get("data")).get(0);line.put("period",m("start",start,"end",start+days*86400L));return result;
    }
    Map<String,Object> bridgeInvoice(long end){
        Map<String,Object> result=clockInvoice("in_bridge",((Number)sub.get("start_date")).longValue(),3);
        for(String key:Arrays.asList("amount_due","amount_paid","total"))result.put(key,0);
        Map<String,Object> line=(Map<String,Object>)((List)((Map)result.get("lines")).get("data")).get(0);line.put("amount",0);((Map)line.get("period")).put("end",end);return result;
    }
    @Test void newSubscriptionClockChargesInitialImmediatelyAndRenewsAtShanghai16() throws Exception{
        long aligned=enableClock("COINS",99);deliver("evt_clockInitial");deliver("evt_clockInitialReplay");
        verify(api,times(1)).request(eq("POST"),eq("/v1/subscription_schedules/sub_sched_test"),argThat(f->"true".equals(f.get("phases[0][trial]"))&&Long.toString(aligned).equals(f.get("phases[0][end_date]"))&&"phase_start".equals(f.get("phases[1][billing_cycle_anchor]"))&&"none".equals(f.get("proration_behavior"))),anyString());
        assertEquals(700L,((Number)billing.account(subject).get("coins")).longValue());
        invoice=bridgeInvoice(aligned);deliver("evt_clockBridge");deliver("evt_clockBridgeReplay");
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_stripe_invoice WHERE subscription_id='sub_test'",Integer.class));
        for(int i=0;i<4;i++){invoice=clockInvoice("in_clock"+i,aligned+i*7*86400L,7);deliver("evt_clock"+i);deliver("evt_clockReplay"+i);}
        assertEquals(3500L,((Number)billing.account(subject).get("coins")).longValue());
        assertEquals(4,jdbc.queryForObject("SELECT COUNT(*) FROM nova_payment_order WHERE subject=? AND charge_type='RENEWAL' AND price_minor=499",Integer.class,subject));
    }
    @Test void subscriptionsBeforeClockCutoffKeepExactLegacyTimestamps() throws Exception{
        enableClock("COINS",null);long start=((Number)sub.get("start_date")).longValue();ReflectionTestUtils.setField(stripe,"renewalClockStartEpoch",start+1);
        deliver("evt_clockLegacy");verify(api).request(eq("POST"),eq("/v1/subscription_schedules/sub_sched_test"),argThat(f->!f.containsKey("phases[0][trial]")&&Long.toString(start+3*86400L).equals(f.get("phases[0][end_date]"))),anyString());
        invoice=phaseInvoice("in_clockLegacy3",3,7);deliver("evt_clockLegacy3");assertEquals(1400L,((Number)billing.account(subject).get("coins")).longValue());
    }
    @Test void newSubscriptionsRenewAtTheirPaymentTimeFromTheEndOfTheFixedClock() throws Exception{
        enableClock("COINS",null);
        long start=((Number)sub.get("start_date")).longValue();
        ReflectionTestUtils.setField(stripe,"renewalClockEndEpoch",start);

        deliver("evt_paymentTimeInitial");
        verify(api).request(eq("POST"),eq("/v1/subscription_schedules/sub_sched_test"),argThat(f->
            !f.containsKey("phases[0][trial]")&&
            Long.toString(start+3*86400L).equals(f.get("phases[1][start_date]"))&&
            Long.toString(start+10*86400L).equals(f.get("phases[2][start_date]"))&&
            Long.toString(start+17*86400L).equals(f.get("phases[2][end_date]"))),anyString());
        for(int day:new int[]{3,10,17}){
            invoice=phaseInvoice("in_paymentTime"+day,day,7);
            deliver("evt_paymentTime"+day);
        }
        assertEquals(2800L,((Number)billing.account(subject).get("coins")).longValue());
    }

    @Test void subscriptionsJustBeforeTheEndOfTheFixedClockKeepTheirScheduledTime() throws Exception{
        long aligned=enableClock("COINS",null);
        long start=((Number)sub.get("start_date")).longValue();
        ReflectionTestUtils.setField(stripe,"renewalClockEndEpoch",start+1);

        deliver("evt_existingClockInitial");
        invoice=bridgeInvoice(aligned);
        deliver("evt_existingClockBridge");
        invoice=clockInvoice("in_existingClockRenewal",aligned,7);
        deliver("evt_existingClockRenewal");
        assertEquals(1400L,((Number)billing.account(subject).get("coins")).longValue());
    }
    @Test void clockRejectsEarlyRenewalWrongPeriodAndForgedFreeBridge() throws Exception{
        long aligned=enableClock("COINS",null);deliver("evt_clockValid");invoice=phaseInvoice("in_clockEarly",3,7);assertThrows(ResponseStatusException.class,()->deliver("evt_clockEarly"));
        invoice=clockInvoice("in_clockWrongPeriod",aligned,3);assertThrows(ResponseStatusException.class,()->deliver("evt_clockWrongPeriod"));
        invoice=bridgeInvoice(aligned+1);assertThrows(ResponseStatusException.class,()->deliver("evt_clockBadBridge"));
        invoice=bridgeInvoice(aligned);invoice.put("customer","cus_other");assertThrows(ResponseStatusException.class,()->deliver("evt_clockOtherCustomer"));
        assertEquals(700L,((Number)billing.account(subject).get("coins")).longValue());
    }
    @Test void delayedZeroBridgeUsesVerifiedScheduleAndNeverGrantsCoinsOrAnotherOrder() throws Exception{
        long aligned=enableClock("COINS",99);deliver("evt_delayedInitial");
        long anchor=((Number)sub.get("start_date")).longValue();
        for(int delay:new int[]{4,5}){
            invoice=bridgeInvoice(aligned);
            Map<String,Object> line=(Map<String,Object>)((List)((Map)invoice.get("lines")).get("data")).get(0);
            ((Map)line.get("period")).put("start",anchor+delay);
            String eventId="evt_delayedBridge"+delay;deliver(eventId);deliver(eventId);
        }
        assertEquals(700L,((Number)billing.account(subject).get("coins")).longValue());
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_payment_order WHERE subject=?",Integer.class,subject));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_stripe_invoice WHERE subscription_id='sub_test'",Integer.class));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM nova_stripe_event WHERE id IN ('evt_delayedBridge4','evt_delayedBridge5')",Integer.class));
    }
    @Test void delayedZeroBridgeRejectsOutsidePeriodProrationAndUnrelatedSchedule() throws Exception{
        long aligned=enableClock("COINS",null);deliver("evt_bridgeStrictInitial");
        long anchor=((Number)sub.get("start_date")).longValue();
        for(long start:new long[]{anchor-1,aligned,aligned+1}){
            invoice=bridgeInvoice(aligned);
            Map<String,Object> line=(Map<String,Object>)((List)((Map)invoice.get("lines")).get("data")).get(0);
            ((Map)line.get("period")).put("start",start);
            assertThrows(ResponseStatusException.class,()->deliver("evt_bridgeBadStart"+start));
        }
        invoice=bridgeInvoice(aligned);((Map)((List)((Map)invoice.get("lines")).get("data")).get(0)).put("parent",m("subscription_item_details",m("proration",true)));
        assertThrows(ResponseStatusException.class,()->deliver("evt_bridgeProration"));
        invoice=bridgeInvoice(aligned);schedule.put("metadata",m("order_id",oid,"origin","another-site"));
        assertThrows(ResponseStatusException.class,()->deliver("evt_bridgeWrongOrigin"));
        schedule.put("metadata",m("order_id",oid,"origin","nova"));schedule.put("subscription","sub_other");
        assertThrows(ResponseStatusException.class,()->deliver("evt_bridgeWrongSubscription"));
        schedule.put("subscription","sub_test");((Map)((List)schedule.get("phases")).get(0)).put("trial_end",aligned+1);
        assertThrows(ResponseStatusException.class,()->deliver("evt_bridgeWrongTrialEnd"));
        assertEquals(700L,((Number)billing.account(subject).get("coins")).longValue());
    }
    @Test void delayedZeroBridgeAcceptsHistoricalReleasedScheduleWithoutExtendingVip() throws Exception{
        long aligned=enableClock("TIME",null);deliver("evt_bridgeReleasedInitial");
        Object before=jdbc.queryForObject("SELECT entitlement_until FROM nova_stripe_subscription WHERE id='sub_test'",java.sql.Timestamp.class);
        schedule.put("status","released");schedule.put("released_subscription","sub_test");schedule.put("subscription",null);sub.put("trial_end",null);
        invoice=bridgeInvoice(aligned);((Map)((Map)((List)((Map)invoice.get("lines")).get("data")).get(0)).get("period")).put("start",((Number)sub.get("start_date")).longValue()+5);
        deliver("evt_bridgeReleased");
        assertEquals(before,jdbc.queryForObject("SELECT entitlement_until FROM nova_stripe_subscription WHERE id='sub_test'",java.sql.Timestamp.class));
    }
    @Test void clockRoundsUpAcrossCalendarBoundariesWithoutEarlyBilling(){
        enableClock("COINS",null);
        for(String raw:Arrays.asList("2026-12-31T07:59:59Z","2026-12-31T08:00:00Z","2026-12-31T08:00:01Z","2028-02-29T23:59:59Z")){
            long earliest=Instant.parse(raw).getEpochSecond();sub.put("start_date",earliest-3*86400L);
            Object target=org.springframework.test.util.AopTestUtils.getUltimateTargetObject(stripe);
            long aligned=ReflectionTestUtils.invokeMethod(target,"firstRenewal",m("first_renewal_days",3,"second_renewal_days",7),sub);
            assertTrue(aligned>=earliest&&aligned-earliest<86400L);assertEquals(28800L,Math.floorMod(aligned,86400L));
        }
    }
    @Test void clockKeepsVipEntitlementIndependentAndCancellationUntouched() throws Exception{
        vipHours=8760;long aligned=enableClock("TIME",null);deliver("evt_clockVipInitial");
        LocalDateTime before=jdbc.queryForObject("SELECT entitlement_until FROM nova_stripe_subscription WHERE id='sub_test'",java.sql.Timestamp.class).toLocalDateTime();
        invoice=bridgeInvoice(aligned);deliver("evt_clockVipBridge");assertEquals(before,jdbc.queryForObject("SELECT entitlement_until FROM nova_stripe_subscription WHERE id='sub_test'",java.sql.Timestamp.class).toLocalDateTime());
        invoice=clockInvoice("in_clockVipRenewal",aligned,7);deliver("evt_clockVipRenewal");assertEquals(before.plusHours(8760),jdbc.queryForObject("SELECT entitlement_until FROM nova_stripe_subscription WHERE id='sub_test'",java.sql.Timestamp.class).toLocalDateTime());
        stripe.cancelSubscription(subject,"sub_test");assertEquals(true,sub.get("cancel_at_period_end"));verify(api).request(eq("POST"),eq("/v1/subscription_schedules/sub_sched_test/release"),anyMap(),anyString());
    }
    @Test void clockCheckoutRetryUsesOriginalPaidInvoiceInsteadOfZeroBridge() throws Exception{
        enableClock("COINS",null);session.put("status","complete");session.put("payment_status","paid");session.put("invoice","in_first");sub.put("latest_invoice","in_bridge");
        stripe.reconcile(m("id",oid));verify(api).request(eq("GET"),eq("/v1/invoices/in_first"),anyMap(),isNull());assertEquals(700L,((Number)billing.account(subject).get("coins")).longValue());
    }
    @Test void phasedScheduleChargesDayZeroThreeTenThenFixedAndCancels() throws Exception{
        firstDays=3;secondDays=7;repeatDays=5;Map<String,Object> order=create("COINS",null,"",99);deliver("evt_phaseFirst");
        assertEquals(3,((Number)order.get("first_renewal_days")).intValue());assertEquals(7,((Number)order.get("second_renewal_days")).intValue());
        verify(api).request(eq("POST"),eq("/v1/checkout/sessions"),argThat(f->"3".equals(f.get("line_items[0][price_data][recurring][interval_count]"))),anyString());
        deliver("evt_phaseFirstReplay");verify(api,times(1)).request(eq("POST"),eq("/v1/subscription_schedules/sub_sched_test"),anyMap(),anyString());
        jdbc.update("UPDATE nova_billing_product SET first_renewal_days=1,second_renewal_days=2,interval_count=30 WHERE id=?",order.get("product_id"));
        invoice=phaseInvoice("in_day3",3,7);invoice.put("billing_reason","subscription_update");deliver("evt_phaseDay3");deliver("evt_phaseDay3Replay");
        invoice=phaseInvoice("in_day10",10,5);deliver("evt_phaseDay10");invoice=phaseInvoice("in_day15",15,5);deliver("evt_phaseDay15");
        assertEquals(2800L,((Number)billing.account(subject).get("coins")).longValue());assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM nova_payment_order WHERE subject=? AND charge_type='RENEWAL' AND price_minor=499 AND first_renewal_days=3 AND second_renewal_days=7",Integer.class,subject));
        stripe.cancelSubscription(subject,"sub_test");verify(api).request(eq("POST"),eq("/v1/subscription_schedules/sub_sched_test/release"),anyMap(),anyString());assertEquals(true,sub.get("cancel_at_period_end"));
    }
    @Test void phasedInvoiceRejectsWrongIntervalBoundaryAndPeriod() throws Exception{
        firstDays=3;secondDays=7;repeatDays=5;create("COINS");deliver("evt_phaseValid");
        invoice=phaseInvoice("in_wrongCycle",3,5);assertThrows(ResponseStatusException.class,()->deliver("evt_phaseWrongCycle"));
        invoice=phaseInvoice("in_wrongStart",4,7);assertThrows(ResponseStatusException.class,()->deliver("evt_phaseWrongStart"));
        invoice=phaseInvoice("in_fixedWrongStart",11,5);assertThrows(ResponseStatusException.class,()->deliver("evt_phaseWrongFixed"));assertEquals(700L,((Number)billing.account(subject).get("coins")).longValue());
    }
    @Test void scheduleApiFailureCanRetryWithoutDuplicateCredit() throws Exception{
        firstDays=3;secondDays=7;repeatDays=5;create("COINS");failSchedule=true;assertThrows(IllegalStateException.class,()->deliver("evt_phaseRetry"));assertEquals(0L,((Number)billing.account(subject).get("coins")).longValue());
        failSchedule=false;deliver("evt_phaseRetryAgain");deliver("evt_phaseRetryReplay");assertEquals(700L,((Number)billing.account(subject).get("coins")).longValue());
    }
    @Test void invalidPartialOrNonDayPhasesRejected(){
        BillingService.Product p=new BillingService.Product();p.title="Phase test";p.kind="COINS";p.priceMinor=499;p.coins=100;p.billingInterval="day";p.firstRenewalDays=3;
        assertThrows(ResponseStatusException.class,()->billing.saveProduct("phase-invalid",p));p.secondRenewalDays=0;assertThrows(ResponseStatusException.class,()->billing.saveProduct("phase-invalid",p));p.secondRenewalDays=7;p.billingInterval="week";assertThrows(ResponseStatusException.class,()->billing.saveProduct("phase-invalid",p));p.billingInterval="day";p.checkoutType="ONE_TIME";assertThrows(ResponseStatusException.class,()->billing.saveProduct("phase-invalid",p));
    }
    @Test void defaultsAndImmutableCustomPriceAndCycle(){
        Map<String,Object> order=create("COINS");assertEquals("SUBSCRIPTION",order.get("checkout_type"));assertEquals(3,((Number)order.get("interval_count")).intValue());assertEquals("day",order.get("billing_interval"));
        jdbc.update("UPDATE nova_billing_product SET price_minor=999,interval_count=7 WHERE id=?",order.get("product_id"));
        assertEquals(499,((Number)billing.order(subject,oid).get("price_minor")).intValue());assertEquals("stripe_elements",billing.checkout(subject,oid).get("action"));
        verify(api,times(1)).request(eq("POST"),eq("/v1/checkout/sessions"),anyMap(),eq("nova-checkout-"+oid));
        assertThrows(ResponseStatusException.class,()->billing.order("another",oid));
    }
    @Test void coinSubscriberCanCreateIndependentCoinAndVipSubscriptions() throws Exception{
        create("COINS");deliver("evt_singleCoins");
        Map<String,Object> original=jdbc.queryForMap("SELECT * FROM nova_stripe_subscription WHERE id='sub_test'");
        holdPendingSession("cs_first");assertEquals("SUBSCRIPTION",create("COINS").get("checkout_type"));
        holdPendingSession("cs_second");assertEquals("SUBSCRIPTION",create("TIME").get("checkout_type"));
        verify(api,times(3)).request(eq("POST"),eq("/v1/checkout/sessions"),argThat(f->"subscription".equals(f.get("mode"))),anyString());
        assertEquals(original,jdbc.queryForMap("SELECT * FROM nova_stripe_subscription WHERE id='sub_test'"));
        assertEquals(700L,((Number)billing.account(subject).get("coins")).longValue());
    }
    @Test void vipSubscriberCanCreateIndependentCoinAndVipSubscriptions() throws Exception{
        create("TIME");deliver("evt_singleVip");
        Map<String,Object> original=jdbc.queryForMap("SELECT * FROM nova_stripe_subscription WHERE id='sub_test'");
        holdPendingSession("cs_first");assertEquals("SUBSCRIPTION",create("COINS").get("checkout_type"));
        holdPendingSession("cs_second");assertEquals("SUBSCRIPTION",create("TIME").get("checkout_type"));
        verify(api,times(3)).request(eq("POST"),eq("/v1/checkout/sessions"),argThat(f->"subscription".equals(f.get("mode"))),anyString());
        assertEquals(original,jdbc.queryForMap("SELECT * FROM nova_stripe_subscription WHERE id='sub_test'"));
    }
    @Test void retrySameOpenOrderReusesSessionAndAnotherOrderHasItsOwnSession(){
        create("COINS");assertEquals("stripe_elements",billing.checkout(subject,oid).get("action"));
        Map<String,Object> waiting=holdPendingSession("cs_waiting");
        assertEquals("SUBSCRIPTION",create("TIME").get("checkout_type"));
        assertEquals("stripe_elements",billing.checkout(subject,oid).get("action"));
        verify(api,times(2)).request(eq("POST"),eq("/v1/checkout/sessions"),anyMap(),anyString());
        assertEquals("open",waiting.get("status"));
        verify(api,never()).request(eq("POST"),eq("/v1/checkout/sessions/cs_waiting/expire"),anyMap(),anyString());
    }
    Map<String,Object> holdPendingSession(String id){
        Map<String,Object> saved=new LinkedHashMap<>(session);saved.put("id",id);
        jdbc.update("UPDATE nova_stripe_checkout SET session_id=? WHERE order_id=?",id,oid);
        when(api.request(eq("GET"),eq("/v1/checkout/sessions/"+id),anyMap(),isNull())).thenReturn(saved);
        return saved;
    }
    @Test void completedSessionWithDelayedWebhookDoesNotBlockNewSubscription(){
        create("COINS");String originalOrder=oid;Map<String,Object> waiting=holdPendingSession("cs_completed");
        waiting.put("status","complete");waiting.put("subscription","sub_waiting");
        Map<String,Object> waitingSubscription=new LinkedHashMap<>(sub);waitingSubscription.put("id","sub_waiting");
        when(api.request(eq("GET"),eq("/v1/subscriptions/sub_waiting"),anyMap(),isNull())).thenReturn(waitingSubscription);
        jdbc.update("UPDATE nova_payment_order SET expires_at=DATE_SUB(UTC_TIMESTAMP(),INTERVAL 2 HOUR) WHERE id=?",originalOrder);
        assertEquals("SUBSCRIPTION",create("TIME").get("checkout_type"));
        verify(api,times(2)).request(eq("POST"),eq("/v1/checkout/sessions"),anyMap(),anyString());
        assertEquals("complete",waiting.get("status"));
    }
    @Test void expiredOtherSessionDoesNotBlockOrChangeAnotherOrder(){
        create("COINS");String oldOrder=oid;holdPendingSession("cs_expired").put("status","expired");
        create("TIME");assertEquals("PENDING",jdbc.queryForObject("SELECT status FROM nova_payment_order WHERE id=?",String.class,oldOrder));
        verify(api,times(2)).request(eq("POST"),eq("/v1/checkout/sessions"),anyMap(),anyString());
    }
    @Test void cancelledRenewalReleasesSlotAndKeepsPaidCoins() throws Exception{
        create("COINS");deliver("evt_singleCancel");stripe.cancelSubscription(subject,"sub_test");
        jdbc.update("UPDATE nova_stripe_checkout SET session_id='cs_paid' WHERE order_id=?",oid);
        create("TIME");assertEquals(700L,((Number)billing.account(subject).get("coins")).longValue());
        assertEquals(true,jdbc.queryForObject("SELECT cancel_at_period_end FROM nova_stripe_subscription WHERE id='sub_test'",Boolean.class));
    }
    @Test void oneTimePurchaseStillWorksWithExistingSubscription() throws Exception{
        create("COINS");deliver("evt_singleOneTime");
        jdbc.update("UPDATE nova_stripe_checkout SET session_id='cs_paid' WHERE order_id=?",oid);
        productCheckoutType="ONE_TIME";create("COINS");
        verify(api).request(eq("POST"),eq("/v1/checkout/sessions"),argThat(f->"payment".equals(f.get("mode"))),anyString());
    }
    @Test void unrelatedPendingSessionApiFailureDoesNotBlockNewPurchase(){
        create("COINS");holdPendingSession("cs_unavailable");
        when(api.request(eq("GET"),eq("/v1/checkout/sessions/cs_unavailable"),anyMap(),isNull())).thenThrow(new IllegalStateException("Test API unavailable"));
        assertEquals("SUBSCRIPTION",create("TIME").get("checkout_type"));
        verify(api,times(2)).request(eq("POST"),eq("/v1/checkout/sessions"),anyMap(),anyString());
        verify(api,never()).request(eq("GET"),eq("/v1/checkout/sessions/cs_unavailable"),anyMap(),isNull());
    }
    @Test void delinquentAndPausedSubscriptionsDoNotBlockAnotherSubscription(){
        create("COINS");jdbc.update("INSERT INTO nova_stripe_subscription(id,order_id,subject,customer_id,environment,status,cancel_at_period_end,updated_at) VALUES ('sub_reserved',?,?,?,'test','past_due',FALSE,UTC_TIMESTAMP())",oid,subject,"cus_test");
        for(String status:Arrays.asList("active","trialing","past_due","unpaid","incomplete","paused")){
            jdbc.update("UPDATE nova_stripe_subscription SET status=? WHERE id='sub_reserved'",status);
            holdPendingSession("cs_"+status);assertEquals("SUBSCRIPTION",create("COINS").get("checkout_type"),status);
        }
    }
    @Test @Transactional(propagation=org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    void simultaneousDifferentOrdersHaveIndependentSessions() throws Exception{
        concurrentCheckoutSessions(false);
    }
    @Test @Transactional(propagation=org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    void simultaneousRetriesOfSameOrderReuseOneSession() throws Exception{
        concurrentCheckoutSessions(true);
    }
    void concurrentCheckoutSessions(boolean sameOrder) throws Exception{
        java.util.concurrent.ExecutorService workers=java.util.concurrent.Executors.newFixedThreadPool(2);
        String product=null;
        try{
            Map<String,Object> first=create("COINS");product=first.get("product_id").toString();String firstOrder=oid;
            jdbc.update("DELETE FROM nova_stripe_checkout WHERE order_id=?",firstOrder);
            // A fresh request key alone must not create a second pending checkout.
            // Change the entitlement snapshot to exercise two genuinely different orders.
            if(!sameOrder) jdbc.update("UPDATE nova_billing_product SET coins=coins+100 WHERE id=?",product);
            String secondOrder=billing.createOrder(subject,product,UUID.randomUUID().toString()).get("id").toString();
            assertEquals(sameOrder,firstOrder.equals(secondOrder));
            java.util.concurrent.ConcurrentMap<String,Map<String,Object>> sessions=new java.util.concurrent.ConcurrentHashMap<>();
            doAnswer(call->{
                String method=call.getArgument(0),path=call.getArgument(1);Map<String,String> form=call.getArgument(2);
                if(path.equals("/v1/checkout/sessions")&&method.equals("POST")){
                    String orderId=form.get("client_reference_id"),sessionId="cs_"+orderId;
                    Map<String,Object> value=m("id",sessionId,"livemode",false,"client_secret","secret_1234567890123456789012345678","status","open","customer","cus_test","client_reference_id",orderId,"metadata",m("order_id",orderId,"origin","nova"),"expires_at",Instant.now().plusSeconds(3600).getEpochSecond());
                    sessions.put(sessionId,value);return value;
                }
                if(path.startsWith("/v1/checkout/sessions/"))return sessions.get(path.substring(path.lastIndexOf('/')+1));
                if(path.equals("/v1/customers/cus_test"))return m("id","cus_test","livemode",false,"email","");
                throw new AssertionError(path);
            }).when(api).request(anyString(),anyString(),anyMap(),nullable(String.class));
            java.util.concurrent.CyclicBarrier snapshotsReady=new java.util.concurrent.CyclicBarrier(2);
            List<java.util.concurrent.Future<Boolean>> results=new ArrayList<>();
            for(String orderId:Arrays.asList(firstOrder,secondOrder))results.add(workers.submit(()->{
                org.springframework.transaction.support.TransactionTemplate tx=new org.springframework.transaction.support.TransactionTemplate(transactionManager);
                tx.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
                try{return tx.execute(state->{
                    jdbc.queryForObject("SELECT COUNT(*) FROM nova_stripe_checkout WHERE customer_id='cus_test'",Integer.class);
                    try{snapshotsReady.await(10,java.util.concurrent.TimeUnit.SECONDS);}catch(Exception error){throw new IllegalStateException(error);}
                    billing.checkout(subject,orderId);return true;
                });}catch(ResponseStatusException blocked){return false;}
            }));
            int successes=0;for(java.util.concurrent.Future<Boolean> result:results)if(result.get(20,java.util.concurrent.TimeUnit.SECONDS))successes++;
            int expected=sameOrder?1:2;assertEquals(2,successes);assertEquals(expected,sessions.size());
            assertEquals(expected,jdbc.queryForObject("SELECT COUNT(*) FROM nova_stripe_checkout c JOIN nova_payment_order o ON o.id=c.order_id WHERE o.subject=?",Integer.class,subject));
            billing.checkout(subject,firstOrder);billing.checkout(subject,secondOrder);
            assertEquals(expected,sessions.size());
        }finally{
            workers.shutdownNow();workers.awaitTermination(10,java.util.concurrent.TimeUnit.SECONDS);
            jdbc.update("DELETE c FROM nova_stripe_checkout c JOIN nova_payment_order o ON o.id=c.order_id WHERE o.subject=?",subject);
            jdbc.update("DELETE FROM nova_stripe_customer WHERE subject=?",subject);
            jdbc.update("DELETE FROM nova_payment_order WHERE subject=?",subject);
            jdbc.update("DELETE FROM nova_wallet WHERE subject=?",subject);
            if(product!=null)jdbc.update("DELETE FROM nova_billing_product WHERE id=?",product);
        }
    }
    @SuppressWarnings("unchecked")
    Map<String,Object> payIndependentFixture(String suffix) throws Exception{
        Map<String,Object> savedSession=json.convertValue(session,Map.class),savedSub=json.convertValue(sub,Map.class),savedInvoice=json.convertValue(invoice,Map.class);
        String sessionId="cs_"+suffix,subscriptionId="sub_"+suffix,invoiceId="in_"+suffix;
        savedSession.put("id",sessionId);savedSession.put("subscription",subscriptionId);savedSession.put("status","complete");savedSession.put("payment_status","paid");
        savedSub.put("id",subscriptionId);savedSub.put("latest_invoice",invoiceId);savedInvoice.put("id",invoiceId);savedInvoice.put("subscription",subscriptionId);
        jdbc.update("UPDATE nova_stripe_checkout SET session_id=? WHERE order_id=?",sessionId,oid);
        when(api.request(eq("GET"),eq("/v1/checkout/sessions/"+sessionId),anyMap(),isNull())).thenReturn(savedSession);
        when(api.request(eq("GET"),eq("/v1/subscriptions/"+subscriptionId),anyMap(),isNull())).thenReturn(savedSub);
        when(api.request(eq("GET"),eq("/v1/invoices/"+invoiceId),anyMap(),isNull())).thenReturn(savedInvoice);
        billing.pay(subject,oid);billing.pay(subject,oid);
        return savedInvoice;
    }
    @Test @SuppressWarnings("unchecked") void threePurchasesCreateThreeSubscriptionsWithIndependentRenewalsAndRights() throws Exception{
        create("COINS");Map<String,Object> first=payIndependentFixture("independent1");
        create("TIME");payIndependentFixture("independent2");
        Instant until=Instant.parse(billing.account(subject).get("subscriptionUntil").toString());
        create("TIME");payIndependentFixture("independent3");
        assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM nova_stripe_subscription WHERE subject=? AND cancel_at_period_end=FALSE",Integer.class,subject));
        assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM nova_payment_order WHERE subject=? AND status='PAID' AND checkout_type='SUBSCRIPTION'",Integer.class,subject));
        assertEquals(until.plusSeconds(168*3600L).toString(),billing.account(subject).get("subscriptionUntil"));
        assertEquals(700L,((Number)billing.account(subject).get("coins")).longValue());
        Map<String,Object> renewal=json.convertValue(first,Map.class);renewal.put("id","in_independentRenewal");renewal.put("billing_reason","subscription_cycle");
        Map<String,Object> line=(Map<String,Object>)((List)((Map)renewal.get("lines")).get("data")).get(0),period=(Map<String,Object>)line.get("period");
        long start=((Number)period.get("end")).longValue();period.put("start",start);period.put("end",start+3*86400L);
        when(api.request(eq("GET"),eq("/v1/invoices/in_independentRenewal"),anyMap(),isNull())).thenReturn(renewal);
        byte[] body=event("evt_independentRenewal","invoice.paid",renewal);String signed=signature(body,Instant.now().getEpochSecond());stripe.webhook(body,signed);stripe.webhook(body,signed);
        assertEquals(1400L,((Number)billing.account(subject).get("coins")).longValue());
        assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM nova_stripe_subscription WHERE subject=? AND cancel_at_period_end=FALSE",Integer.class,subject));
        assertEquals(until.plusSeconds(168*3600L).toString(),billing.account(subject).get("subscriptionUntil"));
        verify(api,never()).request(eq("POST"),matches("/v1/subscriptions/.*"),anyMap(),anyString());
    }
    @Test void displayPriceDoesNotChangeActualOrderOrStripeAmount(){
        Map<String,Object> order=create("COINS",55,"day");
        Map<String,Object> product=billing.adminProducts().stream().filter(p->order.get("product_id").equals(p.get("id"))).findFirst().get();
        assertEquals(55,((Number)product.get("display_price_minor")).intValue());assertEquals("day",product.get("display_price_unit"));
        assertEquals(499,((Number)order.get("price_minor")).intValue());
        jdbc.update("UPDATE nova_billing_product SET display_price_minor=1,display_price_unit='year',price_minor=999 WHERE id=?",order.get("product_id"));
        assertEquals(499,((Number)billing.order(subject,oid).get("price_minor")).intValue());
        assertEquals("stripe_elements",billing.checkout(subject,oid).get("action"));
    }
    @Test void discountedInitialChargeThenFullRenewalAndSeparateOrderAmounts() throws Exception{
        Map<String,Object> order=create("COINS",null,"",99);assertEquals(99,((Number)order.get("price_minor")).intValue());assertEquals(499,((Number)order.get("renewal_price_minor")).intValue());
        deliver("evt_intro");deliver("evt_intro");
        invoice=invoice("in_full_renewal","subscription_cycle",Instant.now().plusSeconds(6*86400).getEpochSecond());deliver("evt_full");deliver("evt_fullagain");
        assertEquals(1400L,((Number)billing.account(subject).get("coins")).longValue());
        assertEquals(499,jdbc.queryForObject("SELECT price_minor FROM nova_payment_order WHERE subject=? AND charge_type='RENEWAL'",Integer.class,subject));
        Map<String,Object> subscription=((List<Map<String,Object>>)stripe.subscriptions(subject,1,20,"","").get("items")).get(0);
        assertEquals(99,((Number)subscription.get("initial_price_minor")).intValue());assertEquals(499,((Number)subscription.get("price_minor")).intValue());
        verify(api).request(eq("POST"),eq("/v1/coupons"),argThat(f->"400".equals(f.get("amount_off"))&&"once".equals(f.get("duration"))),anyString());
        verify(api).request(eq("POST"),eq("/v1/checkout/sessions"),argThat(f->"coupon_first".equals(f.get("discounts[0][coupon]"))&&"499".equals(f.get("line_items[0][price_data][unit_amount]"))),anyString());
    }
    @Test void higherInitialChargeUsesOneTimeAdjustmentOnly() throws Exception{
        create("TIME",null,"",899);deliver("evt_initialhigh");
        invoice=invoice("in_next_low","subscription_cycle",Instant.now().plusSeconds(6*86400).getEpochSecond());deliver("evt_nextlow");
        assertEquals(499,jdbc.queryForObject("SELECT price_minor FROM nova_payment_order WHERE subject=? AND charge_type='RENEWAL'",Integer.class,subject));
        verify(api,never()).request(eq("POST"),eq("/v1/coupons"),anyMap(),anyString());
        verify(api).request(eq("POST"),eq("/v1/checkout/sessions"),argThat(f->"400".equals(f.get("line_items[1][price_data][unit_amount]"))&&!f.containsKey("line_items[1][price_data][recurring][interval]")),anyString());
    }
    @Test void wrongInitialDiscountOrRenewalAmountNeverGrantsRights() throws Exception{
        create("COINS",null,"",99);Map<String,Object> line=(Map<String,Object>)((List)((Map)invoice.get("lines")).get("data")).get(0);
        line.put("discount_amounts",Arrays.asList(m("amount",399)));assertThrows(ResponseStatusException.class,()->deliver("evt_baddiscount"));assertEquals(0L,((Number)billing.account(subject).get("coins")).longValue());
        line.put("discount_amounts",Arrays.asList(m("amount",400)));deliver("evt_correctintro");
        invoice=invoice("in_bad_renewal","subscription_cycle",Instant.now().plusSeconds(6*86400).getEpochSecond());invoice.put("amount_paid",99);
        assertThrows(ResponseStatusException.class,()->deliver("evt_badrenewal"));assertEquals(700L,((Number)billing.account(subject).get("coins")).longValue());
    }
    @Test void initialAndRenewalSnapshotsRemainImmutable() {
        Map<String,Object> order=create("COINS",null,"",99);jdbc.update("UPDATE nova_billing_product SET initial_price_minor=199,price_minor=999,billing_interval='week' WHERE id=?",order.get("product_id"));
        Map<String,Object> saved=billing.order(subject,oid);assertEquals(99,((Number)saved.get("price_minor")).intValue());assertEquals(499,((Number)saved.get("renewal_price_minor")).intValue());assertEquals("day",saved.get("billing_interval"));
    }
    @Test void oneTimePaymentChargesInitialAmountWithoutSubscriptionAdjustment() throws Exception{
        productCheckoutType="ONE_TIME";expectedCheckoutAmount="99";create("COINS",null,"",99);
        session.put("status","complete");session.put("payment_status","paid");billing.pay(subject,oid);
        assertEquals(99,((Number)billing.order(subject,oid).get("price_minor")).intValue());assertEquals(700L,((Number)billing.account(subject).get("coins")).longValue());
        verify(api,never()).request(eq("POST"),eq("/v1/coupons"),anyMap(),anyString());assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_stripe_subscription WHERE subject=?",Integer.class,subject));
    }
    @Test void invalidDisplayConfigurationIsRejected(){
        BillingService.Product p=new BillingService.Product();p.title="Display test";p.kind="COINS";p.priceMinor=499;p.coins=100;
        p.displayPriceMinor=0;assertThrows(ResponseStatusException.class,()->billing.saveProduct("display-it",p));
        p.displayPriceMinor=55;p.displayPriceUnit="hour";assertThrows(ResponseStatusException.class,()->billing.saveProduct("display-it",p));
        p.displayPriceMinor=null;p.displayPriceUnit="day";assertThrows(ResponseStatusException.class,()->billing.saveProduct("display-it",p));
        p.displayPriceUnit="";billing.saveProduct("display-it",p);
        assertNull(jdbc.queryForObject("SELECT display_price_minor FROM nova_billing_product WHERE id='display-it'",Integer.class));
    }
    @Test void vipInvoiceIdempotenceAndPaidPeriodSurvivesCancellation() throws Exception{
        create("TIME");deliver("evt_first");deliver("evt_first");deliver("evt_duplicate");
        session.put("status","complete");session.put("payment_status","paid");billing.pay(subject,oid);
        assertEquals("PAID",billing.order(subject,oid).get("status"));assertEquals(true,billing.account(subject).get("subscribed"));
        assertNull(jdbc.queryForObject("SELECT subscription_until FROM nova_wallet WHERE subject=?",java.sql.Timestamp.class,subject));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_stripe_invoice WHERE subscription_id='sub_test'",Integer.class));
        stripe.cancelSubscription(subject,"sub_test");assertEquals(true,billing.account(subject).get("subscribed"));
        assertEquals(true,jdbc.queryForObject("SELECT cancel_at_period_end FROM nova_stripe_subscription WHERE id='sub_test'",Boolean.class));
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(ints={168,720,8760})
    void vipDurationIsIndependentFromAllThreeChargeIntervals(int hours) throws Exception{
        vipHours=hours;firstDays=3;secondDays=7;repeatDays=7;
        Map<String,Object> order=create("TIME");assertEquals("FIXED_DURATION",order.get("vip_entitlement_mode"));
        assertEquals("FIXED_DURATION",((List<Map<String,Object>>)billing.products().get("items")).stream().filter(p->p.get("id").equals(order.get("product_id"))).findFirst().get().get("vip_entitlement_mode"));
        Instant before=Instant.now();deliver("evt_vipFirst");
        Instant first=Instant.parse(billing.account(subject).get("subscriptionUntil").toString());
        assertTrue(first.isAfter(before.plusSeconds(hours*3600L-2))&&first.isBefore(Instant.now().plusSeconds(hours*3600L+2)));
        deliver("evt_vipReplay");assertEquals(first.toString(),billing.account(subject).get("subscriptionUntil"));
        // A plan edit cannot change the duration or cadence already agreed in the order.
        jdbc.update("UPDATE nova_billing_product SET duration_hours=24,first_renewal_days=1,second_renewal_days=2,interval_count=5 WHERE id=?",order.get("product_id"));
        invoice=phaseInvoice("in_vipDay3",3,7);deliver("evt_vipDay3");deliver("evt_vipDay3Again");
        assertEquals(first.plusSeconds(hours*3600L).toString(),billing.account(subject).get("subscriptionUntil"));
        invoice=phaseInvoice("in_vipDay10",10,7);deliver("evt_vipDay10");
        Instant third=first.plusSeconds(2*hours*3600L);assertEquals(third.toString(),billing.account(subject).get("subscriptionUntil"));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM nova_payment_order WHERE subject=? AND charge_type='RENEWAL' AND vip_entitlement_mode='FIXED_DURATION' AND duration_hours=? AND first_renewal_days=3 AND second_renewal_days=7 AND interval_count=7",Integer.class,subject,hours));
        Map<String,Object> saved=((List<Map<String,Object>>)stripe.subscriptions(subject,1,20,"","").get("items")).get(0);
        assertEquals(third.toString(),saved.get("access_until"));assertNotEquals(saved.get("access_until"),saved.get("period_end"));
        stripe.cancelSubscription(subject,"sub_test");assertEquals(third.toString(),billing.account(subject).get("subscriptionUntil"));
        billingConfig.setMode("stripe");try{assertEquals(false,billing.account(subject).get("subscribed"));}finally{billingConfig.setMode("stripe_test");}
    }
    @Test void legacyVipKeepsPaidBillingPeriodAndDoesNotGainFixedDuration() throws Exception{
        create("TIME");jdbc.update("UPDATE nova_payment_order SET vip_entitlement_mode='BILLING_PERIOD' WHERE id=?",oid);
        deliver("evt_legacyVip");Map<String,Object> line=(Map<String,Object>)((List)((Map)invoice.get("lines")).get("data")).get(0);
        Instant paidEnd=Instant.ofEpochSecond(((Number)((Map)line.get("period")).get("end")).longValue());
        assertEquals(paidEnd.toString(),billing.account(subject).get("subscriptionUntil"));
        assertNull(jdbc.queryForObject("SELECT entitlement_until FROM nova_stripe_subscription WHERE id='sub_test'",java.sql.Timestamp.class));
        invoice=invoice("in_legacyRenewal","subscription_cycle",paidEnd.plusSeconds(3*86400L).getEpochSecond());deliver("evt_legacyRenewal");
        assertEquals(paidEnd.plusSeconds(3*86400L).toString(),billing.account(subject).get("subscriptionUntil"));
        assertEquals("BILLING_PERIOD",jdbc.queryForObject("SELECT vip_entitlement_mode FROM nova_payment_order WHERE subject=? AND charge_type='RENEWAL'",String.class,subject));
    }
    @Test void unpaidVipNeverGrantsAccessAndExpiredVipStartsFromPaymentTime() throws Exception{
        vipHours=720;create("TIME");invoice.put("status","open");invoice.put("paid",false);
        assertThrows(ResponseStatusException.class,()->deliver("evt_unpaidVip"));assertEquals(false,billing.account(subject).get("subscribed"));
        invoice.put("status","paid");invoice.put("paid",true);deliver("evt_paidVip");
        jdbc.update("UPDATE nova_stripe_subscription SET entitlement_until=UTC_TIMESTAMP()-INTERVAL 1 DAY WHERE id='sub_test'");
        Instant before=Instant.now();invoice=invoice("in_expiredVip","subscription_cycle",Instant.now().plusSeconds(6*86400L).getEpochSecond());deliver("evt_expiredVip");
        Instant until=Instant.parse(billing.account(subject).get("subscriptionUntil").toString());assertTrue(until.isAfter(before.plusSeconds(720*3600L-2)));
    }
    @Test void coinRenewalCreditsOncePerPaidInvoice() throws Exception{
        create("COINS");deliver("evt_first");invoice=invoice("in_second","subscription_cycle",Instant.now().plusSeconds(6*86400).getEpochSecond());deliver("evt_second");deliver("evt_repeat");
        assertEquals(1400L,((Number)billing.account(subject).get("coins")).longValue());assertEquals(false,billing.account(subject).get("subscribed"));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM nova_coin_ledger WHERE subject=?",Integer.class,subject));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_payment_order WHERE subject=? AND charge_type='RENEWAL' AND status='PAID'",Integer.class,subject));
    }
    @Test void unpaidOrWrongAmountNeverGrantsRights() throws Exception{
        create("COINS");billing.pay(subject,oid);assertEquals(0L,((Number)billing.account(subject).get("coins")).longValue());
        invoice.put("amount_paid",1);assertThrows(ResponseStatusException.class,()->deliver("evt_wrong"));
        assertEquals(0L,((Number)billing.account(subject).get("coins")).longValue());
        invoice.put("amount_paid",499);invoice.put("status","open");invoice.put("paid",false);assertThrows(ResponseStatusException.class,()->deliver("evt_unpaid"));
    }
    @Test void signatureRawBytesTimestampAndEnvironment() throws Exception{
        create("TIME");byte[] body=event("evt_signed","invoice.paid",invoice);String sig=signature(body,Instant.now().getEpochSecond());
        mvc.perform(post("/api/billing/stripe/webhook").contentType("application/json").content(body).header("Stripe-Signature",sig)).andExpect(status().isOk());
        mvc.perform(post("/api/billing/stripe/webhook").contentType("application/json").content(body)).andExpect(status().isBadRequest());
        mvc.perform(post("/api/billing/stripe/webhook").contentType("application/json").content("{}").header("Stripe-Signature",sig)).andExpect(status().isBadRequest());
        assertThrows(ResponseStatusException.class,()->stripe.webhook(body,signature(body,Instant.now().minusSeconds(301).getEpochSecond())));
        invoice.put("livemode",true);assertThrows(ResponseStatusException.class,()->deliver("evt_live"));
    }
    @Test void subscriptionOwnershipAndCsrf() throws Exception{
        create("TIME");deliver("evt_owned");assertThrows(ResponseStatusException.class,()->stripe.cancelSubscription("other","sub_test"));
        mvc.perform(get("/api/billing/subscriptions")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/billing/subscriptions/sub_test/cancel").with(oidcLogin())).andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/billing/stripe").with(oidcLogin())).andExpect(status().isForbidden());
        mvc.perform(get("/api/billing/subscriptions").with(oidcLogin().idToken(t->t.subject("other")))).andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(0));
    }
    @Test void disabledCheckoutStillAcceptsExistingPaidInvoices() throws Exception{
        create("COINS");stripe.saveSettings("SUBSCRIPTION",false);assertFalse(stripe.available());deliver("evt_disabled");assertEquals(700L,((Number)billing.account(subject).get("coins")).longValue());
        assertThrows(ResponseStatusException.class,()->billing.createOrder(subject,"coins-500",UUID.randomUUID().toString()));
    }
    @Test void unpaidSessionExpiresBeforeLocalCancellation(){
        create("COINS");billing.cancel(subject,oid);assertEquals("expired",session.get("status"));assertEquals("CANCELLED",billing.order(subject,oid).get("status"));
    }
    @Test void oneTimeOverridesDefaultSubscription() throws Exception{
        create("COINS");jdbc.update("UPDATE nova_payment_order SET checkout_type='ONE_TIME' WHERE id=?",oid);session.put("status","complete");session.put("payment_status","paid");
        billing.pay(subject,oid);billing.pay(subject,oid);assertEquals(700L,((Number)billing.account(subject).get("coins")).longValue());
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_stripe_subscription WHERE subject=?",Integer.class,subject));
    }
    @Test void basilInvoiceWithoutPaidOrEmbeddedPriceIsVerified() throws Exception{
        create("COINS");invoice.remove("paid");invoice.remove("subscription");invoice.put("parent",m("subscription_details",m("subscription","sub_test")));
        Map<String,Object> line=(Map<String,Object>)((List)((Map)invoice.get("lines")).get("data")).get(0);line.remove("price");line.put("pricing",m("price_details",m("price","price_test")));
        deliver("evt_basil");assertEquals(700L,((Number)billing.account(subject).get("coins")).longValue());
    }
    void failureEvent(String eid,String type,Map<String,Object> object) throws Exception{byte[] body=event(eid,type,object);stripe.webhook(body,signature(body,Instant.now().getEpochSecond()));}
    @Test void failedPaymentRecordsDeclineWithoutChangingMoneyAndDeduplicatesWebhook() throws Exception{
        create("COINS");pi.put("status","requires_payment_method");pi.put("last_payment_error",m("code","card_declined","decline_code","insufficient_funds","type","card_error","message","Your card has insufficient funds."));
        failureEvent("evt_declined","payment_intent.payment_failed",pi);failureEvent("evt_declined","payment_intent.payment_failed",pi);
        Map<String,Object> record=jdbc.queryForMap("SELECT * FROM nova_payment_failure WHERE order_id=?",oid);
        assertEquals("insufficient_funds",record.get("decline_code"));assertEquals("银行卡余额不足",record.get("reason"));assertEquals("STRIPE",record.get("source"));
        assertEquals("PENDING",billing.order(subject,oid).get("status"));assertEquals(0L,((Number)billing.account(subject).get("coins")).longValue());
    }
    @Test void renewalFailureSupportsBasilParentMetadataAndKeepsPaidEntitlements() throws Exception{
        create("TIME");deliver("evt_beforeFailure");Object before=jdbc.queryForObject("SELECT entitlement_until FROM nova_stripe_subscription WHERE id='sub_test'",java.sql.Timestamp.class);
        Map<String,Object> failed=m("id","in_failed","customer","cus_test","billing_reason","subscription_cycle","amount_due",499,"currency","usd","attempt_count",2,"parent",m("subscription_details",m("subscription","sub_test","metadata",m("order_id",oid))),"last_payment_error",m("code","expired_card","message","Card expired."));
        failureEvent("evt_renewFailed","invoice.payment_failed",failed);
        Map<String,Object> record=jdbc.queryForMap("SELECT * FROM nova_payment_failure WHERE order_id=?",oid);assertEquals("RENEWAL",record.get("stage"));assertEquals("银行卡已过期",record.get("reason"));assertEquals(2,record.get("attempt_count"));
        assertEquals(before,jdbc.queryForObject("SELECT entitlement_until FROM nova_stripe_subscription WHERE id='sub_test'",java.sql.Timestamp.class));assertEquals("PAID",billing.order(subject,oid).get("status"));
    }
    @Test void invalidSignatureAndForeignCustomerCannotWriteFailureRecords() throws Exception{
        create("COINS");pi.put("last_payment_error",m("code","card_declined"));byte[] body=event("evt_invalidFailure","payment_intent.payment_failed",pi);
        assertThrows(ResponseStatusException.class,()->stripe.webhook(body,"invalid"));pi.put("customer","cus_other");assertThrows(ResponseStatusException.class,()->failureEvent("evt_foreignFailure","payment_intent.payment_failed",pi));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_payment_failure WHERE order_id=?",Integer.class,oid));
    }
    @Test void sharedAccountForeignSiteFailuresIgnoredAndExpiryIsDistinct() throws Exception{
        create("COINS");pi.put("metadata",m("origin","other-site"));failureEvent("evt_otherSiteFailure","payment_intent.payment_failed",pi);
        session.put("status","expired");failureEvent("evt_expiredFailure","checkout.session.expired",session);
        assertEquals("SESSION_EXPIRED",jdbc.queryForObject("SELECT stage FROM nova_payment_failure WHERE order_id=?",String.class,oid));
        assertEquals("PENDING",billing.order(subject,oid).get("status"));
    }
    @Test void browserReportsAreOwnedUnverifiedSanitizedAndNeverSettleOrders(){
        create("COINS");PaymentFailureService.ClientReport r=new PaymentFailureService.ClientReport();r.attemptId=UUID.randomUUID().toString();r.stage="CONFIRM";r.code="card_declined";r.declineCode="insufficient_funds";r.message="Card 4242 4242 4242 4242 cvv=123 owner@example.com";
        assertThrows(ResponseStatusException.class,()->failures.clientFailure("other-user",oid,r));failures.clientFailure(subject,oid,r);failures.clientFailure(subject,oid,r);
        Map<String,Object> row=jdbc.queryForMap("SELECT * FROM nova_payment_failure WHERE order_id=?",oid);assertEquals("BROWSER",row.get("source"));String text=row.get("message").toString();assertFalse(text.contains("4242"));assertFalse(text.contains("123"));assertFalse(text.contains("owner@example.com"));
        assertEquals("PENDING",billing.order(subject,oid).get("status"));
    }
    @Test void failureEndpointsRequireAdminAndCsrf() throws Exception{
        mvc.perform(get("/api/admin/billing/failures")).andExpect(status().isForbidden());
        mvc.perform(post("/api/billing/orders/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa/failures").contentType("application/json").content("{}" )).andExpect(status().isForbidden());
    }
    @Test void failureReasonMappingNeverInventsUnknownIssuerReason(){
        assertEquals("发卡行拒绝付款，未提供具体原因",StripeFailureReasons.explain("card_declined","generic_decline")[0]);
        assertEquals("Stripe 未提供可识别的明确失败原因",StripeFailureReasons.explain("future_unknown_code","")[0]);
        assertTrue(StripeFailureReasons.explain("payment_intent_authentication_failure","")[0].contains("验证"));
    }
    @Test @Transactional(propagation=org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    void providerDiagnosticsSurviveFailedPaymentTransaction(){
        String request="req_"+UUID.randomUUID().toString().replace("-","");
        try{
            assertThrows(IllegalStateException.class,()->new org.springframework.transaction.support.TransactionTemplate(transactionManager).execute(status->{failures.apiFailure("POST","/v1/checkout/sessions",Collections.emptyMap(),new StripeFailureException("Public error","card_declined","insufficient_funds","card_error","Insufficient funds",request,402));throw new IllegalStateException("rollback payment");}));
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_payment_failure WHERE request_id=?",Integer.class,request));
        }finally{jdbc.update("DELETE FROM nova_payment_failure WHERE request_id=?",request);}
    }
    @Test void failureSearchUsesUtcMinus7BoundariesAndRejectsInvalidFilters() throws Exception{
        create("COINS");pi.put("last_payment_error",m("code","card_declined"));failureEvent("evt_dateFailure","payment_intent.payment_failed",pi);
        jdbc.update("UPDATE nova_payment_failure SET happened_at='2026-11-08 06:59:59' WHERE order_id=?",oid);
        Map<String,String> f=new HashMap<>();f.put("from","2026-11-07");f.put("to","2026-11-07");f.put("order_id",oid);assertEquals(1L,failures.search(f).get("total"));
        @SuppressWarnings("unchecked") Map<String,Object> row=((List<Map<String,Object>>)failures.search(f).get("items")).get(0);
        assertEquals("银行卡被拒（card_declined）",row.get("reason_label"));assertEquals("银行卡被拒（card_declined）",row.get("code_label"));assertEquals("",row.get("decline_label"));
        f.put("from","2026-11-08");f.put("to","2026-11-08");assertEquals(0L,failures.search(f).get("total"));f.put("size","-1");assertThrows(ResponseStatusException.class,()->failures.search(f));
    }
    @Test void sandboxNeverCountsAsLiveOrQueuesPixelsEvenWhenMockConversionsEnabled() throws Exception{
        String name="stripe-pixel-"+UUID.randomUUID();
        jdbc.update("INSERT INTO nova_ad_product(name) VALUES (?)",name);long product=jdbc.queryForObject("SELECT id FROM nova_ad_product WHERE name=?",Long.class,name);
        jdbc.update("INSERT INTO nova_ad_pixel(product_id,name,platform,pixel_code,secret,enabled) VALUES (?,'Test','facebook','123','not-a-real-token',TRUE)",product);
        jdbc.update("INSERT INTO nova_ad_link(traffic_id,name,platform,product_id,drama_id,created_at) VALUES (?,?,'facebook',?,1,UTC_TIMESTAMP(3))",UUID.randomUUID().toString(),name,product);
        long link=jdbc.queryForObject("SELECT id FROM nova_ad_link WHERE name=?",Long.class,name);String visit=UUID.randomUUID().toString().replace("-","");
        jdbc.update("INSERT INTO nova_ad_visitor(id,first_visit,last_visit,consent,updated_at) VALUES (?,?,?,TRUE,UTC_TIMESTAMP(3))",visit,visit,visit);
        jdbc.update("INSERT INTO nova_ad_visit(id,visitor_id,link_id,params,source_url,ip,ua,created_at) VALUES (?,?,?,'{}','https://example.com','','test',UTC_TIMESTAMP(3))",visit,visit,link);
        jdbc.update("INSERT INTO nova_ad_user(subject,first_visit,last_visit) VALUES (?,?,?)",subject,visit,visit);
        billingConfig.setMockConversionsEnabled(true);
        try{
            create("TIME");deliver("evt_pixels");invoice=invoice("in_cycle","subscription_cycle",Instant.now().plusSeconds(6*86400).getEpochSecond());deliver("evt_pixelsrenew");
            assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_delivery d JOIN nova_ad_event e ON e.id=d.event_id WHERE e.subject=?",Integer.class,subject));
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_event WHERE subject=? AND event_name='Purchase' AND mode='mock'",Integer.class,subject));
            assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_event WHERE subject=? AND event_name='Subscribe'",Integer.class,subject));
            Map<String,Object> report=orders.report(new HashMap<String,String>(){{put("q",subject);put("mode","live");}},RevenueAccess.ADMIN);
            assertEquals(0L,((Number)((Map)report.get("summary")).get("liveRevenueMinor")).longValue());
        }finally{billingConfig.setMockConversionsEnabled(false);}
    }
}
