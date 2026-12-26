package com.shortdrama;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shortdrama.config.BillingSiteSchemaInitializer;
import com.shortdrama.service.*;
import com.shortdrama.utils.BillingSites;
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
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** MySQL transactions and actual HTTP host scoping; no Stripe network calls. */
@SpringBootTest(properties={"app.job-recovery-enabled=false","app.google-client-id=","app.google-client-secret=","app.billing.mode=mock"})
@AutoConfigureMockMvc
@Transactional
class SiteBillingIntegrationTest {
    static final String NOVA=BillingSites.PRIMARY,GLOWS="glowsshort.com";
    static String previous;
    @BeforeAll static void origins(){previous=System.getProperty("APP_FRONTEND_ORIGINS");System.setProperty("APP_FRONTEND_ORIGINS","https://novadramasshort.com,https://www.novadramasshort.com,https://glowsshort.com,https://www.glowsshort.com");}
    @AfterAll static void restore(){if(previous==null)System.clearProperty("APP_FRONTEND_ORIGINS");else System.setProperty("APP_FRONTEND_ORIGINS",previous);}
    @Autowired MockMvc mvc;@Autowired JdbcTemplate jdbc;@Autowired SiteBillingService sites;
    @Autowired BillingService billing;@Autowired ObjectMapper json;@Autowired BillingSiteSchemaInitializer schema;
    @BeforeEach void initialize(){schema.init();}
    private MockHttpSession admin(){MockHttpSession session=new MockHttpSession();session.setAttribute("NOVA_ADMIN_AUTH",true);return session;}
    private BillingService.Product plan(int price){BillingService.Product p=new BillingService.Product();p.title="Site test";p.kind="TIME";p.durationHours=168;p.priceMinor=price;p.initialPriceMinor=price;p.checkoutType="SUBSCRIPTION";p.displayStage="PRIMARY";p.priceDisplayMode="DAILY";p.billingInterval="week";return p;}
    private Map<String,Object> row(String site,String key){return jdbc.queryForMap("SELECT * FROM nova_billing_product WHERE id=?",BillingSites.productId(site,key));}
    private String id(String site,String key){return BillingSites.productId(site,key);}
    @Test void initialClonePreservesEveryExistingPlanField(){
        String origins=System.getProperty("APP_FRONTEND_ORIGINS"),fresh="billing-clone-test.example";
        System.setProperty("APP_FRONTEND_ORIGINS",origins+",https://"+fresh);schema.init();
        try {
        List<Map<String,Object>> original=jdbc.queryForList("SELECT * FROM nova_billing_product WHERE site_key=? AND deleted=FALSE",NOVA);
        assertFalse(original.isEmpty());
        for(Map<String,Object> p:original){Map<String,Object> copy=row(fresh,p.get("site_product_key").toString());for(String key:p.keySet())if(!Arrays.asList("id","site_key").contains(key))assertEquals(p.get(key),copy.get(key),key);}
        } finally {System.setProperty("APP_FRONTEND_ORIGINS",origins);}
    }
    @Test void equalLogicalIdsHaveIndependentPricesStagesAndStyles(){
        sites.save(NOVA,"site-test",plan(999));BillingService.Product second=plan(2999);second.displayStage="GIFT";second.priceDisplayStyle="COIN";sites.save(GLOWS,"site-test",second);
        assertEquals(999,row(NOVA,"site-test").get("price_minor"));assertEquals(2999,row(GLOWS,"site-test").get("price_minor"));
        assertEquals("PRIMARY",row(NOVA,"site-test").get("display_stage"));assertEquals("GIFT",row(GLOWS,"site-test").get("display_stage"));
        assertNotEquals(id(NOVA,"site-test"),id(GLOWS,"site-test"));
        assertTrue(sites.products(GLOWS).stream().anyMatch(p->"site-test".equals(p.get("id"))));
    }
    @Test void disablingAndDeletingOneSiteLeavesTheOtherUntouched(){
        sites.save(NOVA,"site-test",plan(999));sites.save(GLOWS,"site-test",plan(999));BillingService.Product disabled=plan(999);disabled.enabled=false;sites.save(GLOWS,"site-test",disabled);
        assertEquals(true,row(NOVA,"site-test").get("enabled"));sites.delete(GLOWS,"site-test");
        assertEquals(false,row(NOVA,"site-test").get("deleted"));assertEquals(true,row(GLOWS,"site-test").get("deleted"));
        assertThrows(ResponseStatusException.class,()->sites.save(GLOWS,"site-test",plan(999)));
    }
    @Test void restartsDoNotRecloneDeletedOrModifiedSitePlans(){
        String key=sites.products(GLOWS).get(0).get("id").toString();sites.delete(GLOWS,key);schema.init();assertEquals(true,row(GLOWS,key).get("deleted"));
        sites.save(GLOWS,"site-test",plan(1234));schema.init();assertEquals(1234,row(GLOWS,"site-test").get("price_minor"));
    }
    @Test void publicCatalogUsesHostAndIgnoresForgedSiteAndOrigin() throws Exception {
        sites.save(NOVA,"site-test",plan(999));sites.save(GLOWS,"site-test",plan(2999));
        for(String host:Arrays.asList(GLOWS,"www."+GLOWS)) {
            String body=mvc.perform(get("/api/billing/products?site="+NOVA).with(r->{r.setServerName(host);return r;})).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            for(com.fasterxml.jackson.databind.JsonNode p:json.readTree(body).path("data").path("items"))assertEquals(GLOWS,p.path("site_key").asText());
        }
        String body=mvc.perform(get("/api/billing/products?site="+GLOWS).header("X-Forwarded-Host",GLOWS).with(r->{r.setServerName(NOVA);return r;})).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        for(com.fasterxml.jackson.databind.JsonNode p:json.readTree(body).path("data").path("items"))assertEquals(NOVA,p.path("site_key").asText());
    }
    @Test void crossSiteProductAndIdempotencyReplayAreRejected() throws Exception {
        sites.save(NOVA,"site-test",plan(999));sites.save(GLOWS,"site-test",plan(2999));String user="site-"+UUID.randomUUID(),key=UUID.randomUUID().toString();
        String body="{\"productId\":\"site-test\",\"requestKey\":\""+key+"\"}";
        mvc.perform(post("/api/billing/orders").with(r->{r.setServerName(NOVA);return r;}).with(oidcLogin().idToken(t->t.subject(user))).with(csrf()).contentType("application/json").content(body)).andExpect(status().isOk()).andExpect(jsonPath("$.data.price_minor").value(999));
        mvc.perform(post("/api/billing/orders").with(r->{r.setServerName(GLOWS);return r;}).with(oidcLogin().idToken(t->t.subject(user))).with(csrf()).contentType("application/json").content(body)).andExpect(status().isBadRequest());
        mvc.perform(post("/api/billing/orders").with(r->{r.setServerName(GLOWS);return r;}).with(oidcLogin().idToken(t->t.subject(user))).with(csrf()).contentType("application/json").content(body.replace("site-test",id(GLOWS,"site-test")))).andExpect(status().isConflict());
    }
    @Test void siteOrderUsesOwnSnapshotAndLaterEditsDoNotChangeIt() throws Exception {
        sites.save(GLOWS,"site-test",plan(2999));String user="site-"+UUID.randomUUID();
        String body=mvc.perform(post("/api/billing/orders").with(r->{r.setServerName(GLOWS);return r;}).with(oidcLogin().idToken(t->t.subject(user))).with(csrf()).contentType("application/json").content("{\"productId\":\""+id(GLOWS,"site-test")+"\",\"requestKey\":\""+UUID.randomUUID()+"\"}")).andExpect(status().isOk()).andExpect(jsonPath("$.data.price_minor").value(2999)).andReturn().getResponse().getContentAsString();
        String order=json.readTree(body).path("data").path("id").asText();BillingService.Product changed=plan(199);changed.billingInterval="month";sites.save(GLOWS,"site-test",changed);
        Map<String,Object> snapshot=billing.order(user,order);assertEquals(2999,snapshot.get("price_minor"));assertEquals("week",snapshot.get("billing_interval"));
    }
    @Test void adminCanSelectSitesAndPublicUsersCannot() throws Exception {
        mvc.perform(get("/api/admin/billing/sites").session(admin())).andExpect(status().isOk()).andExpect(jsonPath("$.data[1].key").value(GLOWS));
        mvc.perform(get("/api/admin/billing/products?site="+GLOWS).session(admin())).andExpect(status().isOk()).andExpect(jsonPath("$.data[0].site_key").value(GLOWS));
        mvc.perform(get("/api/admin/billing/sites").with(oidcLogin())).andExpect(status().isForbidden());
        mvc.perform(put("/api/admin/billing/products/site-test?site="+GLOWS).session(admin()).contentType("application/json").content(json.writeValueAsString(plan(999)))).andExpect(status().isForbidden());
        mvc.perform(put("/api/admin/billing/products/site-test?site="+GLOWS).session(admin()).with(csrf()).contentType("application/json").content(json.writeValueAsString(plan(999)))).andExpect(status().isOk());
    }
    @Test void unknownSitesAndPhysicalIdCollisionsAreRejected(){
        assertThrows(ResponseStatusException.class,()->sites.products("attacker.example"));sites.save(GLOWS,"site-test",plan(999));
        assertThrows(ResponseStatusException.class,()->sites.save(NOVA,id(GLOWS,"site-test"),plan(199)));
        assertEquals(999,row(GLOWS,"site-test").get("price_minor"));
    }
}
