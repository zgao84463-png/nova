package com.shortdrama;

import com.shortdrama.service.*;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;

/** 真实MySQL事务回滚：账号登录、越权筛选、所有事实维度、会话吊销和CSRF。 */
@SpringBootTest(properties={"app.job-recovery-enabled=false","app.google-client-id=","app.google-client-secret=","app.logs.enabled=false","app.logs.archive-enabled=false","app.traffic.queue-enabled=false","app.traffic.delivery-enabled=false"})
@AutoConfigureMockMvc @Transactional
class OperatorAccessIntegrationTest {
    @Autowired OperatorService operators;@Autowired AdminAccessService access;@Autowired TrafficService traffic;
    @Autowired JdbcTemplate jdbc;@Autowired MockMvc mvc;@Autowired ObjectMapper json;
    @Autowired AdminCatalogService catalogFixture;
    @Autowired WatchService watches;
    long a,b,la,lb,unassigned,product;int libraryDrama;String username,password="local-test-password",marker;
    LocalDate day=LocalDate.now(ZoneOffset.UTC);MockHttpSession owner;
    String uuid(){return UUID.randomUUID().toString().replace("-","");}
    Map<String,Object> value(String username,String name){Map<String,Object> m=new HashMap<>();m.put("username",username);m.put("name",name);m.put("password",password);m.put("enabled",true);return m;}
    long create(String suffix){
        String name=marker+suffix;
        Map<String,Object> v=value(name,name);
        v.put("permissions",Arrays.asList("my-traffic.view","my-traffic.groups","my-traffic.details","my-traffic.export",
            "marketing.view","marketing.entry","marketing.returns","marketing.export","watch.view","watch.details","watch.export",
            "traffic.view","traffic.links.manage","traffic.products.manage","traffic.pixels.manage","library.view","library.preview"));
        operators.save(null,v);
        return jdbc.queryForObject("SELECT id FROM nova_ad_operator WHERE username=?",Long.class,name);
    }
    long link(String name){jdbc.update("INSERT INTO nova_ad_link(traffic_id,name,platform,account,operator_name,product_id,drama_id,created_at) VALUES (?,?,'facebook',?,'same-name',?,1,?)","t"+uuid(),name,name,product,day.atStartOfDay());return jdbc.queryForObject("SELECT id FROM nova_ad_link WHERE name=?",Long.class,name);}
    void facts(long link){String visit=uuid(),event=uuid(),order=uuid();
        jdbc.update("INSERT INTO nova_ad_visit(id,visitor_id,link_id,params,source_url,ip,ua,created_at) VALUES (?,?,?,'{}','private-url','private-ip','private-ua',?)",visit,uuid(),link,day.atTime(1,0));
        jdbc.update("INSERT INTO nova_ad_event(id,dedupe_key,event_name,visit_id,link_id,subject,mode,created_at) VALUES (?,?,'ViewContent',?,?,'private-person','live',?)",event,uuid(),visit,link,day.atTime(1,0));
        jdbc.update("INSERT INTO nova_payment_order(id,subject,request_key,product_id,title,kind,price_minor,currency,coins,duration_hours,mode,status,created_at,expires_at,paid_at) VALUES (?,'private-person',?,'operator-test','套餐','COINS',500,'USD',500,0,'paypal','PAID',?,?,?)",order,uuid(),day.atTime(1,0),day.atTime(2,0),day.atTime(1,30));
        jdbc.update("INSERT INTO nova_ad_order(order_id,visit_id,created_at) VALUES (?,?,?)",order,visit,day.atTime(1,0));
        jdbc.update("INSERT INTO nova_ad_pixel(product_id,name,platform,pixel_code,secret) VALUES (?,?,'facebook','123456','private-token')",product,event);
        long pixel=jdbc.queryForObject("SELECT id FROM nova_ad_pixel WHERE name=?",Long.class,event);
        jdbc.update("INSERT INTO nova_ad_delivery(event_id,pixel_id,status,next_attempt,updated_at) VALUES (?,?,'SENT',?,?)",event,pixel,day.atTime(1,0),day.atTime(1,0));
    }
    @BeforeEach void setup(){libraryDrama=TestCatalogFixture.create(catalogFixture,jdbc,"operator-fixture-"+uuid(),"Operator fixture");marker="test"+uuid();username=marker+"a";a=create("a");b=create("b");
        jdbc.update("INSERT INTO nova_ad_product(name) VALUES (?)",marker);product=jdbc.queryForObject("SELECT id FROM nova_ad_product WHERE name=?",Long.class,marker);
        la=link(marker+"own");lb=link(marker+"foreign");unassigned=link(marker+"unassigned");operators.assign(la,a);operators.assign(lb,b);facts(la);facts(lb);facts(unassigned);
        owner=new MockHttpSession();access.login(username,password,owner);
    }
    @Test void dramaRoiUsesSessionOwnerAndRequiresMarketingAccess() throws Exception {
        LocalDate ended=day.minusDays(3);
        jdbc.update("UPDATE nova_ad_link SET drama_id=? WHERE id IN (?,?)",libraryDrama,la,lb);
        jdbc.update("UPDATE nova_payment_order o JOIN nova_ad_order a ON a.order_id=o.id JOIN nova_ad_visit v ON v.id=a.visit_id SET o.paid_at=? WHERE v.link_id IN (?,?)",ended.atTime(9,0),la,lb);
        for(long id:new long[]{a,b})jdbc.update("INSERT INTO nova_marketing_spend(operator_id,spend_day,dimension,resource_id,drama_id,currency,amount_minor,updated_at) VALUES (?,?,'DRAMA',?,?,'USD',?,UTC_TIMESTAMP(3))",id,ended,String.valueOf(libraryDrama),libraryDrama,id==a?2000:500);
        String url="/api/admin/operator/analytics/groups?dimension=link&operatorId="+b+"&initialPaymentsOnly=false&from="+ended+"&to="+ended;
        mvc.perform(get(url).session(owner)).andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(1))
            .andExpect(jsonPath("$.data.items[0].dramaRoi").value(0.25))
            .andExpect(jsonPath("$.data.items[0].dramaSpendMinor").value(2000))
            .andExpect(jsonPath("$.data.items[0].dramaRevenueMinor").value(500));
        jdbc.update("UPDATE nova_operator_permission SET permissions=JSON_ARRAY('my-traffic.view','my-traffic.groups') WHERE operator_id=?",a);
        mvc.perform(get(url).session(owner)).andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(1))
            .andExpect(jsonPath("$.data.items[0].dramaRoi").doesNotExist())
            .andExpect(jsonPath("$.data.items[0].dramaSpendMinor").doesNotExist())
            .andExpect(jsonPath("$.data.items[0].dramaRevenueMinor").doesNotExist());
    }
    @Test void loginDoesNotGrantAdminAndRotatesSession() throws Exception {
        assertFalse(access.isAdmin(owner));assertEquals(a,operators.requireOperator(owner));
        mvc.perform(get("/api/admin/me").session(owner)).andExpect(jsonPath("$.data.role").value("OPERATOR")).andExpect(jsonPath("$.data.admin").value(false));
        String hash=jdbc.queryForObject("SELECT password_hash FROM nova_ad_operator WHERE id=?",String.class,a);assertTrue(hash.startsWith("$2"));assertFalse(hash.contains(password));
        String before=owner.getId();mvc.perform(post("/api/admin/login").session(owner).with(csrf()).contentType("application/json").content(json.writeValueAsString(value(username,"unused")))).andExpect(status().isOk());assertNotEquals(before,owner.getId());
        access.logout(owner);assertNull(operators.current(owner));
    }
    @Test void fiveHourIdleTimeoutAppliesOnlyToVerifiedOperatorSessions() throws Exception {
        assertEquals(18000,owner.getMaxInactiveInterval());
        owner.setMaxInactiveInterval(60);
        mvc.perform(get("/api/admin/me").session(owner)).andExpect(jsonPath("$.data.role").value("OPERATOR"));
        assertEquals(18000,owner.getMaxInactiveInterval());
        mvc.perform(get("/api/admin/operator/links").session(owner)).andExpect(status().isOk());
        assertEquals(18000,owner.getMaxInactiveInterval());
        MockHttpSession unauthenticated=new MockHttpSession();unauthenticated.setMaxInactiveInterval(60);
        assertFalse(operators.login(username,"wrong-password",unauthenticated));assertNull(operators.current(unauthenticated));
        assertEquals(60,unauthenticated.getMaxInactiveInterval());
        operators.save(a,value(username,"Revoked"));owner.setMaxInactiveInterval(60);
        assertNull(operators.current(owner));assertEquals(60,owner.getMaxInactiveInterval());
        mvc.perform(get("/api/admin/operator/links").session(owner)).andExpect(status().isForbidden());
    }
    @Test void ownFactsAreScopedEvenWithForgedFilters() throws Exception {
        mvc.perform(get("/api/admin/operator/analytics/report").session(owner).param("operatorId",String.valueOf(b))).andExpect(status().isOk()).andExpect(jsonPath("$.data.summary.visits").value(1)).andExpect(jsonPath("$.data.summary.views").value(1)).andExpect(jsonPath("$.data.summary.realRevenueMinor").value(500));
        mvc.perform(get("/api/admin/operator/analytics/report").session(owner).param("linkId",String.valueOf(lb))).andExpect(jsonPath("$.data.summary.visits").value(0));
        for(String dimension:Arrays.asList("link","operator","account","platform","campaign","adset","ad","drama"))mvc.perform(get("/api/admin/operator/analytics/groups").session(owner).param("dimension",dimension).param("operatorId",String.valueOf(b))).andExpect(jsonPath("$.data.total").value(1)).andExpect(jsonPath("$.data.items[0].visits").value(1));
        for(String type:Arrays.asList("visits","events","orders","deliveries")){
            String body=mvc.perform(get("/api/admin/operator/analytics/details").session(owner).param("type",type).param("operatorId",String.valueOf(b))).andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(1)).andReturn().getResponse().getContentAsString();
            assertFalse(body.contains(marker+"foreign"));for(String secret:Arrays.asList("private-person","private-url","private-ip","private-ua","private-token","pixel_code","visitor_id"))assertFalse(body.contains(secret),secret);
        }
        String options=mvc.perform(get("/api/admin/operator/analytics/options").session(owner)).andReturn().getResponse().getContentAsString();assertFalse(options.contains(marker+"foreign"));assertFalse(options.contains(marker+"unassigned"));
        mvc.perform(get("/api/admin/operator/links").session(owner).param("operatorId",String.valueOf(b))).andExpect(jsonPath("$.data.total").value(1)).andExpect(jsonPath("$.data.items[0].id").value(la));
    }
    @Test void renewalOrdersNeverEnterOperatorTotalsTrendsGroupsDetailsOrLinkStatistics() throws Exception {
        String visit=jdbc.queryForObject("SELECT id FROM nova_ad_visit WHERE link_id=?",String.class,la);
        String paid=uuid(),pending=uuid(),event=uuid();
        for(String id:Arrays.asList(paid,pending)){
            jdbc.update("INSERT INTO nova_payment_order(id,subject,request_key,product_id,title,kind,price_minor,currency,coins,duration_hours,mode,status,created_at,expires_at,paid_at,charge_type) VALUES (?,?,?,'operator-test','Renewal private','TIME',10000,'USD',0,168,'stripe',?,?,?,?, 'RENEWAL')",id,"renewal-only-"+marker,uuid(),id.equals(paid)?"PAID":"PENDING",day.atTime(1,0),day.atTime(2,0),id.equals(paid)?day.atTime(1,30):null);
            jdbc.update("INSERT INTO nova_ad_order(order_id,visit_id,created_at) VALUES (?,?,?)",id,visit,day.atTime(1,0));
        }
        jdbc.update("INSERT INTO nova_ad_event(id,dedupe_key,event_name,visit_id,link_id,subject,order_id,value_minor,currency,mode,created_at) VALUES (?,?,'Purchase',?,?,?,?,10000,'USD','stripe',?)",event,uuid(),visit,la,"renewal-only-"+marker,paid,day.atTime(1,30));
        long pixel=jdbc.queryForObject("SELECT id FROM nova_ad_pixel WHERE product_id=? LIMIT 1",Long.class,product);
        jdbc.update("INSERT INTO nova_ad_delivery(event_id,pixel_id,status,next_attempt,updated_at) VALUES (?,?,'SENT',?,?)",event,pixel,day.atTime(1,30),day.atTime(1,30));
        String from=day.minusDays(1).toString(),to=day.toString();
        String body=mvc.perform(get("/api/admin/operator/analytics/report").session(owner).param("from",from).param("to",to).param("initialPaymentsOnly","false"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.summary.orders").value(1)).andExpect(jsonPath("$.data.summary.paidOrders").value(1))
            .andExpect(jsonPath("$.data.summary.paidUsers").value(1)).andExpect(jsonPath("$.data.summary.revenueMinor").value(500))
            .andExpect(jsonPath("$.data.summary.realRevenueMinor").value(500)).andExpect(jsonPath("$.data.summary.renewalSuccess").doesNotExist())
            .andExpect(jsonPath("$.data.delivery[0].total").value(1)).andReturn().getResponse().getContentAsString();
        for(String column:Arrays.asList("submittedRenewalOrders","paidRenewalOrders","paidRenewalUsers")){
            assertFalse(json.readTree(body).at("/data/summary").has(column),column);
            for(com.fasterxml.jackson.databind.JsonNode row:json.readTree(body).at("/data/trend"))
                assertFalse(row.has(column),column);
        }
        long trendRevenue=0,trendOrders=0;
        for(com.fasterxml.jackson.databind.JsonNode row:json.readTree(body).path("data").path("trend")){trendRevenue+=row.path("revenueMinor").asLong();trendOrders+=row.path("orders").asLong();}
        assertEquals(500,trendRevenue);assertEquals(1,trendOrders);
        for(String dimension:Arrays.asList("link","operator","account","platform","campaign","adset","ad","drama"))
            mvc.perform(get("/api/admin/operator/analytics/groups").session(owner).param("from",from).param("to",to).param("dimension",dimension).param("initialPaymentsOnly","false"))
                .andExpect(jsonPath("$.data.items[*].submittedRenewalOrders").doesNotExist())
                .andExpect(jsonPath("$.data.items[*].paidRenewalOrders").doesNotExist())
                .andExpect(jsonPath("$.data.items[*].paidRenewalUsers").doesNotExist())
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.items[0].orders").value(1)).andExpect(jsonPath("$.data.items[0].paidOrders").value(1))
                .andExpect(jsonPath("$.data.items[0].paidUsers").value(1)).andExpect(jsonPath("$.data.items[0].revenueMinor").value(500)).andExpect(jsonPath("$.data.items[0].sent").value(1));
        for(String type:Arrays.asList("orders","events","deliveries")){
            String details=mvc.perform(get("/api/admin/operator/analytics/details").session(owner).param("from",from).param("to",to).param("type",type).param("initialPaymentsOnly","false"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(1)).andReturn().getResponse().getContentAsString();
            assertFalse(details.contains(paid));assertFalse(details.contains(pending));assertFalse(details.contains(event));
        }
        mvc.perform(get("/api/admin/operator/traffic/links").session(owner).param("from",from).param("to",to).param("initialPaymentsOnly","false"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.items[0].orders").value(1)).andExpect(jsonPath("$.data.items[0].paidOrders").value(1)).andExpect(jsonPath("$.data.items[0].revenueMinor").value(500));
        MockHttpSession admin=new MockHttpSession();admin.setAttribute("NOVA_ADMIN_AUTH",true);
        mvc.perform(get("/api/admin/traffic/analytics/report").session(admin).param("from",from).param("to",to).param("operatorId",String.valueOf(a)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.summary.orders").value(2)).andExpect(jsonPath("$.data.summary.paidOrders").value(2))
            .andExpect(jsonPath("$.data.summary.paidUsers").value(2)).andExpect(jsonPath("$.data.summary.revenueMinor").value(10500)).andExpect(jsonPath("$.data.summary.renewalSuccess.length()").value(7))
            .andExpect(jsonPath("$.data.delivery[0].total").value(2));
        mvc.perform(get("/api/admin/traffic/links-page").session(admin).param("from",from).param("to",to).param("q",marker+"own"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.items[0].orders").value(2)).andExpect(jsonPath("$.data.items[0].revenueMinor").value(10500));
        jdbc.update("UPDATE nova_payment_order o JOIN nova_ad_order a ON a.order_id=o.id SET o.status='PENDING',o.paid_at=NULL WHERE a.visit_id=? AND o.charge_type='INITIAL'",visit);
        mvc.perform(get("/api/admin/operator/analytics/report").session(owner).param("from",from).param("to",to))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.summary.orders").value(0)).andExpect(jsonPath("$.data.summary.paidOrders").value(0))
            .andExpect(jsonPath("$.data.summary.paidUsers").value(0)).andExpect(jsonPath("$.data.summary.revenueMinor").value(0));
    }
    @Test void firstChargeRateUsesOnlyAttributedInitialCardPayments() throws Exception {
        jdbc.update("UPDATE nova_payment_order o JOIN nova_ad_order a ON a.order_id=o.id JOIN nova_ad_visit v ON v.id=a.visit_id SET o.mode='stripe' WHERE v.link_id IN (?,?)",la,lb);
        String visit=jdbc.queryForObject("SELECT id FROM nova_ad_visit WHERE link_id=?",String.class,la);
        String declined=uuid(), renewal=uuid(), legacyRenewal=uuid();
        for(String id:Arrays.asList(declined,renewal,legacyRenewal)){
            boolean paid=!id.equals(declined);
            jdbc.update("INSERT INTO nova_payment_order(id,subject,request_key,product_id,title,kind,price_minor,currency,coins,duration_hours,mode,status,created_at,expires_at,paid_at,charge_type) VALUES (?,?,?,'operator-test','Fixture','TIME',500,'USD',0,168,'stripe',?,?,?,?,?)",
                id,marker,uuid(),paid?"PAID":"PENDING",day.atTime(1,0),day.atTime(2,0),paid?day.atTime(1,30):null,id.equals(renewal)?"RENEWAL":"INITIAL");
            jdbc.update("INSERT INTO nova_ad_order(order_id,visit_id,created_at) VALUES (?,?,?)",id,visit,day.atTime(1,0));
        }
        jdbc.update("INSERT INTO nova_payment_failure(dedupe_key,order_id,environment,source,stage,event_type,payment_intent_id,reason,advice,happened_at,created_at) VALUES (?,?,'live','STRIPE','INITIAL','payment_intent.payment_failed','pi_declined','test','test',?,?)",uuid(),declined,day.atTime(1,15),day.atTime(1,15));
        jdbc.update("INSERT INTO nova_stripe_invoice(id,subscription_id,order_id,billing_reason,period_end,created_at) VALUES (?,?,?,'subscription_cycle',?,?)","in_"+uuid(),"sub_"+uuid(),legacyRenewal,day.plusDays(7).atStartOfDay(),day.atTime(1,30));
        String date=day.minusDays(1).toString();
        mvc.perform(get("/api/admin/operator/analytics/report").session(owner).param("from",date).param("to",date).param("linkId",String.valueOf(la)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.summary.firstChargeAttempts").value(2)).andExpect(jsonPath("$.data.summary.firstChargePaid").value(1));
        mvc.perform(get("/api/admin/operator/analytics/report").session(owner).param("from",date).param("to",date).param("linkId",String.valueOf(lb)))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.summary.firstChargeAttempts").value(0)).andExpect(jsonPath("$.data.summary.firstChargePaid").value(0));
    }
    @Test void renewalFailuresAttachedToAnOriginalOrderArePrivateAcrossBothDetailViews() throws Exception {
        String order=jdbc.queryForObject("SELECT o.id FROM nova_payment_order o JOIN nova_ad_order a ON o.id=a.order_id "+
            "JOIN nova_ad_visit v ON v.id=a.visit_id WHERE v.link_id=?",String.class,la);
        jdbc.update("UPDATE nova_payment_order SET kind='TIME',mode='stripe',duration_hours=168 WHERE id=?",order);
        String invoice="in_"+uuid(),intent="pi_"+uuid();
        String insert="INSERT INTO nova_payment_failure(dedupe_key,order_id,environment,source,stage,event_type,"+
            "code,decline_code,reason,advice,invoice_id,payment_intent_id,happened_at,created_at) "+
            "VALUES(?,?,'live','STRIPE',?,?,?,?, 'test','test',?,?,?,?)";
        LocalDateTime now=day.atTime(1,20);
        jdbc.update(insert,uuid(),order,"INITIAL","payment_intent.payment_failed","card_declined","insufficient_funds","","pi_"+uuid(),now,now);
        jdbc.update(insert,uuid(),order,"RENEWAL","invoice.payment_failed","invoice_payment_failed","expired_card",invoice,intent,now.plusMinutes(1),now);
        // A second event for the same collection may carry the invoice or payment intent only.
        jdbc.update(insert,uuid(),order,"INITIAL","charge.failed","expired_card","expired_card",invoice,"",now.plusMinutes(2),now);
        jdbc.update(insert,uuid(),order,"INITIAL","payment_intent.payment_failed","authentication_required","do_not_honor","",intent,now.plusMinutes(3),now);
        String from=day.minusDays(1).toString(),to=day.toString();
        String cycle="in_"+uuid();
        jdbc.update("INSERT INTO nova_stripe_invoice(id,subscription_id,order_id,billing_reason,period_end,created_at) "+
            "VALUES (?,?,?,'subscription_update',?,?)",cycle,"sub_"+uuid(),uuid(),now.plusDays(8),now);
        jdbc.update(insert,uuid(),order,"INITIAL","payment_intent.payment_failed","expired_card","expired_card",cycle,"",now,now);
        // A later charge may arrive before the invoice webhook has identified the renewal.
        jdbc.update(insert,uuid(),order,"INITIAL","charge.failed","card_declined","do_not_honor","","pi_"+uuid(),now.plusDays(7),now.plusDays(7));
        for(String basis:Arrays.asList("created","paid")) {
            mvc.perform(get("/api/admin/operator/analytics/details").session(owner).param("type","orders")
                .param("dateField",basis).param("from",from).param("to",to).param("initialPaymentsOnly","false"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(1))
                .andExpect(jsonPath("$.data.items[0].failure_records").value(1))
                .andExpect(jsonPath("$.data.items[0].failure_code").value("card_declined"))
                .andExpect(jsonPath("$.data.items[0].failure_decline_code").value("insufficient_funds"));
        }
        MockHttpSession admin=new MockHttpSession();admin.setAttribute("NOVA_ADMIN_AUTH",true);
        mvc.perform(get("/api/admin/traffic/analytics/details").session(admin).param("type","orders")
            .param("operatorId",String.valueOf(a)).param("from",from).param("to",to))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.items[0].failure_records").value(6));
    }

    @Test void renewalMetricsAreAdministratorOnlyAndCannotBeRequestedByOperators() throws Exception {
        mvc.perform(get("/api/admin/operator/analytics/report").session(owner))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.summary.firstChargeAttempts").isNumber())
            .andExpect(jsonPath("$.data.summary.firstChargePaid").isNumber()).andExpect(jsonPath("$.data.summary.renewalSuccess").doesNotExist());
        for(String metric:Arrays.asList("renewalSuccess","renewal_count","续订成功率","续费金额","paybackForecast","lifetimeRevenueMinor","checkedLifetimeMinor")){
            mvc.perform(get("/api/admin/operator/analytics/report").session(owner).param("metric",metric)).andExpect(status().isForbidden());
            mvc.perform(get("/api/admin/operator/analytics/groups").session(owner).param("sort",metric)).andExpect(status().isForbidden());
            mvc.perform(get("/api/admin/operator/analytics/details").session(owner).param("fields",metric)).andExpect(status().isForbidden());
        }
        mvc.perform(get("/api/admin/operator/analytics/report").session(owner).param("renewalSuccess","true")).andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/marketing/renewal-insights").session(owner)).andExpect(status().isForbidden());
        MockHttpSession admin=new MockHttpSession();admin.setAttribute("NOVA_ADMIN_AUTH",Boolean.TRUE);
        mvc.perform(get("/api/admin/traffic/analytics/report").session(admin))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.summary.renewalSuccess.length()").value(7));
    }
    @Test void cannotReadOrMutateAdministratorResources() throws Exception {
        for(String route:Arrays.asList("operators","operators/links","traffic/options","traffic/analytics/report","traffic/analytics/options","traffic/analytics/details","traffic/analytics/groups","dramas","users","orders","comments","logs","billing/products","overview"))mvc.perform(get("/api/admin/"+route).session(owner)).andExpect(status().isForbidden());
        mvc.perform(post("/api/admin/operators").session(owner).with(csrf()).contentType("application/json").content(json.writeValueAsString(value(marker+"c","C")))).andExpect(status().isForbidden());
        mvc.perform(put("/api/admin/operators/links/"+lb).session(owner).with(csrf()).contentType("application/json").content("{\"operatorId\":"+a+"}")).andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/operator/links")).andExpect(status().isForbidden());
    }
    @Test void catalogSummaryAndSelectedEpisodesNeverIncludeMediaSources() throws Exception {
        String summary=mvc.perform(get("/api/admin/operator/library?compact=true").session(owner))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertFalse(summary.contains("\"episodes\""));
        assertTrue(summary.contains("\"episodeCount\""));
        assertTrue(summary.contains("\"published\""));
        String path="/api/admin/operator/library/"+libraryDrama+"/episodes";
        String detail=mvc.perform(get(path).session(owner)).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.length()").value(2)).andExpect(jsonPath("$.data[1].number").value(2))
            .andReturn().getResponse().getContentAsString();
        for(String hidden:Arrays.asList("videoUrl","video_url","private-token"))assertFalse((summary+detail).contains(hidden));
        mvc.perform(get(path)).andExpect(status().isForbidden());
    }
    @Test void operatorCanReadLibraryWithoutMediaSourcesOrInternalData() throws Exception {
        String body=mvc.perform(get("/api/admin/operator/library").session(owner))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        com.fasterxml.jackson.databind.JsonNode rows=json.readTree(body).path("data");
        com.fasterxml.jackson.databind.JsonNode found=null;
        for(com.fasterxml.jackson.databind.JsonNode row:rows)if(row.path("id").asInt()==libraryDrama)found=row;
        assertNotNull(found);assertEquals(2,found.path("episodes").size());
        assertEquals(1,found.path("episodes").get(0).path("number").asInt());
        assertEquals("Episode 2",found.path("episodes").get(1).path("title").asText());
        for(String hidden:Arrays.asList("videoUrl","video_url","likeBase","favoriteBase","private-token","password_hash"))assertFalse(body.contains(hidden),hidden);
    }
    @Test void libraryAccessRequiresAnActiveOperatorAndCannotBeForged() throws Exception {
        mvc.perform(get("/api/admin/operator/library")).andExpect(status().isForbidden());
        MockHttpSession forged=new MockHttpSession();forged.setAttribute("NOVA_OPERATOR_ID",a);
        mvc.perform(get("/api/admin/operator/library").session(forged)).andExpect(status().isForbidden());
        operators.save(a,value(username,"Revoked"));
        mvc.perform(get("/api/admin/operator/library").session(owner)).andExpect(status().isForbidden());
    }
    @Test void operatorCanPreviewAnyPaidEpisodeWithoutChargingOrTracking() throws Exception {
        String path="/api/admin/operator/library/"+libraryDrama+"/episodes/2/playback";
        long events=jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_event",Long.class),progress=jdbc.queryForObject("SELECT COUNT(*) FROM nova_progress",Long.class);
        long views=jdbc.queryForObject("SELECT views FROM nova_drama WHERE id=?",Long.class,libraryDrama);
        mvc.perform(get(path).session(owner)).andExpect(status().isOk()).andExpect(jsonPath("$.data.number").value(2)).andExpect(jsonPath("$.data.videoUrl").isNotEmpty());
        assertEquals(events,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_event",Long.class));assertEquals(progress,jdbc.queryForObject("SELECT COUNT(*) FROM nova_progress",Long.class));assertEquals(views,jdbc.queryForObject("SELECT views FROM nova_drama WHERE id=?",Long.class,libraryDrama));
        mvc.perform(get(path)).andExpect(status().isForbidden());
        MockHttpSession forged=new MockHttpSession();forged.setAttribute("NOVA_OPERATOR_ID",a);mvc.perform(get(path).session(forged)).andExpect(status().isForbidden());
        mvc.perform(get(path.replace("/2/","/99999/")).session(owner)).andExpect(status().isNotFound());
        jdbc.update("UPDATE nova_ad_operator SET enabled=FALSE WHERE id=?",a);mvc.perform(get(path).session(owner)).andExpect(status().isForbidden());
    }
    @Test void libraryReadPermissionNeverGrantsWritePermission() throws Exception {
        for(String path:Arrays.asList("/api/admin/dramas","/api/admin/operator/library"))
            mvc.perform(post(path).session(owner).with(csrf()).contentType("application/json").content("{}"))
                .andExpect(path.endsWith("/library")?status().isMethodNotAllowed():status().isForbidden());
        for(String path:Arrays.asList("/api/admin/dramas/"+libraryDrama,"/api/admin/dramas/"+libraryDrama+"/episodes/1")){
            mvc.perform(put(path).session(owner).with(csrf()).contentType("application/json").content("{}"))
                .andExpect(status().isForbidden());
            mvc.perform(delete(path).session(owner).with(csrf())).andExpect(status().isForbidden());
        }
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM nova_episode WHERE drama_id=?",Integer.class,libraryDrama));
        MockHttpSession admin=new MockHttpSession();admin.setAttribute("NOVA_ADMIN_AUTH",true);
        mvc.perform(get("/api/admin/dramas").session(admin)).andExpect(status().isOk());
    }
    @Test void activeOperatorSharesFullWatchReportsWithAdministrator() throws Exception {
        for(int n=1;n<=2;n++){
            String subject=marker+"watch"+n;
            jdbc.update("INSERT INTO nova_user(subject,display_name,email,status,account_kind) VALUES (?,?,?,'ACTIVE','EMAIL')",subject,subject,subject+"@example.test");
            WatchService.Snapshot s=new WatchService.Snapshot();s.sessionId=uuid();s.sequence=1;s.event="CLOSE";s.dramaId=libraryDrama;s.episode=n;s.position=30;s.duration=200;s.watchedSeconds=5;
            s.startedAt=System.currentTimeMillis()-60000;s.occurredAt=s.startedAt+10000;watches.record(subject,s);
        }
        // These viewers have no advertising-link attribution: operators must still see both.
        MockHttpSession admin=new MockHttpSession();admin.setAttribute("NOVA_ADMIN_AUTH",true);
        for(String route:Arrays.asList("report","groups","sessions")){
            String path="/api/admin/watch/"+route;
            String full=mvc.perform(get(path).session(admin).param("dramaId",String.valueOf(libraryDrama))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            String actual=mvc.perform(get(path).session(owner).param("dramaId",String.valueOf(libraryDrama))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
            assertEquals(json.readTree(full).path("data"),json.readTree(actual).path("data"));
        }
        mvc.perform(get("/api/admin/watch/report").session(owner).param("dramaId",String.valueOf(libraryDrama))).andExpect(jsonPath("$.data.summary.sessions").value(2));
        mvc.perform(get("/api/admin/watch/sessions").session(owner).param("dramaId",String.valueOf(libraryDrama))).andExpect(jsonPath("$.data.total").value(2));
    }
    @Test void watchAccessRejectsUnverifiedOrRevokedSessionsAndWriteRequests() throws Exception {
        MockHttpSession forged=new MockHttpSession();forged.setAttribute("NOVA_OPERATOR_ID",a);
        for(String route:Arrays.asList("report","groups","sessions")){
            String path="/api/admin/watch/"+route;
            mvc.perform(get(path)).andExpect(status().isForbidden());
            mvc.perform(get(path).session(forged)).andExpect(status().isForbidden());
            mvc.perform(post(path).session(owner).with(csrf()).contentType("application/json").content("{}")).andExpect(status().isMethodNotAllowed());
        }
        operators.save(a,value(username,"Revoked"));
        for(String route:Arrays.asList("report","groups","sessions"))mvc.perform(get("/api/admin/watch/"+route).session(owner)).andExpect(status().isForbidden());
    }
    @Test void trafficLinksUseSessionOwnerBeforeCountingAndPagination() throws Exception {
        mvc.perform(get("/api/admin/operator/traffic/links").session(owner).param("operatorId",String.valueOf(b)).param("size","1").param("page","9"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(1)).andExpect(jsonPath("$.data.page").value(1)).andExpect(jsonPath("$.data.items[0].id").value(la));
        mvc.perform(get("/api/admin/operator/traffic/links").session(owner).param("q",marker+"foreign"))
            .andExpect(jsonPath("$.data.total").value(0));
        jdbc.update("UPDATE nova_ad_link SET deleted=TRUE WHERE id=?",la);
        mvc.perform(get("/api/admin/operator/traffic/links").session(owner)).andExpect(jsonPath("$.data.total").value(0));
    }
    @Test void trafficOptionsOnlyExposeAssignedGraphAndNeverSecrets() throws Exception {
        jdbc.update("INSERT INTO nova_ad_product(name) VALUES (?)",marker+"foreign-product");
        long other=jdbc.queryForObject("SELECT id FROM nova_ad_product WHERE name=?",Long.class,marker+"foreign-product");
        jdbc.update("UPDATE nova_ad_link SET product_id=? WHERE id IN (?,?)",other,lb,unassigned);
        jdbc.update("INSERT INTO nova_ad_pixel(product_id,name,platform,pixel_code,secret,test_code) VALUES (?,?,'google','G-PRIVATE','hidden-token','private-test')",product,marker+"wrong-platform");
        jdbc.update("INSERT INTO nova_ad_pixel(product_id,name,platform,pixel_code,secret) VALUES (?,?,'facebook','123456','hidden-token')",other,marker+"foreign-pixel");
        String body=mvc.perform(get("/api/admin/operator/traffic/options").session(owner)).andExpect(status().isOk()).andExpect(jsonPath("$.data.products.length()").value(1)).andExpect(jsonPath("$.data.pixels.length()").value(3)).andReturn().getResponse().getContentAsString();
        for(String hidden:Arrays.asList("foreign-product","foreign-pixel","wrong-platform","private-token","hidden-token","private-test","test_code","\"secret\""))assertFalse(body.contains(hidden),hidden);
        long pixel=jdbc.queryForObject("SELECT MIN(id) FROM nova_ad_pixel WHERE product_id=? AND platform='facebook'",Long.class,product);
        jdbc.update("UPDATE nova_ad_link SET pixel_id=? WHERE id=?",pixel,la);
        mvc.perform(get("/api/admin/operator/traffic/options").session(owner)).andExpect(jsonPath("$.data.pixels.length()").value(1)).andExpect(jsonPath("$.data.pixels[0].id").value(pixel));
        operators.assign(la,b);
        mvc.perform(get("/api/admin/operator/traffic/options").session(owner)).andExpect(jsonPath("$.data.products.length()").value(0)).andExpect(jsonPath("$.data.pixels.length()").value(0));
    }
    @Test void trafficEndpointsRejectMissingOrRevokedOperatorSessions() throws Exception {
        for(String route:Arrays.asList("options","links"))mvc.perform(get("/api/admin/operator/traffic/"+route)).andExpect(status().isForbidden());
        operators.save(a,value(username,"Reset"));
        for(String route:Arrays.asList("options","links"))mvc.perform(get("/api/admin/operator/traffic/"+route).session(owner)).andExpect(status().isForbidden());
    }
    Map<String,Object> productValue(String name){Map<String,Object> m=new HashMap<>();m.put("name",name);m.put("enabled",true);m.put("operatorId",b);return m;}
    long ownProduct(long operatorId,String name){operators.saveTrafficResource(operatorId,"products",null,productValue(name));return jdbc.queryForObject("SELECT id FROM nova_ad_product WHERE name=?",Long.class,name);}
    Map<String,Object> pixelValue(long productId,String name){Map<String,Object> m=productValue(name);m.put("productId",productId);m.put("platform","facebook");m.put("pixelCode","1234567");m.put("secret","local-pixel-secret");m.put("testCode","LOCAL_TEST");return m;}
    @Test void testPixelUsesSavedConfigurationAndRequiresOwnership() throws Exception {
        long productId=ownProduct(a,marker+"pixel-test-product");
        Map<String,Object> pixel=pixelValue(productId,marker+"pixel-test");
        pixel.put("platform","tiktok");
        pixel.put("testCode","");
        operators.saveTrafficResource(a,"pixels",null,pixel);
        long id=jdbc.queryForObject("SELECT id FROM nova_ad_pixel WHERE name=?",Long.class,marker+"pixel-test");
        String path="/api/admin/operator/traffic/pixels/"+id+"/test";
        mvc.perform(post(path).session(owner)).andExpect(status().isForbidden());
        mvc.perform(post(path).with(csrf())).andExpect(status().isForbidden());
        String response=mvc.perform(post(path).session(owner).with(csrf()))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("limited"))
            .andReturn().getResponse().getContentAsString();
        assertFalse(response.contains("local-pixel-secret"));
        jdbc.update("UPDATE nova_ad_link SET product_id=? WHERE id=?",productId,lb);
        mvc.perform(post(path).session(owner).with(csrf())).andExpect(status().isForbidden());
    }
    Map<String,Object> linkValue(long productId,long pixelId,String name){
        Map<String,Object> m=productValue(name);Map<String,Object> episode=jdbc.queryForMap("SELECT drama_id,number FROM nova_episode ORDER BY id LIMIT 1");
        m.put("productId",productId);m.put("pixelId",pixelId);m.put("platform","facebook");m.put("dramaId",episode.get("drama_id"));m.put("episode",episode.get("number"));return m;
    }
    @Test void operatorCanManageOwnResourcesWithPinnedOwnershipAndPreservedHistory() throws Exception {
        mvc.perform(post("/api/admin/operator/traffic/products").session(owner).with(csrf()).contentType("application/json").content(json.writeValueAsString(productValue(marker+"new")))).andExpect(status().isOk());
        long p=jdbc.queryForObject("SELECT id FROM nova_ad_product WHERE name=?",Long.class,marker+"new");
        assertEquals(a,jdbc.queryForObject("SELECT operator_id FROM nova_ad_product WHERE id=?",Long.class,p));
        Map<String,Object> px=pixelValue(p,marker+"pixel");
        mvc.perform(post("/api/admin/operator/traffic/pixels").session(owner).with(csrf()).contentType("application/json").content(json.writeValueAsString(px))).andExpect(status().isOk());
        long pixel=jdbc.queryForObject("SELECT id FROM nova_ad_pixel WHERE name=?",Long.class,marker+"pixel");
        assertEquals(a,jdbc.queryForObject("SELECT operator_id FROM nova_ad_pixel WHERE id=?",Long.class,pixel));
        Map<String,Object> l=linkValue(p,pixel,marker+"link");
        mvc.perform(post("/api/admin/operator/traffic/links").session(owner).with(csrf()).contentType("application/json").content(json.writeValueAsString(l))).andExpect(status().isOk());
        long link=jdbc.queryForObject("SELECT id FROM nova_ad_link WHERE name=?",Long.class,marker+"link");
        assertEquals(a,jdbc.queryForObject("SELECT operator_id FROM nova_ad_link WHERE id=?",Long.class,link));
        String options=mvc.perform(get("/api/admin/operator/traffic/options").session(owner)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertTrue(options.contains(marker+"new"));assertTrue(options.contains("LOCAL_TEST"));assertFalse(options.contains("local-pixel-secret"));
        px.put("secret","");px.put("enabled",false);
        mvc.perform(put("/api/admin/operator/traffic/pixels/"+pixel).session(owner).with(csrf()).contentType("application/json").content(json.writeValueAsString(px))).andExpect(status().isOk());
        assertEquals("local-pixel-secret",jdbc.queryForObject("SELECT secret FROM nova_ad_pixel WHERE id=?",String.class,pixel));
        Map<String,Object> renamed=productValue(marker+"renamed");renamed.put("enabled",false);
        mvc.perform(put("/api/admin/operator/traffic/products/"+p).session(owner).with(csrf()).contentType("application/json").content(json.writeValueAsString(renamed))).andExpect(status().isOk());
        l.put("enabled",false);l.put("operatorId",b);
        mvc.perform(put("/api/admin/operator/traffic/links/"+link).session(owner).with(csrf()).contentType("application/json").content(json.writeValueAsString(l))).andExpect(status().isOk());
        assertEquals(a,jdbc.queryForObject("SELECT operator_id FROM nova_ad_link WHERE id=?",Long.class,link));
        mvc.perform(delete("/api/admin/operator/traffic/pixels/"+pixel).session(owner).with(csrf())).andExpect(status().isBadRequest());
        mvc.perform(delete("/api/admin/operator/traffic/products/"+p).session(owner).with(csrf())).andExpect(status().isBadRequest());
        String visit=uuid();jdbc.update("INSERT INTO nova_ad_visit(id,visitor_id,link_id,params,source_url,ip,ua,created_at) VALUES (?,?,?,'{}','','','',?)",visit,uuid(),link,day.atStartOfDay());
        mvc.perform(delete("/api/admin/operator/traffic/links/"+link).session(owner).with(csrf())).andExpect(status().isOk());
        assertTrue(jdbc.queryForObject("SELECT deleted FROM nova_ad_link WHERE id=?",Boolean.class,link));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_visit WHERE id=?",Integer.class,visit));
        mvc.perform(delete("/api/admin/operator/traffic/pixels/"+pixel).session(owner).with(csrf())).andExpect(status().isOk());
        mvc.perform(delete("/api/admin/operator/traffic/products/"+p).session(owner).with(csrf())).andExpect(status().isOk());
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_product WHERE id=?",Integer.class,p));
    }
    @Test void operatorCannotMutateForeignOrSharedResourcesOrAttachForeignConfiguration() throws Exception {
        long foreignProduct=ownProduct(b,marker+"other-product");Map<String,Object> px=pixelValue(foreignProduct,marker+"other-pixel");operators.saveTrafficResource(b,"pixels",null,px);
        long foreignPixel=jdbc.queryForObject("SELECT id FROM nova_ad_pixel WHERE name=?",Long.class,marker+"other-pixel");
        for(String resource:Arrays.asList("links","products","pixels")){
            long id="links".equals(resource)?lb:"products".equals(resource)?foreignProduct:foreignPixel;
            mvc.perform(put("/api/admin/operator/traffic/"+resource+"/"+id).session(owner).with(csrf()).contentType("application/json").content("{}")).andExpect(status().isForbidden());
            mvc.perform(delete("/api/admin/operator/traffic/"+resource+"/"+id).session(owner).with(csrf())).andExpect(status().isForbidden());
        }
        mvc.perform(put("/api/admin/operator/traffic/products/"+product).session(owner).with(csrf()).contentType("application/json").content(json.writeValueAsString(productValue("hijack")))).andExpect(status().isForbidden());
        mvc.perform(post("/api/admin/operator/traffic/pixels").session(owner).with(csrf()).contentType("application/json").content(json.writeValueAsString(pixelValue(product,"inject")))).andExpect(status().isForbidden());
        mvc.perform(post("/api/admin/operator/traffic/links").session(owner).with(csrf()).contentType("application/json").content(json.writeValueAsString(linkValue(foreignProduct,foreignPixel,"foreign-config")))).andExpect(status().isForbidden());
        Map<String,Object> shared=linkValue(product,foreignPixel,"foreign-pixel");
        mvc.perform(put("/api/admin/operator/traffic/links/"+la).session(owner).with(csrf()).contentType("application/json").content(json.writeValueAsString(shared))).andExpect(status().isForbidden());
        String options=mvc.perform(get("/api/admin/operator/traffic/options").session(owner)).andReturn().getResponse().getContentAsString();assertFalse(options.contains("other-product"));assertFalse(options.contains("other-pixel"));
    }
    @Test void ownConfigurationBecomesReadOnlyWhenAdministratorSharesIt() throws Exception {
        long p=ownProduct(a,marker+"shared-owned");Map<String,Object> px=pixelValue(p,marker+"shared-pixel");operators.saveTrafficResource(a,"pixels",null,px);
        long pixel=jdbc.queryForObject("SELECT id FROM nova_ad_pixel WHERE name=?",Long.class,marker+"shared-pixel");
        jdbc.update("UPDATE nova_ad_link SET product_id=? WHERE id=?",p,lb);
        for(String resource:Arrays.asList("products","pixels")){
            long id="products".equals(resource)?p:pixel;
            mvc.perform(put("/api/admin/operator/traffic/"+resource+"/"+id).session(owner).with(csrf()).contentType("application/json").content(json.writeValueAsString("products".equals(resource)?productValue("changed"):px))).andExpect(status().isForbidden());
            mvc.perform(delete("/api/admin/operator/traffic/"+resource+"/"+id).session(owner).with(csrf())).andExpect(status().isForbidden());
        }
        Map<?,?> options=operators.trafficOptions(a);@SuppressWarnings("unchecked") List<Map<String,Object>> products=(List<Map<String,Object>>)options.get("products");
        Map<String,Object> own=products.stream().filter(r->((Number)r.get("id")).longValue()==p).findFirst().get();assertEquals(0,((Number)own.get("canManage")).intValue());
    }
    @Test void managementRequiresValidSessionAndCsrf() throws Exception {
        for(String resource:Arrays.asList("links","products","pixels")){
            mvc.perform(post("/api/admin/operator/traffic/"+resource).session(owner).contentType("application/json").content("{}")).andExpect(status().isForbidden());
            mvc.perform(post("/api/admin/operator/traffic/"+resource).with(csrf()).contentType("application/json").content("{}")).andExpect(status().isForbidden());
            mvc.perform(delete("/api/admin/operator/traffic/"+resource+"/1").session(owner)).andExpect(status().isForbidden());
        }
        operators.save(a,value(username,"Reset"));
        mvc.perform(post("/api/admin/operator/traffic/products").session(owner).with(csrf()).contentType("application/json").content(json.writeValueAsString(productValue("revoked")))).andExpect(status().isForbidden());
    }
    @Test void disableAndPasswordResetRevokeExistingSessions() {
        Map<String,Object> v=value(username,"Renamed");v.put("enabled",false);operators.save(a,v);assertNull(operators.current(owner));assertFalse(operators.login(username,password,new MockHttpSession()));
        v.put("enabled",true);operators.save(a,v);assertTrue(operators.login(username,password,owner));
        v.put("password","new-test-password");operators.save(a,v);assertNull(operators.current(owner));assertFalse(operators.login(username,password,new MockHttpSession()));assertTrue(operators.login(username,"new-test-password",new MockHttpSession()));
    }
    @Test void lockoutAndResetArePersistent(){
        for(int i=0;i<5;i++)assertFalse(operators.login(username,"bad-password",new MockHttpSession()));
        assertFalse(operators.login(username,password,new MockHttpSession()));
        operators.save(a,value(username,"Reset"));assertTrue(operators.login(username,password,new MockHttpSession()));
    }
    @Test void staleAssignmentCannotOverwriteNewOwnerAndPausedLinksRemainCounted() throws Exception {
        MockHttpSession admin=new MockHttpSession();admin.setAttribute("NOVA_ADMIN_AUTH",true);
        jdbc.update("UPDATE nova_ad_link SET enabled=FALSE WHERE id=?",la);
        String path="/api/admin/operators/links/"+la;
        String assignment="{\"operatorId\":"+b+",\"expectedOperatorId\":"+a+"}";
        mvc.perform(put(path).session(admin).with(csrf()).contentType("application/json").content(assignment)).andExpect(status().isOk());
        mvc.perform(get("/api/admin/operators").session(admin).param("q",marker+"b")).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.items[0].linkCount").value(2)).andExpect(jsonPath("$.data.items[0].activeLinkCount").value(1));
        mvc.perform(get("/api/admin/operators").session(admin).param("q",marker+"a"))
            .andExpect(jsonPath("$.data.items[0].linkCount").value(0));
        mvc.perform(put(path).session(admin).with(csrf()).contentType("application/json")
            .content("{\"operatorId\":null,\"expectedOperatorId\":"+a+"}")).andExpect(status().isConflict());
        assertEquals(b,jdbc.queryForObject("SELECT operator_id FROM nova_ad_link WHERE id=?",Long.class,la));
        mvc.perform(put(path).session(admin).with(csrf()).contentType("application/json")
            .content("{\"operatorId\":"+a+"}")).andExpect(status().isBadRequest());
        mvc.perform(put(path).session(admin).with(csrf()).contentType("application/json")
            .content("{\"operatorId\":"+a+",\"expectedOperatorId\":"+b+"}")).andExpect(status().isOk());
        assertEquals(a,jdbc.queryForObject("SELECT operator_id FROM nova_ad_link WHERE id=?",Long.class,la));
    }
    @Test void administratorCanAssignAndRevokeWithoutNameBasedAccess() throws Exception {
        MockHttpSession admin=new MockHttpSession();admin.setAttribute("NOVA_ADMIN_AUTH",true);
        mvc.perform(get("/api/admin/operators").session(admin).param("q",marker).param("size","1").param("page","2")).andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(2)).andExpect(jsonPath("$.data.items.length()").value(1));
        mvc.perform(put("/api/admin/operators/links/"+unassigned).session(admin).contentType("application/json").content("{\"operatorId\":"+a+"}")).andExpect(status().isForbidden());
        mvc.perform(put("/api/admin/operators/links/"+unassigned).session(admin).with(csrf()).contentType("application/json").content("{\"operatorId\":"+a+",\"expectedOperatorId\":null}")).andExpect(status().isOk());
        mvc.perform(get("/api/admin/operator/analytics/report").session(owner)).andExpect(jsonPath("$.data.summary.visits").value(2));
        operators.assign(la,b);mvc.perform(get("/api/admin/operator/links").session(owner)).andExpect(jsonPath("$.data.items[0].id").value(unassigned));
        operators.assign(unassigned,null);mvc.perform(get("/api/admin/operator/analytics/report").session(owner)).andExpect(jsonPath("$.data.summary.visits").value(0));
        String body=mvc.perform(get("/api/admin/operators").session(admin)).andReturn().getResponse().getContentAsString();assertFalse(body.contains("password"));
    }
}
