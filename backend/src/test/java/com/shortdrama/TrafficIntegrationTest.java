package com.shortdrama;
import com.shortdrama.utils.TrafficValues;

import com.shortdrama.service.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.*;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 真实 MySQL 事务测试：归因触点、OAuth 会话、财务快照、拒绝追踪和像素隔离；不调用任何广告平台。 */
@SpringBootTest(properties={"app.job-recovery-enabled=false","app.google-client-id=","app.google-client-secret=","app.billing.mode=mock","app.billing.mock-conversions-enabled=false","app.traffic.queue-enabled=false","app.traffic.delivery-enabled=false"})
@AutoConfigureMockMvc
@Transactional
class TrafficIntegrationTest {
    @Autowired TrafficService traffic;@Autowired BillingService billing;@Autowired JdbcTemplate jdbc;@Autowired MockMvc mvc;@Autowired ObjectMapper json;@Autowired ConversionWorker worker;
    @Autowired AdminCatalogService catalogFixture;
    @Autowired PlaybackQualityService quality;
    @Test void funnelJoinsCurrentVisitsToLegacyEventCollation() {
        Map<String,Object> link=link(product());
        String visit=TrafficValues.uuid();
        quality.start(visit,link,"Android","US");
        jdbc.update("UPDATE nova_playback_quality SET created_at=UTC_TIMESTAMP()-INTERVAL 2 MINUTE WHERE visit_id=?",visit);
        // Shadows the test table on this transaction's connection only. Keep the order-id
        // collation aligned with the local order table and vary only the legacy event columns.
        jdbc.execute("CREATE TEMPORARY TABLE nova_ad_event ("+
            "visit_id CHAR(32) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci,link_id BIGINT,mode VARCHAR(12),"+
            "event_name VARCHAR(32),content_id VARCHAR(100) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci,"+
            "order_id CHAR(32), KEY ix_visit(visit_id,link_id)) ENGINE=InnoDB");
        try {
            jdbc.update("INSERT INTO nova_ad_event(visit_id,link_id,mode,event_name,content_id) "+
                "VALUES (?,?,'live','ViewContent',?)",visit,link.get("id"),link.get("drama_id")+":2");
            Map<String,Object> report=quality.funnel(Collections.singletonMap("link",link.get("id").toString()),RevenueAccess.ADMIN);
            Map<?,?> totals=(Map<?,?>)report.get("total");
            assertEquals(1L,totals.get("visits"));
            assertEquals(1L,totals.get("episode2"));
            assertEquals(0L,totals.get("paid"));
            for (String invalid:Arrays.asList("0"+link.get("id"),"01x","99999999999999999999999")) {
                Map<?,?> none=(Map<?,?>)quality.funnel(Collections.singletonMap("link",invalid),RevenueAccess.ADMIN).get("total");
                assertEquals(0L,none.get("visits"));
            }
        } finally {
            jdbc.execute("DROP TEMPORARY TABLE nova_ad_event");
        }
    }
    @Test void visitFunnelCountsEachLandingOnceAndExcludesSimulatedAndRenewalPayments() throws Exception {
        Map<String,Object> link=link(product());
        String visit=TrafficValues.uuid(),other=TrafficValues.uuid();
        String order=billing.createOrder("funnel-"+visit,"coins-500",UUID.randomUUID().toString()).get("id").toString();
        quality.start(visit,link,"Android FBAV/1","US");
        quality.start(other,link,"iPhone","US");
        jdbc.update("UPDATE nova_playback_quality SET created_at=UTC_TIMESTAMP()-INTERVAL 2 MINUTE WHERE link_id=?",link.get("id"));
        jdbc.update("UPDATE nova_playback_quality SET playing_ms=3000,frame_ms=5100 WHERE visit_id=?",visit);
        for(String event:Arrays.asList("ViewContent","ViewContent","PaywallView","InitiateCheckout","Purchase")){
            jdbc.update("INSERT INTO nova_ad_event(id,dedupe_key,event_name,visit_id,link_id,order_id,mode,content_id,created_at) "+
              "VALUES (?,?,?,?,?,?,'live',?,UTC_TIMESTAMP(3))",TrafficValues.uuid(),TrafficValues.uuid(),event,visit,
              link.get("id"),order,link.get("drama_id")+":2");
        }
        String url="/api/admin/playback-quality/funnel";
        mvc.perform(get(url)).andExpect(status().isForbidden());
        MockHttpSession admin=new MockHttpSession();
        admin.setAttribute("NOVA_ADMIN_AUTH",true);
        jdbc.update("UPDATE nova_payment_order SET status='PAID',paid_at=UTC_TIMESTAMP(3),mode='mock' WHERE id=?",order);
        mvc.perform(get(url).session(admin).param("link",link.get("id").toString()))
           .andExpect(jsonPath("$.data.total.visits").value(2)).andExpect(jsonPath("$.data.total.episode2").value(1))
           .andExpect(jsonPath("$.data.total.paid").value(0));
        jdbc.update("UPDATE nova_payment_order SET mode='stripe',charge_type='RENEWAL' WHERE id=?",order);
        mvc.perform(get(url).session(admin).param("drama",link.get("drama_id").toString())).andExpect(jsonPath("$.data.total.paid").value(0));
        jdbc.update("UPDATE nova_payment_order SET charge_type='INITIAL' WHERE id=?",order);
        mvc.perform(get(url).session(admin).param("link",link.get("id").toString()).param("device","Android"))
          .andExpect(jsonPath("$.data.total.visits").value(1)).andExpect(jsonPath("$.data.total.episode3").value(0))
          .andExpect(jsonPath("$.data.groups[0].bucket").value(2)).andExpect(jsonPath("$.data.total.paywalls").value(1))
          .andExpect(jsonPath("$.data.total.checkouts").value(1)).andExpect(jsonPath("$.data.total.paid").value(1));
    }
    @Test void qualitySamplesAreOwnedDeduplicatedAndScoped() throws Exception {
        Map<String,Object> l=link(product());
        req.removeHeader("User-Agent");
        req.addHeader("User-Agent","Android FBAV/123");
        String id=(String)traffic.visit(req,res,map("trafficId",l.get("traffic_id"),"quality",true,
            "landingDrama",l.get("drama_id"))).get("visitId");
        assertEquals(1,jdbc.update("UPDATE nova_playback_quality SET created_at=UTC_TIMESTAMP()-INTERVAL 2 MINUTE WHERE visit_id=?",id));
        MockHttpSession admin=new MockHttpSession();
        admin.setAttribute("NOVA_ADMIN_AUTH",true);
        String url="/api/admin/playback-quality";
        mvc.perform(get(url)).andExpect(status().isForbidden());
        mvc.perform(get(url+"/alerts")).andExpect(status().isForbidden());
        String body=json.writeValueAsString(map("visitId",id,"dramaId",l.get("drama_id"),"episode",1,
            "elapsedMs",12000,"outcome","QUALITY","stages",map("PLAYING",1000,"FRAME",1300,"BLOCKED",800,
            "STALL",2000,"OBSERVED",11000,"CACHE_HIT",850)));
        MockHttpSession wrong=new MockHttpSession();
        wrong.setAttribute(TrafficService.COOKIE,TrafficValues.uuid());
        mvc.perform(post("/api/traffic/playback-startup").with(csrf()).session(wrong)
            .contentType("application/json").content(body)).andExpect(status().isOk());
        assertNull(jdbc.queryForObject("SELECT playing_ms FROM nova_playback_quality WHERE visit_id=?",Integer.class,id));
        for(int i=0;i<2;i++) mvc.perform(post("/api/traffic/playback-startup").with(csrf()).session((MockHttpSession)req.getSession())
            .contentType("application/json").content(body)).andExpect(status().isOk());
        mvc.perform(get(url).session(admin).param("link",l.get("id").toString()).param("group","device"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.total.visits").value(1))
            .andExpect(jsonPath("$.data.total.plays").value(1)).andExpect(jsonPath("$.data.total.stalled").value(1))
            .andExpect(jsonPath("$.data.total.observed").value(1)).andExpect(jsonPath("$.data.total.blocked").value(1))
            .andExpect(jsonPath("$.data.total.hits").value(1)).andExpect(jsonPath("$.data.total.p90").value(1300))
            .andExpect(jsonPath("$.data.groups[0].label").value("Android"));
        mvc.perform(get(url).session(admin).param("device","unknown_device")).andExpect(jsonPath("$.data.total.visits").value(0));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_event WHERE visit_id=?",Integer.class,id));
    }

    @Test void deliveryHealthIsAdminOnlyAndAggregated() throws Exception {
        String path="/api/admin/traffic/delivery-health";
        mvc.perform(get(path)).andExpect(status().isForbidden());
        MockHttpSession admin=new MockHttpSession();
        admin.setAttribute("NOVA_ADMIN_AUTH",true);
        mvc.perform(get(path).session(admin)).andExpect(status().isOk())
           .andExpect(jsonPath("$.data.queued").isNumber())
           .andExpect(jsonPath("$.data.groups").isArray())
           .andExpect(jsonPath("$.data.groups[*].event_id").doesNotExist());
    }
    @Test void qualityAlertsRequireEnoughSamplesAndRepeatThenClear() {
        PlaybackQualityService service=new com.shortdrama.service.impl.PlaybackQualityServiceImpl(jdbc);
        Map<String,Object> l=link(product());
        for(int i=0;i<29;i++) service.start(TrafficValues.uuid(),l,"iPhone","US");
        jdbc.update("UPDATE nova_playback_quality SET created_at=UTC_TIMESTAMP()-INTERVAL 2 MINUTE WHERE link_id=?",l.get("id"));
        service.check();service.check();
        assertTrue(((Map<?,?>)service.alerts().get("active")).isEmpty());
        service.start(TrafficValues.uuid(),l,"iPhone","US");
        jdbc.update("UPDATE nova_playback_quality SET created_at=UTC_TIMESTAMP()-INTERVAL 2 MINUTE WHERE link_id=?",l.get("id"));
        service.check();
        assertTrue(((Map<?,?>)service.alerts().get("active")).isEmpty());
        service.check();
        assertEquals(2,((Map<?,?>)service.alerts().get("active")).size());
        jdbc.update("UPDATE nova_playback_quality SET playing_ms=1000 WHERE link_id=?",l.get("id"));
        service.check();
        assertTrue(((Map<?,?>)service.alerts().get("active")).isEmpty());
    }
    @SpyBean SystemLogService logs;
    private MockHttpServletRequest req;private MockHttpServletResponse res;
    private Map<String,Object> map(Object... args){Map<String,Object> m=new LinkedHashMap<>();for(int i=0;i<args.length;i+=2)m.put(args[i].toString(),args[i+1]);return m;}
    @BeforeEach void context(TestInfo info){req=new MockHttpServletRequest();req.addHeader("User-Agent","Attribution integration test");res=new MockHttpServletResponse();RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(req,res));if(!info.getTestMethod().get().getName().startsWith("concurrentFirstActions")){
        TestCatalogFixture.create(catalogFixture,jdbc,"traffic-fixture-"+UUID.randomUUID(),"Traffic fixture");
        jdbc.update("UPDATE nova_billing_product SET enabled=TRUE,deleted=FALSE WHERE id='coins-500'");
    }}
    @AfterEach void clear(){RequestContextHolder.resetRequestAttributes();}
    private long product(){String name="test-"+UUID.randomUUID();traffic.saveProduct(null,map("name",name,"enabled",true));return jdbc.queryForObject("SELECT id FROM nova_ad_product WHERE name=?",Long.class,name);}
    private Map<String,Object> link(long product){String name="link-"+UUID.randomUUID();int drama=jdbc.queryForObject("SELECT drama_id FROM nova_episode ORDER BY drama_id,number LIMIT 1",Integer.class);int episode=jdbc.queryForObject("SELECT MIN(number) FROM nova_episode WHERE drama_id=?",Integer.class,drama);traffic.saveLink(null,map("name",name,"platform","facebook","productId",product,"dramaId",drama,"episode",episode,"enabled",true));return jdbc.queryForMap("SELECT * FROM nova_ad_link WHERE name=?",name);}
    private String visit(Map<String,Object> link){traffic.visit(req,res,map("consent",true,"trafficId",link.get("traffic_id"),"params",map("campaign_id","campaign-1","ad_id","ad-2","fbclid","click-test")));return jdbc.queryForObject("SELECT last_visit FROM nova_ad_visitor WHERE id=?",String.class,traffic.visitor(req));}
    private String subject(){return "traffic-test-"+UUID.randomUUID();}
    @Test void createReturnsReadyLinkAndRepeatedRequestCannotOverwriteOrReviveIt() throws Exception {
        long product=product();
        Map<String,Object> sample=link(product);
        String name="retry-"+UUID.randomUUID();
        Map<String,Object> input=map("name",name,"platform","facebook","productId",product,
            "dramaId",sample.get("drama_id"),"episode",sample.get("episode"),"enabled",true,
            "requestKey",UUID.randomUUID().toString(),"account","sample-account");
        MockHttpSession admin=new MockHttpSession();admin.setAttribute("NOVA_ADMIN_AUTH",true);
        mvc.perform(post("/api/admin/traffic/links").session(admin).with(csrf()).contentType("application/json")
            .content(json.writeValueAsString(input))).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.traffic_id").isString()).andExpect(jsonPath("$.data.landingUrl").isString())
            .andExpect(jsonPath("$.data.urlParameters").isString()).andExpect(jsonPath("$.data.account").value("sample-account"));
        Map<String,Object> retry=traffic.saveLink(null,input);
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_link WHERE name=?",Integer.class,name));
        assertEquals(traffic.landing(retry),retry.get("landingUrl"));
        assertEquals(traffic.macros("facebook"),retry.get("urlParameters"));
        input.put("account","other-account");
        assertEquals(409,assertThrows(ResponseStatusException.class,()->traffic.saveLink(null,input)).getStatus().value());
        assertEquals("sample-account",jdbc.queryForObject("SELECT account FROM nova_ad_link WHERE id=?",String.class,retry.get("id")));
        input.put("account","sample-account");
        traffic.deleteLink(((Number)retry.get("id")).longValue());
        assertEquals(409,assertThrows(ResponseStatusException.class,()->traffic.saveLink(null,input)).getStatus().value());
        input.put("requestKey",UUID.randomUUID().toString());
        assertNotEquals(retry.get("traffic_id"),traffic.saveLink(null,input).get("traffic_id"));
    }

    @Test void legacyAdminEditCannotReverseAnAssignmentOrUnassignment() throws Exception {
        long product=product();
        Map<String,Object> original=link(product);
        long id=((Number)original.get("id")).longValue();
        String username="transfer-"+UUID.randomUUID();
        jdbc.update("INSERT INTO nova_ad_operator(username,name,password_hash,enabled,created_at) VALUES (?,?,'fixture-only',FALSE,UTC_TIMESTAMP(3))",username,username);
        long owner=jdbc.queryForObject("SELECT id FROM nova_ad_operator WHERE username=?",Long.class,username);
        MockHttpSession admin=new MockHttpSession();
        admin.setAttribute("NOVA_ADMIN_AUTH",true);
        String endpoint="/api/admin/traffic/links/"+id;
        Map<String,Object> oldForm=map("name",original.get("name"),"platform","facebook","productId",product,
            "dramaId",original.get("drama_id"),"episode",original.get("episode"),"operatorId",0,"enabled",false);
        Map<String,Object> confirmed=new LinkedHashMap<>(oldForm);
        confirmed.put("expectedOperatorId",0);
        confirmed.put("operatorId",owner);
        confirmed.put("enabled",true);
        traffic.saveLink(id,confirmed);
        mvc.perform(put(endpoint).session(admin).with(csrf()).contentType("application/json").content(json.writeValueAsString(oldForm)))
            .andExpect(status().isConflict());
        assertEquals(owner,jdbc.queryForObject("SELECT operator_id FROM nova_ad_link WHERE id=?",Long.class,id));
        assertTrue(jdbc.queryForObject("SELECT enabled FROM nova_ad_link WHERE id=?",Boolean.class,id));

        // Legacy saves which leave the current owner unchanged still work.
        oldForm.put("operatorId",owner);
        traffic.saveLink(id,oldForm);
        assertFalse(jdbc.queryForObject("SELECT enabled FROM nova_ad_link WHERE id=?",Boolean.class,id));
        confirmed.put("expectedOperatorId",owner);
        confirmed.put("operatorId",0);
        traffic.saveLink(id,confirmed);
        mvc.perform(put(endpoint).session(admin).with(csrf()).contentType("application/json").content(json.writeValueAsString(oldForm)))
            .andExpect(status().isConflict());
        assertNull(jdbc.queryForObject("SELECT operator_id FROM nova_ad_link WHERE id=?",Long.class,id));
        assertTrue(jdbc.queryForObject("SELECT enabled FROM nova_ad_link WHERE id=?",Boolean.class,id));
    }

    @Test void oldUrlsKeepTheirOriginalTargetAndStaleOwnerCannotBeReassigned() {
        long product=product();
        Map<String,Object> original=link(product);
        long id=((Number)original.get("id")).longValue();
        Map<String,Object> input=map("name",original.get("name"),"platform","facebook","productId",product,
            "dramaId",original.get("drama_id"),"episode",original.get("episode"),"enabled",true,"remark","updated");
        traffic.saveLink(id,input);
        assertEquals("updated",jdbc.queryForObject("SELECT remark FROM nova_ad_link WHERE id=?",String.class,id));
        input.put("expectedOperatorId",123);
        assertEquals(409,assertThrows(ResponseStatusException.class,()->traffic.saveLink(id,input)).getStatus().value());
        input.put("expectedOperatorId",0);
        input.put("platform","google");
        assertEquals(409,assertThrows(ResponseStatusException.class,()->traffic.saveLink(id,input)).getStatus().value());
        Map<String,Object> copy=traffic.saveLink(null,input);
        assertNotEquals(original.get("traffic_id"),copy.get("traffic_id"));
        assertTrue(copy.get("landingUrl").toString().endsWith("utm_source=google"));
        assertEquals(traffic.landing(original),traffic.landing(jdbc.queryForMap("SELECT * FROM nova_ad_link WHERE id=?",id)));
    }

    @Test void visitPersistsServerIpAndCountryWithoutAcceptingClientCountry(){
        req.setRemoteAddr("8.8.8.8");
        Map<String,Object> l=link(product());String id=visit(l);
        Map<String,Object> saved=jdbc.queryForMap("SELECT ip,country_code FROM nova_ad_visit WHERE id=?",id);
        assertEquals("8.8.8.8",saved.get("ip"));assertEquals("US",saved.get("country_code"));
        req.addHeader("CF-IPCountry","JP");
        traffic.visit(req,res,map("trafficId",l.get("traffic_id"),"ip","1.1.1.1","country_code","JP","country","日本"));
        String next=jdbc.queryForObject("SELECT last_visit FROM nova_ad_visitor WHERE id=?",String.class,traffic.visitor(req));
        assertNotEquals(id,next);
        saved=jdbc.queryForMap("SELECT ip,country_code FROM nova_ad_visit WHERE id=?",next);
        assertEquals("8.8.8.8",saved.get("ip"));assertEquals("US",saved.get("country_code"));
        assertEquals("US",jdbc.queryForObject("SELECT country_code FROM nova_ad_visit WHERE id=?",String.class,id));
    }
    @Test void paywallRecordsNaturalTrafficAndDeduplicatesRetries(){
        String user=subject(),key=UUID.randomUUID().toString();
        String id=traffic.paywall(req,user,"COINS",key,0,0);
        assertEquals(id,traffic.paywall(req,user,"COINS",key,0,0));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_account_activity WHERE subject=? AND event_name='COIN_PAYWALL'",Integer.class,user));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_event WHERE subject=?",Integer.class,user));
        assertThrows(ResponseStatusException.class,()->traffic.paywall(req,user,"TIME",key,0,0));
        assertThrows(ResponseStatusException.class,()->traffic.paywall(req,user,"Purchase",UUID.randomUUID().toString(),0,0));
        assertThrows(ResponseStatusException.class,()->traffic.paywall(req,user,"TIME",UUID.randomUUID().toString(),1,0));
    }
    @Test void bothPaywallsKeepDramaAttributionAndServerIdentity(){
        Map<String,Object> l=link(product());String v=visit(l),user=subject();
        int drama=((Number)l.get("drama_id")).intValue(),episode=((Number)l.get("episode")).intValue();
        for(String kind:Arrays.asList("COINS","TIME")){String key=UUID.randomUUID().toString();traffic.paywall(req,user,kind,key,drama,episode);traffic.paywall(req,user,kind,key,drama,episode);}
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_event WHERE visit_id=? AND subject=? AND event_name='PaywallView'",Integer.class,v,user));
        Map<String,Object> stats=traffic.links(com.shortdrama.utils.AdminTime.today().toString(),com.shortdrama.utils.AdminTime.today().toString(),"",l.get("name").toString()).get(0);
        assertEquals(2,((Number)stats.get("paywallViews")).intValue());assertEquals(1,((Number)stats.get("coinPaywalls")).intValue());assertEquals(1,((Number)stats.get("timePaywalls")).intValue());
    }
    @Test void loginPopupCountsEachOpeningOnceAndDoesNotCreateDeliveries() throws Exception {
        Map<String,Object> link = link(product());
        String visitId = visit(link);
        String first = UUID.randomUUID().toString(), second = UUID.randomUUID().toString();
        for (String key : Arrays.asList(first, first, second)) {
            mvc.perform(post("/api/traffic/login-popup").session((MockHttpSession)req.getSession()).with(csrf())
                .contentType("application/json").content(json.writeValueAsString(map("requestKey", key))))
                .andExpect(status().isOk());
        }
        assertEquals(2, jdbc.queryForObject(
            "SELECT COUNT(*) FROM nova_ad_event WHERE visit_id=? AND event_name='LoginPopupView'", Integer.class, visitId));
        assertEquals(0, jdbc.queryForObject(
            "SELECT COUNT(*) FROM nova_ad_delivery d JOIN nova_ad_event e ON e.id=d.event_id WHERE e.visit_id=?", Integer.class, visitId));
        MockHttpSession admin = new MockHttpSession();
        admin.setAttribute("NOVA_ADMIN_AUTH", true);
        String day = com.shortdrama.utils.AdminTime.today().toString();
        mvc.perform(get("/api/admin/traffic/analytics/report").session(admin)
            .param("from", day).param("to", day).param("linkId", link.get("id").toString()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.summary.loginPopupViews").value(2))
            .andExpect(jsonPath("$.data.summary.registrations").value(0));
    }
    @Test void adminIsolationAndPublicEventWhitelist() throws Exception {
        mvc.perform(get("/api/admin/traffic/options")).andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/traffic/options").with(oidcLogin())).andExpect(status().isForbidden());
        mvc.perform(post("/api/traffic/visit").contentType("application/json").content("{}")).andExpect(status().isForbidden());
        mvc.perform(post("/api/traffic/visit").with(csrf()).contentType("application/json").content("{\"consent\":false}")).andExpect(status().isBadRequest());
        mvc.perform(post("/api/traffic/purchase").with(csrf()).contentType("application/json").content("{\"value\":999}")).andExpect(status().isNotFound());
        mvc.perform(post("/api/traffic/checkout").contentType("application/json").content("{}")).andExpect(status().isForbidden());
        mvc.perform(post("/api/traffic/checkout").with(csrf()).contentType("application/json").content("{}")).andExpect(status().isUnauthorized());
        MockHttpSession admin=new MockHttpSession();admin.setAttribute("NOVA_ADMIN_AUTH",true);
        mvc.perform(get("/api/admin/traffic/options").session(admin)).andExpect(status().isOk());
    }
    @Test void promptDiagnosticsAreBoundedOwnedAndCannotCountPlayback() throws Exception {
        Map<String,Object> link=link(product());
        req.removeHeader("User-Agent");
        req.addHeader("User-Agent","iPhone [FBAN/FBIOS;FBAV/500.0;]");
        String id=(String)traffic.visit(req,res,map("trafficId",link.get("traffic_id"),"quality",true,
            "landingDrama",link.get("drama_id"))).get("visitId");
        MockHttpSession owner=(MockHttpSession)req.getSession(),other=new MockHttpSession();
        other.setAttribute(TrafficService.COOKIE,TrafficValues.uuid());
        String url="/api/traffic/playback-startup";
        String body=json.writeValueAsString(map("visitId",id,"dramaId",link.get("drama_id"),"episode",1,
            "outcome","PROMPT","elapsedMs",1300,"stages",map("BLOCKED",810,"PLAYING",1290),
            "prompt",map("MOUNT",820,"VISIBLE",870,"TOUCH",1200,"TAP",1210)));
        for(MockHttpSession s:Arrays.asList(other,owner)) {
            mvc.perform(post(url).with(csrf()).session(s).contentType("application/json").content(body))
                .andExpect(status().isOk());
        }
        verify(logs).record(eq("INFO"),eq("PLAYBACK"),eq("PlaybackStartup"),argThat(message ->
            message.contains("visit="+id) && message.contains("outcome=PROMPT")
                && message.contains("VISIBLE=870") && message.contains("TAP=1210")),isNull(),eq(0),eq(1300L));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_playback_quality WHERE visit_id=? AND playing_ms IS NULL AND blocked=FALSE",Integer.class,id));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_event WHERE visit_id=? AND event_name='ViewContent'",Integer.class,id));
        for(String invalid:Arrays.asList(body.replace("\"TAP\":1210","\"TAP\":1301"),body.replace("VISIBLE","UNKNOWN"))) {
            mvc.perform(post(url).with(csrf()).session(owner).contentType("application/json").content(invalid))
                .andExpect(status().isBadRequest());
        }
    }
    @Test void promptGestureAndVisibilityTimingsRemainDiagnosticOnly() throws Exception {
        Map<String,Object> link=link(product());
        req.removeHeader("User-Agent");
        req.addHeader("User-Agent","iPhone [FBAN/FBIOS;FBAV/500.0;]");
        String id=(String)traffic.visit(req,res,map("trafficId",link.get("traffic_id"),"quality",true,
            "landingDrama",link.get("drama_id"))).get("visitId");
        MockHttpSession owner=(MockHttpSession)req.getSession();
        String url="/api/traffic/playback-startup";
        Map<String,Object> times=map("MOUNT",820,"UNPAINTED",825,"OUTSIDE",850,"REPOSITIONED",860,
            "OCCLUDED",880,"COVERED",890,"BACKGROUND",910,"RESUMED",1700,"VISIBLE",1720,
            "TOUCH",1800,"POSTER",1800,"MULTI",1810,"CANCELLED",1820,"PLAY_CONTROL",2100,
            "HOLD",2700,"MOVED",3000,"DRAG",3100,"SWIPE",3200,"BUSY",3300,"INACTIVE",3800,"RELEASE",4000);
        Map<String,Object> report=map("visitId",id,"dramaId",link.get("drama_id"),"episode",1,
            "outcome","PROMPT","elapsedMs",4000,"stages",map("BLOCKED",810),"prompt",times);
        mvc.perform(post(url).with(csrf()).session(owner).contentType("application/json")
            .content(json.writeValueAsString(report))).andExpect(status().isOk());
        verify(logs).record(eq("INFO"),eq("PLAYBACK"),eq("PlaybackStartup"),argThat(message ->
            message.contains("visit="+id) && message.contains("outcome=PROMPT")
                && times.entrySet().stream().allMatch(entry -> message.contains(entry.toString()))),
            isNull(),eq(0),eq(4000L));
        for(Map<String,Object> invalid:Arrays.asList(map("RELEASE",4001),map("CANCELLED",-1),
                map("OCCLUDED",null),map("TOUCH_X",120))) {
            report.put("prompt",invalid);
            mvc.perform(post(url).with(csrf()).session(owner).contentType("application/json")
                .content(json.writeValueAsString(report))).andExpect(status().isBadRequest());
        }
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_playback_quality WHERE visit_id=? "+
            "AND playing_ms IS NULL AND frame_ms IS NULL AND blocked=FALSE AND failed=FALSE",Integer.class,id));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_event WHERE visit_id=? AND event_name='ViewContent'",Integer.class,id));
    }
    @Test void nextEpisodePromptCannotTurnABlockedLandingIntoAPlayOrAView() throws Exception {
        Map<String,Object> link=link(product());
        req.removeHeader("User-Agent");
        req.addHeader("User-Agent","iPhone [FBAN/FBIOS;FBAV/500.0;]");
        String id=(String)traffic.visit(req,res,map("trafficId",link.get("traffic_id"),"quality",true,
            "landingDrama",link.get("drama_id"))).get("visitId");
        MockHttpSession owner=(MockHttpSession)req.getSession();
        String url="/api/traffic/playback-startup";
        Map<String,Object> report=map("visitId",id,"dramaId",link.get("drama_id"),"episode",1,
            "outcome","AUTOPLAY_BLOCKED","elapsedMs",810,"stages",map("BLOCKED",810));
        mvc.perform(post(url).with(csrf()).session(owner).contentType("application/json")
            .content(json.writeValueAsString(report))).andExpect(status().isOk());
        String qualityRow="SELECT * FROM nova_playback_quality WHERE visit_id=?";
        Map<String,Object> blocked=jdbc.queryForMap(qualityRow,id);
        assertNull(blocked.get("playing_ms"));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_playback_quality WHERE visit_id=? AND blocked=TRUE",Integer.class,id));

        report.put("outcome","PROMPT");
        report.put("elapsedMs",5000);
        for(Map<String,Object> next:Arrays.asList(
            map("NEXT_WAIT",1520,"NEXT_ERROR",3100,"NEXT_LEFT",4500),
            map("NEXT_DIRECT",1520,"NEXT_READY",1790,"NEXT_METADATA",1920,"NEXT_BLOCKED",1930,
                "NEXT_TAP",2200,"NEXT_PLAYING",2300,"NEXT_VIEW_OK",2500,"NEXT_PAUSED",5000),
            map("NEXT_READY",1900,"NEXT_PLAYING",2500,"NEXT_VIEW_EMPTY",2700),
            map("NEXT_READY",1900,"NEXT_PLAYING",2500,"NEXT_VIEW_FAILED",3000))) {
            Map<String,Object> times=map("MOUNT",820,"SWIPE",1250,"NEXT_SELECTED",1510);
            times.putAll(next);
            report.put("prompt",times);
            mvc.perform(post(url).with(csrf()).session(owner).contentType("application/json")
                .content(json.writeValueAsString(report))).andExpect(status().isOk());
            verify(logs).record(eq("INFO"),eq("PLAYBACK"),eq("PlaybackStartup"),argThat(message ->
                message.contains("visit="+id) && message.contains("episode=1 outcome=PROMPT")
                    && times.entrySet().stream().allMatch(entry -> message.contains(entry.toString()))),
                isNull(),eq(0),eq(5000L));
        }
        report.put("prompt",map("NEXT_PLAYING",5001));
        mvc.perform(post(url).with(csrf()).session(owner).contentType("application/json")
            .content(json.writeValueAsString(report))).andExpect(status().isBadRequest());
        assertEquals(blocked,jdbc.queryForMap(qualityRow,id));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_event WHERE visit_id=? AND event_name='ViewContent'",Integer.class,id));
    }
    @Test void startupReportsRequireTheVisitsOwnerAndDoNotCreatePlayEvents() throws Exception {
        Map<String, Object> link = link(product());
        req.removeHeader("User-Agent");
        req.addHeader("User-Agent", "Mozilla/5.0 (iPhone) [FBAN/FBIOS;FBAV/500.0;]");
        String visitId = (String) traffic.visit(req, res, map("trafficId", link.get("traffic_id"))).get("visitId");
        assertNotNull(visitId);
        String body = json.writeValueAsString(map("visitId", visitId, "dramaId", link.get("drama_id"),
            "episode", link.get("episode"), "outcome", "AUTOPLAY_BLOCKED", "elapsedMs", 240,
            "stages", map("STREAM_READY", 160, "BLOCKED", 240)));
        MockHttpSession owner = (MockHttpSession) req.getSession();
        MockHttpSession otherVisitor = new MockHttpSession();
        otherVisitor.setAttribute(TrafficService.COOKIE, TrafficValues.uuid());
        mvc.perform(post("/api/traffic/playback-startup").session(owner).contentType("application/json").content(body))
            .andExpect(status().isForbidden());
        for (MockHttpSession session : Arrays.asList(otherVisitor, owner)) {
            mvc.perform(post("/api/traffic/playback-startup").session(session).with(csrf())
                .contentType("application/json").content(body)).andExpect(status().isOk());
        }
        traffic.withdraw(req, res);
        mvc.perform(post("/api/traffic/playback-startup").session(owner).with(csrf())
            .contentType("application/json").content(body)).andExpect(status().isOk());
        verify(logs).record(eq("INFO"), eq("PLAYBACK"), eq("PlaybackStartup"), argThat(message ->
            message.contains("visit=" + visitId) && message.contains("browser=facebook_ios")
                && message.contains("outcome=AUTOPLAY_BLOCKED")), isNull(), eq(0), eq(240L));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_event WHERE visit_id=? AND event_name='ViewContent'",
            Integer.class, visitId));
    }
    @Test void checkoutEndpointUsesAuthenticatedOwnerAndSameClickKey() throws Exception {
        Map<String,Object> l=link(product());visit(l);String user=subject();
        String order=billing.createOrder(user,"coins-500",UUID.randomUUID().toString()).get("id").toString();
        String body=json.writeValueAsString(map("orderId",order,"requestKey",UUID.randomUUID().toString(),"value",999999,"eventName","Purchase"));
        for(int i=0;i<2;i++)mvc.perform(post("/api/traffic/checkout").session((MockHttpSession)req.getSession()).with(csrf()).with(oidcLogin().idToken(t->t.subject(user))).contentType("application/json").content(body)).andExpect(status().isOk());
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_event WHERE order_id=? AND event_name='InitiateCheckout'",Integer.class,order));
        assertEquals(499,jdbc.queryForObject("SELECT value_minor FROM nova_ad_event WHERE order_id=? AND event_name='InitiateCheckout'",Integer.class,order));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_event WHERE order_id=? AND event_name='Purchase'",Integer.class,order));
        mvc.perform(post("/api/traffic/checkout").with(csrf()).with(oidcLogin().idToken(t->t.subject(subject()))).contentType("application/json").content(body)).andExpect(status().isNotFound());
    }
    @Test void registrationAndSalesFollowLatestClickButPaymentKeepsOrderVisit(){
        long product=product();
        String user=subject(),a=visit(link(product)),b=visit(link(product));
        traffic.bindUser(user,true,"email");
        assertEquals(b,jdbc.queryForObject("SELECT visit_id FROM nova_ad_event WHERE subject=? AND event_name='CompleteRegistration'",String.class,user));
        String c=visit(link(product));
        String order=billing.createOrder(user,"coins-500",UUID.randomUUID().toString()).get("id").toString();
        visit(link(product));
        traffic.checkoutClicked(req,user,order,UUID.randomUUID().toString());
        billing.mockPay(user,order);
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_event WHERE order_id=? AND visit_id=?",Integer.class,order,c));
        assertEquals(a,jdbc.queryForObject("SELECT first_visit FROM nova_ad_user WHERE subject=?",String.class,user));
    }
    @Test void checkoutDeduplicationIsPerLinkEvenAcrossMultipleRealOrders(){
        long product=product();
        Map<String,Object> first=link(product),second=link(product);
        String user=subject();
        for(Map<String,Object> link:Arrays.asList(first,first,second)){
            visit(link);
            String id=billing.createOrder(user,"coins-500",UUID.randomUUID().toString()).get("id").toString();
            jdbc.update("UPDATE nova_payment_order SET mode='stripe' WHERE id=?",id);
            traffic.checkoutClicked(req,user,id,UUID.randomUUID().toString());
            jdbc.update("UPDATE nova_payment_order SET status='PAID',paid_at=? WHERE id=?",TrafficValues.now(),id);
            traffic.orderPaid(id);
        }
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_event WHERE subject=? AND event_name='InitiateCheckout'",Integer.class,user));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_event WHERE subject=? AND event_name='Purchase'",Integer.class,user));
    }
    @Test void directVisitCannotExtendSevenDayAttribution(){
        String user=subject(),click=visit(link(product()));
        traffic.bindUser(user,true,"email");
        jdbc.update("UPDATE nova_ad_visit SET created_at=? WHERE id=?",TrafficValues.now().minusDays(6),click);
        assertEquals(true,traffic.visit(req,res,map("trafficId","")).get("attributed"));
        assertEquals(click,jdbc.queryForObject("SELECT last_visit FROM nova_ad_visitor WHERE id=?",String.class,traffic.visitor(req)));
        jdbc.update("UPDATE nova_ad_visit SET created_at=? WHERE id=?",TrafficValues.now().minusDays(8),click);
        assertEquals(false,traffic.visit(req,res,map("trafficId","")).get("attributed"));
        String order=billing.createOrder(user,"coins-500",UUID.randomUUID().toString()).get("id").toString();
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_order WHERE order_id=?",Integer.class,order));
    }
    @Test void verifiedRegistrationFirstTouchOrderLastTouchAndMockIsolation(){
        long p=product();Map<String,Object> first=link(p),last=link(p);String firstVisit=visit(first);String user=subject();
        traffic.bindUser(user,true);traffic.bindUser(user,false);String lastVisit=visit(last);traffic.bindUser(user,false);
        assertEquals(firstVisit,jdbc.queryForObject("SELECT first_visit FROM nova_ad_user WHERE subject=?",String.class,user));
        String id=billing.createOrder(user,"coins-500",UUID.randomUUID().toString()).get("id").toString();
        traffic.checkoutClicked(req,user,id,UUID.randomUUID().toString());
        assertEquals(lastVisit,jdbc.queryForObject("SELECT visit_id FROM nova_ad_order WHERE order_id=?",String.class,id));
        visit(first);billing.mockPay(user,id);billing.mockPay(user,id);
        assertEquals(lastVisit,jdbc.queryForObject("SELECT visit_id FROM nova_ad_order WHERE order_id=?",String.class,id));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_event WHERE subject=? AND event_name='CompleteRegistration'",Integer.class,user));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_event WHERE order_id=?",Integer.class,id));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_delivery d JOIN nova_ad_event e ON e.id=d.event_id WHERE e.order_id=?",Integer.class,id));
        List<Map<String,Object>> stats=traffic.links(com.shortdrama.utils.AdminTime.today().toString(),com.shortdrama.utils.AdminTime.today().toString(),"",last.get("name").toString());
        assertEquals(499,((Number)stats.get(0).get("mockRevenueMinor")).intValue());assertEquals(0,((Number)stats.get(0).get("revenueMinor")).intValue());
        assertEquals(1,traffic.logs(1,last.get("traffic_id").toString(),"TEST").get("total") instanceof Number?((Number)traffic.logs(1,last.get("traffic_id").toString(),"TEST").get("total")).intValue():-1);
    }
    @Test void cookieAndSessionPreserveOAuthAttribution() throws Exception {
        Map<String,Object> l=link(product());String first=visit(l);String visitor=traffic.visitor(req);
        assertTrue(res.getHeader("Set-Cookie").contains("HttpOnly"));assertTrue(res.getHeader("Set-Cookie").contains("SameSite=Lax"));
        // 模拟 OAuth 成功后访问本站会话接口，没有重新提交 traffic_id。
        String user=subject();mvc.perform(get("/api/auth/me").session((MockHttpSession)req.getSession()).with(oidcLogin().idToken(t->t.subject(user)))).andExpect(status().isOk());
        assertEquals(first,jdbc.queryForObject("SELECT first_visit FROM nova_ad_user WHERE subject=?",String.class,user));
        mvc.perform(get("/api/auth/me").session((MockHttpSession)req.getSession()).with(oidcLogin().idToken(t->t.subject(user)))).andExpect(status().isOk());
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_event WHERE subject=? AND event_name='CompleteRegistration'",Integer.class,user));
        assertEquals(visitor,req.getSession().getAttribute(TrafficService.COOKIE));
    }
    @Test void eventDedupeAndServerMoney(){
        Map<String,Object> l=link(product());visit(l);int drama=((Number)l.get("drama_id")).intValue(),episode=((Number)l.get("episode")).intValue();
        assertEquals(traffic.viewContent(req,drama,episode),traffic.viewContent(req,drama,episode));
        String user=subject();traffic.bindUser(user,true);String key=UUID.randomUUID().toString();String id=billing.createOrder(user,"coins-500",key).get("id").toString();billing.createOrder(user,"coins-500",key);
        jdbc.update("UPDATE nova_billing_product SET price_minor=9999 WHERE id='coins-500'");billing.mockPay(user,id);
        assertEquals(499,jdbc.queryForObject("SELECT value_minor FROM nova_ad_event WHERE order_id=? AND event_name='Purchase'",Integer.class,id));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_event WHERE visit_id=(SELECT last_visit FROM nova_ad_visitor WHERE id=?) AND event_name='ViewContent'",Integer.class,traffic.visitor(req)));
    }
    @Test void expiredAndDeclinedAttributionDoesNotBecomeOrderSource(){
        Map<String,Object> l=link(product());String id=visit(l);String user=subject();traffic.bindUser(user,true);
        jdbc.update("UPDATE nova_ad_visit SET created_at=? WHERE id=?",TrafficValues.now().minusDays(31),id);
        String order=billing.createOrder(user,"coins-500",UUID.randomUUID().toString()).get("id").toString();assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_order WHERE order_id=?",Integer.class,order));
        visit(l);traffic.bindUser(user,false);traffic.withdraw(req,res);String refused=billing.createOrder(user,"coins-500",UUID.randomUUID().toString()).get("id").toString();assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_order WHERE order_id=?",Integer.class,refused));
        assertTrue(res.getHeaders("Set-Cookie").stream().anyMatch(v->v.contains("Max-Age=0")));
    }
    @Test void pixelSecretsMaskedAndLocalQueueStopsOnWithdrawal(){
        long p=product();traffic.savePixel(null,map("productId",p,"name","Local test pixel","platform","facebook","pixelCode","123456789","secret","test-only-not-a-real-token","enabled",true));
        Map<String,Object> options=traffic.options();assertFalse(options.toString().contains("test-only-not-a-real-token"));assertFalse(options.toString().contains("secret="));
        Map<String,Object> l=link(p);visit(l);traffic.bindUser(subject(),true);long task=jdbc.queryForObject("SELECT d.id FROM nova_ad_delivery d JOIN nova_ad_event e ON e.id=d.event_id WHERE e.link_id=? ORDER BY d.id DESC LIMIT 1",Long.class,l.get("id"));
        worker.process(task);assertEquals("READY",jdbc.queryForObject("SELECT status FROM nova_ad_delivery WHERE id=?",String.class,task));
        visit(l);traffic.bindUser(subject(),true);long task2=jdbc.queryForObject("SELECT d.id FROM nova_ad_delivery d JOIN nova_ad_event e ON e.id=d.event_id WHERE e.link_id=? ORDER BY d.id DESC LIMIT 1",Long.class,l.get("id"));traffic.withdraw(req,res);worker.process(task2);assertEquals("SKIPPED",jdbc.queryForObject("SELECT status FROM nova_ad_delivery WHERE id=?",String.class,task2));
    }
    @Test void invalidPixelCrossProductLinkAndDisabledLinksAreRejected(){
        long p=product(),other=product();Map<String,Object> l=link(p);
        assertThrows(ResponseStatusException.class,()->traffic.savePixel(null,map("productId",p,"name","Bad","platform","google","pixelCode","bad","secret","test","enabled",true)));
        traffic.savePixel(null,map("productId",other,"name","Other","platform","facebook","pixelCode","987654321","secret","test","enabled",true));long pixel=jdbc.queryForObject("SELECT id FROM nova_ad_pixel WHERE product_id=?",Long.class,other);
        assertThrows(ResponseStatusException.class,()->traffic.saveLink(null,map("name","Bad link","platform","facebook","productId",p,"pixelId",pixel,"dramaId",l.get("drama_id"),"episode",l.get("episode"))));
        traffic.deleteLink(((Number)l.get("id")).longValue());assertEquals(false,traffic.visit(req,res,map("trafficId",l.get("traffic_id"),"consent",true)).get("attributed"));
        assertThrows(ResponseStatusException.class,()->traffic.links("2026-10-01","2028-10-01","",""));
    }
    @Test void unknownParamsAndOAuthSecretsAreNotStored(){
        Map<String,Object> l=link(product());traffic.visit(req,res,map("consent",true,"trafficId",l.get("traffic_id"),"sourceUrl","https://evil.example/?code=secret","params",map("code","oauth-secret","access_token","private","campaign_id","{{campaign.id}}","ad_id","valid-id")));
        String id=jdbc.queryForObject("SELECT last_visit FROM nova_ad_visitor WHERE id=?",String.class,traffic.visitor(req));Map<String,Object> v=jdbc.queryForMap("SELECT * FROM nova_ad_visit WHERE id=?",id);
        assertEquals("{\"ad_id\":\"valid-id\"}",v.get("params"));assertFalse(v.get("source_url").toString().contains("evil"));
    }
    @Test void productMultiPixelAndOverrideSelectOnlyMatchingPlatform(){
        long p=product();for(int i=0;i<2;i++)traffic.savePixel(null,map("productId",p,"name","Pixel "+i,"platform","facebook","pixelCode","12345678"+i,"secret","local-test","enabled",true));
        traffic.savePixel(null,map("productId",p,"name","GA4","platform","google","pixelCode","G-TEST12345","secret","local-test","enabled",true));
        Map<String,Object> l=link(p);String visit=visit(l);
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_delivery d JOIN nova_ad_event e ON e.id=d.event_id WHERE e.event_name='PageView' AND e.visit_id=?",Integer.class,visit));
        traffic.bindUser(subject(),true);
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_delivery d JOIN nova_ad_event e ON e.id=d.event_id WHERE e.event_name='CompleteRegistration' AND e.visit_id=?",Integer.class,visit));
        long pixel=jdbc.queryForObject("SELECT MIN(id) FROM nova_ad_pixel WHERE product_id=? AND platform='facebook'",Long.class,p);
        jdbc.update("UPDATE nova_ad_link SET pixel_id=? WHERE id=?",pixel,l.get("id"));String next=visit(l);traffic.bindUser(subject(),false);
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_delivery d JOIN nova_ad_event e ON e.id=d.event_id WHERE e.visit_id=?",Integer.class,next));
        String user=subject();traffic.bindUser(user,true);String order=billing.createOrder(user,"pass-week",UUID.randomUUID().toString()).get("id").toString();traffic.checkoutClicked(req,user,order,UUID.randomUUID().toString());billing.mockPay(user,order);
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_delivery d JOIN nova_ad_event e ON e.id=d.event_id WHERE e.order_id=?",Integer.class,order));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_event WHERE order_id=? AND event_name='Subscribe'",Integer.class,order));
    }

    @Test void authenticationCountsOncePerAccountAcrossSessionsAndLinks(){
        Map<String,Object> l=link(product());visit(l);String user=subject();
        traffic.bindUser(user,true,"email");traffic.bindUser(user,false,"email");
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_event WHERE subject=? AND event_name='CompleteRegistration'",Integer.class,user));
        req.changeSessionId();traffic.bindUser(user,false,"email");traffic.bindUser(user,false,"email");
        visit(link(product()));traffic.bindUser(user,false,"google");
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_event WHERE subject=? AND event_name='CompleteRegistration'",Integer.class,user));
    }

    @Test void orderCreationDoesNotCountUntilPriceClickAndRetriesKeepClickIdentity(){
        Map<String,Object> l=link(product());visit(l);String user=subject();
        String order=billing.createOrder(user,"coins-500",UUID.randomUUID().toString()).get("id").toString(),key=UUID.randomUUID().toString();
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_event WHERE order_id=?",Integer.class,order));
        assertEquals(traffic.checkoutClicked(req,user,order,key),traffic.checkoutClicked(req,user,order,key));
        traffic.checkoutClicked(req,user,order,UUID.randomUUID().toString());
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_event WHERE order_id=? AND event_name='InitiateCheckout'",Integer.class,order));
        assertThrows(ResponseStatusException.class,()->traffic.checkoutClicked(req,subject(),order,key));
        billing.mockPay(user,order);traffic.orderPaid(order);traffic.orderPaid(order);
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_event WHERE order_id=? AND event_name='Purchase'",Integer.class,order));
        req.changeSessionId();visit(link(product()));
        String second=billing.createOrder(user,"pass-week",UUID.randomUUID().toString()).get("id").toString();
        traffic.checkoutClicked(req,user,second,UUID.randomUUID().toString());billing.mockPay(user,second);traffic.orderPaid(second);
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_event WHERE order_id=? AND event_name='InitiateCheckout'",Integer.class,second));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_event WHERE subject=? AND event_name='Purchase'",Integer.class,user));
    }

    @Test void firstNaturalActionsAreNeverReportedAsLaterAttributedActions(){
        String user=subject();traffic.bindUser(user,true);
        String first=billing.createOrder(user,"coins-500",UUID.randomUUID().toString()).get("id").toString();
        assertEquals("",traffic.checkoutClicked(req,user,first,UUID.randomUUID().toString()));billing.mockPay(user,first);
        visit(link(product()));traffic.bindUser(user,false);
        String later=billing.createOrder(user,"coins-500",UUID.randomUUID().toString()).get("id").toString();
        assertFalse(traffic.checkoutClicked(req,user,later,UUID.randomUUID().toString()).isEmpty());billing.mockPay(user,later);
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_event WHERE subject=? AND event_name='InitiateCheckout'",Integer.class,user));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_event WHERE subject=? AND event_name IN ('CompleteRegistration','Purchase')",Integer.class,user));
    }

    @Test void testPaymentsDoNotConsumeFirstLiveConversion(){
        visit(link(product()));String user=subject();
        String test=billing.createOrder(user,"coins-500",UUID.randomUUID().toString()).get("id").toString();
        traffic.checkoutClicked(req,user,test,UUID.randomUUID().toString());billing.mockPay(user,test);
        String live=billing.createOrder(user,"coins-500",UUID.randomUUID().toString()).get("id").toString();
        jdbc.update("UPDATE nova_payment_order SET mode='live' WHERE id=?",live);
        traffic.checkoutClicked(req,user,live,UUID.randomUUID().toString());
        jdbc.update("UPDATE nova_payment_order SET status='PAID',paid_at=? WHERE id=?",TrafficValues.now(),live);traffic.orderPaid(live);traffic.orderPaid(live);
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_event WHERE order_id=? AND mode='live'",Integer.class,live));
        String renewal=billing.createOrder(user,"coins-500",UUID.randomUUID().toString()).get("id").toString();
        jdbc.update("UPDATE nova_payment_order SET mode='live',status='PAID',charge_type='RENEWAL' WHERE id=?",renewal);traffic.orderPaid(renewal);
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_event WHERE order_id=?",Integer.class,renewal));
    }

    @Autowired FirstConversionService firstConversion;
    @Autowired org.springframework.transaction.PlatformTransactionManager transactionManager;
    @Test @Transactional(propagation=org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    void concurrentFirstActionsShareOneIdentityAndRollbackDoesNotConsumeIt() throws Exception {
        String user=subject();java.util.concurrent.ExecutorService pool=java.util.concurrent.Executors.newFixedThreadPool(6);
        try {
            org.springframework.transaction.support.TransactionTemplate tx=new org.springframework.transaction.support.TransactionTemplate(transactionManager);
            assertThrows(IllegalStateException.class,()->tx.execute(status->{firstConversion.reserve(user,"Purchase","live",TrafficValues.uuid());throw new IllegalStateException("rollback fixture");}));
            assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_first_conversion WHERE subject=?",Integer.class,user));
            java.util.concurrent.CountDownLatch start=new java.util.concurrent.CountDownLatch(1);
            List<java.util.concurrent.Future<String>> results=new ArrayList<>();
            for(int i=0;i<6;i++)results.add(pool.submit(()->{start.await();return firstConversion.reserve(user,"Purchase","live",TrafficValues.uuid());}));
            start.countDown();Set<String> identities=new HashSet<>();
            for(java.util.concurrent.Future<String> result:results)identities.add(result.get(15,java.util.concurrent.TimeUnit.SECONDS));
            assertEquals(1,identities.size());assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_first_conversion WHERE subject=?",Integer.class,user));
        }finally{pool.shutdownNow();pool.awaitTermination(15,java.util.concurrent.TimeUnit.SECONDS);jdbc.update("DELETE FROM nova_ad_first_conversion WHERE subject=?",user);}
    }

    @Test void qualityLinkDrillRetainsExactLinkAndVisitWindow() {
        Map<String,Object> target=link(product());
        String id=target.get("id").toString();
        String visit=TrafficValues.uuid();
        quality.start(visit,target,"Android","US");
        jdbc.update("UPDATE nova_playback_quality SET created_at=UTC_TIMESTAMP()-INTERVAL 2 MINUTE WHERE visit_id=?",visit);
        Map<String,String> query=new HashMap<>();
        query.put("group","link");query.put("minutes","60");query.put("link",id);
        Map<String,Object> result=quality.report(query);
        Map<?,?> single=(Map<?,?>)((List<?>)result.get("groups")).get(0);
        assertEquals(id,single.get("label"));
        assertEquals(target.get("name"),single.get("linkName"));
        assertTrue(target.get("traffic_id").toString().endsWith(single.get("trafficSuffix").toString()));
        query.put("linkId",id);query.put("windowEnd",result.get("windowEnd").toString());
        query.put("from",com.shortdrama.utils.AdminTime.today().minusDays(1).toString());
        query.put("to",com.shortdrama.utils.AdminTime.today().toString());
        Map<String,Object> page=traffic.linksPage(query);
        assertEquals(1,((Number)page.get("total")).intValue());
        assertEquals(id,((Map<?,?>)((List<?>)page.get("items")).get(0)).get("id").toString());
        query.put("minutes","1");
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->traffic.linksPage(query));
    }
}
