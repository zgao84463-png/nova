package com.shortdrama;

import com.shortdrama.config.StripeProperties;
import com.shortdrama.service.*;
import com.shortdrama.service.impl.StripeAccountServiceImpl;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.MediaType;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;

@SpringBootTest(properties={"app.job-recovery-enabled=false","app.google-client-id=","app.google-client-secret=","app.billing.mode=stripe_test","app.stripe.recovery-worker-enabled=false","app.traffic.queue-enabled=false","app.traffic.delivery-enabled=false",
    "app.stripe.secret-key=sk_test_123456789012345678901234567890","app.stripe.publishable-key=pk_test_123456789012345678901234567890","app.stripe.webhook-secret=whsec_123456789012345678901234567890","app.stripe.credentials-key-file=./target/stripe-account-tests/.key"})
@AutoConfigureMockMvc
@Transactional
class StripeAccountIntegrationTest {
    @Autowired StripeBillingService stripe;@Autowired StripeAccountService accounts;@Autowired StripeProperties config;@Autowired JdbcTemplate jdbc;@Autowired BillingService billing;@Autowired ObjectMapper json;@Autowired MockMvc mvc;@MockBean StripeClient api;
    MockRestServiceServer server;
    final String secret="rk_test_new123456789012345678901234567890",pk="pk_test_new123456789012345678901234567890",wh="whsec_new123456789012345678901234567890";
    @BeforeEach void setup(){Object target=org.springframework.test.util.AopTestUtils.getUltimateTargetObject(accounts);server=MockRestServiceServer.bindTo((RestTemplate)ReflectionTestUtils.getField(target,"http")).build();}
    void inspect(boolean enabled){server.verify();server.reset();server.expect(requestTo("https://api.stripe.com/v1/account")).andExpect(header("Authorization","Bearer "+secret)).andRespond(withSuccess("{\"id\":\"acct_newTest\",\"charges_enabled\":"+enabled+"}",MediaType.APPLICATION_JSON));}
    String add(boolean complete){inspect(true);return accounts.save(null,"新收款账户",secret,complete?pk:"",complete?wh:"");}
    String order(){String id=UUID.randomUUID().toString().replace("-","");jdbc.update("INSERT INTO nova_payment_order(id,subject,request_key,product_id,title,kind,price_minor,currency,coins,duration_hours,mode,created_at,expires_at) VALUES (?,? ,?,'test','Account routing','COINS',499,'USD',500,0,'stripe_test',UTC_TIMESTAMP(3),DATE_ADD(UTC_TIMESTAMP(3),INTERVAL 1 HOUR))",id,"acct-it-"+id,id);return id;}
    void switchTo(String id){inspect(true);accounts.activate(id);}
    @Test void credentialsEncryptedAndNeverReturned() throws Exception {
        String id=add(true);String ciphertext=jdbc.queryForObject("SELECT credentials FROM nova_stripe_account_profile WHERE id=?",String.class,id);assertFalse(ciphertext.contains(secret));assertFalse(ciphertext.contains(wh));String response=json.writeValueAsString(accounts.list());assertFalse(response.contains(secret));assertFalse(response.contains(wh));assertFalse(response.contains("credentials"));assertEquals(config.baseSecretKey(),config.getSecretKey());server.verify();
    }
    @Test void incompleteConfigurationCannotActivateAndCanBeCompleted(){String id=add(false);assertThrows(ResponseStatusException.class,()->accounts.activate(id));inspect(true);accounts.save(id,"补全后的账户","",pk,wh);switchTo(id);assertEquals(secret,config.getSecretKey());server.verify();}
    @Test void blockedAccountCannotBecomeActive(){String id=add(true);inspect(false);assertThrows(ResponseStatusException.class,()->accounts.activate(id));assertEquals(config.baseSecretKey(),config.getSecretKey());server.verify();}
    @Test void oldOrdersStayOnOriginalAndNewOrdersUseSelectedAccount(){
        String oldOrder=order();jdbc.update("INSERT INTO nova_stripe_checkout(order_id,session_id,customer_id,environment,created_at) VALUES (? ,?,'cus_original','test',UTC_TIMESTAMP(3))",oldOrder,"cs_"+oldOrder);
        String id=add(true);switchTo(id);String newOrder=order();
        try(StripeAccountService.Scope ignored=config.orderScope(oldOrder,false)){assertEquals(config.baseSecretKey(),config.getSecretKey());assertEquals(config.basePublishableKey(),config.getPublishableKey());}
        try(StripeAccountService.Scope ignored=config.orderScope(newOrder,true)){assertEquals(secret,config.getSecretKey());assertEquals(pk,config.getPublishableKey());}
        assertEquals(secret,config.getSecretKey());server.verify();
    }
    @Test void unfinishedOldCheckoutPinsOriginalKeyDuringSwitch(){
        String oid=order();try(StripeAccountService.Scope ignored=config.orderScope(oid,true)){String id=add(true);switchTo(id);assertEquals(config.baseSecretKey(),config.getSecretKey());config.accountCustomer(jdbc,"same-user","test","cus_beforeSwitch");}
        assertEquals(secret,config.getSecretKey());assertEquals("cus_beforeSwitch",jdbc.queryForObject("SELECT customer_id FROM nova_stripe_customer WHERE subject='same-user' AND environment='test'",String.class));server.verify();
    }
    @Test void orderBindingSurvivesLaterSwitchAndCustomerMappingsAreIsolated(){
        String id=add(true);switchTo(id);String oid=order();String legacy=accounts.list().stream().filter(r->Boolean.TRUE.equals(r.get("is_legacy"))).findFirst().get().get("id").toString();
        jdbc.update("INSERT INTO nova_stripe_customer(subject,environment,customer_id) VALUES ('same-user','test','cus_old')");
        try(StripeAccountService.Scope ignored=config.orderScope(oid,true)){assertTrue(config.accountCustomers(jdbc,"same-user","test").isEmpty());config.accountCustomer(jdbc,"same-user","test","cus_new");}
        server.verify();server.reset();server.expect(requestTo("https://api.stripe.com/v1/account")).andRespond(withSuccess("{\"id\":\"acct_original\",\"charges_enabled\":true}",MediaType.APPLICATION_JSON));accounts.activate(legacy);
        assertEquals(config.baseSecretKey(),config.getSecretKey());try(StripeAccountService.Scope ignored=config.orderScope(oid,true)){assertEquals(secret,config.getSecretKey());assertEquals(Arrays.asList("cus_new"),config.accountCustomers(jdbc,"same-user","test"));}
        assertEquals(Arrays.asList("cus_old"),config.accountCustomers(jdbc,"same-user","test"));assertThrows(ResponseStatusException.class,()->accounts.save(id,"overwrite",secret,pk,wh));server.verify();
    }
    String signature(byte[] bytes,String key)throws Exception{long now=Instant.now().getEpochSecond();Mac mac=Mac.getInstance("HmacSHA256");mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8),"HmacSHA256"));mac.update((now+".").getBytes(StandardCharsets.UTF_8));StringBuilder b=new StringBuilder();for(byte x:mac.doFinal(bytes))b.append(String.format("%02x",x&255));return "t="+now+",v1="+b;}
    @Test void webhookChoosesSigningAccountAndRejectsCrossAccountOrder() throws Exception {
        String id=add(true);switchTo(id);String oid=order();try(StripeAccountService.Scope ignored=config.orderScope(oid,true)){}
        byte[] payload="{}".getBytes(StandardCharsets.UTF_8);
        try(StripeAccountService.Scope ignored=config.webhookScope(payload,signature(payload,config.baseWebhookSecret()))){assertEquals(config.baseSecretKey(),config.getSecretKey());assertThrows(ResponseStatusException.class,()->config.orderScope(oid,false));}
        try(StripeAccountService.Scope ignored=config.webhookScope(payload,signature(payload,wh))){assertEquals(secret,config.getSecretKey());}
        assertThrows(ResponseStatusException.class,()->config.webhookScope(payload,"t=1,v1=bad"));assertEquals(secret,config.getSecretKey());server.verify();
    }
    @Test void scopeRestoredOnException() throws Exception {String id=add(true);switchTo(id);String old=order();try{try(StripeAccountService.Scope ignored=config.orderScope(old,false)){assertEquals(config.baseSecretKey(),config.getSecretKey());throw new RuntimeException("test");}}catch(RuntimeException ignored){}assertEquals(secret,config.getSecretKey());server.verify();}
    @Test void rejectsWrongEnvironmentAndInvalidWebhookBeforeStripeCalls() {
        // Generate a non-credential for the other mode. Never contact Stripe in this test.
        String otherMode = "rk_live_" + java.util.UUID.randomUUID().toString().replace("-", "");
        assertThrows(ResponseStatusException.class, () -> accounts.save(null, "wrong", otherMode, pk, wh));
        assertThrows(ResponseStatusException.class, () -> accounts.save(null, "wrong", secret, pk, "mk_invalid"));
        server.verify();
    }
    @Test void checkoutAndOldWebhookUseTheirOwnAccountAfterSwitch() throws Exception {
        StripeBillingIntegrationTest fixture=new StripeBillingIntegrationTest();fixture.jdbc=jdbc;fixture.billing=billing;fixture.stripe=stripe;fixture.config=config;fixture.json=json;fixture.api=api;fixture.setup();fixture.create("COINS");
        String id=add(true);switchTo(id);
        Map<String,Object> checkout=stripe.checkout(jdbc.queryForMap("SELECT * FROM nova_payment_order WHERE id=?",fixture.oid));assertEquals(config.basePublishableKey(),checkout.get("publishableKey"));
        byte[] payload=fixture.event("evt_oldAccountAfterSwitch","invoice.paid",fixture.invoice);stripe.webhook(payload,signature(payload,config.baseWebhookSecret()));
        assertEquals("PAID",jdbc.queryForObject("SELECT status FROM nova_payment_order WHERE id=?",String.class,fixture.oid));assertEquals(secret,config.getSecretKey());server.verify();
    }
    @Test void duplicateAccountAndReusedWebhookAreRejected(){
        add(true);inspect(true);assertThrows(ResponseStatusException.class,()->accounts.save(null,"duplicate",secret,pk,wh));
        server.verify();server.reset();server.expect(requestTo("https://api.stripe.com/v1/account")).andRespond(withSuccess("{\"id\":\"acct_different\",\"charges_enabled\":true}",MediaType.APPLICATION_JSON));
        assertThrows(ResponseStatusException.class,()->accounts.save(null,"different",secret,pk,wh));server.verify();
    }
    @Test void administratorCanCompleteAndActivateProfileViaHttp() throws Exception {
        String id=add(false);inspect(true);
        mvc.perform(put("/api/admin/billing/stripe/accounts/"+id).with(csrf()).sessionAttr("NOVA_ADMIN_AUTH",true).contentType("application/json").content(json.writeValueAsString(StripeBillingIntegrationTest.m("name","HTTP profile","publishableKey",pk,"webhookSecret",wh)))).andExpect(status().isOk());
        inspect(true);mvc.perform(post("/api/admin/billing/stripe/accounts/"+id+"/activate").with(csrf()).sessionAttr("NOVA_ADMIN_AUTH",true)).andExpect(status().isOk());assertEquals(secret,config.getSecretKey());server.verify();
    }
    @Test void requiresAdministratorAndCsrf()throws Exception{mvc.perform(get("/api/admin/billing/stripe/accounts")).andExpect(status().isForbidden());mvc.perform(post("/api/admin/billing/stripe/accounts").contentType("application/json").content("{}")).andExpect(status().isForbidden());mvc.perform(get("/api/admin/billing/stripe/accounts").sessionAttr("NOVA_OPERATOR_ID",1L)).andExpect(status().isForbidden());mvc.perform(get("/api/admin/billing/stripe/accounts").sessionAttr("NOVA_ADMIN_AUTH",true)).andExpect(status().isOk());mvc.perform(post("/api/admin/billing/stripe/accounts").sessionAttr("NOVA_ADMIN_AUTH",true).contentType("application/json").content("{}")).andExpect(status().isForbidden());}
}
