package com.shortdrama;

import com.shortdrama.config.*;
import com.shortdrama.service.*;
import com.shortdrama.utils.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import java.util.concurrent.*;
import java.nio.charset.StandardCharsets;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.mock.mockito.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.*;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Two real schemas; all Stripe network calls replaced, no real charges or conversion calls. */
@SpringBootTest(properties={"app.job-recovery-enabled=false","app.google-client-id=","app.google-client-secret=","app.logs.enabled=false","app.catalog.translation-enabled=false","app.billing.mode=stripe_test",
 "app.stripe.secret-key=sk_test_123456789012345678901234567890","app.stripe.publishable-key=pk_test_123456789012345678901234567890","app.stripe.webhook-secret=whsec_123456789012345678901234567890"})
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named="APP_SITE_DATABASES",matches=".+")
class SiteWorkspaceIntegrationTest {
 static final String NOVA=BillingSites.PRIMARY,GLOWS="glowsshort.com";
 @Autowired JdbcTemplate jdbc;@Autowired MockMvc mvc;@Autowired BillingService billing;@Autowired SiteBillingService plans;
 @Autowired StripeProperties stripeConfig;@Autowired SiteWebhookService webhooks;@Autowired R2StorageService storage;
 @Autowired PlaybackQualityService quality;
 @Autowired SystemLogService systemLogs;
 @Test void systemPageBookmarksNeverCrossTheSelectedSite() {
  String marker="/test-system-scope/"+TrafficValues.uuid();
  Map<String,String> q=new HashMap<>();
  q.put("from",AdminTime.today().toString());
  q.put("to",AdminTime.today().toString());
  q.put("path",marker);
  q.put("size","1");
  String session=TrafficValues.uuid();
  try {
   for(String site:Arrays.asList(NOVA,GLOWS)) scoped(site,()->{
    for(int i=0;i<(NOVA.equals(site)?3:2);i++) {
     jdbc.update("INSERT INTO nova_bot_traffic(created_at,action,kind,ip,path) VALUES(?,?,?,?,?)",
             TrafficValues.now(),"BLOCKED","AI_AGENT","192.0.2.9",marker);
     jdbc.update("INSERT INTO nova_bot_traffic(created_at,action,kind,ip,path) VALUES(?,?,?,?,?)",
             AdminTime.utcStart(AdminTime.today().minusDays(5)),"BLOCKED","AI_AGENT","192.0.2.9",marker);
     jdbc.update("INSERT INTO nova_system_log(id,created_at,level,category,module,trace_id,method,path,status,duration_ms,actor,message,exception_class,reason,stack) "+
             "VALUES(?,?,'INFO','ACCESS','HTTP','','GET',?,200,12,'ADMIN',?,'','','')",
             TrafficValues.uuid(),TrafficValues.now(),marker,site);
    }
   });
   Map<String,String> period=new HashMap<>();
   period.put("view","overview");
   period.put("from",AdminTime.today().minusDays(5).toString());
   period.put("to",period.get("from"));
   for(String site:Arrays.asList(NOVA,GLOWS,NOVA,GLOWS)) scoped(site,()->{
    Map<?,?> selected=(Map<?,?>)bots.summary(period).get("range");
    assertEquals(NOVA.equals(site)?3L:2L,selected.get("total"));
   });
   scoped(NOVA,()->{
    String logToken=(String)systemLogs.search(q,session).get("snapshot");
    String botToken=(String)bots.search(q,session).get("snapshot");
    assertNotNull(logToken);
    assertNotNull(botToken);
    scoped(GLOWS,()->{
     q.put("snapshot",logToken);
     Map<String,Object> other=systemLogs.search(q,session);
     assertEquals(2L,other.get("total"));
     assertNotEquals(logToken,other.get("snapshot"));
     assertTrue(other.get("items").toString().contains(GLOWS));
     q.put("snapshot",botToken);
     other=bots.search(q,session);
     assertEquals(2L,other.get("total"));
     assertNotEquals(botToken,other.get("snapshot"));
    });
   });
  } finally {
   for(String site:Arrays.asList(NOVA,GLOWS)) scoped(site,()->{
    jdbc.update("DELETE FROM nova_bot_traffic WHERE path=?",marker);
    jdbc.update("DELETE FROM nova_system_log WHERE path=?",marker);
   });
  }
 }
 @Test void playbackQualityUsesIndependentVisitAndReportingScopes() throws Exception {
  Map<String,Object> link=new HashMap<>();
  link.put("id",7001921L);link.put("drama_id",886);link.put("operator_name","fixture");
  for(String site:Arrays.asList(NOVA,GLOWS)) scoped(site,()->{
   quality.start(token,link,site.equals(NOVA)?"iPhone FBAV/1":"Android Instagram","US");
   jdbc.update("UPDATE nova_playback_quality SET created_at=UTC_TIMESTAMP()-INTERVAL 2 MINUTE WHERE visit_id=?",token);
  });
  for(String site:Arrays.asList(NOVA,GLOWS)) {
   mvc.perform(get("/api/admin/playback-quality").session(admin()).header("X-Nova-Site",site).param("link","7001921").param("group","device"))
    .andExpect(status().isOk()).andExpect(jsonPath("$.data.total.visits").value(1))
    .andExpect(jsonPath("$.data.groups[0].label").value(site.equals(NOVA)?"iOS":"Android"));
   scoped(site,()->jdbc.update("DELETE FROM nova_playback_quality WHERE visit_id=?",token));
  }
 }
 @Autowired BotTrafficService bots;@Autowired OperatorService operators;@Autowired SiteWorkspaceSchemaGuard guard;
 @MockBean StripeClient client;@SpyBean StripeBillingService stripe;
 String token,user,order;
 @BeforeEach void fixtures(){token=UUID.randomUUID().toString().replace("-","");user="ws-"+token;order=token;}
 MockHttpSession admin(){MockHttpSession s=new MockHttpSession();s.setAttribute("NOVA_ADMIN_AUTH",true);return s;}
 void scoped(String site,Runnable task){try(SiteWorkspaceContext.Scope scope=SiteWorkspaceContext.use(site)){task.run();}}
 void createOrder(String site,int amount){scoped(site,()->{
  jdbc.update("INSERT INTO nova_user(subject,display_name) VALUES (?,?)",user,site);
  billing.account(user);
  BillingService.Product p=new BillingService.Product();p.title="Workspace fixture";p.kind="COINS";p.coins=50;p.priceMinor=amount;p.initialPriceMinor=amount;
  plans.save(site,"ws-"+token.substring(0,10),p);
  Map<String,Object> placed=billing.createOrder(user,BillingSites.productId(site,"ws-"+token.substring(0,10)),UUID.randomUUID().toString());
  jdbc.update("UPDATE nova_payment_order SET status='PAID',paid_at=UTC_TIMESTAMP(3) WHERE id=?",placed.get("id"));
 });}
 @Test void sameIdentityHasIndependentWalletAndEntitlement(){
  scoped(NOVA,()->{billing.account(user);jdbc.update("UPDATE nova_wallet SET coins=777,subscription_until=DATE_ADD(UTC_TIMESTAMP(),INTERVAL 10 DAY) WHERE subject=?",user);});
  scoped(GLOWS,()->{billing.account(user);assertEquals(0,jdbc.queryForObject("SELECT coins FROM nova_wallet WHERE subject=?",Integer.class,user));assertNull(jdbc.queryForObject("SELECT subscription_until FROM nova_wallet WHERE subject=?",Object.class,user));});
  scoped(NOVA,()->assertEquals(777,jdbc.queryForObject("SELECT coins FROM nova_wallet WHERE subject=?",Integer.class,user)));
 }
 @Test void paymentTotalsAndOrdersNeverMerge(){createOrder(NOVA,999);createOrder(GLOWS,2999);
  scoped(NOVA,()->assertEquals(999,jdbc.queryForObject("SELECT SUM(price_minor) FROM nova_payment_order WHERE subject=? AND status='PAID'",Integer.class,user)));
  scoped(GLOWS,()->assertEquals(2999,jdbc.queryForObject("SELECT SUM(price_minor) FROM nova_payment_order WHERE subject=? AND status='PAID'",Integer.class,user)));
 }
 @Test void guestCheckoutCookieCannotBeReplayedOnOtherSite() throws Exception {
  for(String host:Arrays.asList(NOVA,GLOWS)){
   MockHttpSession session=new MockHttpSession();
   mvc.perform(post("/api/billing/guest-checkout").session(session).with(r->{r.setServerName(host);return r;})
       .with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf()))
       .andExpect(host.equals(NOVA)?status().isUnauthorized():status().isOk());
   if(host.equals(NOVA)) {
    mvc.perform(get("/api/auth/me").session(session).with(r->{r.setServerName(host);return r;})).andExpect(status().isOk());
    String hash=ConversionPayloadBuilder.hash((String)session.getAttribute(AccountIdentityService.COOKIE));
    scoped(NOVA,()->jdbc.update("INSERT INTO nova_account_activity(subject,event_name,content_id,created_at) SELECT subject,'REGISTER','guest_checkout',UTC_TIMESTAMP() FROM nova_guest_identity WHERE token_hash=?",hash));
   }
   javax.servlet.http.Cookie cookie=new javax.servlet.http.Cookie(AccountIdentityService.COOKIE,(String)session.getAttribute(AccountIdentityService.COOKIE));
   mvc.perform(get("/api/billing/account").cookie(cookie).with(r->{r.setServerName(host);return r;})).andExpect(status().isOk());
   mvc.perform(get("/api/billing/account").cookie(cookie).with(r->{r.setServerName(host.equals(NOVA)?GLOWS:NOVA);return r;})).andExpect(status().isUnauthorized());
  }
 }
 @Test void publicHostIgnoresForgedAdminHeader() throws Exception {
  mvc.perform(get("/api/billing/products").header("X-Nova-Site",NOVA).with(r->{r.setServerName(GLOWS);return r;})).andExpect(status().isOk()).andExpect(header().string("X-Nova-Site",GLOWS));
  assertEquals(NOVA,SiteWorkspaceContext.current());
 }
 @Test void unknownHostFailsClosed() throws Exception {mvc.perform(get("/api/billing/products").with(r->{r.setServerName("unknown.example");return r;})).andExpect(status().isBadRequest());}
 @Test void stripeMonitorGroupsOnlyFailuresOnSelectedSite() throws Exception {
   String id=TrafficValues.uuid();
   String url="/api/admin/stripe-monitor/records?from=2024-02-29&to=2024-02-29&currency=USD"+
       "&stage=renewal&view=invoices&settlement=unmatched";
   String environment=stripeConfig.isTest() ? "test" : "live";
   try {
     scoped(GLOWS,()->jdbc.update("INSERT INTO nova_payment_failure(dedupe_key,environment,source,stage,"+
         "event_type,invoice_id,currency,message,reason,advice,happened_at,created_at) VALUES (?,?,'STRIPE','RENEWAL',"+
         "'invoice.payment_failed',?,'USD','','','','2024-02-29 09:00:00','2024-02-29 09:00:00')",id,environment,"in_"+id));
     mvc.perform(get(url).session(admin())).andExpect(status().isOk())
         .andExpect(jsonPath("$.data.summary.groupsTotal").value(0));
     mvc.perform(get(url).session(admin()).header("X-Nova-Site",GLOWS)).andExpect(status().isOk())
         .andExpect(jsonPath("$.data.summary.groupsTotal").value(1))
         .andExpect(jsonPath("$.data.summary.unmatched").value(1))
         .andExpect(jsonPath("$.data.total").value(1))
         .andExpect(jsonPath("$.data.items[0].groupKey").doesNotExist());
   } finally {
     scoped(GLOWS,()->jdbc.update("DELETE FROM nova_payment_failure WHERE dedupe_key=?",id));
   }
 }
 @Test void stripeMonitorReadsOnlyCurrentSiteEvents() throws Exception {
   String event="evt_monitor"+UUID.randomUUID().toString().replace("-","");
   Integer initial=jdbc.queryForObject("SELECT COUNT(*) FROM nova_stripe_event WHERE processed_at>=UTC_TIMESTAMP(3)-INTERVAL 24 HOUR",Integer.class);
   scoped(GLOWS,()->jdbc.update("INSERT INTO nova_stripe_event(id,event_type,processed_at) VALUES (?,'test',UTC_TIMESTAMP(3))",event));
   try {
     mvc.perform(get("/api/admin/stripe-monitor/site").session(admin()))
        .andExpect(status().isOk()).andExpect(jsonPath("$.data.webhooks.processed").value(initial));
     mvc.perform(get("/api/admin/stripe-monitor/site").session(admin()).header("X-Nova-Site",GLOWS))
        .andExpect(status().isOk()).andExpect(jsonPath("$.data.site").value(GLOWS))
        .andExpect(jsonPath("$.data.webhooks.processed").value(org.hamcrest.Matchers.greaterThanOrEqualTo(1)));
   } finally {
     scoped(GLOWS,()->jdbc.update("DELETE FROM nova_stripe_event WHERE id=?",event));
   }
 }
 @Test void signedInAdminCanSwitch() throws Exception {mvc.perform(get("/api/admin/sites").session(admin()).header("X-Nova-Site",GLOWS)).andExpect(status().isOk()).andExpect(jsonPath("$.data.current").value(GLOWS));}
 @Test void anonymousCannotSwitch() throws Exception {mvc.perform(get("/api/admin/sites").header("X-Nova-Site",GLOWS)).andExpect(status().isForbidden());}
 @Test void unknownWorkspaceFailsClosed() throws Exception {mvc.perform(get("/api/admin/sites").session(admin()).header("X-Nova-Site","unknown.example")).andExpect(status().isBadRequest());}
 @Test void siteHeaderCannotBypassCsrf() throws Exception {mvc.perform(post("/api/admin/billing/products").session(admin()).header("X-Nova-Site",GLOWS).contentType("application/json").content("{}")).andExpect(status().isForbidden());}
 @Test void queryCannotReadAnotherWorkspace(){scoped(GLOWS,()->assertThrows(ResponseStatusException.class,()->plans.products(NOVA)));}
 @Test void sharedOperatorLoginAndRevocationWorkOnBothSites(){
  final long[] id={0};scoped(NOVA,()->{operators.save(null,new HashMap<String,Object>(){{put("username","ws"+token);put("name","fixture");put("password","FixturePassword123");put("enabled",true);}});id[0]=jdbc.queryForObject("SELECT id FROM nova_ad_operator WHERE username=?",Long.class,"ws"+token);jdbc.update("INSERT INTO nova_operator_permission(operator_id,permissions,updated_at) VALUES (?, '[]',UTC_TIMESTAMP())",id[0]);});
  MockHttpSession session=new MockHttpSession();scoped(GLOWS,()->{assertTrue(operators.login("ws"+token,"FixturePassword123",session));assertNotNull(operators.current(session));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_operator_permission WHERE operator_id=?",Integer.class,id[0]));});
  scoped(NOVA,()->jdbc.update("UPDATE nova_ad_operator SET enabled=FALSE,session_version=session_version+1 WHERE id=?",id[0]));
  scoped(GLOWS,()->assertNull(operators.current(session)));
 }
 @Test void r2ObjectNamespacesAreIndependent(){String key="nova/uploads/fixture.mp4";String original=storage.publicUrl(key);
  scoped(GLOWS,()->{assertTrue(storage.publicUrl(key).contains("/sites/"+GLOWS+"/nova/uploads/fixture.mp4"));assertEquals(storage.publicUrl(key),storage.publicUrl("sites/"+GLOWS+"/"+key));assertThrows(ResponseStatusException.class,()->storage.publicUrl("sites/other.example/"+key));});
  assertEquals(original,storage.publicUrl(key));assertFalse(original.contains("/sites/"));assertThrows(ResponseStatusException.class,()->storage.publicUrl("sites/"+GLOWS+"/"+key));
 }
 @Test void asyncScopeSurvivesReuseAndException() throws Exception {ExecutorService worker=Executors.newSingleThreadExecutor();try{
  final Runnable[] captured={null};scoped(GLOWS,()->captured[0]=SiteWorkspaceContext.capture(()->{assertEquals(GLOWS,SiteWorkspaceContext.current());throw new IllegalStateException("fixture");}));
  assertThrows(ExecutionException.class,()->worker.submit(captured[0]).get());assertEquals(NOVA,worker.submit(SiteWorkspaceContext::current).get());
 }finally{worker.shutdownNow();}}
 @Test void blockedDeliveryDoesNotBlockAnotherSiteOrOverlapItsOwnPass() throws Exception {
  ConversionDispatch dispatch=new ConversionDispatch();
  CountDownLatch blocked=new CountDownLatch(1),release=new CountDownLatch(1);
  CompletableFuture<String> other=new CompletableFuture<>();
  try{
   scoped(NOVA,()->assertTrue(dispatch.submit(()->{
    blocked.countDown();
    try{release.await(8,TimeUnit.SECONDS);}catch(InterruptedException e){Thread.currentThread().interrupt();}
   })));
   assertTrue(blocked.await(3,TimeUnit.SECONDS));
   scoped(NOVA,()->assertFalse(dispatch.submit(()->fail("overlap"))));
   scoped(GLOWS,()->assertTrue(dispatch.submit(()->other.complete(SiteWorkspaceContext.current()))));
   assertEquals(GLOWS,other.get(3,TimeUnit.SECONDS));
  }finally{release.countDown();dispatch.stop();}
 }
 @Test void scheduledPlaybackAlertRequiresTwoDistinctPasses() throws Exception {
  PlaybackQualityService checker=new com.shortdrama.service.impl.PlaybackQualityServiceImpl(jdbc);
  SiteWorkspaceScheduling.SiteScheduler scheduler=new SiteWorkspaceScheduling.SiteScheduler();
  scheduler.initialize();
  long linkId=7001922L;
  try {
   for(String site:Arrays.asList(NOVA,GLOWS)) scoped(site,()->{
    Map<String,Object> link=new HashMap<>();
    link.put("id",linkId);link.put("drama_id",7001922);link.put("operator_name","scheduled-fixture");
    for(int i=0;i<30;i++) checker.start(UUID.randomUUID().toString().replace("-",""),link,"iPhone FBAV/1","US");
    jdbc.update("UPDATE nova_playback_quality SET created_at=UTC_TIMESTAMP()-INTERVAL 2 MINUTE WHERE link_id=?",linkId);
   });
   for(int round=1;round<=3;round++){
    if(round==3)for(String site:Arrays.asList(NOVA,GLOWS)) scoped(site,()->
      jdbc.update("UPDATE nova_playback_quality SET playing_ms=900 WHERE link_id=?",linkId));
    scheduler.schedule(checker::check,new Date()).get(10,TimeUnit.SECONDS);
    for(String site:Arrays.asList(NOVA,GLOWS))try(SiteWorkspaceContext.Scope scope=SiteWorkspaceContext.use(site)){
     Map<String,Object> health=checker.alerts();
     assertTrue(((Number)health.get("visits")).intValue()>=30);
     boolean alerted=((Map<?,?>)health.get("active")).keySet().stream().anyMatch(k->k.toString().contains("7001922"));
     assertEquals(round==2,alerted,site+" round "+round);
    }
   }
  }finally{
   scheduler.shutdown();
   for(String site:Arrays.asList(NOVA,GLOWS))scoped(site,()->jdbc.update("DELETE FROM nova_playback_quality WHERE link_id=?",linkId));
  }
 }
 @Test void schedulerVisitsEachWebsiteOnce() throws Exception {SiteWorkspaceScheduling.SiteScheduler scheduler=new SiteWorkspaceScheduling.SiteScheduler();scheduler.initialize();try{
  List<String> visited=Collections.synchronizedList(new ArrayList<>());CountDownLatch latch=new CountDownLatch(2);
  scheduler.schedule(()->{visited.add(SiteWorkspaceContext.current());latch.countDown();},new Date());
  assertTrue(latch.await(3,TimeUnit.SECONDS));assertEquals(Arrays.asList(NOVA,GLOWS),visited);
 }finally{scheduler.shutdown();}}
 @Test void schedulerContinuesAfterOneWebsiteFails() throws Exception {SiteWorkspaceScheduling.SiteScheduler scheduler=new SiteWorkspaceScheduling.SiteScheduler();scheduler.initialize();try{
  CountDownLatch latch=new CountDownLatch(1);scheduler.schedule(()->{if(SiteWorkspaceContext.primary())throw new IllegalStateException("fixture");latch.countDown();},new Date());assertTrue(latch.await(3,TimeUnit.SECONDS));
 }finally{scheduler.shutdown();}}
 @Test void originAndCustomerIdempotencyAreSeparated(){String origin=stripeConfig.getOrigin();scoped(GLOWS,()->{assertEquals(origin+":"+GLOWS,stripeConfig.getOrigin());assertEquals("nova-customer-"+GLOWS+"-",SiteWorkspaceContext.namespace("nova-customer-"));});assertEquals("nova-customer-",SiteWorkspaceContext.namespace("nova-customer-"));}
 @Test void botQueueDoesNotFlushIntoOtherSite(){MockHttpServletRequest r=new MockHttpServletRequest();r.setServerName(GLOWS);r.setRequestURI("/ws-"+token);r.setRemoteAddr("192.0.2.1");scoped(GLOWS,()->bots.record(MetaBotTraffic.Kind.CRAWLER_FAKE,r,403));
  scoped(NOVA,()->{bots.flush();assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_bot_traffic WHERE path=?",Integer.class,"/ws-"+token));});
  scoped(GLOWS,()->{bots.flush();assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_bot_traffic WHERE path=?",Integer.class,"/ws-"+token));});
 }
 byte[] event(String oid,String origin){return ("{\"id\":\"evt_fixture\",\"type\":\"checkout.session.completed\",\"livemode\":false,\"data\":{\"object\":{\"id\":\"cs_fixture\",\"metadata\":{\"order_id\":\""+oid+"\",\"origin\":\""+origin+"\"}}}}").getBytes(StandardCharsets.UTF_8);}
 String signed(byte[] body) throws Exception {String time=Long.toString(java.time.Instant.now().getEpochSecond());Mac mac=Mac.getInstance("HmacSHA256");mac.init(new SecretKeySpec(stripeConfig.getWebhookSecret().getBytes(StandardCharsets.UTF_8),"HmacSHA256"));mac.update((time+".").getBytes(StandardCharsets.UTF_8));StringBuilder hex=new StringBuilder();for(byte b:mac.doFinal(body))hex.append(String.format("%02x",b&255));return "t="+time+",v1="+hex;}
 @Test void invalidSignatureNeverDispatches(){assertThrows(ResponseStatusException.class,()->webhooks.receive(event(order,"nova"),"invalid"));verify(stripe,never()).webhook(any(),any());}
 @Test void validWebhookDispatchesOnlyToOwningSite() throws Exception {createOrder(GLOWS,999);scoped(GLOWS,()->order=jdbc.queryForObject("SELECT id FROM nova_payment_order WHERE subject=?",String.class,user));
  List<String> owners=new ArrayList<>();doAnswer(c->{owners.add(SiteWorkspaceContext.current());return null;}).when(stripe).webhook(any(),any());byte[] body=event(order,"nova:"+GLOWS);webhooks.receive(body,signed(body));assertEquals(Collections.singletonList(GLOWS),owners);assertEquals(NOVA,SiteWorkspaceContext.current());
 }
 @Test void earlyOwnedWebhookRequestsRedelivery() throws Exception {byte[] body=event(order,"nova:"+GLOWS);ResponseStatusException error=assertThrows(ResponseStatusException.class,()->webhooks.receive(body,signed(body)));assertEquals(503,error.getRawStatusCode());}
 @Test void unrelatedWebhookIsIgnored() throws Exception {byte[] body=event(order,"different-app");webhooks.receive(body,signed(body));verify(stripe,never()).webhook(any(),any());}
 @Test void schemaGuardConfirmsSharedViewsAndIndependentTables(){guard.run();}
}
