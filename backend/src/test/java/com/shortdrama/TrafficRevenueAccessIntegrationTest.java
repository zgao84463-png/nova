package com.shortdrama;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDateTime;
import java.util.Arrays;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;
import static com.shortdrama.utils.TrafficValues.uuid;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties={"app.job-recovery-enabled=false","app.google-client-id=","app.google-client-secret=",
    "app.logs.enabled=false","app.logs.archive-enabled=false","app.traffic.queue-enabled=false","app.traffic.delivery-enabled=false"})
@AutoConfigureMockMvc @Transactional
class TrafficRevenueAccessIntegrationTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;

    private final MockHttpSession admin=new MockHttpSession(), operator=new MockHttpSession();
    private MockHttpSession staff;
    private final LocalDateTime at=LocalDateTime.of(2024,5,14,12,0);
    private final String visit=uuid(), subject=uuid();
    private String purchase, update;
    private long link;

    @BeforeEach void setup() {
        admin.setAttribute("NOVA_ADMIN_AUTH",true);
        staff=TestStaffFixture.committedSession(jdbc,"traffic.view","traffic.groups","traffic.details","traffic.export","quality.view");
        jdbc.update("INSERT INTO nova_ad_operator(username,name,password_hash,created_at) VALUES (?,?,'',?)",uuid(),subject,at);
        long owner=jdbc.queryForObject("SELECT LAST_INSERT_ID()",Long.class);
        operator.setAttribute("NOVA_OPERATOR_ID",owner);
        operator.setAttribute("NOVA_OPERATOR_VERSION",1L);
        jdbc.update("INSERT INTO nova_ad_link(traffic_id,name,platform,operator_id,product_id,drama_id,created_at) "+
            "VALUES (?,?,'facebook',?,1,1,?)",uuid(),subject,owner,at);
        link=jdbc.queryForObject("SELECT LAST_INSERT_ID()",Long.class);
        jdbc.update("INSERT INTO nova_ad_visit(id,visitor_id,link_id,params,source_url,ip,ua,created_at) "+
            "VALUES (?,?,?,'{}','','','',?)",visit,uuid(),link,at);
        purchase=order("INITIAL",320,"XTS",true);
        update=order("INITIAL",710,"XTS",true);
        jdbc.update("INSERT INTO nova_stripe_invoice(id,subscription_id,order_id,billing_reason,period_end,created_at) "+
            "VALUES (?,?,?,'subscription_update',?,?)","in_"+uuid(),"sub_"+uuid(),update,at.plusDays(7),at);
        order("RENEWAL",990,"XTS",true);
        order("RENEWAL",900,"XZZ",true);
        for(String id:Arrays.asList(purchase,order("INITIAL",420,"XTS",false))) {
            String invoice="in_"+uuid(), intent="pi_"+uuid();
            for(String stage:Arrays.asList("RENEWAL","INITIAL")) {
                jdbc.update("INSERT INTO nova_payment_failure(dedupe_key,order_id,environment,source,stage,event_type,"+
                    "code,reason,advice,invoice_id,payment_intent_id,happened_at,created_at) "+
                    "VALUES (?,?,'live','STRIPE',?,'charge.failed','expired_card','fixture','',?,?,?,?)",
                    uuid(),id,stage,invoice,intent,at,at);
            }
        }
        String organic=order("INITIAL",41,"XTS",true);
        jdbc.update("DELETE FROM nova_ad_order WHERE order_id=?",organic);
    }

    private String order(String type, int amount, String currency, boolean paid) {
        String id=uuid();
        jdbc.update("INSERT INTO nova_payment_order(id,subject,request_key,product_id,title,kind,price_minor,currency,"+
            "coins,duration_hours,mode,status,created_at,expires_at,paid_at,charge_type) "+
            "VALUES (?,?,?,'fixture','pass','TIME',?,?,0,168,'stripe',?,?,?,?,?)",
            id,subject,uuid(),amount,currency,paid?"PAID":"PENDING",at,at.plusHours(1),paid?at.plusMinutes(1):null,type);
        jdbc.update("INSERT INTO nova_ad_order(order_id,visit_id,created_at) VALUES (?,?,?)",id,visit,at);
        return id;
    }

    private void event(String name,String order) {
        String event=uuid();
        jdbc.update("INSERT INTO nova_ad_event(id,dedupe_key,event_name,visit_id,link_id,order_id,mode,created_at) "+
            "VALUES (?,?,?,?,?,?,'live',?)",event,uuid(),name,visit,link,order,at);
        jdbc.update("INSERT INTO nova_ad_delivery(event_id,pixel_id,status,next_attempt,updated_at) VALUES (?,1,'SENT',?,?)",event,at,at);
    }

    private MockHttpServletRequestBuilder request(MockHttpSession viewer, String path) {
        return get("/api/admin/"+path).session(viewer).param("linkId",String.valueOf(link))
            .param("from","2024-05-14").param("to","2024-05-14").param("currency","XTS")
            .param("initialPaymentsOnly","false").param("admin","true");
    }

    private JsonNode data(MockHttpServletRequestBuilder request) throws Exception {
        return json.readTree(mvc.perform(request).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray()).path("data");
    }

    @Test void onlyAdminSeesRenewalsAndStaffKeepSitewideFirstCharges() throws Exception {
        String legacy=order("INITIAL",337,"XTS",true);
        jdbc.update("UPDATE nova_payment_order SET mode='paypal',paid_at=DATE_ADD(paid_at,INTERVAL 1 SECOND) WHERE id=?",legacy);
        event("Purchase",purchase);
        event("Purchase",update);
        JsonNode full=data(request(admin,"traffic/analytics/report"));
        assertEquals(2357,full.at("/summary/revenueMinor").asInt());
        assertEquals(2,full.at("/summary/paidRenewalOrders").asInt());
        assertEquals(2,full.at("/delivery/0/total").asInt());
        assertTrue(data(request(admin,"traffic/analytics/options")).path("currencies").toString().contains("XZZ"));

        for(MockHttpSession viewer:Arrays.asList(staff,operator)) {
            String prefix=viewer==staff?"traffic/analytics/":"operator/analytics/";
            JsonNode report=data(request(viewer,prefix+"report"));
            JsonNode groups=data(request(viewer,prefix+"groups"));
            assertFalse(report.toString().toLowerCase(java.util.Locale.ROOT).contains("renewal"));
            assertFalse(report.path("summary").has("paybackForecast"));
            assertEquals(viewer==staff?2:1,report.at("/summary/firstChargeAttempts").asInt());
            assertEquals(viewer==staff?2:1,report.at("/summary/firstChargePaid").asInt());
            assertEquals(1,report.at("/delivery/0/total").asInt());
            assertEquals(1,groups.at("/items/0/sent").asInt());
            for(JsonNode row:Arrays.asList(report.path("summary"),report.at("/trend/0"),groups.at("/items/0"))) {
                assertEquals(1,row.path("orders").asInt());
                assertEquals(1,row.path("paidOrders").asInt());
                assertEquals(320,row.path("revenueMinor").asInt());
                assertFalse(row.has("paidRenewalOrders"));
            }
            for(String type:Arrays.asList("orders","events","deliveries")) {
                JsonNode page=data(request(viewer,prefix+"details").param("type",type));
                assertEquals(1,page.path("total").asInt(),type);
                assertFalse(page.toString().contains(update));
                if("orders".equals(type)) {
                    assertEquals(purchase,page.at("/items/0/id").asText());
                    assertEquals(0,page.at("/items/0/failure_records").asInt(-1));
                    assertFalse(page.toString().contains("expired_card"));
                }
            }
            String currencies=data(request(viewer,prefix+"options")).path("currencies").toString();
            assertTrue(currencies.contains("XTS"));
            assertFalse(currencies.contains("XZZ"));
        }
        JsonNode links=data(request(operator,"operator/traffic/links"));
        assertEquals(1,links.at("/items/0/orders").asInt());
        assertEquals(320,links.at("/items/0/revenueMinor").asInt());
    }

    @Test void laterCollectionDiagnosticsArePrivateForCoinSubscriptionsToo() throws Exception {
        jdbc.update("UPDATE nova_payment_order SET kind='COINS',checkout_type='SUBSCRIPTION' WHERE id=?",purchase);
        jdbc.update("INSERT INTO nova_payment_failure(dedupe_key,order_id,environment,source,stage,event_type,"+
            "code,reason,advice,happened_at,created_at) VALUES (?,?,'live','BACKEND','STRIPE_API','POST',"+
            "'card_declined','collection failed','',?,?)",uuid(),purchase,at.plusMinutes(2),at.plusMinutes(2));
        assertTrue(data(request(admin,"traffic/analytics/details").param("type","orders")
            .param("id",purchase)).at("/items/0/failure_records").asInt()>0);
        for(MockHttpSession viewer:Arrays.asList(staff,operator)) {
            String prefix=viewer==staff?"traffic/analytics/":"operator/analytics/";
            JsonNode page=data(request(viewer,prefix+"details").param("type","orders").param("id",purchase));
            assertEquals(0,page.at("/items/0/failure_records").asInt(-1));
        }
    }

    @Test void directRequestsCannotRecoverRenewalDataOrChangePlaybackTotals() throws Exception {
        for(String endpoint:Arrays.asList("report","groups","details","options"))
            mvc.perform(request(staff,"traffic/analytics/"+endpoint).param("fields","paidRenewalOrders"))
                .andExpect(status().isForbidden());
        for(String endpoint:Arrays.asList("traffic/links","traffic/links-page","traffic/logs","search/links"))
            mvc.perform(request(staff,endpoint)).andExpect(status().isForbidden());
        for(String dateField:Arrays.asList("paid","created")) {
            JsonNode page=data(request(staff,"traffic/analytics/details").param("type","orders")
                .param("id",update).param("dateField",dateField));
            assertEquals(0,page.path("total").asInt(-1));
        }

        jdbc.update("INSERT INTO nova_playback_quality(visit_id,created_at,link_id,drama_id,operator_name,channel,device,country) "+
            "VALUES (?,UTC_TIMESTAMP()-INTERVAL 2 MINUTE,?,1,'fixture','test','Android','US')",visit,link);
        event("InitiateCheckout",update);
        String funnel="playback-quality/funnel";
        assertEquals(1,data(request(admin,funnel).param("link",String.valueOf(link))).at("/total/checkouts").asInt());
        JsonNode restricted=data(request(staff,funnel).param("link",String.valueOf(link)));
        assertEquals(1,restricted.at("/total/visits").asInt());
        assertEquals(0,restricted.at("/total/checkouts").asInt(-1));
        event("InitiateCheckout",purchase);
        assertEquals(1,data(request(staff,funnel).param("link",String.valueOf(link))).at("/total/checkouts").asInt());
    }
}
