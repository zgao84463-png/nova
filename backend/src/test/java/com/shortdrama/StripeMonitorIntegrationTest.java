package com.shortdrama;

import com.shortdrama.utils.AdminTime;
import java.time.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"app.job-recovery-enabled=false","app.google-client-id=","app.google-client-secret=",
    "app.traffic.delivery-enabled=false","app.traffic.queue-enabled=false","app.stripe.test=true","app.stripe.secret-key="})
@AutoConfigureMockMvc
@Transactional
class StripeMonitorIntegrationTest {
    private static final String URL="/api/admin/stripe-monitor/";
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    private final LocalDateTime start=AdminTime.utcStart(LocalDate.of(2024,2,29));
    private String id(){return UUID.randomUUID().toString().replace("-","");}
    private MockHttpSession admin(){
        MockHttpSession s=new MockHttpSession();
        s.setAttribute("NOVA_ADMIN_AUTH",true);
        return s;
    }
    private String order(String mode, String currency, String type, LocalDateTime created, LocalDateTime paid) {
        String id=id();
        jdbc.update("INSERT INTO nova_payment_order(id,subject,request_key,product_id,title,kind,price_minor,currency,coins," +
            "duration_hours,mode,status,created_at,expires_at,paid_at,charge_type) VALUES (?,'monitor',?,'demo','Demo','TIME',123,?,0,24,?,?,?,?,?,?)",
            id,id,currency,mode,paid==null?"FAILED":"PAID",created,created.plusDays(1),paid,type);
        return id;
    }
    private void failure(String order,String env,String code) {
        jdbc.update("INSERT INTO nova_payment_failure(dedupe_key,order_id,environment,source,stage,event_type,code,decline_code," +
            "message,reason,advice,payment_intent_id,happened_at,created_at) VALUES (?,?,?,'STRIPE','INITIAL','payment_intent.payment_failed'," +
            "'card_declined',?,'privateMessage','privateReason','privateAdvice','pi_redacted',?,?)",id(),order,env,code,start,start);
    }

    @Test void deniesVisitorsAndOperatorsBeforeAnyAccountRead() throws Exception {
        MockHttpSession operator = new MockHttpSession();
        operator.setAttribute("NOVA_OPERATOR_ID",123L);
        for (String route:new String[]{"account","account?preview=true","site","orders/"+id(),"initial?from=2024-02-29&to=2024-02-29&currency=USD",
            "records?from=2024-02-29&to=2024-02-29&currency=USD&stage=all",
            "records?from=2024-02-29&to=2024-02-29&currency=USD&stage=initial&view=orders&settlement=paid",
            "records?from=2024-02-29&to=2024-02-29&currency=USD&stage=renewal&view=invoices&settlement=unmatched",
            "records?from=2024-02-29&to=2024-02-29&currency=USD&stage=renewal&view=repeated","records/"+id()+"?profile=base"}) {
            mvc.perform(get(URL+route)).andExpect(status().isForbidden());
            mvc.perform(get(URL+route).session(operator)).andExpect(status().isForbidden());
        }
    }

    private long renewalEvent(String order,String invoice,LocalDateTime at,String currency,String code) {
        String key=id();
        jdbc.update("INSERT INTO nova_payment_failure(dedupe_key,order_id,environment,source,stage,event_type,code,decline_code,"+
            "message,reason,advice,invoice_id,currency,happened_at,created_at) VALUES (?,?,'test','STRIPE','RENEWAL',"+
            "'invoice.payment_failed','card_declined',?,'privateMessage','privateReason','privateAdvice',?,?,?,?)",
            key,order,code,invoice,currency,at,at);
        return jdbc.queryForObject("SELECT id FROM nova_payment_failure WHERE dedupe_key=?",Long.class,key);
    }

