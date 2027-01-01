package com.shortdrama;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shortdrama.utils.AdminTime;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties={"app.job-recovery-enabled=false","app.logs.enabled=false","app.logs.archive-enabled=false",
    "app.google-client-id=","app.google-client-secret=","app.traffic.queue-enabled=false","app.traffic.delivery-enabled=false",
    "app.stripe.recovery-worker-enabled=false"})
@AutoConfigureMockMvc
@Transactional
class AdminOrderVisibilityIntegrationTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired MockMvc mvc;
    private MockHttpSession staff;
    private final MockHttpSession admin=new MockHttpSession();
    private final String subject="visibility-"+id(), subscription="sub_"+id();
    private final LocalDate day=AdminTime.today().minusDays(1);
    private final LocalDateTime at=AdminTime.utcStart(day).plusHours(3);
    private final String user="/users/"+subject+"/";

    private String id(){return UUID.randomUUID().toString().replace("-","");}

    @BeforeEach void setup() {
        staff=TestStaffFixture.committedSession(jdbc,"users.view","users.activity","orders.view","orders.export","marketing.view","marketing.returns");
        admin.setAttribute("NOVA_ADMIN_AUTH",true);
        jdbc.update("INSERT INTO nova_user(subject,display_name,created_at) VALUES (?,'Fixture',FROM_UNIXTIME(?))",
            subject,at.minusHours(1).toEpochSecond(ZoneOffset.UTC));
    }

    private String order(int minute,int amount,String mode,String charge,String status) {
        String oid=id();
        LocalDateTime created=at.plusMinutes(minute);
        jdbc.update("INSERT INTO nova_payment_order(id,subject,request_key,product_id,title,kind,price_minor,currency,"+
            "coins,duration_hours,mode,status,charge_type,created_at,expires_at,paid_at) "+
            "VALUES (?,?,?,'fixture','Weekly','TIME',?,'QXZ',0,168,?,?,?,?,?,?)",
            oid,subject,id(),amount,mode,status,charge,created,created.plusYears(10),"PAID".equals(status)?created:null);
        return oid;
    }

    private String invoice(String oid,String reason) {
        String invoice="in_"+id();
        jdbc.update("INSERT INTO nova_stripe_invoice(id,subscription_id,order_id,billing_reason,period_end,created_at) VALUES (?,?,?,?,?,?)",
            invoice,subscription,oid,reason,at.plusDays(7),at);
        return invoice;
    }

    private MockHttpServletRequestBuilder request(MockHttpSession session,String path,String... params) {
        MockHttpServletRequestBuilder request=get("/api/admin"+path).session(session)
            .param("admin","true").param("revenue","ADMIN").param("allowsRenewals","true");
        if(path.equals("/orders") || path.equals("/orders/report"))
            request.param("from",day.toString()).param("to",day.toString()).param("subject",subject).param("currency","QXZ");
        for(int i=0;i<params.length;i+=2)request.param(params[i],params[i+1]);
        return request;
    }

    private JsonNode read(MockHttpSession session,String path,String... params) throws Exception {
        byte[] body=mvc.perform(request(session,path,params)).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        return json.readTree(body).get("data");
    }

    @Test void scopesOrderRowsCountsAmountsAndCurrencyOptionsBeforePaging() throws Exception {
        JsonNode before=read(staff,"/orders/report").get("lifetime");
        String first=order(1,500,"stripe","INITIAL","PAID");
        String renewed=order(2,900,"stripe","RENEWAL","PAID");
        invoice(order(3,700,"stripe","INITIAL","PAID"),"subscription_update");
        invoice(order(4,710,"stripe","INITIAL","PAID"),"subscription_cycle");
        order(5,300,"paypal","INITIAL","PAID");
        order(6,220,"stripe","INITIAL","PAID");
        jdbc.update("UPDATE nova_payment_order SET currency='QZY' WHERE id=?",order(7,800,"stripe","RENEWAL","PAID"));

        JsonNode last=read(staff,"/orders","page","999","size","1");
        assertEquals(2,last.get("total").asInt());
        assertEquals(2,last.get("page").asInt());
        assertEquals(first,last.at("/items/0/id").asText());
        assertEquals("SUBSCRIPTION",last.at("/items/0/purchase_type").asText());
        assertFalse(last.at("/items/0").has("auto_renewal"));
        assertEquals(0,read(staff,"/orders","orderId",renewed).get("total").asInt());
        assertEquals(2,read(staff,"/orders","purchaseType","ACTIVE","dateField","paid").get("total").asInt());
        assertEquals(4,read(admin,"/orders","purchaseType","RENEWAL").get("total").asInt());
        assertTrue(read(admin,"/orders","orderId",renewed).at("/items/0").has("auto_renewal"));
        for(String type:Arrays.asList("RENEWAL","AUTOMATIC"))
            for(String path:Arrays.asList("/orders","/orders/report"))
                mvc.perform(request(staff,path,"purchaseType",type)).andExpect(status().isForbidden());

        JsonNode report=read(staff,"/orders/report"), summary=report.get("summary");
        for(String key:Arrays.asList("paidOrders","totalOrders","cohortPaidOrders","firstDayPaidOrders","cardSubmittedOrders"))
            assertEquals(2,summary.get(key).asInt(),key);
        for(String key:Arrays.asList("revenueMinor","dailyRechargeRevenueMinor","liveRevenueMinor","firstDayRevenueMinor","subscriptionRevenueMinor"))
            assertEquals(720,summary.get(key).asInt(),key);
        for(String key:Arrays.asList("renewalOrders","renewalRevenueMinor","cardRenewalAttempts","cardRenewalPaid"))
            assertFalse(summary.has(key),key);
        assertEquals(720,report.at("/trend/0/revenueMinor").asInt());
        assertEquals(720,report.at("/comparison/1/revenueMinor").asInt());
        assertEquals(before.get("revenueMinor").asLong()+720,report.at("/lifetime/revenueMinor").asLong());
        assertEquals(before.get("paidOrders").asLong()+2,report.at("/lifetime/paidOrders").asLong());
        JsonNode complete=read(admin,"/orders/report").get("summary");
        assertEquals(3330,complete.get("revenueMinor").asInt());
        assertEquals(4,complete.get("renewalOrders").asInt());
        assertEquals(3,complete.get("cardRenewalPaid").asInt());
        String currencies=read(staff,"/orders/options").get("currencies").toString();
        assertTrue(currencies.contains("QXZ"));
        assertFalse(currencies.contains("QZY"));
        assertTrue(read(admin,"/orders/options").get("currencies").toString().contains("QZY"));
    }

    private void failure(String oid,int minute,String stage,String invoice,String intent,String reason) {
        jdbc.update("INSERT INTO nova_payment_failure(dedupe_key,order_id,subject,environment,source,stage,event_type,code,"+
            "decline_code,reason,advice,invoice_id,subscription_id,payment_intent_id,amount_minor,currency,happened_at,created_at) "+
            "VALUES (?,?,?,'live','STRIPE',?,?,'card_declined','generic_decline',?,'',?,?,?,999,'QXZ',?,?)",
            id(),oid,subject,stage,"RENEWAL".equals(stage)?"invoice.payment_failed":"payment_intent.payment_failed",
            reason,invoice,subscription,intent,at.plusMinutes(minute),at.plusMinutes(minute));
    }

    @Test void consumptionPreservesOriginalCheckoutAndHidesSubscriptionAndRenewalDiagnostics() throws Exception {
        String first=order(1,500,"stripe","INITIAL","PAID");
        String originalInvoice=invoice(first,"subscription_create");
        jdbc.update("INSERT INTO nova_stripe_subscription(id,order_id,subject,customer_id,environment,status,cancel_at_period_end,period_end,updated_at) "+
            "VALUES (?,?,?,'cus_fixture','live','past_due',TRUE,?,?)",subscription,first,subject,at.plusDays(7),at);
        order(2,900,"stripe","RENEWAL","PAID");
        String update=invoice(order(3,700,"stripe","INITIAL","PAID"),"subscription_update");
        String pending=order(4,550,"stripe","INITIAL","PENDING");
        failure(pending,5,"INITIAL","","pi_initial","visible decline");
        failure(pending,6,"INITIAL",update,"pi_historical","private historical update");
        String pending2=order(7,560,"stripe","INITIAL","PENDING");
        String retry="in_"+id();
        failure(pending2,8,"RENEWAL",retry,"pi_retry","private invoice");
        failure(pending2,9,"INITIAL",retry,"pi_other","private invoice duplicate");
        failure(pending2,10,"INITIAL","","pi_retry","private intent duplicate");

        String path=user+"consumption-page";
        JsonNode visible=read(staff,path);
        assertEquals(3,visible.get("total").asInt());
        assertEquals("PENDING",visible.at("/items/0/status").asText());
        assertEquals("FAILED",visible.at("/items/1/status").asText());
        assertEquals("visible decline",visible.at("/items/1/failure_reason").asText());
        assertEquals(originalInvoice,visible.at("/items/2/invoice_id").asText());
        for(JsonNode item:visible.get("items"))
            for(String key:Arrays.asList("subscription_id","subscription_status","period_end","cancel_at_period_end","next_retry_at"))
                assertFalse(item.has(key),key);
        assertFalse(visible.toString().contains("private"));
        assertEquals(3,read(staff,path,"type","INITIAL","size","1","page","999").get("page").asInt());
        assertEquals(2,read(staff,"/orders/report").at("/summary/cardSubmittedOrders").asInt());
        mvc.perform(request(staff,path,"type","RENEWAL")).andExpect(status().isForbidden());
        JsonNode complete=read(admin,path);
        assertEquals(6,complete.get("total").asInt());
        assertTrue(complete.toString().contains("past_due"));
        assertTrue(complete.toString().contains("private invoice"));
        assertEquals(2,read(admin,path,"type","RENEWAL").get("total").asInt());
    }

    private void event(String name,String content) {
        jdbc.update("INSERT INTO nova_account_activity(subject,event_name,content_id,created_at) VALUES (?,?,?,?)",subject,name,content,at);
    }

    @Test void bothActivityRoutesFilterBeforeCountingAndKeepPlaybackAndInitialPayments() throws Exception {
        String initial=order(1,500,"stripe","INITIAL","PAID");
        event("PLAY","8:2");
        event("PAYMENT",initial);
        event("PAYMENT",order(2,900,"stripe","RENEWAL","PAID"));
        String historical=order(3,710,"stripe","INITIAL","PAID");
        invoice(historical,"subscription_cycle");
        event("CHECKOUT",historical);
        event("SUBSCRIBE",order(4,300,"mock","INITIAL","PAID"));
        event("SUBSCRIPTION_RESTORED",subscription);
        JsonNode recent=read(staff,user+"activity");
        assertEquals(2,recent.size());
        assertEquals(initial,recent.at("/0/content_id").asText());
        assertEquals("PLAY",recent.at("/1/event_name").asText());
        JsonNode page=read(staff,user+"activity-page","size","1","page","999");
        assertEquals(2,page.get("total").asInt());
        assertEquals(2,page.get("page").asInt());
        assertEquals("PLAY",page.at("/items/0/event_name").asText());
        assertEquals(6,read(admin,user+"activity").size());
        assertEquals(6,read(admin,user+"activity-page").get("total").asInt());
    }

    @Test void searchDoesNotRevealRenewalsByOrderIdPaymentStatusOrAttributionHistory() throws Exception {
        String path="/search/users";
        String renewal=order(1,800,"stripe","RENEWAL","PAID");
        String historical=order(2,710,"stripe","INITIAL","PAID");
        invoice(historical,"subscription_update");
        for(String id:Arrays.asList(renewal,historical)){
            assertEquals(0,read(staff,path,"q",id).get("total").asInt());
            assertEquals(1,read(admin,path,"q",id).get("total").asInt());
        }
        for(String paid:Arrays.asList("yes","live"))
            assertEquals(0,read(staff,path,"q",subject,"paid",paid).get("total").asInt());
        assertEquals(0,read(staff,path,"q",subject,"attribution","missing").get("total").asInt());
        assertEquals(1,read(admin,path,"q",subject,"attribution","missing").get("total").asInt());
        JsonNode unpaid=read(staff,path,"q",subject,"paid","no");
        assertEquals(1,unpaid.get("total").asInt());
        assertTrue(unpaid.at("/items/0/paid_environments").asText("").isEmpty());

        String active=order(3,500,"stripe_test","INITIAL","PAID");
        jdbc.update("INSERT INTO nova_manual_attribution(subject,assignment_id,link_id,operator_id,drama_id,reason,"+
            "assigned_by,assigned_at,order_count,paid_count,order_ids) VALUES (?,?,1,1,1,?,'fixture',?,3,3,?)",
            subject,id(),renewal,at,renewal+","+historical+","+active);
        JsonNode item=read(staff,path,"q",active,"paid","yes").at("/items/0");
        assertEquals("沙盒",item.get("paid_environments").asText());
        assertEquals("manual",item.get("attribution").asText());
        assertFalse(item.has("assigned_orders"));
        assertFalse(item.has("assignment_reason"));
        assertEquals(3,read(admin,path,"q",active).at("/items/0/assigned_orders").asInt());
    }

    @Test void operatorCannotUseStaffOrderOrUserRoutes() throws Exception {
        MockHttpSession operator=new MockHttpSession();
        operator.setAttribute("NOVA_OPERATOR_ID",1L);
        for(String path:Arrays.asList("/orders","/orders/report","/orders/options","/search/users",
                user+"activity",user+"activity-page",user+"consumption-page"))
            mvc.perform(request(operator,path)).andExpect(status().isForbidden());
    }
}
