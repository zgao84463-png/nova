package com.shortdrama;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shortdrama.service.*;
import com.shortdrama.service.impl.DisputeSync;
import com.shortdrama.config.StripeProperties;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.test.util.ReflectionTestUtils;
import javax.servlet.http.Cookie;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@Transactional
@AutoConfigureMockMvc
@SpringBootTest(properties={"app.serve-frontend=true","app.job-recovery-enabled=false","app.logs.enabled=false","app.disputes.sync-enabled=false","app.google-client-id=","app.google-client-secret=","app.traffic.delivery-enabled=false","app.traffic.queue-enabled=false"})
class DisputeReviewIntegrationTest {
    @Autowired MockMvc mvc;@Autowired JdbcTemplate jdbc;@Autowired ObjectMapper json;
    @Autowired DisputeReviewService reviews;@org.springframework.boot.test.mock.mockito.SpyBean DisputeSync sync;
    @MockBean StripeClient stripe;
    @org.springframework.boot.test.mock.mockito.SpyBean StripeAccountService accounts;
    private MockHttpSession admin;
    private final String fakeId="dp_FixturePrivate0123456789";
    private Map<String,Object> m(Object... pairs){Map<String,Object> m=new LinkedHashMap<>();for(int i=0;i<pairs.length;i+=2)m.put((String)pairs[i],pairs[i+1]);return m;}
    @BeforeEach void setup(){
        admin=new MockHttpSession();admin.setAttribute("NOVA_ADMIN_AUTH",true);
        jdbc.update("DELETE FROM nova_dispute_history");jdbc.update("DELETE FROM nova_dispute_case");jdbc.update("DELETE FROM nova_dispute_sync");
        jdbc.update("DELETE FROM nova_stripe_account_profile WHERE environment='live'");
        for(String id:Arrays.asList("dpa","dpb"))
            jdbc.update("INSERT INTO nova_stripe_account_profile(id,name,account_id,credentials,active,ready,environment,created_at,updated_at) VALUES (?,?,?,'mock',?,TRUE,'live',UTC_TIMESTAMP(),UTC_TIMESTAMP())",id,id,id,"dpa".equals(id));
        doReturn((StripeAccountService.Scope)()->{}).when(accounts).disputeAccount(anyString());
    }
    private Map<String,Object> dispute(String id,String status){
        return m("id",id,"livemode",true,"status",status,"created",1780000000L,"amount",2990,"currency","usd","reason","fraudulent",
            "charge",m("id","ch_FixtureCharge","payment_intent","pi_PrivateExample","billing_details",m("email","private@example.test"),
                "amount",2990,"amount_refunded",0,"currency","usd","created",1779999000L),
            "evidence",m("customer_email_address","private@example.test","uncategorized_text","do-not-expose"),
            "payment_method_details",m("card",m("brand","visa","case_type","resolution","network_reason_code","10.4")),
            "evidence_details",m("due_by",1780000500L,"submission_count",1,"has_evidence",true));
    }
    private void refresh(){ReflectionTestUtils.invokeMethod(sync,"refresh");}
    @Test void importsAllPagesIsolatedAndKeepsMissingOrders() throws Exception {
        doReturn(true).when(sync).connected();
        Map<String,Object> first=dispute(fakeId,"needs_response"),other=dispute("dp_AnotherCase","prevented");
        Map<String,Object> test=dispute("dp_notLive","won");test.put("livemode",false);
        String path="/v1/disputes?limit=100&expand%5B%5D=data.charge";
        when(stripe.request("GET",path,null,null)).thenReturn(m("data",Arrays.asList(first,test),"has_more",true),m("data",Arrays.asList(other),"has_more",false));
        when(stripe.request("GET",path+"&starting_after=dp_notLive",null,null)).thenReturn(m("data",Arrays.asList(dispute("dp_SecondPage","won")),"has_more",false));
        when(stripe.request(eq("GET"),startsWith("/v1/invoice_payments?"),isNull(),isNull())).thenReturn(m("data",Collections.emptyList()));
        refresh();
        verify(accounts).disputeAccount("dpa");verify(accounts).disputeAccount("dpb");
        assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM nova_dispute_case",Integer.class));
        assertEquals(3,jdbc.queryForObject("SELECT COUNT(*) FROM nova_dispute_history",Integer.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_dispute_case WHERE facts LIKE '%private@example.test%' OR facts LIKE '%do-not-expose%'",Integer.class));
        String key=jdbc.queryForObject("SELECT case_key FROM nova_dispute_case WHERE dispute_id=?",String.class,fakeId);
        assertEquals(fakeId,reviews.detail(key,true).get("reference"));
        assertHiddenFromReviewer(key);
        Map<String,String> filter=Collections.singletonMap("status","action");
        assertEquals(1,((List<?>)reviews.list(filter,true).get("items")).size());
        first.put("status","won");
        when(stripe.request("GET",path,null,null)).thenReturn(m("data",Arrays.asList(first),"has_more",false),m("data",Collections.emptyList(),"has_more",false));
        refresh();refresh();
        assertEquals(2,((List<?>)reviews.detail(key,true).get("history")).size());
        verify(stripe,never()).request(eq("POST"),anyString(),any(),any());
    }
    @Test void dedicatedReadOnlyAccountRequiresCsrfAndCanBeRevoked() throws Exception {
        mvc.perform(get("/disputes")).andExpect(status().isOk());
        mvc.perform(get("/api/disputes/cases")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/disputes/login").contentType("application/json").content("{}")).andExpect(status().isForbidden());
        mvc.perform(post("/api/admin/disputes/access/rotate").with(csrf())).andExpect(status().isForbidden());
        MockHttpSession operator=new MockHttpSession();operator.setAttribute("NOVA_OPERATOR_ID",5L);
        mvc.perform(get("/api/admin/disputes/cases").session(operator)).andExpect(status().isForbidden());
        String response=mvc.perform(post("/api/admin/disputes/access/rotate").session(admin).with(csrf())).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String pass=json.readTree(response).path("data").path("password").asText();
        assertEquals(28,pass.length());
        assertFalse(json.writeValueAsString(reviews.access()).contains(pass));
        String data=json.writeValueAsString(m("username","dispute-review","password",pass));
        String header=mvc.perform(post("/api/disputes/login").with(csrf()).contentType("application/json").content(data))
            .andExpect(status().isOk()).andReturn().getResponse().getHeader("Set-Cookie");
        assertTrue(header.contains("HttpOnly")&&header.contains("Secure")&&header.contains("SameSite=Strict"));
        Cookie cookie=new Cookie("NOVA_DISPUTE_REVIEW",header.split(";")[0].split("=")[1]);
        mvc.perform(get("/api/disputes/cases").cookie(cookie)).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.informationOnly").value(true)).andExpect(jsonPath("$.data.items").doesNotExist());
        mvc.perform(get("/api/disputes/cases/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa").cookie(cookie)).andExpect(status().isNotFound());
        mvc.perform(get("/api/admin/disputes/cases").cookie(cookie)).andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/orders").cookie(cookie)).andExpect(status().isForbidden());
        mvc.perform(post("/api/admin/disputes/sync").cookie(cookie).with(csrf())).andExpect(status().isForbidden());
        mvc.perform(post("/api/admin/disputes/access/disable").with(csrf()).session(admin)).andExpect(status().isOk());
        mvc.perform(get("/api/disputes/cases").cookie(cookie)).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/disputes/login").with(csrf()).contentType("application/json").content(data)).andExpect(status().isUnauthorized());
    }

    @Test @org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable(named="APP_SITE_DATABASES",matches=".+")
    void disputeVisibilityIsBasedOnThePaymentSiteEvenWhenIdsCoincide() {
        doReturn(true).when(sync).connected();
        Map.Entry<String,String> site=com.shortdrama.config.SiteWorkspaceContext.databases().entrySet().iterator().next();
        String key=com.shortdrama.utils.TrafficValues.uuid(),order=com.shortdrama.utils.TrafficValues.uuid();
        String other="`"+site.getValue()+"`.";
        for(String prefix:Arrays.asList("",other)) {
            jdbc.update("INSERT INTO "+prefix+"nova_payment_order(id,subject,request_key,product_id,title,kind,price_minor,"+
                "currency,coins,duration_hours,mode,status,created_at,expires_at,paid_at,charge_type) "+
                "VALUES(?,?,?,'fixture','Pass','TIME',2990,'USD',0,168,'stripe','PAID','2026-05-10','2026-05-11','2026-05-10',?)",
                order,"review-"+order,order,prefix.isEmpty()?"INITIAL":"RENEWAL");
        }
        jdbc.update("INSERT INTO nova_dispute_case(case_key,dispute_id,profile_id,site,order_id,charge_id,payment_intent,"+
            "invoice_id,status,reason,brand,case_type,created,due,amount,currency,facts,seen) "+
            "VALUES(?,?,'dpa',?,?,'','','','lost','fraudulent','visa','resolution',1780000000,NULL,2990,'usd','{}',1780000000)",
            key,fakeId,site.getKey(),order);
        assertHiddenFromReviewer(key);
        jdbc.update("UPDATE "+other+"nova_payment_order SET charge_type='INITIAL' WHERE id=?",order);
        assertEquals(1,((List<?>)reviews.list(Collections.emptyMap(),false).get("items")).size());
        jdbc.update("INSERT INTO "+other+"nova_stripe_invoice(id,subscription_id,order_id,billing_reason,period_end,created_at) "+
            "VALUES (?,?,?,'subscription_cycle',UTC_TIMESTAMP(3),UTC_TIMESTAMP(3))","in_"+order,"sub_"+order,order);
        assertHiddenFromReviewer(key);
    }

    private void assertHiddenFromReviewer(String key) {
        Map<String,Object> listed=reviews.list(Collections.emptyMap(),false);
        assertEquals(0,((Number)((Map<?,?>)listed.get("summary")).get("total")).intValue());
        for (String field:Arrays.asList("items","status","brand","site","case_type","reason"))
            assertTrue(((List<?>)listed.get(field)).isEmpty(),field);
        org.springframework.web.server.ResponseStatusException denied=assertThrows(
            org.springframework.web.server.ResponseStatusException.class,()->reviews.detail(key,false));
        assertEquals(404,denied.getRawStatusCode());
    }

    @Test void subscriptionMatchesByInvoiceAndShowsOnlyEvidenceTypes() throws Exception {
        doReturn(true).when(sync).connected();
        String oid=com.shortdrama.utils.TrafficValues.uuid(),subject="review-"+oid;
        String invoice="in_"+oid;
        jdbc.update("INSERT INTO nova_payment_order(id,subject,request_key,product_id,title,kind,price_minor,currency,coins,duration_hours,mode,status,created_at,expires_at,paid_at,provider_ref)"+
            " VALUES(?,?,?,'fixture','Fixture','TIME',2990,'USD',0,168,'stripe','PAID','2026-05-10','2026-05-11','2026-05-10',?)",oid,subject,oid,invoice);
        Map<String,Object> d=dispute(fakeId,"lost");
        d.put("balance_transactions",Arrays.asList(m("created",1780000002,"amount",-2990)));
        when(stripe.request(eq("GET"),startsWith("/v1/disputes?"),isNull(),isNull())).thenReturn(m("data",Arrays.asList(d),"has_more",false),m("data",Collections.emptyList(),"has_more",false));
        when(stripe.request(eq("GET"),startsWith("/v1/invoice_payments?"),isNull(),isNull())).thenReturn(m("data",Arrays.asList(m("invoice",invoice,"payment",m("payment_intent","pi_PrivateExample"))),"has_more",false));
        refresh();
        String key=jdbc.queryForObject("SELECT case_key FROM nova_dispute_case WHERE dispute_id=?",String.class,fakeId);
        assertEquals(oid,reviews.detail(key,true).get("order_id"));
        String result=json.writeValueAsString(reviews.detail(key,false));
        for(String secret:Arrays.asList(fakeId,"ch_FixtureCharge","pi_PrivateExample","private@example","do-not-expose","profile_id","order_id"))assertFalse(result.contains(secret));
        assertEquals(1,((List<?>)reviews.list(Collections.emptyMap(),false).get("items")).size());
        String visible=reviews.detail(key,false).toString();
        assertTrue(visible.contains("duration_hours=168")&&visible.contains("uncategorized_text")&&visible.contains("withdrawn"));
        assertFalse(visible.contains(oid)||visible.contains("do-not-expose")||visible.contains("private@example"));
        assertFalse(visible.contains("period_end"));
        jdbc.update("UPDATE nova_payment_order SET charge_type='RENEWAL' WHERE id=?",oid);
        assertHiddenFromReviewer(key);
        assertEquals(oid,reviews.detail(key,true).get("order_id"));
        jdbc.update("UPDATE nova_payment_order SET charge_type='INITIAL' WHERE id=?",oid);
        jdbc.update("INSERT INTO nova_stripe_invoice(id,subscription_id,order_id,billing_reason,period_end,created_at) "+
            "VALUES (?,?,?,'subscription_update',UTC_TIMESTAMP(3),UTC_TIMESTAMP(3))",invoice,"sub_"+oid,oid);
        assertHiddenFromReviewer(key);
        assertEquals(1,((List<?>)reviews.list(Collections.emptyMap(),true).get("items")).size());
    }
}
