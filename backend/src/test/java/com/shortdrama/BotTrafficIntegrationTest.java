package com.shortdrama;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shortdrama.config.MetaCrawlerFilter;
import com.shortdrama.service.BotTrafficService;
import com.shortdrama.utils.MetaBotTraffic;
import com.shortdrama.utils.TrafficValues;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 真实 MySQL：判定记录异步批量写入、管理员汇总与明细筛选、保留期清理、记录失败不影响响应。不调用任何外部服务。 */
@SpringBootTest(properties={"app.job-recovery-enabled=false","app.google-client-id=","app.google-client-secret=","app.billing.mode=mock","app.traffic.queue-enabled=false","app.traffic.delivery-enabled=false"})
@AutoConfigureMockMvc
class BotTrafficIntegrationTest {
    @Autowired MockMvc mvc;@Autowired JdbcTemplate jdbc;@Autowired BotTrafficService bots;@Autowired ObjectMapper json;
    String marker;
    @BeforeEach void marker(){marker="bot-test-"+UUID.randomUUID().toString().substring(0,8);bots.flush();}
    @AfterEach void cleanup(){bots.flush();jdbc.update("DELETE FROM nova_bot_traffic WHERE ua LIKE ?","%"+marker+"%");}
    MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder b,String ua,String ip,String... headers){b.header("User-Agent",ua).with(r->{r.setRemoteAddr(ip);return r;});for(int i=0;i<headers.length;i+=2)b.header(headers[i],headers[i+1]);return b;}
    MockHttpSession admin(){MockHttpSession s=new MockHttpSession();s.setAttribute("NOVA_ADMIN_AUTH",true);return s;}
    List<Map<String,Object>> rows(){return jdbc.queryForList("SELECT * FROM nova_bot_traffic WHERE ua LIKE ? ORDER BY id","%"+marker+"%");}
    JsonNode data(MockHttpServletRequestBuilder b) throws Exception {return json.readTree(mvc.perform(b.session(admin())).andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).get("data");}

    @Test void blockedAndAllowedCrawlersAreRecordedHumansAreNot() throws Exception {
        String fake=MetaBotTrafficTest.FB_HIT+" "+marker,agent=MetaBotTrafficTest.FB_AGENT+" "+marker,real=MetaBotTrafficTest.FB_HIT+" real "+marker;
        mvc.perform(as(get("/api/home"),fake,"8.8.8.8","CF-IPCountry","US")).andExpect(status().isForbidden());
        mvc.perform(as(post("/api/traffic/visit"),agent,"57.141.0.5")).andExpect(status().isForbidden());
        mvc.perform(as(get("/api/home"),real,"69.171.230.5","CF-IPCountry","us")).andExpect(status().isOk());
        mvc.perform(as(get("/api/home"),MetaBotTrafficTest.IN_APP.get(0)+" "+marker,"8.8.8.8")).andExpect(status().isOk());
        mvc.perform(as(get("/api/home"),MetaBotTrafficTest.CHROME+" "+marker,"8.8.8.8")).andExpect(status().isOk());
        // 直连源站伪造：CF-Connecting-IP 与容器 remoteAddr 不一致时不记录国家。
        mvc.perform(as(get("/api/home"),fake+" forged","8.8.4.4","CF-IPCountry","CN","CF-Connecting-IP","69.171.230.5")).andExpect(status().isForbidden());
        bots.flush();
        List<Map<String,Object>> r=rows();
        assertEquals(4,r.size(),r.toString());
        assertEquals(Arrays.asList("CRAWLER_FAKE","AI_AGENT","CRAWLER_VERIFIED","CRAWLER_FAKE"),Arrays.asList(r.get(0).get("kind"),r.get(1).get("kind"),r.get(2).get("kind"),r.get(3).get("kind")));
        assertEquals("BLOCKED",r.get(0).get("action"));assertEquals(403,((Number)r.get(0).get("status")).intValue());assertEquals("8.8.8.8",r.get(0).get("ip"));assertEquals("US",r.get(0).get("country"));
        assertEquals("GET",r.get(0).get("method"));assertEquals("/api/home",r.get(0).get("path"));
        assertEquals("POST",r.get(1).get("method"));assertEquals("/api/traffic/visit",r.get(1).get("path"));
        assertEquals("ALLOWED",r.get(2).get("action"));assertEquals(200,((Number)r.get(2).get("status")).intValue());assertEquals("US",r.get(2).get("country"));
        assertNull(r.get(3).get("country"));
    }

    @Test void adminSummaryAndSearch() throws Exception {
        mvc.perform(get("/api/admin/bot-traffic/summary")).andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/bot-traffic")).andExpect(status().isForbidden());
        for(int i=0;i<3;i++)mvc.perform(as(get("/api/home"),MetaBotTrafficTest.FB_HIT+" "+marker,"203.0.113.7")).andExpect(status().isForbidden());
        mvc.perform(as(get("/discover"),MetaBotTrafficTest.FB_AGENT+" "+marker,"203.0.113.8")).andExpect(status().isForbidden());
        mvc.perform(as(get("/api/home"),MetaBotTrafficTest.FB_CATALOG+" "+marker,"173.252.83.1")).andExpect(status().isOk());
        bots.flush();
        JsonNode s=data(get("/api/admin/bot-traffic/summary"));
        assertTrue(s.get("today").get("blocked").asLong()>=4&&s.get("today").get("allowed").asLong()>=1);
        assertTrue(s.get("last7").get("CRAWLER_FAKE").asLong()>=3&&s.get("last30").get("AI_AGENT").asLong()>=1);
        assertEquals(30,s.get("trend").size());assertEquals(90,s.get("retentionDays").asInt());
        JsonNode today=s.get("trend").get(29);assertTrue(today.get("blocked").asLong()>=4);
        assertTrue(s.get("topIps").toString().contains("203.0.113.7"));assertTrue(s.get("topUas").toString().contains(marker));assertTrue(s.get("topPaths").toString().contains("/api/home"));
        JsonNode list=data(get("/api/admin/bot-traffic").param("q",marker).param("kind","CRAWLER_FAKE"));
        assertEquals(3,list.get("total").asLong());assertTrue(list.get("items").get(0).get("created_at").asText().endsWith("Z"));
        assertEquals(1,data(get("/api/admin/bot-traffic").param("q",marker).param("kind","ALLOWED")).get("total").asLong());
        assertEquals(4,data(get("/api/admin/bot-traffic").param("q",marker).param("kind","BLOCKED")).get("total").asLong());
        assertEquals(1,data(get("/api/admin/bot-traffic").param("q",marker).param("ip","203.0.113.8")).get("total").asLong());
        assertEquals(1,data(get("/api/admin/bot-traffic").param("q",marker).param("path","/discover")).get("total").asLong());
        JsonNode paged=data(get("/api/admin/bot-traffic").param("q",marker).param("size","2").param("page","2"));
        assertEquals(5,paged.get("total").asLong());assertEquals(2,paged.get("items").size());
        assertEquals(0,data(get("/api/admin/bot-traffic").param("q",marker+"%_")).get("total").asLong());
        mvc.perform(get("/api/admin/bot-traffic").session(admin()).param("kind","DROP TABLE")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/admin/bot-traffic/summary").session(admin()).param("from","2026-11-10").param("to","2026-11-01")).andExpect(status().isBadRequest());
    }

    @Test void retentionCleanupRemovesOnlyOldRows(){
        jdbc.update("INSERT INTO nova_bot_traffic(created_at,action,kind,status,ip,method,path,ua) VALUES (?,?,?,?,?,?,?,?)",TrafficValues.now().minusDays(91),"BLOCKED","CRAWLER_FAKE",403,"198.51.100.1","GET","/","old "+marker);
        jdbc.update("INSERT INTO nova_bot_traffic(created_at,action,kind,status,ip,method,path,ua) VALUES (?,?,?,?,?,?,?,?)",TrafficValues.now().minusDays(89),"BLOCKED","CRAWLER_FAKE",403,"198.51.100.1","GET","/","recent "+marker);
        assertTrue(bots.purge()>=1);
        assertEquals(Collections.singletonList("recent "+marker),jdbc.queryForList("SELECT ua FROM nova_bot_traffic WHERE ua LIKE ?",String.class,"%"+marker+"%"));
    }

    @Test void recorderFailureNeverChangesTheResponse() throws Exception {
        BotTrafficService broken=new BotTrafficService(){public void record(MetaBotTraffic.Kind k,javax.servlet.http.HttpServletRequest r,int s){throw new IllegalStateException("db down");}
            public Map<String,Object> ranking(Map<String,String> f){return Collections.emptyMap();}
            public int flush(){return 0;}public int purge(){return 0;}public Map<String,Object> summary(Map<String,String> f){return null;}public Map<String,Object> search(Map<String,String> f){return null;}};
        @SuppressWarnings("unchecked") ObjectProvider<BotTrafficService> provider=org.mockito.Mockito.mock(ObjectProvider.class);
        org.mockito.Mockito.when(provider.getIfAvailable()).thenReturn(broken);
        MetaCrawlerFilter filter=new MetaCrawlerFilter("",provider);
        MockHttpServletRequest req=new MockHttpServletRequest("GET","/");req.setRemoteAddr("8.8.8.8");req.addHeader("User-Agent",MetaBotTrafficTest.FB_HIT);
        MockHttpServletResponse res=new MockHttpServletResponse();filter.doFilter(req,res,(a,b)->b.getWriter().write("passed"));
        assertEquals(403,res.getStatus());assertEquals("Forbidden",res.getContentAsString());
        req=new MockHttpServletRequest("GET","/");req.setRemoteAddr("69.171.230.5");req.addHeader("User-Agent",MetaBotTrafficTest.FB_HIT);
        res=new MockHttpServletResponse();filter.doFilter(req,res,(a,b)->b.getWriter().write("passed"));
        assertEquals("passed",res.getContentAsString());
    }

    @Test void queueOverflowDropsInsteadOfBlocking(){
        com.shortdrama.service.impl.BotTrafficServiceImpl small=new com.shortdrama.service.impl.BotTrafficServiceImpl(jdbc,90,100);
        MockHttpServletRequest req=new MockHttpServletRequest("GET","/");req.setRemoteAddr("8.8.8.8");req.addHeader("User-Agent",MetaBotTrafficTest.FB_HIT+" "+marker);
        long start=System.nanoTime();for(int i=0;i<1000;i++)small.record(MetaBotTraffic.Kind.CRAWLER_FAKE,req,403);
        assertTrue(System.nanoTime()-start<2_000_000_000L);
        small.record(MetaBotTraffic.Kind.NORMAL,req,200);small.record(MetaBotTraffic.Kind.IN_APP_BROWSER,req,200);
        assertEquals(100,small.flush());
        assertEquals(900L,((Number)small.summary(new HashMap<>()).get("dropped")).longValue());
    }
}
