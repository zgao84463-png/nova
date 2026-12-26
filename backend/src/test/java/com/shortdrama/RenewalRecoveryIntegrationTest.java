package com.shortdrama;

import com.shortdrama.service.*;
import com.shortdrama.config.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import static com.shortdrama.StripeBillingIntegrationTest.m;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;

/** Real MySQL checkpoints and the deployed invoice settlement path; Stripe is entirely mocked; the worker clock is fixed. */
@SpringBootTest(properties={"app.job-recovery-enabled=false","app.google-client-id=","app.google-client-secret=","app.billing.mode=stripe_test","app.stripe.recovery-worker-enabled=false",
    "app.stripe.secret-key=sk_test_123456789012345678901234567890","app.stripe.publishable-key=pk_test_123456789012345678901234567890","app.stripe.webhook-secret=whsec_123456789012345678901234567890"})
@AutoConfigureMockMvc
@Transactional
class RenewalRecoveryIntegrationTest {
    @Autowired RenewalRecoveryService recovery;@Autowired RenewalRecoveryHistoryService history;@Autowired RenewalDirectPaymentService direct;
    @Autowired JdbcTemplate jdbc;@Autowired BillingService billing;@Autowired StripeBillingService stripe;@Autowired StripeProperties config;@Autowired ObjectMapper json;@MockBean StripeClient api;
    @Autowired org.springframework.test.web.servlet.MockMvc mvc;
    final StripeBillingIntegrationTest fixture=new StripeBillingIntegrationTest();
    /** D0: 2027-03-10 08:00 UTC (01:00 UTC-7). Inside the window, 03-15 (D+5) is the only payday. */
    static final LocalDateTime T0=LocalDateTime.parse("2027-03-10T08:00:00");
    String subject,oid,sid;Map<String,Object> invoice,pi,sub,charge;
    final Map<String,Map<String,Object>> notes=new LinkedHashMap<>();
    final Map<String,Object> payKeys=new HashMap<>();
    final List<Long> charged=new ArrayList<>();final List<String> declines=new ArrayList<>();
    List<Map<String,Object>> customerCharges=new ArrayList<>();
    long availableFunds=0;boolean payTimeout,payUnknown;String declineCode="insufficient_funds";LocalDateTime clockAt;