    @Test void invoiceViewUsesNewestScopedEventAndNeverMergesUnknownOrCaseDistinctInvoices() throws Exception {
        String order=order("stripe_test","USD","INITIAL",start,start);
        renewalEvent(order,"in_Cycle",start.plusHours(2),"USD","card_declined");
        long latest=renewalEvent(order,"in_Cycle",start.plusHours(2),"USD","insufficient_funds");
        renewalEvent(order,"in_Cycle",start,"USD","generic_decline"); // arrived late
        renewalEvent(order,"in_cycle",start.plusHours(1),"USD","generic_decline");
        renewalEvent(order,"in_Cycle",start.plusHours(2),"JPY","another_currency");
        renewalEvent(order,"in_Cycle",start.plusDays(1),"USD","outside");
        renewalEvent(order,"",start,"USD","missing");
        renewalEvent(order,"",start,"USD","missing");
        renewalEvent(order,"bad-ref",start,"USD","invalid");
        String url=URL+"records?from=2024-02-29&to=2024-02-29&currency=USD&stage=renewal";
        mvc.perform(get(url).session(admin())).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.total").value(7)).andExpect(jsonPath("$.data.invoices").value(2));
        mvc.perform(get(url+"&view=invoices").session(admin())).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.total").value(2)).andExpect(jsonPath("$.data.events").value(4))
            .andExpect(jsonPath("$.data.items[0].eventCount").value(3))
            .andExpect(jsonPath("$.data.items[0].failureId").value(latest))
            .andExpect(jsonPath("$.data.items[0].firstAt").value(AdminTime.isoUtc(start)))
            .andExpect(jsonPath("$.data.items[0].atTime").value(AdminTime.isoUtc(start.plusHours(2))))
            .andExpect(jsonPath("$.data.items[1].eventCount").value(1))
            .andExpect(content().string(not(containsString("private"))))
            .andExpect(content().string(not(containsString("in_Cycle"))));
        mvc.perform(get(url+"&view=repeated").session(admin())).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.total").value(1)).andExpect(jsonPath("$.data.events").value(3))
            .andExpect(jsonPath("$.data.items.length()").value(1)).andExpect(jsonPath("$.data.items[0].failureId").value(latest));
        mvc.perform(get(URL+"orders/"+order+"?failure="+latest).session(admin()))
            .andExpect(jsonPath("$.data.local.length()").value(4)); // same invoice and currency, across the full timeline
        mvc.perform(get(url+"&view=invalid").session(admin())).andExpect(status().isBadRequest());
        mvc.perform(get(url.replace("stage=renewal","stage=initial")+"&view=invoices").session(admin()))
            .andExpect(status().isBadRequest());
    }

