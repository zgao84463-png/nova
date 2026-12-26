package com.shortdrama;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shortdrama.utils.AdminTime;
import com.shortdrama.utils.TrafficValues;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collections;
import java.util.Arrays;
import org.junit.jupiter.api.Test;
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

@SpringBootTest(properties={"app.logs.enabled=false","app.logs.archive-enabled=false","app.job-recovery-enabled=false",
        "app.google-client-id=","app.google-client-secret=","app.traffic.queue-enabled=false","app.traffic.delivery-enabled=false"})
@AutoConfigureMockMvc
@Transactional
class SystemViewsIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper mapper;
    private static final String LOGS="/api/admin/logs", BOTS="/api/admin/bot-traffic";
    private final String tag=TrafficValues.uuid();
    private final LocalDate day=LocalDate.of(2021,4,16);
    private final LocalDateTime start=AdminTime.utcStart(day);
    private final MockHttpSession owner=admin();

    private static MockHttpSession admin() {
        MockHttpSession session=new MockHttpSession();
        session.setAttribute("NOVA_ADMIN_AUTH",true);
        return session;
    }
    private MockHttpServletRequestBuilder request(String path) {
        return get(path).param("from",day.toString()).param("to",day.toString());
    }
    private JsonNode read(MockHttpServletRequestBuilder query) throws Exception { return read(query,owner); }
    private JsonNode read(MockHttpServletRequestBuilder query,MockHttpSession session) throws Exception {
        byte[] body=mvc.perform(query.session(session)).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        return mapper.readTree(body).get("data");
    }
    private void log(int serial,LocalDateTime created,String level,int status,int duration,String message) {
        jdbc.update("INSERT INTO nova_system_log(id,created_at,level,category,module,trace_id,method,path,status,duration_ms,actor,message,exception_class,reason,stack) "+
                "VALUES(?,?,?,'ACCESS',?,?,'GET','/api/example',?,?,'ADMIN',?,'','','')",
                String.format("%s%04d",tag.substring(0,28),serial),created,level,tag,tag,status,duration,message);
    }
    private MockHttpServletRequestBuilder logs() { return request(LOGS).param("module",tag); }
    private void bot(LocalDateTime created,String ip,String path,String ua,boolean blocked) {
        jdbc.update("INSERT INTO nova_bot_traffic(created_at,action,kind,status,ip,method,path,ua) VALUES(?,?,?,?,?,'GET',?,?)",
                created,blocked?"BLOCKED":"ALLOWED",blocked?"AI_AGENT":"CRAWLER_VERIFIED",blocked?403:200,ip,path,ua);
    }
    @Test void logSearchTreatsWildcardsLiterallyAndKeepsFacetCounts() throws Exception {
        log(1,start,"INFO",200,22,"ordinary");
        log(2,start.plusSeconds(1),"ERROR",503,1000,"failure %_! example");
        log(3,start.plusSeconds(2),"WARN",404,999,"failure xy! example");
        log(4,start.plusDays(1),"WARN",400,1200,"outside");
        assertEquals(1,read(logs().param("q","%_!")).get("total").asInt());
        JsonNode filtered=read(logs().param("level","ERROR"));
        assertEquals(1,filtered.get("total").asInt());
        assertEquals(1,filtered.get("levels").size());
        assertEquals(3,filtered.get("levelCounts").size());
        assertEquals(1,filtered.get("levelCounts").get("INFO").asInt());
        assertEquals(1,read(logs().param("http","5xx").param("min_ms","1000")).get("total").asInt());
        assertEquals(0,read(logs().param("http","4xx").param("min_ms","1000")).get("total").asInt());
        mvc.perform(logs().session(owner).param("min_ms","-1")).andExpect(status().isBadRequest());
        mvc.perform(logs().session(owner).param("http","other")).andExpect(status().isBadRequest());
    }
    @Test void logBookmarksHoldAcrossInsertsTiesJumpsAndScopeChanges() throws Exception {
        for(int i=1;i<=7;i++) log(i,start,"INFO",200,5,"m"+i);
        JsonNode first=read(logs().param("size","2"));
        String token=first.path("snapshot").asText();
        assertFalse(token.isEmpty());
        log(8,start.plusSeconds(1),"ERROR",503,5,"new");
        JsonNode second=read(logs().param("size","2").param("page","2").param("snapshot",token));
        assertEquals(7,second.get("total").asInt());
        assertEquals("m5",second.at("/items/0/message").asText());
        assertEquals("m4",second.at("/items/1/message").asText());
        JsonNode last=read(logs().param("size","2").param("page","99").param("snapshot",token));
        assertEquals("m1",last.at("/items/0/message").asText());
        assertEquals(1,last.get("items").size());
        assertEquals("m7",read(logs().param("size","2").param("snapshot",token)).at("/items/0/message").asText());
        assertEquals(8,read(logs().param("size","2").param("snapshot",token),admin()).path("total").asInt());
        assertEquals(1,read(logs().param("size","2").param("snapshot",token).param("level","ERROR")).path("total").asInt());
        assertEquals(8,read(logs().param("size","2")).path("total").asInt());
        mvc.perform(logs().param("snapshot",token)).andExpect(status().isForbidden());
    }
    @Test void botDetailsAgreeWithRankingsAndCanStillUsePrefixSearch() throws Exception {
        String longValue=String.join("",Collections.nCopies(18,"ExampleAgent1234"));
        bot(start.minusSeconds(1),"192.0.2.1","/","before",true);
        bot(start,"192.0.2.1","/",longValue,true);
        bot(start.plusHours(1),"192.0.2.10","/item",longValue+"abc",false);
        bot(start.plusDays(1).minusSeconds(1),"192.0.2.11","/Item","other",true);
        bot(start.plusDays(1),"192.0.2.1","/","outside",true);
        JsonNode summary=read(request(BOTS+"/summary"));
        assertEquals(3,summary.at("/range/total").asInt());
        assertEquals(2,summary.at("/trend/0/blocked").asInt());
        assertEquals(1,summary.at("/trend/0/allowed").asInt());
        assertEquals(3,summary.get("topPaths").size());
        String through=summary.path("throughId").asText();
        assertFalse(through.isEmpty());
        bot(start.plusHours(2),"192.0.2.1","/",longValue,true);
        assertEquals(4,read(request(BOTS).param("path","/")).get("total").asInt());
        assertEquals(3,read(request(BOTS).param("ip","192.0.2.1").param("throughId",through)).get("total").asInt());
        assertEquals(1,read(request(BOTS).param("exact","ip").param("ip","192.0.2.1").param("throughId",through)).get("total").asInt());
        assertEquals(1,read(request(BOTS).param("exact","path").param("path","/").param("throughId",through)).get("total").asInt());
        assertEquals(1,read(request(BOTS).param("exact","path").param("path","/Item")).get("total").asInt());
        assertEquals(1,read(request(BOTS).param("exact","q").param("q",longValue).param("throughId",through)).get("total").asInt());
        assertEquals(2,read(request(BOTS).param("exact","q").param("q",longValue)).get("total").asInt());
        mvc.perform(request(BOTS).session(owner).param("q",longValue)).andExpect(status().isBadRequest());
        mvc.perform(request(BOTS).session(owner).param("exact","unsupported")).andExpect(status().isBadRequest());
        mvc.perform(request(BOTS).session(owner).param("throughId","-1")).andExpect(status().isBadRequest());
        mvc.perform(request(BOTS).session(owner).param("exact","path")).andExpect(status().isBadRequest());
    }
    @Test void deferredRanksUseTheOriginalBoundAndNeverExposeOtherDimensions() throws Exception {
        bot(start,"192.0.2.2","/a","SampleAgent",true);
        bot(start.plusSeconds(1),"192.0.2.2","/a","SampleAgent",false);
        JsonNode overview=read(request(BOTS+"/summary").param("view","overview"));
        assertTrue(overview.path("ranksDeferred").asBoolean());
        assertFalse(overview.has("topIps") || overview.has("topUas") || overview.has("topPaths"));
        String limit=overview.get("throughId").asText();
        bot(start.plusHours(1),"192.0.2.2","/a","SampleAgent",true);
        for (String key : Arrays.asList("ip","ua","path")) {
            JsonNode ranked=read(request(BOTS+"/ranking").param("by",key).param("throughId",limit));
            assertEquals(2, ranked.at("/items/0/total").asInt());
            assertEquals(1, ranked.at("/items/0/blocked").asInt());
            assertEquals(1, ranked.at("/items/0/allowed").asInt());
            for (String column : Arrays.asList("ip","ua","path")) {
                assertEquals(column.equals(key), ranked.at("/items/0").has(column));
            }
        }
        assertEquals(3,read(request(BOTS+"/summary")).at("/topIps/0/total").asInt());
        mvc.perform(request(BOTS+"/ranking").session(owner).param("by","other").param("throughId",limit)).andExpect(status().isBadRequest());
        mvc.perform(request(BOTS+"/ranking").session(owner).param("by","ip")).andExpect(status().isBadRequest());
        mvc.perform(request(BOTS+"/ranking").param("by","ip").param("throughId",limit)).andExpect(status().isForbidden());
    }
    @Test void botOverviewUsesOneCalendarAndHonorsEmptyPeriods() throws Exception {
        LocalDate today=AdminTime.today();
        for(int offset:new int[]{0,1,6,7,29,30}) {
            bot(AdminTime.utcStart(today.minusDays(offset)),"192.0.2.9","/day","Example",true);
        }
        JsonNode summary=read(get(BOTS+"/summary"));
        for(String metric:new String[]{"total","blocked","allowed","AI_AGENT","CRAWLER_VERIFIED"}) {
            long sum=0,seven=0;
            int i=0;
            for(JsonNode row:summary.get("trend")) {
                sum+=row.path(metric).asLong();
                if(i++>=23)seven+=row.path(metric).asLong();
            }
            assertEquals(sum,summary.path("last30").path(metric).asLong());
            assertEquals(sum,summary.path("range").path(metric).asLong());
            assertEquals(seven,summary.path("last7").path(metric).asLong());
            assertEquals(summary.get("trend").get(29).path(metric).asLong(),summary.path("today").path(metric).asLong());
        }
        JsonNode empty=read(request(BOTS+"/summary"));
        assertEquals(0,empty.at("/range/total").asInt());
        assertEquals(1,empty.get("trend").size());
        assertEquals(0,empty.get("topIps").size());
        assertEquals("0",empty.path("throughId").asText());
        assertEquals(summary.get("today"),empty.get("today"));
        mvc.perform(get(BOTS+"/summary").session(owner).param("from","2026-01-01").param("to","2027-01-02")).andExpect(status().isBadRequest());
    }
    @Test void botPaginationIgnoresNewerRowsUntilRefreshAndNeverSharesWithAnotherSession() throws Exception {
        for(int i=0;i<6;i++)bot(start.plusSeconds(i),"192.0.2.2","/sample/"+i,tag,true);
        JsonNode first=read(request(BOTS).param("size","2"));
        String token=first.path("snapshot").asText();
        assertFalse(token.isEmpty());
        bot(start.plusSeconds(8),"192.0.2.2","/new",tag,true);
        JsonNode page=read(request(BOTS).param("size","2").param("page","2").param("snapshot",token));
        assertEquals(6,page.get("total").asInt());
        assertEquals("/sample/3",page.at("/items/0/path").asText());
        assertEquals(7,read(request(BOTS).param("size","2").param("snapshot",token),admin()).get("total").asInt());
        assertEquals(7,read(request(BOTS).param("size","2")).get("total").asInt());
        mvc.perform(request(BOTS).param("snapshot",token)).andExpect(status().isForbidden());
    }
}