    @BeforeEach void recoverySetup() throws Exception {
        fixture.jdbc=jdbc;fixture.billing=billing;fixture.stripe=stripe;fixture.config=config;fixture.json=json;fixture.api=api;fixture.setup();
        fixture.create("COINS");subject=fixture.subject;oid=fixture.oid;invoice=fixture.invoice;pi=fixture.pi;sub=fixture.sub;
        sid="sub_rr"+UUID.randomUUID().toString().replace("-","");sub.put("id",sid);invoice.put("subscription",sid);invoice.put("id","in_rr"+UUID.randomUUID().toString().replace("-",""));sub.put("latest_invoice",invoice.get("id"));
        when(api.request(eq("GET"),eq("/v1/subscriptions/"+sid),anyMap(),nullable(String.class))).thenAnswer(c->copy(sub));
        deliver("evt_recoveryInitial"+UUID.randomUUID().toString().replace("-",""));
        jdbc.update("UPDATE nova_payment_order SET renewal_price_minor=2999 WHERE id=?",oid);
        invoice=fixture.invoice("in_recovery","subscription_cycle",epoch(T0.plusDays(30)));
        invoice.put("subscription",sid);
        invoice.putAll(m("status","open","paid",false,"amount_paid",0,"amount_due",2999,"amount_remaining",2999,"total",2999,"currency","usd","collection_method","charge_automatically","auto_advance",true,"starting_balance",0,"ending_balance",0,"pre_payment_credit_notes_amount",0,"post_payment_credit_notes_amount",0,"payment_intent","pi_test"));
        Map<String,Object> line=line();line.put("amount",2999);((Map)line.get("price")).put("unit_amount",2999);
        pi.putAll(m("amount",2999,"status","requires_payment_method","payment_method","pm_cardA","last_payment_error",m("code","card_declined","decline_code","insufficient_funds")));
        sub.put("latest_invoice","in_recovery");
        jdbc.update("INSERT INTO nova_renewal_recovery_policy(environment,enabled,start_at) VALUES ('test',TRUE,?) ON DUPLICATE KEY UPDATE enabled=TRUE,start_at=VALUES(start_at)",LocalDateTime.now(ZoneOffset.UTC).minusMinutes(5));
        jdbc.update("INSERT INTO nova_renewal_recovery(invoice_id,environment,order_id,subscription_id,customer_id,original_minor,next_at,created_at,updated_at,schedule_version,anchor_at,last_decline,same_decline_count) VALUES ('in_recovery','test',?,?,'cus_test',2999,?,?,?,'d21p1',?,'insufficient_funds',1)",oid,sid,T0.plusDays(1),T0,T0,T0);
        when(api.request(eq("GET"),eq("/v1/invoices/in_recovery"),anyMap(),nullable(String.class))).thenAnswer(c->copy(invoice));
        when(api.request(eq("POST"),eq("/v1/invoices/in_recovery"),anyMap(),anyString())).thenAnswer(c->{assertEquals(Collections.singletonMap("auto_advance","false"),c.getArgument(2));invoice.put("auto_advance",false);return copy(invoice);});
        when(api.request(eq("GET"),startsWith("/v1/charges?customer=cus_test"),anyMap(),nullable(String.class))).thenAnswer(c->m("object","list","data",customerCharges));
        when(api.request(eq("GET"),startsWith("/v1/credit_notes/cn_"),anyMap(),nullable(String.class))).thenAnswer(c->{String path=c.getArgument(1);return copy(notes.get(path.substring(path.lastIndexOf('/')+1)));});
        when(api.request(eq("POST"),eq("/v1/invoices/in_recovery/pay"),anyMap(),anyString())).thenAnswer(c->{
            Map<String,String> f=c.getArgument(2);assertEquals(m("off_session","true"),f);assertEquals(Boolean.FALSE,invoice.get("auto_advance"));
            String key=c.getArgument(3);if(payKeys.containsKey(key)){Object old=payKeys.get(key);if(old instanceof RuntimeException)throw (RuntimeException)old;return copy((Map<String,Object>)old);}
            long amount=((Number)invoice.get("amount_due")).longValue();charged.add(amount);
            if(payUnknown){payUnknown=false;throw failure("api_connection_error","",0);}
            if(amount>availableFunds){String code=declines.isEmpty()?declineCode:declines.remove(0);StripeFailureException e=failure("card_declined",code,402);payKeys.put(key,e);pi.put("last_payment_error",m("code","card_declined","decline_code",code));throw e;}
            invoice.putAll(m("status","paid","paid",true,"amount_paid",amount,"amount_remaining",0));pi.put("status","succeeded");payKeys.put(key,copy(invoice));
            if(payTimeout){payTimeout=false;throw failure("api_connection_error","",0);}return copy(invoice);
        });
        clock(T0.plusDays(1));clearInvocations(api);
    }
    @AfterEach void restore(){
        ReflectionTestUtils.setField(recovery,"clock",Clock.systemUTC());ReflectionTestUtils.setField(recovery,"directStartEpoch",0L);
        ReflectionTestUtils.setField(direct,"startEpoch",0L);ReflectionTestUtils.setField(history,"directStartEpoch",0L);ReflectionTestUtils.setField(history,"workerEnabled",false);
    }
    static long epoch(LocalDateTime t){return t.toEpochSecond(ZoneOffset.UTC);}
    @SuppressWarnings("unchecked") Map<String,Object> line(){return (Map<String,Object>)((List<?>)((Map<?,?>)invoice.get("lines")).get("data")).get(0);}
    void clock(LocalDateTime at){clockAt=at;ReflectionTestUtils.setField(recovery,"clock",Clock.fixed(at.toInstant(ZoneOffset.UTC),ZoneOffset.UTC));}
    void day(int day){clock(T0.plusDays(day));}
    Map<String,Object> copy(Map<String,Object> v){return json.convertValue(v,Map.class);}
    void deliver(String eid) throws Exception {byte[] body=fixture.event(eid,"invoice.paid",invoice);stripe.webhook(body,fixture.signature(body,Instant.now().getEpochSecond()));}
    StripeFailureException failure(String code,String decline,int status){return new StripeFailureException("test failure",code,decline,"card_error","test decline","req_recovery",status);}
    void due(){jdbc.update("UPDATE nova_renewal_recovery SET next_at=? WHERE invoice_id='in_recovery'",clockAt.minusSeconds(1));}
    String state(){return jdbc.queryForObject("SELECT state FROM nova_renewal_recovery WHERE invoice_id='in_recovery'",String.class);}
    String reason(){return jdbc.queryForObject("SELECT reason FROM nova_renewal_recovery WHERE invoice_id='in_recovery'",String.class);}
    LocalDateTime nextAt(){return jdbc.queryForObject("SELECT next_at FROM nova_renewal_recovery WHERE invoice_id='in_recovery'",LocalDateTime.class);}
    void run(){recovery.process("in_recovery");}
    long coins(){return ((Number)billing.account(subject).get("coins")).longValue();}
    void unchangedFuture(){
        assertEquals(2999L,jdbc.queryForObject("SELECT renewal_price_minor FROM nova_payment_order WHERE id=?",Long.class,oid));
        assertEquals(499L,jdbc.queryForObject("SELECT price_minor FROM nova_payment_order WHERE id=?",Long.class,oid));
        verify(api,never()).request(eq("POST"),startsWith("/v1/subscriptions/"),anyMap(),nullable(String.class));
        verify(api,never()).request(eq("POST"),startsWith("/v1/subscription_schedules"),anyMap(),nullable(String.class));
        verify(api,never()).request(eq("POST"),eq("/v1/prices"),anyMap(),nullable(String.class));
        verify(api,never()).request(eq("POST"),eq("/v1/credit_notes"),anyMap(),nullable(String.class));
        verify(api,never()).request(eq("POST"),eq("/v1/payment_intents"),anyMap(),nullable(String.class));
    }
    /** Walk the schedule on time; every attempt declines with the next listed code. */
    void walk(int... days){for(int d:days){day(d);due();run();}}