    @Test void invoicePagesAreStableAndDoNotSplitATiedInvoice() throws Exception {
        String oid=order("stripe_test","USD","INITIAL",start,start);
        for(int i=10;i<22;i++) renewalEvent(oid,"in_"+i,start,"USD","card_declined");
        long last=renewalEvent(oid,"in_21",start,"USD","generic_decline");
        String url=URL+"records?from=2024-02-29&to=2024-02-29&currency=USD&stage=renewal&size=10";
        mvc.perform(get(url+"&view=invoices&page=100").session(admin())).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.page").value(2)).andExpect(jsonPath("$.data.total").value(12))
            .andExpect(jsonPath("$.data.items.length()").value(2)).andExpect(jsonPath("$.data.items[1].failureId").value(last));
        mvc.perform(get(url+"&view=repeated&page=2").session(admin())).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.page").value(1)).andExpect(jsonPath("$.data.items[0].eventCount").value(2));
        mvc.perform(get(url.replace("currency=USD","currency=EUR")+"&view=invoices").session(admin()))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(0))
            .andExpect(jsonPath("$.data.events").value(0)).andExpect(jsonPath("$.data.items").isEmpty());
    }

    private static final String RENEWALS=URL+"records?from=2024-02-29&to=2024-02-29&currency=USD&stage=renewal";
    private static final String INITIAL=URL+"records?from=2024-02-29&to=2024-02-29&currency=USD&stage=initial";

    private String receipt(String original, String invoice, LocalDateTime paid) {
        String sub="sub_"+original;
        jdbc.update("INSERT INTO nova_stripe_subscription(id,order_id,subject,customer_id,environment,status,updated_at)"+
            " VALUES (?,?,'monitor','cus_private','test','active',?)",sub,original,start);
        String cycle=order("stripe_test","USD","RENEWAL",start,paid);
        jdbc.update("UPDATE nova_payment_order SET provider_ref=?,price_minor=89 WHERE id=?",invoice,cycle);
        jdbc.update("INSERT INTO nova_stripe_invoice(id,subscription_id,order_id,billing_reason,period_end,created_at)"+
            " VALUES (?,?,?,'subscription_update',?,?)",invoice,sub,cycle,start.plusMonths(1),start);
        return cycle;
    }

    @Test void renewalPaymentMatchesOnlyItsOwnCycleAndCountsTheRecordedAmountOnceEvenOutsideTheFilter() throws Exception {
        String original=order("stripe_test","USD","INITIAL",start.minusDays(1),start.minusDays(1));
        linkCheckout(original);
        LocalDateTime paid=start.plusDays(2);
        String cycle=receipt(original,"in_Bill",paid);
        renewalEvent(original,"in_Bill",start,"USD","insufficient_funds");
        long selected=renewalEvent(original,"in_Bill",start.plusHours(1),"USD","card_declined");
        renewalEvent(original,"in_bill",start.plusHours(2),"USD","card_declined");
        renewalEvent(original,"in_Unpaid",start.plusHours(3),"USD","card_declined");
        renewalEvent(original,"in_Bill",start.plusDays(1),"USD","outside");
        jdbc.update("UPDATE nova_payment_failure SET amount_minor=150 WHERE order_id=?",original);
        String url=RENEWALS+"&view=invoices";
        mvc.perform(get(url+"&settlement=paid").session(admin())).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.summary.groupsTotal").value(3))
            .andExpect(jsonPath("$.data.summary.eventsTotal").value(4))
            .andExpect(jsonPath("$.data.summary.paid").value(1))
            .andExpect(jsonPath("$.data.summary.paidAmount").value(89))
            .andExpect(jsonPath("$.data.summary.unmatched").value(2))
            .andExpect(jsonPath("$.data.total").value(1)).andExpect(jsonPath("$.data.events").value(2))
            .andExpect(jsonPath("$.data.items[0].atTime").value(AdminTime.isoUtc(start.plusHours(1))))
            .andExpect(jsonPath("$.data.items[0].amount").value(150))
            .andExpect(jsonPath("$.data.items[0].paidAmount").value(89))
            .andExpect(jsonPath("$.data.items[0].paidAt").value(AdminTime.isoUtc(paid)))
            .andExpect(jsonPath("$.data.items[0].failureId").value(selected))
            .andExpect(content().string(not(containsString("private"))))
            .andExpect(content().string(not(containsString("in_Bill"))))
            .andExpect(content().string(not(containsString(cycle))));
        mvc.perform(get(url+"&settlement=unmatched").session(admin()))
            .andExpect(jsonPath("$.data.total").value(2)).andExpect(jsonPath("$.data.events").value(2))
            .andExpect(jsonPath("$.data.items[0].paidAt").doesNotExist())
            .andExpect(jsonPath("$.data.items[1].paidAmount").doesNotExist());
        mvc.perform(get(RENEWALS+"&view=repeated&settlement=unmatched").session(admin()))
            .andExpect(jsonPath("$.data.summary.groupsTotal").value(1))
            .andExpect(jsonPath("$.data.summary.paid").value(1))
            .andExpect(jsonPath("$.data.total").value(0)).andExpect(jsonPath("$.data.items").isEmpty());
        mvc.perform(get(URL+"orders/"+original+"?failure="+selected).session(admin()))
            .andExpect(jsonPath("$.data.order.id").value(cycle))
            .andExpect(jsonPath("$.data.order.amount").value(89))
            .andExpect(jsonPath("$.data.order.paidAt").value(AdminTime.isoUtc(paid)));
    }

    @Test void rejectConflictingOrIncompleteRenewalReceiptsInBothSummaryAndSelectedFailure() throws Exception {
        String original=order("stripe_test","USD","INITIAL",start,start);
        linkCheckout(original);
        String cycle=receipt(original,"in_Exact",start.plusHours(1));
        long event=renewalEvent(original,"in_Exact",start,"USD","card_declined");
        String url=RENEWALS+"&view=invoices&settlement=paid";
        mvc.perform(get(url).session(admin())).andExpect(jsonPath("$.data.total").value(1));
        for(String change : new String[]{"status='FAILED'","paid_at=NULL","paid_at=UTC_TIMESTAMP()+INTERVAL 1 DAY",
            "price_minor=0","mode='stripe'","currency='JPY'","subject='other'","provider_ref='in_exact'"}) {
            jdbc.update("UPDATE nova_payment_order SET "+change+" WHERE id=?",cycle);
            mvc.perform(get(url).session(admin())).andExpect(jsonPath("$.data.total").value(0))
                .andExpect(jsonPath("$.data.summary.unmatched").value(1));
            jdbc.update("UPDATE nova_payment_order SET status='PAID',paid_at=?,price_minor=89,mode='stripe_test',"+
                "currency='USD',subject='monitor',provider_ref='in_Exact' WHERE id=?",start.plusHours(1),cycle);
        }
        jdbc.update("UPDATE nova_stripe_invoice SET billing_reason='subscription_create' WHERE order_id=?",cycle);
        mvc.perform(get(url).session(admin())).andExpect(jsonPath("$.data.total").value(0));
        jdbc.update("UPDATE nova_stripe_invoice SET billing_reason='subscription_cycle' WHERE order_id=?",cycle);
        jdbc.update("UPDATE nova_payment_failure SET subscription_id='sub_wrong' WHERE id=?",event);
        mvc.perform(get(url).session(admin())).andExpect(jsonPath("$.data.total").value(0));
        jdbc.update("UPDATE nova_payment_failure SET subscription_id=? WHERE id=?","sub_"+original,event);
        jdbc.update("UPDATE nova_stripe_subscription SET environment='live' WHERE order_id=?",original);
        mvc.perform(get(url).session(admin())).andExpect(jsonPath("$.data.total").value(0));
        jdbc.update("UPDATE nova_stripe_subscription SET environment='test',customer_id='cus_Private' WHERE order_id=?",original);
        mvc.perform(get(url).session(admin())).andExpect(jsonPath("$.data.total").value(0));
        jdbc.update("UPDATE nova_stripe_subscription SET customer_id='cus_private' WHERE order_id=?",original);
        mvc.perform(get(url).session(admin())).andExpect(jsonPath("$.data.total").value(1));
        jdbc.update("INSERT INTO nova_stripe_order_account(order_id,profile_id) VALUES (?,?)",cycle,id());
        mvc.perform(get(url).session(admin())).andExpect(jsonPath("$.data.total").value(0));
        mvc.perform(get(URL+"orders/"+original+"?failure="+event).session(admin()))
            .andExpect(jsonPath("$.data.order").doesNotExist());
    }

    @Test void groupedInitialOrdersRetainBrowserRulesAndUseTheLatestTiedEvent() throws Exception {
        String paid=order("stripe_test","USD","INITIAL",start,start.plusDays(1));
        String pending=order("stripe_test","USD","INITIAL",start,null);
        linkCheckout(paid);
        linkCheckout(pending);
        browser(paid,"paymentFailed");
        browser(paid,"incomplete_number");
        browser(paid,"card_declined");
        browser(pending,"paymentFailed");
        failure(pending,"test","insufficient_funds");
        Long latest=jdbc.queryForObject("SELECT MAX(id) FROM nova_payment_failure WHERE order_id=?",Long.class,paid);
        String url=INITIAL+"&view=orders";
        mvc.perform(get(url+"&settlement=paid").session(admin())).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.summary.groupsTotal").value(2))
            .andExpect(jsonPath("$.data.summary.eventsTotal").value(3))
            .andExpect(jsonPath("$.data.summary.paidAmount").value(123))
            .andExpect(jsonPath("$.data.summary.unmatched").value(1))
            .andExpect(jsonPath("$.data.total").value(1)).andExpect(jsonPath("$.data.events").value(2))
            .andExpect(jsonPath("$.data.items[0].orderId").value(paid))
            .andExpect(jsonPath("$.data.items[0].failureId").value(latest))
            .andExpect(jsonPath("$.data.items[0].source").value("BROWSER"))
            .andExpect(jsonPath("$.data.items[0].eventCount").value(2))
            .andExpect(content().string(not(containsString("private"))));
        mvc.perform(get(url+"&settlement=unmatched").session(admin()))
            .andExpect(jsonPath("$.data.items[0].orderId").value(pending))
            .andExpect(jsonPath("$.data.items[0].source").value("STRIPE"))
            .andExpect(jsonPath("$.data.items[0].eventCount").value(1))
            .andExpect(jsonPath("$.data.items[0].paidAt").doesNotExist());
        mvc.perform(get(INITIAL+"&view=repeated").session(admin())).andExpect(jsonPath("$.data.total").value(1));
        mvc.perform(get(url+"&stripeOnly=true").session(admin())).andExpect(jsonPath("$.data.total").value(1))
            .andExpect(jsonPath("$.data.summary.paid").value(0));
        for (String invalid:new String[]{INITIAL+"&settlement=paid",url+"&settlement=bad",RENEWALS+"&view=orders",
            INITIAL+"&view=invoices",INITIAL.replace("initial","other")+"&view=repeated"})
            mvc.perform(get(invalid).session(admin())).andExpect(status().isBadRequest());
    }

    @Test void settlementFilterRunsBeforePaginationAndKeepsSummaryAcrossPages() throws Exception {
        for(int i=0;i<24;i++) {
            String oid=order("stripe_test","USD","INITIAL",start,i%2==0 ? start.plusDays(1) : null);
            failure(oid,"test","insufficient_funds");
            if (i%2==0) failure(oid,"test","card_declined");
        }
        String url=INITIAL+"&view=orders&size=10&page=7&settlement=";
        for (String state:new String[]{"paid","unmatched"}) {
            mvc.perform(get(url+state).session(admin())).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.page").value(2)).andExpect(jsonPath("$.data.total").value(12))
                .andExpect(jsonPath("$.data.items.length()").value(2))
                .andExpect(jsonPath("$.data.events").value(state.equals("paid") ? 24 : 12))
                .andExpect(jsonPath("$.data.summary.paidAmount").value(12*123))
                .andExpect(jsonPath("$.data.summary.groupsTotal").value(24));
        }
    }

    @Test void renewalDetailsNeverShowOriginalPaidOrderAsSettlementForAnUnpaidCycle() throws Exception {
        String first=order("stripe_test","USD","INITIAL",start,start);
        linkCheckout(first);
        failure(first,"test","insufficient_funds");
        failure(first,"test","generic_decline");
        failure(first,"test","card_declined");
        jdbc.update("UPDATE nova_payment_failure SET stage='RENEWAL',invoice_id=IF(decline_code='card_declined','in_b','in_a'),"+
            "amount_minor=1899,attempt_count=3 WHERE order_id=?",first);
        browser(first,"paymentFailed");
        Long chosen=jdbc.queryForObject("SELECT MIN(id) FROM nova_payment_failure WHERE order_id=?",Long.class,first);
        String url=URL+"records?from=2024-02-29&to=2024-02-29&currency=USD&stage=";
        mvc.perform(get(url+"renewal").session(admin())).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.orders").value(1)).andExpect(jsonPath("$.data.total").value(3))
            .andExpect(jsonPath("$.data.invoices").value(2))
            .andExpect(jsonPath("$.data.items[0].amount").value(1899))
            .andExpect(jsonPath("$.data.items[0].attemptCount").value(3))
            .andExpect(content().string(not(containsString("private"))));
        mvc.perform(get(url+"all").session(admin())).andExpect(jsonPath("$.data.total").value(4));
        mvc.perform(get(url+"other").session(admin())).andExpect(jsonPath("$.data.total").value(0));
        mvc.perform(get(url+"unknown").session(admin())).andExpect(status().isBadRequest());
        mvc.perform(get(URL+"orders/"+first+"?failure="+chosen).session(admin()))
            .andExpect(jsonPath("$.data.renewal").value(true))
            .andExpect(jsonPath("$.data.order").doesNotExist())
            .andExpect(jsonPath("$.data.local.length()").value(2))
            .andExpect(jsonPath("$.data.local[0].selected").value(true))
            .andExpect(jsonPath("$.data.local[1].selected").value(false))
            .andExpect(jsonPath("$.data.local[0].attempt").value(3));
        mvc.perform(get(URL+"records/ch_arbitrary?profile=base").session(admin())).andExpect(status().isBadRequest());
    }

    @Test void clickingAnOldConfirmationKeepsItInTheLimitedTimeline() throws Exception {
        String first=order("stripe_test","USD","INITIAL",start,start.plusHours(1));
        linkCheckout(first);
        for (int i=0;i<24;i++) browser(first,"paymentFailed");
        Long chosen=jdbc.queryForObject("SELECT MIN(id) FROM nova_payment_failure WHERE order_id=?",Long.class,first);
        mvc.perform(get(URL+"orders/"+first+"?failure="+chosen).session(admin()))
            .andExpect(jsonPath("$.data.local.length()").value(20))
            .andExpect(jsonPath("$.data.moreLocal").value(true))
            .andExpect(jsonPath("$.data.local[0].selected").value(true))
            .andExpect(jsonPath("$.data.order.id").value(first))
            .andExpect(jsonPath("$.data.order.status").value("PAID"))
            .andExpect(jsonPath("$.data.order.paidAt").value("2024-02-29T08:00:00Z"))
            .andExpect(content().string(not(containsString("private"))));
    }
    private void browser(String order, String code) {
        jdbc.update("INSERT INTO nova_payment_failure(dedupe_key,order_id,environment,source,stage,event_type,code," +
            "message,reason,advice,happened_at,created_at) VALUES (?,?,'test','BROWSER','CONFIRM','client.reported',?," +
            "'privateMessage','privateReason','privateAdvice',?,?)",id(),order,code,start,start);
    }
    private void linkCheckout(String order) {
        jdbc.update("INSERT INTO nova_stripe_checkout(order_id,session_id,customer_id,environment,created_at) VALUES (?,?,?,'test',?)",
            order,"cs_test_"+id(),"cus_private",start);
    }
    @Test void browserConfirmationsRequireCheckoutAndNeverDuplicateStripeOrIncludeValidationInTotals() throws Exception {
        String confirmed=order("stripe_test","USD","INITIAL",start,null);
        linkCheckout(confirmed);
        browser(confirmed,"paymentFailed");
        browser(confirmed,"incomplete_number");
        browser(confirmed,"privateGarbage");
        String verified=order("stripe_test","USD","INITIAL",start,null);
        linkCheckout(verified);
        failure(verified,"test","insufficient_funds");
        browser(verified,"paymentFailed");
        String renewed=order("stripe_test","USD","RENEWAL",start,start);
        linkCheckout(renewed);
        browser(renewed,"paymentFailed");
        browser(order("stripe_test","USD","INITIAL",start,null),"paymentFailed");
        String yen=order("stripe_test","JPY","INITIAL",start,start);
        linkCheckout(yen);
        browser(yen,"paymentFailed");
        mvc.perform(get(URL+"site?from=2024-02-29&to=2024-02-29").session(admin())).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.confirmations.length()").value(2))
            .andExpect(jsonPath("$.data.confirmations[0].failureCode").value("incomplete_number"))
            .andExpect(jsonPath("$.data.confirmations[0].formError").value(1))
            .andExpect(jsonPath("$.data.confirmations[1].events").value(1))
            .andExpect(jsonPath("$.data.confirmations[1].formError").value(0))
            .andExpect(jsonPath("$.data.failures[0].initialEvents").value(1))
            .andExpect(jsonPath("$.data.submissions[0].submitted").value(2))
            .andExpect(content().string(not(containsString("private"))));
        String list=URL+"initial?from=2024-02-29&to=2024-02-29&currency=USD";
        mvc.perform(get(list).session(admin())).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.total").value(2))
            .andExpect(jsonPath("$.data.orders").value(2))
            .andExpect(jsonPath("$.data.items[0].failureId").isNumber())
            .andExpect(content().string(not(containsString("private"))))
            .andExpect(content().string(not(containsString("incomplete_number"))));
        mvc.perform(get(list+"&stripeOnly=true").session(admin())).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.total").value(1))
            .andExpect(jsonPath("$.data.items[0].orderId").value(verified));
        mvc.perform(get(list+"&size=10000").session(admin())).andExpect(status().isBadRequest());
    }
    @Test void orderEvidenceRequiresAnExactLocalOrderAndFailureAndNeverReturnsPrivateMessages() throws Exception {
        String oid=order("stripe_test","USD","INITIAL",start,null);
        linkCheckout(oid);
        browser(oid,"insufficient_funds");
        Long record=jdbc.queryForObject("SELECT id FROM nova_payment_failure WHERE order_id=?",Long.class,oid);
        mvc.perform(get(URL+"orders/"+oid+"?failure="+record).session(admin())).andExpect(status().isOk())
            .andExpect(header().string("Cache-Control",containsString("no-store")))
            .andExpect(jsonPath("$.data.local[0].source").value("BROWSER"))
            .andExpect(jsonPath("$.data.local[0].reason").value("余额不足"))
            .andExpect(jsonPath("$.data.provider.error").value("unconfigured"))
            .andExpect(content().string(not(containsString("private"))));
        String other=order("stripe_test","USD","INITIAL",start,null);
        mvc.perform(get(URL+"orders/"+other+"?failure="+record).session(admin())).andExpect(status().isNotFound());
        mvc.perform(get(URL+"orders/"+order("stripe","USD","INITIAL",start,null)).session(admin())).andExpect(status().isNotFound());
        mvc.perform(get(URL+"orders/pi_arbitrary").session(admin())).andExpect(status().isBadRequest());
    }
    @Test void genericCheckoutCodeUsesOnlyKnownMessagesAndExplicitReasons() throws Exception {
        for (String message : new String[]{"Your card was declined.","Your card has been declined.",
            "Your card does not support this type of purchase.", "private unrelated content"}) {
            String oid=order("stripe_test","USD","INITIAL",start,null);
            linkCheckout(oid);
            browser(oid,"paymentFailed");
            jdbc.update("UPDATE nova_payment_failure SET message=? WHERE order_id=?",message,oid);
        }
        mvc.perform(get(URL+"site?from=2024-02-29&to=2024-02-29").session(admin()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.confirmations.length()").value(3))
            .andExpect(jsonPath("$.data.confirmations[0].failureCode").value("card_declined"))
            .andExpect(jsonPath("$.data.confirmations[0].events").value(2))
            .andExpect(jsonPath("$.data.confirmations[1].failureCode").value("card_not_supported"))
            .andExpect(jsonPath("$.data.confirmations[2].failureCode").value("paymentFailed"))
            .andExpect(content().string(not(containsString("private"))));
    }
    @Test void noConfiguredAccountIsNotAZeroBalanceAndProfileCannotBeForged() throws Exception {
        mvc.perform(get(URL+"account").session(admin())).andExpect(status().isOk())
            .andExpect(header().string("Cache-Control",containsString("no-store")))
            .andExpect(jsonPath("$.data.profile").value("base"))
            .andExpect(jsonPath("$.data.snapshot.error").value("unconfigured"))
            .andExpect(jsonPath("$.data.snapshot.balance").doesNotExist());
        mvc.perform(get(URL+"account").session(admin()).param("profile","missing")).andExpect(status().isBadRequest());
    }
    @Test void rejectsInvalidFilters() throws Exception {
        for (String bad:new String[]{"from=bad","from=2024-02-02&to=2024-02-01","from=2024-02-01&to=2024-03-03",
            "from=2090-01-01&to=2090-01-02","currency=USDT"}) {
            mvc.perform(get(URL+"site?"+bad).session(admin())).andExpect(status().isBadRequest());
        }
    }
    @Test void stageFilterCanFindACauseOutsideTheOverallTopEight() throws Exception {
        String id = order("stripe_test","USD","INITIAL",start,null);
        for (int i=0; i<10; i++) failure(id,"test","code"+i);
        jdbc.update("UPDATE nova_payment_failure SET stage='RENEWAL' WHERE order_id=? AND decline_code<>'code9'", id);
        failure(id,"test","code0");
        mvc.perform(get(URL+"site?from=2024-02-29&to=2024-02-29").session(admin()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.failures.length()").value(10))
            .andExpect(jsonPath("$.data.failures[0].initialEvents").value(1))
            .andExpect(jsonPath("$.data.failures[0].renewalEvents").value(1))
            .andExpect(jsonPath("$.data.failures[0].renewalAt").value("2024-02-29T07:00:00Z"))
            .andExpect(jsonPath("$.data.failures[9].initialEvents").value(1));
    }
    private void checkoutExpired(String order,String environment) {
        jdbc.update("INSERT INTO nova_payment_failure(dedupe_key,order_id,environment,source,stage,event_type,code,currency,reason,advice,happened_at,created_at) "+
            "VALUES (?,?,?,'STRIPE','SESSION_EXPIRED','checkout.session.expired','checkout_expired','USD','fixture','fixture',?,?)",
            id(),order,environment,start.plusHours(1),start.plusHours(1));
    }
    @Test void checkoutExpiryCountsOnceInSubmissionsButNeverAsPaymentOrRenewal() throws Exception {
        order("stripe_test","USD","INITIAL",start,start);
        order("stripe_test","USD","RENEWAL",start,start);
        String expired=order("stripe_test","USD","INITIAL",start,null);
        String declined=order("stripe_test","USD","INITIAL",start,null);
        String otherEnvironment=order("stripe_test","USD","INITIAL",start,null);
        String noEvidence=order("stripe_test","USD","INITIAL",start,null);
        String renewal=order("stripe_test","USD","RENEWAL",start,null);
        jdbc.update("UPDATE nova_payment_order SET status='EXPIRED' WHERE id IN (?,?,?,?,?)",
            expired,declined,otherEnvironment,noEvidence,renewal);
        checkoutExpired(expired,"test");
        checkoutExpired(expired,"test");
        failure(declined,"test","insufficient_funds");
        checkoutExpired(declined,"test");
        checkoutExpired(otherEnvironment,"live");
        checkoutExpired(renewal,"test");
        mvc.perform(get(URL+"site?from=2024-02-29&to=2024-02-29&currency=USD").session(admin()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.submissions[0].submitted").value(3))
            .andExpect(jsonPath("$.data.submissions[0].converted").value(1))
            .andExpect(jsonPath("$.data.payments[0].paid").value(2))
            .andExpect(jsonPath("$.data.payments[0].renewals").value(1))
            .andExpect(jsonPath("$.data.payments[0].grossMinor").value(246));
    }
    @Test void paymentAndSubmissionDatesDoNotMixAndFailureRetriesCountOncePerOrder() throws Exception {
        String paid = order("stripe_test","USD","INITIAL",start,start);
        failure(paid,"test","insufficient_funds");
        String failed = order("stripe_test","USD","INITIAL",start,null);
        failure(failed,"test","insufficient_funds");
        failure(failed,"test","insufficient_funds");
        failure(failed,"live","other");
        order("stripe_test","USD","INITIAL",start,null);
        order("stripe_test","USD","RENEWAL",start,start);
        order("stripe_test","USD","INITIAL",start.minusSeconds(1),start);
        order("stripe_test","USD","INITIAL",start,start.plusDays(1));
        order("stripe_test","USD","INITIAL",start.plusDays(1),start.plusDays(1));
        order("stripe_test","JPY","INITIAL",start,start);
        order("stripe","USD","INITIAL",start,start);
        order("mock","USD","INITIAL",start,start);
        String sid="sub_"+id();
        jdbc.update("INSERT INTO nova_stripe_subscription(id,order_id,subject,customer_id,environment,status,cancel_at_period_end,updated_at)" +
            " VALUES (?,?,'monitor','cus_private','test','active',1,?), (?,?,'monitor','cus_private','live','active',1,?)",
            sid,paid,start,"sub_"+id(),paid,start);
        mvc.perform(get(URL+"site?from=2024-02-29&to=2024-02-29").session(admin()))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.environment").value("test"))
            .andExpect(jsonPath("$.data.payments[0].day").value("2024-02-29"))
            .andExpect(jsonPath("$.data.payments[0].paid").value(3))
            .andExpect(jsonPath("$.data.payments[0].grossMinor").value(369))
            .andExpect(jsonPath("$.data.payments[0].renewals").value(1))
            .andExpect(jsonPath("$.data.submissions[0].submitted").value(3))
            .andExpect(jsonPath("$.data.submissions[0].converted").value(2))
            .andExpect(jsonPath("$.data.failures.length()").value(1))
            .andExpect(jsonPath("$.data.failures[0].events").value(3))
            .andExpect(jsonPath("$.data.subscriptions.ending").value(1))
            .andExpect(content().string(not(containsString("private"))))
            .andExpect(content().string(not(containsString(paid))));
    }
}
