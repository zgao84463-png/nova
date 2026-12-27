package com.shortdrama;

import com.shortdrama.config.*;
import com.shortdrama.service.*;
import com.shortdrama.utils.AdminTime;
import com.fasterxml.jackson.databind.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

@EnabledIfSystemProperty(named="demo.integration",matches="true")
@SpringBootTest(properties={"app.job-recovery-enabled=false","app.google-client-id=","app.google-client-secret=","app.logs.enabled=false","app.logs.archive-enabled=false","app.traffic.queue-enabled=false","app.traffic.delivery-enabled=false","app.catalog.translation-enabled=false","app.stripe.recovery-worker-enabled=false","app.serve-frontend=true"})
@AutoConfigureMockMvc @TestInstance(TestInstance.Lifecycle.PER_CLASS) @TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class DemoAdminIntegrationTest {
    @Autowired DemoAdminService service;@Autowired DemoAdminProperties properties;@Autowired JdbcTemplate jdbc;@Autowired MockMvc mvc;@Autowired ObjectMapper json;
    final MockHttpSession admin=new MockHttpSession();final LocalDate day=AdminTime.today().minusDays(15);
    String schema,subject="test-demo-source:"+UUID.randomUUID();
    String t(String table){return "`"+properties.getSchema()+"`."+table;}
    final String visit=UUID.randomUUID().toString().replace("-","");
    @BeforeAll void fixtures(){
        schema=jdbc.queryForObject("SELECT DATABASE()",String.class);
        assertTrue(schema.startsWith("t450_adminadmin_test_"),"Must run in dedicated local test schema");
        admin.setAttribute("NOVA_ADMIN_AUTH",true);
        jdbc.update("INSERT INTO nova_user(subject,display_name,email,avatar,created_at) VALUES(?,'Source retained','','',FROM_UNIXTIME(?))",subject,AdminTime.epochStart(day));
        // A matching account requires actual order attribution. The seed also
        // reuses this link for the demo receipts allocated to this ledger.
        jdbc.update("INSERT INTO nova_ad_link(traffic_id,name,platform,account,operator_name,product_id,drama_id,created_at) "+
            "VALUES(?,?,'facebook','demo-fixture-account','','1',1,UTC_TIMESTAMP(3))",visit,visit);
        jdbc.update("INSERT INTO nova_ad_visit(id,visitor_id,link_id,params,source_url,ip,ua,created_at) "+
            "SELECT ?,?,id,'{}','','','',? FROM nova_ad_link WHERE traffic_id=?",visit,visit,AdminTime.utcStart(day),visit);
        jdbc.update("INSERT INTO nova_marketing_cohort(subject,operator_id,account_id,drama_id,cohort_day,first_visit,captured_at) "+
            "VALUES(?,0,'demo-fixture-account',1,?,?,?)",subject,day,visit,AdminTime.utcStart(day));
        for(int i=0;i<4;i++)for(String dimension:Arrays.asList("DRAMA","ACCOUNT"))jdbc.update("INSERT INTO nova_marketing_spend(operator_id,spend_day,dimension,resource_id,account_id,drama_id,currency,amount_minor,updated_at) VALUES(0,?,?,?,'demo-fixture-account',1,'USD',?,UTC_TIMESTAMP(3))",day.plusDays(i),dimension,dimension.equals("DRAMA")?"1":"demo-fixture-account",10000+i*123);
        for(int i=0;i<6;i++)jdbc.update("INSERT INTO nova_payment_order(id,subject,request_key,product_id,title,kind,price_minor,currency,coins,duration_hours,mode,status,created_at,expires_at,paid_at,charge_type) VALUES(?,?,?,'pass-week','Source fixture','TIME',100,'USD',0,168,'stripe',?,?,?,?,?)",UUID.randomUUID().toString().replace("-",""),subject,"source-"+i,i<2?"PAID":"FAILED",AdminTime.utcStart(day).plusHours(i+1),AdminTime.utcStart(day).plusHours(i+2),i<2?AdminTime.utcStart(day).plusHours(i+1):null,i==0?"INITIAL":"RENEWAL");
        jdbc.update("INSERT INTO nova_ad_order(order_id,visit_id,created_at) SELECT id,?,created_at FROM nova_payment_order WHERE subject=?",visit,subject);
    }
    Map<String,Object> checksums(){Map<String,Object> values=new TreeMap<>();for(String table:jdbc.queryForList("SELECT table_name FROM information_schema.tables WHERE table_schema=? AND table_type='BASE TABLE' ORDER BY table_name",String.class,schema))values.put(table,jdbc.queryForMap("CHECKSUM TABLE `"+schema+"`.`"+table+"`").get("Checksum"));return values;}
    @AfterAll void removeTestFixtures(){
        if(schema==null||!schema.startsWith("t450_adminadmin_test_"))return;
        jdbc.update("DELETE FROM nova_ad_order WHERE visit_id=?",visit);
        jdbc.update("DELETE FROM nova_ad_visit WHERE id=?",visit);
        jdbc.update("DELETE FROM nova_ad_link WHERE traffic_id=?",visit);
        jdbc.update("DELETE FROM nova_payment_order WHERE subject=?",subject);jdbc.update("DELETE FROM nova_marketing_cohort WHERE subject=?",subject);jdbc.update("DELETE FROM nova_user WHERE subject=?",subject);
        jdbc.update("DELETE FROM nova_marketing_spend WHERE account_id='demo-fixture-account'");
    }
    @Test @Order(1) void refreshPreservesEverySourceTableAndRebuildIsIdempotent()throws Exception{
        Map<String,Object> before=checksums(),first=service.refresh();assertEquals(before,checksums());
        assertEquals(0.4,((Number)first.get("renewalSuccessRate")).doubleValue(),0.00001);
        assertEquals(0,((List<?>)first.get("warnings")).size());
        long count=jdbc.queryForObject("SELECT COUNT(*) FROM "+t("nova_payment_order"),Long.class);
        jdbc.update("INSERT INTO "+t("nova_wallet")+"(subject,coins) VALUES('manual-demo-edit',99)");
        Map<String,Object> second=service.refresh();assertEquals(first,second);assertEquals(count,jdbc.queryForObject("SELECT COUNT(*) FROM "+t("nova_payment_order"),Long.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM "+t("nova_wallet")+" WHERE subject='manual-demo-edit'",Integer.class));assertEquals(before,checksums());
    }
    JsonNode getJson(String path)throws Exception{return json.readTree(mvc.perform(get(path).session(admin)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");}
    @Test @Order(2) void demoCannotReadStripeMonitor() throws Exception {
        for (String view : new String[]{"site","account"})
            mvc.perform(get("/api/adminadmin/stripe-monitor/"+view).session(admin)).andExpect(status().isForbidden());
    }
    @Test @Order(2) void actualMarketingControllerUsesDemoAndLeavesProductionUnchanged()throws Exception{
        Map<String,Object> before=checksums();
        for(String dimension:Arrays.asList("OPERATOR","ACCOUNT")){
            String query="/marketing/roi-summary?from="+day+"&to="+day.plusDays(4)+"&dimension="+dimension;
            JsonNode demo=getJson("/api/adminadmin"+query),production=getJson("/api/admin"+query);
            assertNotEquals(production,demo);assertTrue(demo.toString().contains("0.2"));
            assertEquals(0,demo.at("/summary/windows/0/missingDays").asInt());
            assertEquals(demo.at("/summary/windows/0/revenueMinor"),demo.at("/summary/windows/0/checkedRevenueMinor"));
            for(JsonNode row:demo.path("items"))if(row.path("spendMinor").asLong()>0){double roi=row.path("windows").get(0).path("roi").asDouble();assertTrue(roi>=.22&&roi<=.25,row.toString());}
            // Use the existing report's trend: one entry per acquisition day, same formula as roi-summary.
            JsonNode trend=getJson("/api/adminadmin/marketing/report?from="+day+"&to="+day.plusDays(4)+"&dimension="+dimension).path("trend");
            assertTrue(trend.isArray()&&trend.size()==5);
            for(JsonNode row:trend){long spend=row.path("spendMinor").asLong();if(spend>0)assertTrue(row.path("firstRoi").asDouble()>=.22&&row.path("firstRoi").asDouble()<=.25,row.toString());else assertTrue(row.path("firstRoi").isNull()||row.path("firstRoi").isMissingNode());}
        }
        assertEquals(before,checksums());assertFalse(DemoDataSourceContext.isDemo());
        assertTrue(getJson("/api/adminadmin/billing/subscriptions").path("total").asInt()>0);
    }
    @Test @Order(3) void generatedOrdersWalletsInvoicesFailuresAndTimelinesAgree(){
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM "+t("nova_payment_order")+" o LEFT JOIN "+t("nova_wallet")+" w ON w.subject=o.subject LEFT JOIN "+t("nova_stripe_subscription")+" s ON s.subject=o.subject WHERE o.subject LIKE 'demo-admin:%' AND (w.subject IS NULL OR s.id IS NULL)",Integer.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM "+t("nova_payment_order")+" o LEFT JOIN "+t("nova_stripe_invoice")+" i ON i.order_id=o.id WHERE o.subject LIKE 'demo-admin:%' AND o.status='PAID' AND i.id IS NULL",Integer.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM "+t("nova_payment_order")+" o LEFT JOIN "+t("nova_payment_failure")+" f ON f.order_id=o.id WHERE o.subject LIKE 'demo-admin:%' AND o.status='FAILED' AND f.id IS NULL",Integer.class));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM "+t("nova_payment_order")+" r JOIN "+t("nova_stripe_subscription")+" s ON s.subject=r.subject JOIN "+t("nova_payment_order")+" i ON i.id=s.order_id WHERE r.subject LIKE 'demo-admin:%' AND r.charge_type='RENEWAL' AND (r.created_at<DATE_ADD(i.created_at,INTERVAL 3 DAY) OR r.created_at>UTC_TIMESTAMP(3))",Integer.class));
        assertEquals(8,jdbc.queryForObject("SELECT COUNT(*) FROM "+t("nova_marketing_spend"),Integer.class));
        assertEquals(6,jdbc.queryForObject("SELECT COUNT(*) FROM "+t("nova_payment_order")+" WHERE subject=?",Integer.class,subject));
    }
    @Test @Order(4) void demoRefreshRequiresSessionCsrfAndDemoPath()throws Exception{
        mvc.perform(post("/api/adminadmin/demo/refresh").with(csrf())).andExpect(status().isForbidden());
        mvc.perform(post("/api/adminadmin/demo/refresh").session(admin)).andExpect(status().isForbidden());
        mvc.perform(post("/api/admin/demo/refresh").session(admin).with(csrf())).andExpect(status().isNotFound());
        mvc.perform(post("/api/adminadmin/billing/subscriptions/sub_any/cancel").session(admin).with(csrf())).andExpect(status().isForbidden());
        mvc.perform(get("/api/auth/csrf").session(admin)).andExpect(status().isOk());
        mvc.perform(post("/api/adminadmin/demo/refresh").session(admin).with(csrf())).andExpect(status().isOk());
        assertTrue(getJson("/api/adminadmin/demo/status").path("ready").asBoolean());
    }
    @Test @Order(5) void everyPageForwardsToTheSameFrontend()throws Exception{
        for(String suffix:Arrays.asList("","/marketing","/orders","/billing","/home","/traffic","/logs","/storage","/comments","/watch","/operators","/my-traffic","/nested/path"))mvc.perform(get("/adminadmin"+suffix)).andExpect(status().isOk()).andExpect(forwardedUrl("/index.html"));
    }
}