    // ---------- schedule ----------
    @Test void firstRetryOnDayOneIsTheFullOriginalPriceAndSettlesOnce() throws Exception {
        availableFunds=2999;run();
        assertEquals(Arrays.asList(2999L),charged);assertEquals("PAID",state());assertEquals(1400L,coins());
        assertEquals(2999L,jdbc.queryForObject("SELECT target_minor FROM nova_renewal_recovery_attempt WHERE invoice_id='in_recovery' AND step_no=1",Long.class));
        assertTrue(notes.isEmpty());deliver("evt_recoveryPaid");deliver("evt_recoveryPaidReplay");run();assertEquals(1400L,coins());assertEquals(1,charged.size());unchangedFuture();
    }
    @Test void passBeforeDayOneOnlyPausesStripeRetriesAndWaits(){
        clock(T0.plusMinutes(5));due();run();
        assertTrue(charged.isEmpty());assertEquals("WAITING",state());assertEquals(T0.plusDays(1),nextAt());assertEquals(Boolean.FALSE,invoice.get("auto_advance"));
        verify(api).request(eq("POST"),eq("/v1/invoices/in_recovery"),anyMap(),anyString());
        clock(T0.plusHours(23));due();run();assertTrue(charged.isEmpty());assertEquals(T0.plusDays(1),nextAt());
    }
    @Test void fullScheduleIsDayOneThreeSevenFourteenTwentyOnePlusPaydayThenCloses(){
        declines.addAll(Arrays.asList("generic_decline","do_not_honor","insufficient_funds","generic_decline","do_not_honor","insufficient_funds"));
        int[] days={1,3,5,7,14,21};LocalDateTime[] next={T0.plusDays(3),T0.plusDays(5),T0.plusDays(7),T0.plusDays(14),T0.plusDays(21)};
        for(int i=0;i<days.length;i++){
            day(days[i]);due();run();assertEquals(i+1,charged.size(),"D+"+days[i]);
            if(i<next.length){assertEquals("WAITING",state());assertEquals(next[i],nextAt(),"after D+"+days[i]);}
        }
        assertEquals(Collections.nCopies(6,2999L),charged);assertEquals("STOPPED",state());assertEquals("retry_window_exhausted",reason());
        assertEquals(6,jdbc.queryForObject("SELECT COUNT(*) FROM nova_payment_failure WHERE invoice_id='in_recovery' AND event_type='recovery.attempt'",Integer.class));
        assertEquals(6,jdbc.queryForObject("SELECT retry_count FROM nova_renewal_recovery WHERE invoice_id='in_recovery'",Integer.class));
        unchangedFuture();
    }
    @Test void paydayRetryIsLabelledAndCharged(){
        declines.addAll(Arrays.asList("generic_decline","do_not_honor","generic_decline"));walk(1,3);
        assertEquals(T0.plusDays(5),nextAt());day(4);due();run();assertEquals(2,charged.size());assertEquals("payday_retry",reason());assertEquals(T0.plusDays(5),nextAt());
        day(5);run();assertEquals(3,charged.size());assertEquals(T0.plusDays(7),nextAt());
    }
    @Test void neverTwiceInOneDay(){
        run();assertEquals(1,charged.size());
        clock(T0.plusDays(1).plusHours(3));due();run();clock(T0.plusDays(2).plusHours(7));due();run();
        assertEquals(1,charged.size());assertEquals(T0.plusDays(3),nextAt());assertEquals("WAITING",state());
    }
    @Test void paydayOnAScheduledDayChargesOnce(){
        // Re-anchor at 2027-03-31 08:00Z: D+1 = 04-01 is both scheduled and a payday.
        LocalDateTime anchor=LocalDateTime.parse("2027-03-31T08:00:00");line().put("period",m("start",epoch(anchor),"end",epoch(anchor.plusDays(30))));
        jdbc.update("UPDATE nova_renewal_recovery SET anchor_at=?,created_at=?,next_at=? WHERE invoice_id='in_recovery'",anchor,anchor,anchor.plusDays(1));
        declineCode="generic_decline";clock(anchor.plusDays(1));run();clock(anchor.plusDays(1).plusHours(6));due();run();
        assertEquals(1,charged.size());assertEquals(anchor.plusDays(3),nextAt());
    }
    @Test void paydayAfterTheTwentyOneDayWindowNeverCharges(){
        // 04-01 is a payday but D+22 for this anchor.
        jdbc.update("UPDATE nova_renewal_recovery SET retry_day=21,last_attempt_at=? WHERE invoice_id='in_recovery'",T0.plusDays(21));
        clock(LocalDateTime.parse("2027-04-01T08:00:00"));due();run();
        assertTrue(charged.isEmpty());assertEquals("STOPPED",state());assertEquals("retry_window_exhausted",reason());
    }
    @Test void lateWorkerStillWaitsTwentyFourHoursFromTheLastAttempt(){
        declines.addAll(Arrays.asList("generic_decline","do_not_honor"));
        clock(T0.plusDays(3).plusHours(20));jdbc.update("UPDATE nova_renewal_recovery SET retry_day=1,last_attempt_at=? WHERE invoice_id='in_recovery'",T0.plusDays(1));due();run();
        assertEquals(1,charged.size());assertEquals(T0.plusDays(5),nextAt());
    }
    @Test void stripeOwnRetryAfterDayZeroPushesDayOne(){
        jdbc.update("INSERT INTO nova_payment_failure(dedupe_key,order_id,subject,environment,source,stage,event_type,code,decline_code,error_type,message,reason,advice,invoice_id,subscription_id,amount_minor,currency,attempt_count,happened_at,created_at) VALUES ('rr-stripe-retry',?,?,'test','STRIPE','RENEWAL','invoice.payment_failed','card_declined','insufficient_funds','card_error','x','x','x','in_recovery',?,2999,'usd',2,?,?)",oid,subject,sid,T0.plusHours(5),T0.plusHours(5));
        run();assertTrue(charged.isEmpty());assertEquals(T0.plusDays(1).plusHours(5),nextAt());
    }
    @Test void billingPeriodEndClosesTheSchedule(){
        line().put("period",m("start",epoch(T0),"end",epoch(T0.plusDays(4))));
        declines.addAll(Arrays.asList("generic_decline","do_not_honor"));walk(1,3);
        assertEquals(2,charged.size());assertEquals("STOPPED",state());assertEquals("retry_window_exhausted",reason());
    }
    @Test void elapsedBillingPeriodNeverCharges(){
        line().put("period",m("start",epoch(T0),"end",epoch(T0.plusHours(20))));run();assertTrue(charged.isEmpty());assertEquals("billing_period_ended",reason());
    }
    @Test void issuerSpecifiedIntervalIsRespected(){
        pi.put("latest_charge","ch_recoverySource");
        charge=m("id","ch_recoverySource","livemode",false,"payment_intent","pi_test","customer","cus_test","paid",false,"outcome",m("network_advice_code","27","network_decline_code","51"));
        when(api.request(eq("GET"),eq("/v1/charges/ch_recoverySource"),anyMap(),nullable(String.class))).thenAnswer(c->copy(charge));
        run();assertTrue(charged.isEmpty());assertEquals(T0.plusDays(5),nextAt());
    }

