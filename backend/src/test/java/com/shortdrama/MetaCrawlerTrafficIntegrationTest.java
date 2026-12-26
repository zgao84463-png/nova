package com.shortdrama;

import com.shortdrama.service.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 真实 MySQL 事务测试：Meta 爬虫不写访问/行为/归因数据，回传队列跳过爬虫访问；真人内置浏览器照常统计。不调用广告平台。 */
@SpringBootTest(properties={"app.job-recovery-enabled=false","app.google-client-id=","app.google-client-secret=","app.billing.mode=mock","app.billing.mock-conversions-enabled=false","app.traffic.queue-enabled=false","app.traffic.delivery-enabled=false"})
@AutoConfigureMockMvc
@Transactional
class MetaCrawlerTrafficIntegrationTest {
    @Autowired TrafficService traffic;@Autowired JdbcTemplate jdbc;@Autowired MockMvc mvc;@Autowired ConversionWorker worker;@Autowired AccountIdentityService identity;
    @Autowired AdminCatalogService catalogFixture;
    private MockHttpServletRequest req;private MockHttpServletResponse res;
    private Map<String,Object> map(Object... args){Map<String,Object> m=new LinkedHashMap<>();for(int i=0;i<args.length;i+=2)m.put(args[i].toString(),args[i+1]);return m;}
    private void as(String ua){req=new MockHttpServletRequest();req.addHeader("User-Agent",ua);res=new MockHttpServletResponse();RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(req,res));}
    @BeforeEach void context(){as(MetaBotTrafficTest.CHROME);TestCatalogFixture.create(catalogFixture,jdbc,"meta-bot-fixture-"+UUID.randomUUID(),"Meta bot fixture");}
    @AfterEach void clear(){RequestContextHolder.resetRequestAttributes();}
    private long product(){String name="test-"+UUID.randomUUID();traffic.saveProduct(null,map("name",name,"enabled",true));return jdbc.queryForObject("SELECT id FROM nova_ad_product WHERE name=?",Long.class,name);}
    private Map<String,Object> link(long product){String name="link-"+UUID.randomUUID();int drama=jdbc.queryForObject("SELECT drama_id FROM nova_episode ORDER BY drama_id,number LIMIT 1",Integer.class);int episode=jdbc.queryForObject("SELECT MIN(number) FROM nova_episode WHERE drama_id=?",Integer.class,drama);traffic.saveLink(null,map("name",name,"platform","facebook","productId",product,"dramaId",drama,"episode",episode,"enabled",true));return jdbc.queryForMap("SELECT * FROM nova_ad_link WHERE name=?",name);}
    private Map<String,Object> visit(Map<String,Object> link){return traffic.visit(req,res,map("consent",true,"trafficId",link.get("traffic_id"),"params",map("campaign_id","campaign-1","fbclid","click-test")));}
    private int visits(Map<String,Object> link){return jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_visit WHERE link_id=?",Integer.class,link.get("id"));}

    @Test void metaCrawlerVisitsViewsAndPaywallsAreNotRecorded(){
        Map<String,Object> l=link(product());int drama=((Number)l.get("drama_id")).intValue(),episode=((Number)l.get("episode")).intValue();
        String subject="meta-bot-"+UUID.randomUUID();
        as(MetaBotTrafficTest.FB_HIT);
        assertEquals(Boolean.FALSE,visit(l).get("attributed"));
        assertEquals(0,visits(l));assertNull(traffic.visitor(req));
        assertEquals("",traffic.viewContent(req,drama,episode));
        assertEquals("",traffic.paywall(req,subject,"COINS",UUID.randomUUID().toString(),0,0));
        identity.activity(subject,"PAGE_VIEW","");
        traffic.bindUser(subject,true,"email");
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_account_activity WHERE subject=?",Integer.class,subject));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_paywall_view WHERE subject=?",Integer.class,subject));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_event WHERE link_id=?",Integer.class,l.get("id")));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_user WHERE subject=?",Integer.class,subject));
    }

    @Test void inAppBrowserAndChromeAreRecordedNormally(){
        Map<String,Object> l=link(product());
        for(String ua:Arrays.asList(MetaBotTrafficTest.IN_APP.get(0),MetaBotTrafficTest.IN_APP.get(2),MetaBotTrafficTest.CHROME)){as(ua);assertEquals(Boolean.TRUE,visit(l).get("attributed"),ua);}
        assertEquals(3,visits(l));
        String subject="human-"+UUID.randomUUID();as(MetaBotTrafficTest.IN_APP.get(1));identity.activity(subject,"PAGE_VIEW","");
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_account_activity WHERE subject=?",Integer.class,subject));
    }

    @Test void queuedConversionFromCrawlerVisitIsSkipped(){
        long p=product();traffic.savePixel(null,map("productId",p,"name","Local test pixel","platform","facebook","pixelCode","123456789","secret","test-only-not-a-real-token","enabled",true));
        Map<String,Object> l=link(p);visit(l);
        String v=jdbc.queryForObject("SELECT last_visit FROM nova_ad_visitor WHERE id=?",String.class,traffic.visitor(req));
        // 模拟历史遗留：上线前已写入、UA 为 Meta 爬虫的访问。
        jdbc.update("UPDATE nova_ad_visit SET ua=? WHERE id=?",MetaBotTrafficTest.FB_HIT,v);
        traffic.bindUser("meta-bot-"+UUID.randomUUID(),true);
        long task=jdbc.queryForObject("SELECT d.id FROM nova_ad_delivery d JOIN nova_ad_event e ON e.id=d.event_id WHERE e.link_id=? ORDER BY d.id DESC LIMIT 1",Long.class,l.get("id"));
        worker.process(task);
        Map<String,Object> d=jdbc.queryForMap("SELECT status,message FROM nova_ad_delivery WHERE id=?",task);
        assertEquals("SKIPPED",d.get("status"));assertEquals("Meta 爬虫流量不回传",d.get("message"));
    }

    @Test void httpEntrance() throws Exception {
        mvc.perform(get("/api/home").header("User-Agent",MetaBotTrafficTest.FB_HIT).with(r->{r.setRemoteAddr("8.8.8.8");return r;})).andExpect(status().isForbidden()).andExpect(header().string("X-Nova-Access-Policy","meta-bot"));
        mvc.perform(get("/api/home").header("User-Agent",MetaBotTrafficTest.FB_AGENT).with(r->{r.setRemoteAddr("57.141.0.5");return r;})).andExpect(status().isForbidden());
        mvc.perform(get("/api/home").header("User-Agent",MetaBotTrafficTest.FB_HIT).with(r->{r.setRemoteAddr("69.171.230.5");return r;})).andExpect(status().isOk());
        mvc.perform(get("/api/home").header("User-Agent",MetaBotTrafficTest.IN_APP.get(0)).with(r->{r.setRemoteAddr("8.8.8.8");return r;})).andExpect(status().isOk());
        mvc.perform(get("/api/home").header("User-Agent",MetaBotTrafficTest.CHROME).with(r->{r.setRemoteAddr("8.8.8.8");return r;})).andExpect(status().isOk());
        Map<String,Object> l=link(product());
        mvc.perform(post("/api/traffic/visit").with(csrf()).header("User-Agent",MetaBotTrafficTest.FB_HIT).with(r->{r.setRemoteAddr("69.171.230.5");return r;}).contentType("application/json").content("{\"trafficId\":\""+l.get("traffic_id")+"\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.attributed").value(false));
        assertEquals(0,visits(l));
    }
}
