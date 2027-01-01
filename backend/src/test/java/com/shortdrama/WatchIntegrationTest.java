package com.shortdrama;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shortdrama.service.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import javax.servlet.http.Cookie;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"app.job-recovery-enabled=false","app.google-client-id=","app.google-client-secret=","app.traffic.queue-enabled=false","app.traffic.delivery-enabled=false"})
@AutoConfigureMockMvc
@Transactional
class WatchIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    @Autowired WatchService watches;
    @Autowired WatchAnalyticsService analytics;
    @Autowired AdminUserService users;
    @Autowired AdminCatalogService catalog;
    int drama;
    long start;
    @BeforeEach void fixture() {
        drama=TestCatalogFixture.create(catalog,jdbc,"观看分析测试","测试");start=System.currentTimeMillis()-120000;
        for(String subject:Arrays.asList("watch-test-a","watch-test-b"))jdbc.update("INSERT INTO nova_user(subject,display_name,email,status,account_kind) VALUES (?,?,?,'ACTIVE','EMAIL')",subject,subject,subject+"@example.test");
    }
    WatchService.Snapshot snapshot(String id,int seq,String event,double position,double watched) {
        WatchService.Snapshot s=new WatchService.Snapshot();s.sessionId=id;s.sequence=seq;s.event=event;s.dramaId=drama;s.episode=1;s.position=position;s.duration=200;s.watchedSeconds=watched;s.startedAt=start;s.occurredAt=start+seq*10000;return s;
    }
    String id(){return UUID.randomUUID().toString().replace("-","");}
    MockHttpSession admin(){MockHttpSession s=new MockHttpSession();s.setAttribute("NOVA_ADMIN_AUTH",true);s.setAttribute("NOVA_ADMIN_NAME","test");return s;}
    Map<String,String> filter(){Map<String,String> f=new HashMap<>();f.put("dramaId",""+drama);f.put("from",LocalDate.now(ZoneOffset.UTC).minusDays(1).toString());f.put("to",LocalDate.now(ZoneOffset.UTC).toString());return f;}
    @SuppressWarnings("unchecked") Map<String,Object> summary(Map<String,Object> report){return (Map<String,Object>)report.get("summary");}
    @SuppressWarnings("unchecked") List<Map<String,Object>> items(Map<String,Object> page){return (List<Map<String,Object>>)page.get("items");}
    long n(Map<String,Object> row,String key){return ((Number)row.get(key)).longValue();}

    @Test void exitRecordsPositionWallTimeAndOneActivityWithoutPaymentOrPixels() throws Exception {
        long views=jdbc.queryForObject("SELECT views FROM nova_drama WHERE id=?",Long.class,drama);
        String id=id();long orders=jdbc.queryForObject("SELECT COUNT(*) FROM nova_payment_order",Long.class),events=jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_event",Long.class);
        watches.record("watch-test-a",snapshot(id,1,"START",0,0));
        watches.record("watch-test-a",snapshot(id,2,"HEARTBEAT",80,12));
        WatchService.Snapshot exit=snapshot(id,3,"CLOSE",45.5,15.25);watches.record("watch-test-a",exit);
        watches.record("watch-test-a",exit);watches.record("watch-test-a",snapshot(id,4,"HEARTBEAT",99,30));
        Map<String,Object> row=jdbc.queryForMap("SELECT * FROM nova_watch_session WHERE id=?",id);
        assertEquals(45.5,((Number)row.get("position_seconds")).doubleValue());assertEquals(80,((Number)row.get("max_position_seconds")).doubleValue());assertEquals(15.25,((Number)row.get("watched_seconds")).doubleValue());
        assertEquals(3,((Number)row.get("sequence_number")).intValue());assertEquals("CLOSE",row.get("exit_reason"));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_account_activity WHERE watch_session_id=?",Integer.class,id));
        Map<String,Object> activity=items(users.activityPage("watch-test-a",1,20,RevenueAccess.ADMIN)).get(0);
        assertEquals("WATCH_EXIT",activity.get("event_name"));assertEquals("观看分析测试",activity.get("drama_title"));assertEquals(45.5,((Number)activity.get("position_seconds")).doubleValue());
        assertEquals(orders,jdbc.queryForObject("SELECT COUNT(*) FROM nova_payment_order",Long.class));assertEquals(events,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_event",Long.class));
        assertEquals(views+1,jdbc.queryForObject("SELECT views FROM nova_drama WHERE id=?",Long.class,drama));
        assertEquals(views+2,watches.record("watch-test-a",snapshot(id(),1,"START",0,0)));
    }

    @Test void finalCanArriveBeforeStartAndOlderSequencesCannotOverwriteIt() {
        String id=id();watches.record("watch-test-a",snapshot(id,3,"PAGE_LEAVE",90,20));
        watches.record("watch-test-a",snapshot(id,1,"START",0,0));watches.record("watch-test-a",snapshot(id,2,"HEARTBEAT",20,10));
        assertEquals("PAGE_LEAVE",jdbc.queryForObject("SELECT exit_reason FROM nova_watch_session WHERE id=?",String.class,id));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_account_activity WHERE watch_session_id=?",Integer.class,id));
        String live=id();watches.record("watch-test-a",snapshot(live,2,"HEARTBEAT",80,12));watches.record("watch-test-a",snapshot(live,1,"START",0,0));
        assertEquals(80,jdbc.queryForObject("SELECT position_seconds FROM nova_watch_session WHERE id=?",Double.class,live));
    }

    @Test void csrfIdentityOwnershipAndDisabledUsersAreEnforced() throws Exception {
        String id=id();WatchService.Snapshot s=snapshot(id,1,"START",0,0);
        mvc.perform(post("/api/me/playback").with(oidcLogin().idToken(t->t.subject("watch-test-a"))).contentType("application/json").content(json.writeValueAsString(s))).andExpect(status().isForbidden());
        String body=json.writeValueAsString(s);body=body.substring(0,body.length()-1)+",\"subject\":\"watch-test-b\",\"eventName\":\"Purchase\"}";
        mvc.perform(post("/api/me/playback").with(oidcLogin().idToken(t->t.subject("watch-test-a"))).with(csrf()).contentType("application/json").content(body)).andExpect(status().isOk());
        assertEquals("watch-test-a",jdbc.queryForObject("SELECT subject FROM nova_watch_session WHERE id=?",String.class,id));
        ResponseStatusException other=assertThrows(ResponseStatusException.class,()->watches.record("watch-test-b",snapshot(id,2,"CLOSE",20,10)));assertEquals(404,other.getStatus().value());
        WatchService.Snapshot wrong=snapshot(id,2,"CLOSE",20,10);wrong.episode=2;assertEquals(409,assertThrows(ResponseStatusException.class,()->watches.record("watch-test-a",wrong)).getStatus().value());
        jdbc.update("UPDATE nova_user SET status='DISABLED' WHERE subject='watch-test-a'");
        assertEquals(403,assertThrows(ResponseStatusException.class,()->watches.record("watch-test-a",snapshot(id,2,"CLOSE",20,10))).getStatus().value());
        for(String route:Arrays.asList("report","groups","sessions")){
            mvc.perform(get("/api/admin/watch/"+route)).andExpect(status().isForbidden());
            MockHttpSession operator=new MockHttpSession();operator.setAttribute("NOVA_OPERATOR_ID",1L);
            mvc.perform(get("/api/admin/watch/"+route).session(operator)).andExpect(status().isForbidden());
            mvc.perform(get("/api/admin/watch/"+route).session(admin())).andExpect(status().isOk());
        }
    }

    @Test void rejectsInvalidDataAndBoundsWatchedTimeAndSeekPosition() {
        for(int i=0;i<8;i++){
            WatchService.Snapshot s=snapshot(id(),1,"START",0,0);
            switch(i){case 0:s.position=Double.NaN;break;case 1:s.duration=Double.POSITIVE_INFINITY;break;case 2:s.watchedSeconds=-1;break;case 3:s.sessionId="invalid";break;case 4:s.event="Purchase";break;case 5:s.occurredAt=s.startedAt-1;break;case 6:s.startedAt=System.currentTimeMillis()-8L*86400000;break;default:s.episode=99999;}
            assertThrows(ResponseStatusException.class,()->watches.record("watch-test-a",s));
        }
        String id=id();WatchService.Snapshot s=snapshot(id,1,"CLOSE",300,400);watches.record("watch-test-a",s);
        assertEquals(200,jdbc.queryForObject("SELECT position_seconds FROM nova_watch_session WHERE id=?",Double.class,id));
        assertEquals(11,jdbc.queryForObject("SELECT watched_seconds FROM nova_watch_session WHERE id=?",Double.class,id));
    }

    @Test void analyticsDedupeCohortsFiltersPaginationCompletionAndUnknownExits() throws Exception {
        String a=id(),b=id(),c=id();watches.record("watch-test-a",snapshot(a,1,"CLOSE",40,8));
        WatchService.Snapshot ended=snapshot(b,1,"ENDED",200,9);ended.episode=2;watches.record("watch-test-a",ended);
        watches.record("watch-test-b",snapshot(c,1,"HEARTBEAT",100,5));
        jdbc.update("UPDATE nova_watch_session SET updated_at=DATE_SUB(UTC_TIMESTAMP(3),INTERVAL 3 MINUTE) WHERE id=?",c);
        Map<String,String> f=filter();Map<String,Object> s=summary(analytics.report(f));
        assertEquals(3,n(s,"sessions"));assertEquals(2,n(s,"viewers"));assertEquals(1,n(s,"completed"));assertEquals(1,n(s,"exits"));assertEquals(22,n(s,"watchedSeconds"));
        f.put("dimension","episode");f.put("size","1");assertEquals(2,n(analytics.groups(f),"total"));f.put("page","999");assertEquals(2,n(analytics.groups(f),"page"));
        f.put("page","1");f.put("state","INTERRUPTED");Map<String,Object> interrupted=items(analytics.sessions(f)).get(0);assertNull(interrupted.get("exitedAt"));assertNotNull(interrupted.get("lastSeenAt"));assertEquals(1,n(analytics.sessions(f),"total"));
        f.put("state","CLOSE");assertEquals(1,n(analytics.sessions(f),"total"));f.put("q","watch-test-b");assertEquals(0,n(analytics.sessions(f),"total"));
        f.put("state","");assertEquals(1,n(analytics.sessions(f),"total"));f.put("accountKind","GOOGLE");assertEquals(0,n(analytics.sessions(f),"total"));
        for(Map<String,String> invalid:Arrays.asList(Collections.singletonMap("state","Purchase"),Collections.singletonMap("from","bad"),Collections.singletonMap("size","101"),Collections.singletonMap("sort","id;DROP TABLE"))){Map<String,String> query=filter();query.putAll(invalid);assertThrows(ResponseStatusException.class,()->analytics.sessions(query));}
        Map<String,String> invalid=filter();invalid.put("from","2020-01-01");assertThrows(ResponseStatusException.class,()->analytics.report(invalid));
        // The cohort is selected by started_at, not by a later exit date.
        jdbc.update("UPDATE nova_watch_session SET started_at=? WHERE id=?",LocalDate.now(ZoneOffset.UTC).minusDays(3).atStartOfDay(),a);
        assertEquals(2,n(summary(analytics.report(filter())),"sessions"));
    }

    @Test void guestMeasurementsFollowAccountMergeAndOptOutIsRespected() throws Exception {
        MvcResult g=mvc.perform(get("/api/auth/me")).andExpect(status().isOk()).andReturn();
        MockHttpSession session=(MockHttpSession)g.getRequest().getSession();String token=session.getAttribute(AccountIdentityService.COOKIE).toString();Cookie cookie=new Cookie(AccountIdentityService.COOKIE,token);
        String guest=jdbc.queryForObject("SELECT subject FROM nova_guest_identity WHERE token_hash=?",String.class,ConversionPayloadBuilder.hash(token));
        String id=id();mvc.perform(post("/api/me/playback").session(session).cookie(cookie).with(csrf()).contentType("application/json").content(json.writeValueAsString(snapshot(id,1,"CLOSE",20,4)))).andExpect(status().isOk());
        String email="watch-merge-"+id()+"@example.test";
        jdbc.update("INSERT INTO nova_email_account(email,subject,password_hash) VALUES (?,'watch-test-a','legacy-unused')",email);
        mvc.perform(post("/api/auth/login").with(request->{request.setRemoteAddr("watch-test-"+id());return request;}).session(session).cookie(cookie).with(csrf()).contentType("application/json").content(json.writeValueAsString(Collections.singletonMap("email",email)))).andExpect(status().isOk());
        assertEquals("watch-test-a",jdbc.queryForObject("SELECT subject FROM nova_watch_session WHERE id=?",String.class,id));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_account_activity WHERE watch_session_id=? AND subject=?",Integer.class,id,guest));
        session.setAttribute("NOVA_SITE_MEASUREMENT",Boolean.FALSE);String ignored=id();
        mvc.perform(post("/api/me/playback").session(session).with(csrf()).contentType("application/json").content(json.writeValueAsString(snapshot(ignored,1,"START",0,0)))).andExpect(status().isOk());
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_watch_session WHERE id=?",Integer.class,ignored));
    }

    @Test void deletingUsersOrDramaDoesNotLeaveWatchData() {
        String a=id();watches.record("watch-test-a",snapshot(a,1,"CLOSE",20,3));users.delete("watch-test-a");
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_watch_session WHERE id=?",Integer.class,a));
        String b=id();watches.record("watch-test-b",snapshot(b,1,"CLOSE",20,3));catalog.delete(drama);
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_watch_session WHERE id=?",Integer.class,b));
        assertDoesNotThrow(()->users.activityPage("watch-test-b",1,20,RevenueAccess.ADMIN));
    }

    @Test void limitsNewSessionsButStillAcceptsTheFinalCheckpointOfAnExistingSession() {
        List<Object[]> batch=new ArrayList<>();String first=id();
        LocalDateTime time=LocalDateTime.ofInstant(Instant.ofEpochMilli(start),ZoneOffset.UTC);
        for(int i=0;i<300;i++)batch.add(new Object[]{i==0?first:id(),"watch-test-a",drama,time,time,time,time});
        jdbc.batchUpdate("INSERT INTO nova_watch_session(id,subject,drama_id,episode_number,sequence_number,last_event,started_at,occurred_at,received_at,updated_at) VALUES (?,?,?,1,1,'START',?,?,?,?)",batch);
        assertEquals(429,assertThrows(ResponseStatusException.class,()->watches.record("watch-test-a",snapshot(id(),1,"START",0,0))).getStatus().value());
        assertDoesNotThrow(()->watches.record("watch-test-a",snapshot(first,2,"CLOSE",40,10)));
        assertEquals("CLOSE",jdbc.queryForObject("SELECT exit_reason FROM nova_watch_session WHERE id=?",String.class,first));
    }

    @Test @Transactional(propagation=Propagation.NOT_SUPPORTED)
    void simultaneousFinalRetriesCreateOnlyOneExit() throws Exception {
        ExecutorService pool=Executors.newFixedThreadPool(6);
        try{
            String id=id();CountDownLatch gate=new CountDownLatch(1);List<Future<?>> futures=new ArrayList<>();
            for(int i=0;i<6;i++)futures.add(pool.submit(()->{gate.await();watches.record("watch-test-a",snapshot(id,3,"CLOSE",42,10));return null;}));
            gate.countDown();for(Future<?> f:futures)f.get(20,TimeUnit.SECONDS);
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_account_activity WHERE watch_session_id=?",Integer.class,id));
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_watch_session WHERE id=?",Integer.class,id));
        }finally{pool.shutdownNow();pool.awaitTermination(20,TimeUnit.SECONDS);catalog.delete(drama);for(String s:Arrays.asList("watch-test-a","watch-test-b"))users.delete(s);}
    }
}