    // ---------- stop rules ----------
    @Test void sameDeclineThreeTimesInARowStopsEarly(){
        walk(1,3);assertEquals(2,charged.size());assertEquals("STOPPED",state());assertEquals("same_decline_repeated",reason());
        walk(7);assertEquals(2,charged.size());
    }
    @Test void aNewCardResetsTheSameDeclineCount(){
        walk(1);pi.put("payment_method","pm_cardB");walk(3);
        assertEquals(2,charged.size());assertEquals("WAITING",state());
        assertEquals(1,jdbc.queryForObject("SELECT same_decline_count FROM nova_renewal_recovery WHERE invoice_id='in_recovery'",Integer.class));
    }
    @Test void hardDeclineStopsAfterThatAttempt(){
        declineCode="lost_card";walk(1,3,7);assertEquals(Arrays.asList(2999L),charged);assertEquals("STOPPED",state());assertEquals("lost_card",reason());
    }
    @Test void expiredCardNeverRetries(){
        pi.put("last_payment_error",m("code","expired_card","decline_code","expired_card"));run();assertTrue(charged.isEmpty());assertEquals("expired_card",reason());
    }
    @Test void hardRawIssuerCodeStopsBeforeAnyCharge(){
        pi.putAll(m("latest_charge","ch_recoverySource","last_payment_error",m("code","card_declined","decline_code","generic_decline")));
        charge=m("id","ch_recoverySource","livemode",false,"payment_intent","pi_test","customer","cus_test","paid",false,"outcome",m("network_decline_code","46"));
        when(api.request(eq("GET"),eq("/v1/charges/ch_recoverySource"),anyMap(),nullable(String.class))).thenAnswer(c->copy(charge));
        run();assertTrue(charged.isEmpty());assertEquals("STOPPED",state());assertEquals("network_46",reason());
    }
    @Test void mastercardDoNotTryAgainAndCancelledPaymentStop(){
        pi.put("latest_charge","ch_recoverySource");
        charge=m("id","ch_recoverySource","livemode",false,"payment_intent","pi_test","customer","cus_test","paid",false,"outcome",m("network_advice_code","21"));
        when(api.request(eq("GET"),eq("/v1/charges/ch_recoverySource"),anyMap(),nullable(String.class))).thenAnswer(c->copy(charge));
        run();assertTrue(charged.isEmpty());assertEquals("advice_21",reason());
    }
    @Test void authenticationFailuresNeverEnterTheSchedule(){
        pi.put("status","requires_action");run();assertEquals("STOPPED",state());assertTrue(charged.isEmpty());
        jdbc.update("UPDATE nova_renewal_recovery SET state='WAITING' WHERE invoice_id='in_recovery'");pi.put("status","requires_payment_method");
        pi.put("last_payment_error",m("code","authentication_required","decline_code","authentication_required"));due();run();assertEquals("authentication_required",reason());assertTrue(charged.isEmpty());
    }
    @Test void authenticationDeclineOnARetryStops(){
        declineCode="authentication_required";walk(1,3);assertEquals(1,charged.size());assertEquals("authentication_required",reason());
    }
    @Test void revokedAuthorizationStops(){
        pi.put("last_payment_error",m("code","card_declined","decline_code","revocation_of_authorization"));run();assertTrue(charged.isEmpty());assertEquals("revocation_of_authorization",reason());
    }
    @Test void issuerOutageIsRetriedAtMostTwice(){
        declines.addAll(Arrays.asList("issuer_not_available","processing_error"));walk(1,3,5);
        assertEquals(2,charged.size());assertEquals("temporary_retry_limit",reason());
    }
    @Test void cardDataFailureIsRetriedOnce(){
        pi.put("last_payment_error",m("code","incorrect_cvc","decline_code","incorrect_cvc"));declineCode="incorrect_cvc";walk(1,3);
        assertEquals(1,charged.size());assertEquals("card_data_retry_limit",reason());
    }
    @Test void disputeStopsAllCollection(){
        customerCharges.add(m("id","ch_old","disputed",true));run();assertTrue(charged.isEmpty());assertEquals("customer_dispute",reason());
    }
    @Test void canceledSubscriptionNeverCharges(){sub.put("cancel_at_period_end",true);run();assertEquals("STOPPED",state());assertTrue(charged.isEmpty());}
    @Test void newerInvoiceNeverChargesOldPeriod(){sub.put("latest_invoice","in_newer");run();assertEquals("newer_billing_period_exists",reason());assertTrue(charged.isEmpty());}
    @Test void initialInvoicesNeverEnterRecovery(){invoice.put("billing_reason","subscription_create");run();assertEquals("REVIEW",state());assertTrue(charged.isEmpty());}
    @Test void unrelatedCustomerFailsClosed(){invoice.put("customer","cus_other");run();assertEquals("REVIEW",state());assertTrue(charged.isEmpty());}
    @Test void partialPaymentsAndExternalCreditsFailClosed(){invoice.put("amount_paid",100);run();assertEquals("REVIEW",state());assertTrue(charged.isEmpty());}
    @Test void invoiceProcessingDoesNotRetry(){pi.put("status","processing");run();assertEquals("WAITING",state());assertTrue(charged.isEmpty());}
    @Test void clearedErrorCannotStartRecovery(){pi.put("last_payment_error",null);run();assertEquals("STOPPED",state());assertTrue(charged.isEmpty());}
    @Test void policyDisabledNeverMakesProviderRequests(){jdbc.update("UPDATE nova_renewal_recovery_policy SET enabled=FALSE WHERE environment='test'");run();verifyNoInteractions(api);}
    @Test void fullPriceSuccessBeforeRetryIsSettledWithoutAnotherCharge(){invoice.putAll(m("status","paid","paid",true,"amount_paid",2999,"amount_remaining",0));run();assertEquals("PAID",state());assertTrue(charged.isEmpty());assertEquals(1400L,coins());}
    @Test void anotherProcessHoldingDatabaseLockPreventsAllProviderCalls() throws Exception {
        String mutex="nova-rr-"+UUID.nameUUIDFromBytes("testin_recovery".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        try(java.sql.Connection connection=jdbc.getDataSource().getConnection();java.sql.PreparedStatement lock=connection.prepareStatement("SELECT GET_LOCK(?,0)")){
            lock.setString(1,mutex);try(java.sql.ResultSet r=lock.executeQuery()){assertTrue(r.next());assertEquals(1,r.getInt(1));}
            try{run();verifyNoInteractions(api);}finally{try(java.sql.PreparedStatement unlock=connection.prepareStatement("SELECT RELEASE_LOCK(?)")){unlock.setString(1,mutex);unlock.executeQuery().close();}}
        }
    }

    // ---------- crash recovery ----------
    @Test void lostSuccessfulPaymentResponseIsReconciledWithoutAnotherCharge(){
        availableFunds=2999;payTimeout=true;run();assertEquals("PAY_PENDING",state());assertEquals(Arrays.asList(2999L),charged);
        clock(clockAt.plusMinutes(2));due();run();assertEquals("PAID",state());assertEquals(1,charged.size());assertEquals(1400L,coins());
    }
    @Test void unknownResultOlderThanTheIdempotencyWindowNeedsReview(){
        payUnknown=true;run();assertEquals("PAY_PENDING",state());assertEquals(1,charged.size());
        clock(clockAt.plusHours(24));due();run();assertEquals("REVIEW",state());assertEquals("idempotency_window_expiring",reason());assertEquals(1,charged.size());
    }
    @Test void restartAfterAttemptInsertReusesTheSameStepKey(){
        payUnknown=true;run();clock(clockAt.plusMinutes(2));due();run();
        org.mockito.ArgumentCaptor<String> keys=org.mockito.ArgumentCaptor.forClass(String.class);
        verify(api,times(2)).request(eq("POST"),eq("/v1/invoices/in_recovery/pay"),anyMap(),keys.capture());assertEquals(keys.getAllValues().get(0),keys.getAllValues().get(1));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_renewal_recovery_attempt WHERE invoice_id='in_recovery'",Integer.class));
    }

    // ---------- previous releases ----------
    @Test void legacyDiscountedTaskPaysTheRemainingBalanceAndNeverCreditsAgain(){
        Map<String,Object> note=m("id","cn_recovery1","invoice","in_recovery","customer","cus_test","livemode",false,"currency","usd","amount",500,"total",500,"pre_payment_amount",500,"post_payment_amount",0,"type","pre_payment","status","issued","refunds",Collections.emptyList(),"metadata",m("origin",config.getOrigin(),"purpose","renewal_recovery_v1","invoice_id","in_recovery","step","1"));
        notes.put("cn_recovery1",note);invoice.putAll(m("pre_payment_credit_notes_amount",500,"amount_due",2499,"amount_remaining",2499,"auto_advance",false));
        jdbc.update("INSERT INTO nova_renewal_recovery_attempt(invoice_id,step_no,target_minor,credit_note_id,state,code,decline_code,created_at,updated_at) VALUES ('in_recovery',1,2499,'cn_recovery1','DECLINED','card_declined','insufficient_funds',?,?)",T0.plusHours(2),T0.plusHours(2));
        jdbc.update("UPDATE nova_renewal_recovery SET schedule_version='',anchor_at=NULL,last_decline='',same_decline_count=0,step_no=1,created_at=?,next_at=? WHERE invoice_id='in_recovery'",T0,T0.plusHours(6));
        availableFunds=2499;run();
        assertEquals(Arrays.asList(2499L),charged);assertEquals("PAID",state());assertEquals(1,notes.size());
        assertEquals("d21p1",jdbc.queryForObject("SELECT schedule_version FROM nova_renewal_recovery WHERE invoice_id='in_recovery'",String.class));
        verify(api,never()).request(eq("POST"),eq("/v1/credit_notes"),anyMap(),nullable(String.class));
    }
    @Test void genericDeclineNeverCreatesAStandalonePayment(){
        ReflectionTestUtils.setField(recovery,"directStartEpoch",Instant.now().minusSeconds(60).getEpochSecond());ReflectionTestUtils.setField(direct,"startEpoch",Instant.now().minusSeconds(60).getEpochSecond());
        pi.put("last_payment_error",m("code","card_declined","decline_code","generic_decline"));availableFunds=2999;run();
        assertEquals(Arrays.asList(2999L),charged);assertEquals("PAID",state());unchangedFuture();
    }

    // ---------- automatic enqueue ----------
    void failureEvent() throws Exception {byte[] body=fixture.event("evt_rrfail"+UUID.randomUUID().toString().replace("-",""),"invoice.payment_failed",invoice);stripe.webhook(body,fixture.signature(body,Instant.now().getEpochSecond()));}
    void scan(){ReflectionTestUtils.setField(recovery,"workerEnabled",true);try{recovery.tick();}finally{ReflectionTestUtils.setField(recovery,"workerEnabled",false);}}
    void realClock(){ReflectionTestUtils.setField(recovery,"clock",Clock.systemUTC());clockAt=LocalDateTime.now(ZoneOffset.UTC);line().put("period",m("start",Instant.now().getEpochSecond(),"end",Instant.now().getEpochSecond()+30*86400L));}
    @Test void signedFailureEnqueuesOnceAnchorsDayZeroAndPausesStripeRetriesWithoutCharging() throws Exception {
        realClock();jdbc.update("DELETE FROM nova_renewal_recovery WHERE invoice_id='in_recovery'");failureEvent();clearInvocations(api);scan();scan();
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_renewal_recovery WHERE invoice_id='in_recovery'",Integer.class));
        Map<String,Object> row=jdbc.queryForMap("SELECT * FROM nova_renewal_recovery WHERE invoice_id='in_recovery'");
        LocalDateTime anchor=jdbc.queryForObject("SELECT MIN(happened_at) FROM nova_payment_failure WHERE invoice_id='in_recovery'",LocalDateTime.class);
        assertEquals("d21p1",row.get("schedule_version"));assertEquals(anchor,row.get("anchor_at"));assertEquals("insufficient_funds",row.get("last_decline"));
        assertEquals(anchor.plusDays(1),nextAt());assertTrue(charged.isEmpty());assertEquals(Boolean.FALSE,invoice.get("auto_advance"));
    }
    @Test void genericDeclineEnqueuesOnlyAfterTheCutoffAndHardDeclinesNever() throws Exception {
        realClock();jdbc.update("DELETE FROM nova_renewal_recovery WHERE invoice_id='in_recovery'");
        pi.put("last_payment_error",m("code","card_declined","decline_code","lost_card"));failureEvent();
        ReflectionTestUtils.setField(recovery,"directStartEpoch",Instant.now().minusSeconds(60).getEpochSecond());scan();
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_renewal_recovery WHERE invoice_id='in_recovery'",Integer.class));
        jdbc.update("UPDATE nova_payment_failure SET decline_code='generic_decline' WHERE invoice_id='in_recovery'");pi.put("last_payment_error",m("code","card_declined","decline_code","generic_decline"));scan();
        assertEquals("generic_decline",jdbc.queryForObject("SELECT last_decline FROM nova_renewal_recovery WHERE invoice_id='in_recovery'",String.class));assertTrue(charged.isEmpty());
    }
    @Test void historicalAndBrowserFailuresNeverEnqueue() throws Exception {
        realClock();jdbc.update("DELETE FROM nova_renewal_recovery WHERE invoice_id='in_recovery'");failureEvent();jdbc.update("UPDATE nova_renewal_recovery_policy SET start_at=? WHERE environment='test'",LocalDateTime.now(ZoneOffset.UTC).plusMinutes(1));scan();assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_renewal_recovery WHERE invoice_id='in_recovery'",Integer.class));
        jdbc.update("UPDATE nova_renewal_recovery_policy SET start_at=? WHERE environment='test'",LocalDateTime.now(ZoneOffset.UTC).minusMinutes(5));jdbc.update("UPDATE nova_payment_failure SET source='BROWSER' WHERE invoice_id='in_recovery'");scan();assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_renewal_recovery WHERE invoice_id='in_recovery'",Integer.class));
    }

    // ---------- administrator history backfill ----------
    long prepareHistory(String decline,long hoursAgo) throws Exception {
        realClock();jdbc.update("DELETE FROM nova_renewal_recovery WHERE invoice_id='in_recovery'");
        pi.put("last_payment_error",m("code","card_declined","decline_code",decline));failureEvent();
        jdbc.update("UPDATE nova_payment_failure SET happened_at=? WHERE invoice_id='in_recovery'",LocalDateTime.now(ZoneOffset.UTC).minusHours(hoursAgo));
        ReflectionTestUtils.setField(history,"workerEnabled",true);ReflectionTestUtils.setField(history,"directStartEpoch",Instant.now().minusSeconds(60).getEpochSecond());
        clearInvocations(api);return jdbc.queryForObject("SELECT MAX(id) FROM nova_payment_failure WHERE invoice_id='in_recovery'",Long.class);
    }
    Map<String,String> historyFilter(){return new HashMap<>(Collections.singletonMap("environment","test"));}
    @SuppressWarnings("unchecked") List<Map<String,Object>> historyRows(){return (List<Map<String,Object>>)history.search(historyFilter()).get("items");}
    Map<String,Object> enqueue(long id){return history.enqueue("test",Arrays.asList(id),"test-admin");}
    @SuppressWarnings("unchecked") String skipReason(Map<String,Object> result){return String.valueOf(((List<Map<String,Object>>)result.get("items")).get(0).get("reason"));}
    @Test void historyQueryIsReadOnlyAndUsesTheFullPriceRoute() throws Exception {
        prepareHistory("generic_decline",48);
        assertEquals("银行卡被拒，原因未知或被 Stripe Radar 拦截（generic_decline）",historyRows().get(0).get("failure_reason_label"));
        assertEquals(1,historyRows().size());assertEquals("INVOICE",historyRows().get(0).get("route"));assertEquals(true,historyRows().get(0).get("eligible"));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_renewal_recovery WHERE invoice_id='in_recovery'",Integer.class));verifyNoInteractions(api);
    }
    @Test void administratorBackfillChargesTheOriginalPriceOnceAndKeepsTheSchedule() throws Exception {
        prepareHistory("insufficient_funds",48);assertEquals(1L,((Number)enqueue(jdbc.queryForObject("SELECT MAX(id) FROM nova_payment_failure WHERE invoice_id='in_recovery'",Long.class)).get("queued")).longValue());
        Map<String,Object> row=jdbc.queryForMap("SELECT * FROM nova_renewal_recovery WHERE invoice_id='in_recovery'");assertNotNull(row.get("manual_at"));assertNotNull(row.get("anchor_at"));
        due();run();assertEquals(Arrays.asList(2999L),charged);assertEquals("WAITING",state());
        assertNull(jdbc.queryForObject("SELECT manual_at FROM nova_renewal_recovery WHERE invoice_id='in_recovery'",LocalDateTime.class));
        assertFalse(nextAt().isBefore(LocalDateTime.now(ZoneOffset.UTC).plusHours(23)));
        assertEquals(0L,((Number)enqueue(jdbc.queryForObject("SELECT MIN(id) FROM nova_payment_failure WHERE invoice_id='in_recovery'",Long.class)).get("queued")).longValue());
        unchangedFuture();
    }
    @Test void administratorBackfillStillWaitsTwentyFourHoursFromTheLastAttempt() throws Exception {
        long id=prepareHistory("insufficient_funds",30);
        jdbc.update("INSERT INTO nova_payment_failure(dedupe_key,order_id,subject,environment,source,stage,event_type,code,decline_code,error_type,message,reason,advice,invoice_id,subscription_id,amount_minor,currency,attempt_count,happened_at,created_at) VALUES ('rr-recent',?,?,'test','BACKEND','RENEWAL','recovery.attempt','card_declined','generic_decline','card_error','x','x','x','in_recovery',?,2999,'usd',1,?,?)",oid,subject,sid,LocalDateTime.now(ZoneOffset.UTC).minusHours(2),LocalDateTime.now(ZoneOffset.UTC).minusHours(2));
        enqueue(id);due();run();assertTrue(charged.isEmpty());assertEquals("WAITING",state());
        assertFalse(nextAt().isBefore(LocalDateTime.now(ZoneOffset.UTC).plusHours(21)));
    }
    @Test void administratorBackfillOutsideTheWindowIsSkipped() throws Exception {
        long id=prepareHistory("insufficient_funds",22*24);assertEquals("WINDOW",historyRows().get(0).get("route"));
        Map<String,Object> result=enqueue(id);assertEquals(0L,((Number)result.get("queued")).longValue());assertTrue(skipReason(result).contains("21"));
    }
    @Test void administratorBackfillSkipsHardAndAuthenticationDeclines() throws Exception {
        long id=prepareHistory("lost_card",48);assertEquals("STOP",historyRows().get(0).get("route"));Map<String,Object> skipped=enqueue(id);assertEquals(0L,((Number)skipped.get("queued")).longValue());
        assertEquals("不符合当前重试规则：银行卡已挂失（lost_card）",skipReason(skipped));
        jdbc.update("UPDATE nova_payment_failure SET decline_code='authentication_required' WHERE id=?",id);assertEquals(0L,((Number)enqueue(id).get("queued")).longValue());
        assertTrue(charged.isEmpty());
    }
    @Test void administratorBackfillNeverReopensAFinalStop() throws Exception {
        long id=prepareHistory("insufficient_funds",48);enqueue(id);
        for(String finalReason:Arrays.asList("same_decline_repeated","retry_window_exhausted","customer_dispute","lost_card")){
            jdbc.update("UPDATE nova_renewal_recovery SET state='STOPPED',reason=? WHERE invoice_id='in_recovery'",finalReason);
            assertEquals("EXISTING",historyRows().get(0).get("route"),finalReason);
            assertFalse(String.valueOf(historyRows().get(0).get("recovery_reason_label")).startsWith("未知原因"),finalReason);assertEquals(0L,((Number)enqueue(id).get("queued")).longValue(),finalReason);
        }
        jdbc.update("UPDATE nova_renewal_recovery SET state='REVIEW',reason='verification_failed' WHERE invoice_id='in_recovery'");assertEquals(1L,((Number)enqueue(id).get("queued")).longValue());
    }
    @Test void selectAllEnforcesSameDateEnvironmentAndLatestFailureRules() throws Exception {
        long id=prepareHistory("processing_error",48);Map<String,String> filters=historyFilter();filters.put("from","2020-01-01");filters.put("to","2020-01-01");
        assertTrue(((List<?>)history.selection(filters).get("failureIds")).isEmpty());
        filters=historyFilter();filters.put("environment","live");final Map<String,String> wrongEnvironment=filters;
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->history.selection(wrongEnvironment));
        failureEvent();List<?> ids=(List<?>)history.selection(historyFilter()).get("failureIds");assertEquals(1,ids.size());assertFalse(ids.contains(id));
    }
    @Test void selectAllEndpointRemainsAdministratorOnly() throws Exception {
        prepareHistory("generic_decline",48);String path="/api/admin/billing/recovery-history/selection";
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(path)).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
        org.springframework.mock.web.MockHttpSession operator=new org.springframework.mock.web.MockHttpSession();operator.setAttribute("NOVA_OPERATOR_ID",1L);
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(path).session(operator)).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isForbidden());
        org.springframework.mock.web.MockHttpSession admin=new org.springframework.mock.web.MockHttpSession();admin.setAttribute("NOVA_ADMIN_AUTH",true);
        mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get(path).session(admin)).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.status().isOk()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.data.total").value(1));
    }
    @Test void selectAllReturnsTheWholeQueryAcrossPagesWithoutProviderCalls() throws Exception {
        prepareHistory("generic_decline",48);
        for(int i=0;i<55;i++){invoice.put("id","in_selection"+i);failureEvent();}
        clearInvocations(api);Map<String,String> filters=historyFilter();filters.put("size","10");filters.put("page","2");
        assertEquals(10,((List<?>)history.search(filters).get("items")).size());
        List<?> ids=(List<?>)history.selection(filters).get("failureIds");assertEquals(56,ids.size());assertEquals(56,new HashSet<>(ids).size());
        verifyNoInteractions(api);assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_renewal_recovery_history WHERE environment='test'",Integer.class));
    }
}
