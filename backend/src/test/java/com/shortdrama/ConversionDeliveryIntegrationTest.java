package com.shortdrama;
import com.shortdrama.utils.TrafficValues;

import com.shortdrama.service.*;
import com.shortdrama.utils.AdminTime;
import java.time.LocalDateTime;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 验证队列发送、重试、撤回、财务保护及租约；发送客户端使用 mock，不接触广告平台。 */
@SpringBootTest(properties={"app.job-recovery-enabled=false","app.google-client-id=","app.google-client-secret=","app.traffic.queue-enabled=false","app.traffic.delivery-enabled=true","app.billing.mode=mock","app.billing.mock-conversions-enabled=true"})
@AutoConfigureMockMvc
@Transactional
class ConversionDeliveryIntegrationTest {
    @Autowired JdbcTemplate jdbc;@Autowired TrafficService traffic;@Autowired ConversionWorker worker;@Autowired BillingService billing;
    @Autowired AdminCatalogService catalogFixture;
    @MockBean ConversionSender sender;
    private MockHttpServletRequest req;private MockHttpServletResponse res;private long link,pixel;
    private Map<String,Object> map(Object... args){Map<String,Object> m=new HashMap<>();for(int i=0;i<args.length;i+=2)m.put(args[i].toString(),args[i+1]);return m;}
    @BeforeEach void seed(){
        TestCatalogFixture.create(catalogFixture,jdbc,"delivery-fixture-"+UUID.randomUUID(),"Delivery fixture");
        jdbc.update("UPDATE nova_billing_product SET enabled=TRUE,deleted=FALSE WHERE id='coins-500'");
        req=new MockHttpServletRequest();res=new MockHttpServletResponse();RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(req,res));String name="delivery-"+UUID.randomUUID();
        jdbc.update("INSERT INTO nova_ad_product(name,enabled) VALUES (?,TRUE)",name);long product=jdbc.queryForObject("SELECT id FROM nova_ad_product WHERE name=?",Long.class,name);
        traffic.savePixel(null,map("productId",product,"name",name,"platform","facebook","pixelCode","123456789","secret","test-only-token","enabled",true));pixel=jdbc.queryForObject("SELECT id FROM nova_ad_pixel WHERE name=?",Long.class,name);
        int drama=jdbc.queryForObject("SELECT drama_id FROM nova_episode ORDER BY drama_id,number LIMIT 1",Integer.class),episode=jdbc.queryForObject("SELECT MIN(number) FROM nova_episode WHERE drama_id=?",Integer.class,drama);
        traffic.saveLink(null,map("name",name,"platform","facebook","productId",product,"dramaId",drama,"episode",episode,"enabled",true));Map<String,Object> l=jdbc.queryForMap("SELECT * FROM nova_ad_link WHERE name=?",name);link=((Number)l.get("id")).longValue();traffic.visit(req,res,map("consent",true,"trafficId",l.get("traffic_id")));
        when(sender.send(anyMap(),anyMap(),anyMap())).thenReturn(new ConversionSender.Result(true,false,"平台已确认接收"));
        traffic.bindUser("delivery-registration-"+UUID.randomUUID(),true);
    }
    @Autowired ConversionQueueService queue;
    @Test void batchesKeepOldestAndPrioritizePurchasesWithoutSendingOrClaimingEarly(){
        long first=task();
        jdbc.update("UPDATE nova_ad_delivery SET next_attempt=UTC_TIMESTAMP()-INTERVAL 1 HOUR WHERE id=?",first);
        String order=livePaidOrder("batch-"+UUID.randomUUID(),TrafficValues.now().minusSeconds(1));
        long purchase=orderTask(order,"Purchase");
        jdbc.update("UPDATE nova_ad_delivery SET next_attempt=UTC_TIMESTAMP()-INTERVAL 1 SECOND WHERE id=?",purchase);
        List<Long> due=queue.due();
        assertEquals(first,due.get(0).longValue());
        assertEquals(purchase,due.get(1).longValue());
        assertEquals(due.size(),new HashSet<>(due).size());
        Map<String,Object> report=queue.health();
        assertTrue(((Number)report.get("oldestSeconds")).longValue()>=3599);
        assertTrue(((Number)report.get("due")).intValue()>=2);
        jdbc.update("UPDATE nova_ad_delivery SET status='RETRY',next_attempt=UTC_TIMESTAMP()+INTERVAL 1 HOUR WHERE id=?",purchase);
        assertFalse(queue.due().contains(purchase));
        assertEquals("PENDING",jdbc.queryForObject("SELECT status FROM nova_ad_delivery WHERE id=?",String.class,first));
        verifyNoInteractions(sender);
    }
    @AfterEach void clear(){RequestContextHolder.resetRequestAttributes();}
    private long task(){return jdbc.queryForObject("SELECT d.id FROM nova_ad_delivery d JOIN nova_ad_event e ON e.id=d.event_id WHERE e.link_id=? AND e.dedupe_key LIKE 'first:%' ORDER BY d.id LIMIT 1",Long.class,link);}
    private Map<String,Object> delivery(){return jdbc.queryForMap("SELECT * FROM nova_ad_delivery WHERE id=?",task());}
    private long orderTask(String order,String event){return jdbc.queryForObject("SELECT d.id FROM nova_ad_delivery d JOIN nova_ad_event e ON e.id=d.event_id WHERE e.order_id=? AND e.event_name=?",Long.class,order,event);}
    private String livePaidOrder(String user,LocalDateTime paid) {
        String order=billing.createOrder(user,"coins-500",UUID.randomUUID().toString()).get("id").toString();
        jdbc.update("UPDATE nova_payment_order SET mode='live',status='PAID',paid_at=? WHERE id=?",paid,order);
        traffic.orderPaid(order);
        return order;
    }
    private void qualifyFinancialFixture(){
        // 财务校验测试显式建立首次资格，避免因资格不符而提前跳过订单校验。
        jdbc.update("INSERT INTO nova_ad_first_conversion(subject,event_name,channel,event_id,occurred_at) SELECT subject,event_name,IF(mode='live','live','test'),id,created_at FROM nova_ad_event WHERE id=? ON DUPLICATE KEY UPDATE event_id=VALUES(event_id)",delivery().get("event_id"));
    }
    @Test void pendingAndCancelledCheckoutAreSentOnceBeforeAnyPayment(){
        String user="checkout-"+UUID.randomUUID(),key=UUID.randomUUID().toString();
        String order=billing.createOrder(user,"coins-500",key).get("id").toString();billing.createOrder(user,"coins-500",key);
        traffic.checkoutClicked(req,user,order,key);traffic.checkoutClicked(req,user,order,key);
        long id=orderTask(order,"InitiateCheckout");billing.cancel(user,order);worker.process(id);worker.process(id);
        assertEquals("SENT",jdbc.queryForObject("SELECT status FROM nova_ad_delivery WHERE id=?",String.class,id));
        verify(sender,times(1)).send(argThat(e->"InitiateCheckout".equals(e.get("event_name"))),anyMap(),anyMap());
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_event WHERE order_id=? AND event_name='Purchase'",Integer.class,order));
    }
    @Test void simulatedSuccessUsesCompletePipelineWithoutDuplicateEntitlementsOrConversions(){
        String user="mock-pipeline-"+UUID.randomUUID(),order=billing.createOrder(user,"pass-week",UUID.randomUUID().toString()).get("id").toString();
        traffic.checkoutClicked(req,user,order,UUID.randomUUID().toString());
        worker.process(orderTask(order,"InitiateCheckout"));billing.pay(user,order);billing.pay(user,order);traffic.orderPaid(order);
        for(String event:Arrays.asList("Purchase")){long id=orderTask(order,event);worker.process(id);worker.process(id);assertEquals("SENT",jdbc.queryForObject("SELECT status FROM nova_ad_delivery WHERE id=?",String.class,id));}
        assertTrue((Boolean)billing.account(user).get("subscribed"));
        assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_event WHERE order_id=?",Integer.class,order));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_account_activity WHERE subject=? AND event_name='SUBSCRIBE'",Integer.class,user));
        verify(sender,times(2)).send(anyMap(),anyMap(),argThat(p->p.toString().contains("payment_mode=mock")));
        Map<String,Object> stats=traffic.links(com.shortdrama.utils.AdminTime.today().toString(),com.shortdrama.utils.AdminTime.today().toString(),"","").stream().filter(l->((Number)l.get("id")).longValue()==link).findFirst().get();
        assertEquals(1,((Number)stats.get("paidUsers")).intValue());assertEquals(999,((Number)stats.get("revenueMinor")).intValue());
    }
    @Test void legacyGuestRegistrationIsReplacedForReportsOnly(){
        String user="guest:"+UUID.randomUUID();
        String old=TrafficValues.uuid();
        jdbc.update("INSERT INTO nova_ad_event(id,dedupe_key,event_name,subject,visit_id,link_id,mode,content_id,created_at) SELECT ?,?,'CompleteRegistration',?,id,link_id,'live','guest_checkout',UTC_TIMESTAMP(3) FROM nova_ad_visit WHERE link_id=? LIMIT 1",old,"first:"+old,user,link);
        jdbc.update("INSERT INTO nova_ad_first_conversion(subject,event_name,channel,event_id,occurred_at) VALUES (?,'CompleteRegistration','live',?,UTC_TIMESTAMP(3))",user,old);
        String trafficId=jdbc.queryForObject("SELECT traffic_id FROM nova_ad_link WHERE id=?",String.class,link);
        traffic.visit(req,res,map("trafficId",trafficId));
        String visit=jdbc.queryForObject("SELECT last_visit FROM nova_ad_visitor WHERE id=?",String.class,traffic.visitor(req));
        traffic.bindUser(user,true,"email");
        traffic.bindUser(user,false,"email");
        assertEquals(visit,jdbc.queryForObject("SELECT e.visit_id FROM nova_ad_first_conversion fc JOIN nova_ad_event e ON e.id=fc.event_id WHERE fc.subject=? AND e.content_id='email'",String.class,user));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_delivery d JOIN nova_ad_event e ON e.id=d.event_id WHERE e.subject=?",Integer.class,user));
    }
    @Test void pendingCheckoutRespectsMockSwitchAtDelivery() {
        String user="checkout-disabled-"+UUID.randomUUID();
        String order=billing.createOrder(user,"coins-500",UUID.randomUUID().toString()).get("id").toString();
        traffic.checkoutClicked(req,user,order,UUID.randomUUID().toString());
        long task=orderTask(order,"InitiateCheckout");
        billingSettings.setMockConversionsEnabled(false);
        try {
            worker.process(task);
            assertEquals("SKIPPED",jdbc.queryForObject("SELECT status FROM nova_ad_delivery WHERE id=?",String.class,task));
            verifyNoInteractions(sender);
        } finally {billingSettings.setMockConversionsEnabled(true);}
    }
    private void mergeEventOwner(String source,String target){
        // Same order and event ownership changes as claimGuest; immutable event keys are retained.
        jdbc.update("UPDATE nova_payment_order SET subject=? WHERE subject=?",target,source);
        jdbc.update("UPDATE nova_ad_event SET subject=? WHERE subject=?",target,source);
    }
    @Test void guestLoginBeforeWorkerKeepsOriginalEventAndDeduplicatesCheckout(){
        String guest="guest:"+UUID.randomUUID(),user="member-"+UUID.randomUUID();
        String checkout=billing.createOrder(guest,"coins-500",UUID.randomUUID().toString()).get("id").toString();
        jdbc.update("UPDATE nova_payment_order SET mode='live' WHERE id=?",checkout);
        String event=traffic.checkoutClicked(req,guest,checkout,UUID.randomUUID().toString());
        String purchase=livePaidOrder(guest,TrafficValues.now().minusSeconds(1));
        long purchaseTask=orderTask(purchase,"Purchase");
        mergeEventOwner(guest,user);
        assertEquals(event,traffic.checkoutClicked(req,user,checkout,UUID.randomUUID().toString()));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_event WHERE subject=? AND event_name='InitiateCheckout'",Integer.class,user));
        worker.process(orderTask(checkout,"InitiateCheckout"));
        worker.process(purchaseTask);
        worker.process(purchaseTask);
        verify(sender,times(2)).send(anyMap(),anyMap(),anyMap());
        assertEquals("SENT",jdbc.queryForObject("SELECT status FROM nova_ad_delivery WHERE id=?",String.class,purchaseTask));
    }
    @Test void mergeNeverReplaysAPurchaseForTheSameDay(){
        String guest="guest:"+UUID.randomUUID(),user="member-"+UUID.randomUUID();
        LocalDateTime start=AdminTime.utcStart(AdminTime.today().minusDays(1));
        long earlier=orderTask(livePaidOrder(guest,start.plusHours(2)),"Purchase");
        long delivered=orderTask(livePaidOrder(user,start.plusHours(4)),"Purchase");
        worker.process(delivered);
        mergeEventOwner(guest,user);
        worker.process(earlier);
        assertEquals("SKIPPED",jdbc.queryForObject("SELECT status FROM nova_ad_delivery WHERE id=?",String.class,earlier));
        verify(sender,times(1)).send(anyMap(),anyMap(),anyMap());
    }
    @Test void invoiceFoundAfterCheckoutPreventsBothIntentAndPurchase(){
        String user="late-invoice-"+UUID.randomUUID();
        String id=billing.createOrder(user,"coins-500",UUID.randomUUID().toString()).get("id").toString();
        jdbc.update("UPDATE nova_payment_order SET mode='stripe' WHERE id=?",id);
        traffic.checkoutClicked(req,user,id,UUID.randomUUID().toString());
        jdbc.update("UPDATE nova_payment_order SET status='PAID',paid_at=UTC_TIMESTAMP(3) WHERE id=?",id);
        traffic.orderPaid(id);
        jdbc.update("INSERT INTO nova_stripe_invoice(id,subscription_id,order_id,billing_reason,period_end,created_at) VALUES (?,?,?,'subscription_update',UTC_TIMESTAMP(3),UTC_TIMESTAMP(3))",TrafficValues.uuid(),TrafficValues.uuid(),id);
        worker.process(orderTask(id,"InitiateCheckout"));
        worker.process(orderTask(id,"Purchase"));
        verifyNoInteractions(sender);
    }
    @Test void disablingMockConversionsStopsQueuedSuccess(){
        String user="mock-switch-"+UUID.randomUUID(),order=billing.createOrder(user,"coins-500",UUID.randomUUID().toString()).get("id").toString();billing.pay(user,order);
        long id=orderTask(order,"Purchase");com.shortdrama.config.BillingProperties settings=billingSettings;
        settings.setMockConversionsEnabled(false);
        try{worker.process(id);assertEquals("SKIPPED",jdbc.queryForObject("SELECT status FROM nova_ad_delivery WHERE id=?",String.class,id));verifyNoInteractions(sender);}finally{settings.setMockConversionsEnabled(true);}
    }
    private List<String> pageAndPlayEvents(){
        Map<String,Object> l=jdbc.queryForMap("SELECT drama_id,episode FROM nova_ad_link WHERE id=?",link);
        for(int n=0;n<2;n++)traffic.viewContent(req,((Number)l.get("drama_id")).intValue(),((Number)l.get("episode")).intValue());
        return jdbc.queryForList("SELECT id FROM nova_ad_event WHERE link_id=? AND event_name IN ('PageView','ViewContent') ORDER BY event_name",String.class,link);
    }
    @Test void facebookKeepsDeduplicatedSiteEventsWithoutDeliveriesAndStopsValidLegacyTasks(){
        List<String> events=pageAndPlayEvents();
        assertEquals(2,events.size());
        for(String event:events){
            assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_delivery WHERE event_id=?",Integer.class,event));
            jdbc.update("INSERT INTO nova_ad_delivery(event_id,pixel_id,next_attempt,updated_at) VALUES (?,?,?,?)",
                event,pixel,TrafficValues.now().minusSeconds(1),TrafficValues.now());
            long id=jdbc.queryForObject("SELECT id FROM nova_ad_delivery WHERE event_id=?",Long.class,event);
            for(String status:Arrays.asList("READY","FAILED","RETRY")){
                jdbc.update("UPDATE nova_ad_delivery SET status=? WHERE id=?",status,id);
                assertThrows(org.springframework.web.server.ResponseStatusException.class,()->traffic.retry(id));
                assertEquals(status,jdbc.queryForObject("SELECT status FROM nova_ad_delivery WHERE id=?",String.class,id));
            }
            worker.process(id);
            assertEquals("SKIPPED",jdbc.queryForObject("SELECT status FROM nova_ad_delivery WHERE id=?",String.class,id));
        }
        verifyNoInteractions(sender);
    }
    @Test void tiktokAndGoogleStillSendBothVisitAndPlayback(){
        for(String platform:Arrays.asList("tiktok","google")){
            jdbc.update("UPDATE nova_ad_pixel SET platform=?,pixel_code=? WHERE id=?",platform,"google".equals(platform)?"G-TEST12345":"123456789",pixel);
            jdbc.update("UPDATE nova_ad_link SET platform=? WHERE id=?",platform,link);
            String trafficId=jdbc.queryForObject("SELECT traffic_id FROM nova_ad_link WHERE id=?",String.class,link);
            traffic.visit(req,res,map("trafficId",trafficId,"consent",true));
            pageAndPlayEvents();
            List<Long> tasks=jdbc.queryForList("SELECT d.id FROM nova_ad_delivery d JOIN nova_ad_event e ON e.id=d.event_id WHERE e.link_id=? AND e.event_name IN ('PageView','ViewContent') AND d.status='PENDING'",Long.class,link);
            assertEquals(2,tasks.size());
            for(long id:tasks){
                jdbc.update("UPDATE nova_ad_delivery SET status='FAILED' WHERE id=?",id);
                traffic.retry(id);worker.process(id);worker.process(id);
                assertEquals("SENT",jdbc.queryForObject("SELECT status FROM nova_ad_delivery WHERE id=?",String.class,id));
            }
        }
        verify(sender,times(4)).send(anyMap(),anyMap(),anyMap());
    }
    @Test void paywallIsInternalAndLegacyExtraEventsCannotBeSentOrRetried(){
        String user="paywall-"+UUID.randomUUID();traffic.paywall(req,user,"TIME",UUID.randomUUID().toString(),0,0);
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_delivery d JOIN nova_ad_event e ON e.id=d.event_id WHERE e.subject=? AND e.event_name='PaywallView'",Integer.class,user));
        for(String name:Arrays.asList("PageView","ViewContent","PaywallView","Subscribe")){
            long id=task();jdbc.update("UPDATE nova_ad_event SET event_name=? WHERE id=?",name,delivery().get("event_id"));
            jdbc.update("UPDATE nova_ad_delivery SET status='PENDING',next_attempt=? WHERE id=?",TrafficValues.now().minusSeconds(1),id);
            worker.process(id);assertEquals("SKIPPED",delivery().get("status"));
            jdbc.update("UPDATE nova_ad_delivery SET status='FAILED' WHERE id=?",id);
            assertThrows(org.springframework.web.server.ResponseStatusException.class,()->traffic.retry(id));
        }
        verifyNoInteractions(sender);
    }
    @Autowired com.shortdrama.config.BillingProperties billingSettings;
    @Test void sendsOnceAndSentRecordsCannotBeRequeued(){long id=task();worker.process(id);worker.process(id);verify(sender,times(1)).send(anyMap(),anyMap(),anyMap());assertEquals("SENT",delivery().get("status"));assertThrows(org.springframework.web.server.ResponseStatusException.class,()->traffic.retry(id));}

    @Test void returningFacebookPayerUsesTheNewOrdersClickAndStableEventId() {
        jdbc.update("UPDATE nova_ad_pixel SET test_code='TEST123' WHERE id=?",pixel);
        LocalDateTime cutoff=AdminTime.utcStart(AdminTime.today());
        String user="returning-"+UUID.randomUUID(), first=livePaidOrder(user,cutoff.minusSeconds(1));
        long firstTask=orderTask(first,"Purchase");
        worker.process(firstTask);
        assertEquals("SENT",jdbc.queryForObject("SELECT status FROM nova_ad_delivery WHERE id=?",String.class,firstTask));

        String trafficId=jdbc.queryForObject("SELECT traffic_id FROM nova_ad_link WHERE id=?",String.class,link);
        traffic.visit(req,res,map("trafficId",trafficId,"params",map("fbclid","returning-facebook-click")));
        String visit=jdbc.queryForObject("SELECT last_visit FROM nova_ad_visitor WHERE id=?",String.class,traffic.visitor(req));
        String second=livePaidOrder(user,cutoff.plusSeconds(1));
        String third=livePaidOrder(user,cutoff.plusSeconds(2));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_event WHERE order_id=? AND event_name='Purchase'",Integer.class,third));
        traffic.orderPaid(second);
        long secondTask=orderTask(second,"Purchase");
        String secondEvent=jdbc.queryForObject("SELECT event_id FROM nova_ad_delivery WHERE id=?",String.class,secondTask);
        assertEquals(visit,jdbc.queryForObject("SELECT visit_id FROM nova_ad_event WHERE id=?",String.class,secondEvent));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_event WHERE order_id=? AND event_name='Purchase'",Integer.class,second));

        jdbc.update("UPDATE nova_ad_delivery SET status='FAILED' WHERE id=?",secondTask);
        traffic.retry(secondTask);
        worker.process(secondTask);
        worker.process(secondTask);
        assertEquals("SENT",jdbc.queryForObject("SELECT status FROM nova_ad_delivery WHERE id=?",String.class,secondTask));
        verify(sender,times(1)).send(argThat(e->secondEvent.equals(e.get("id"))&&second.equals(e.get("order_id"))),
            anyMap(),argThat(payload->payload.toString().contains("returning-facebook-click")&&!payload.containsKey("test_event_code")));
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->traffic.retry(secondTask));
    }
    @Test void transientFailureKeepsEventIdAndStopsAtFiveAttempts(){when(sender.send(anyMap(),anyMap(),anyMap())).thenReturn(new ConversionSender.Result(false,true,"HTTP 503"));long id=task();String event=delivery().get("event_id").toString();for(int i=1;i<=5;i++){worker.process(id);assertEquals(i,((Number)delivery().get("attempts")).intValue());assertEquals(i<5?"RETRY":"FAILED",delivery().get("status"));if(i<5)jdbc.update("UPDATE nova_ad_delivery SET next_attempt=? WHERE id=?",TrafficValues.now().minusSeconds(1),id);}verify(sender,times(5)).send(argThat(e->event.equals(e.get("id"))),anyMap(),anyMap());}
    @Test void permanentCredentialFailureDoesNotAutoRetry(){when(sender.send(anyMap(),anyMap(),anyMap())).thenReturn(new ConversionSender.Result(false,false,"Meta 错误码 190"));worker.process(task());worker.process(task());assertEquals("FAILED",delivery().get("status"));verify(sender,times(1)).send(anyMap(),anyMap(),anyMap());}
    @Test void optOutPreventsNetworkCall(){traffic.withdraw(req,res);worker.process(task());verifyNoInteractions(sender);assertEquals("SKIPPED",delivery().get("status"));}
    @Test void expiredEventDoesNotSendAndOldReadyRequiresExplicitRetry(){long id=task();jdbc.update("UPDATE nova_ad_event SET created_at=? WHERE id=?",TrafficValues.now().minusDays(8),delivery().get("event_id"));worker.process(id);assertEquals("FAILED",delivery().get("status"));verifyNoInteractions(sender);jdbc.update("UPDATE nova_ad_event SET created_at=? WHERE id=?",TrafficValues.now(),delivery().get("event_id"));jdbc.update("UPDATE nova_ad_delivery SET status='READY' WHERE id=?",id);worker.process(id);verifyNoInteractions(sender);traffic.retry(id);worker.process(id);assertEquals("SENT",delivery().get("status"));}
    @Test void activeLeaseAndFutureRetryAreNotClaimed(){long id=task();jdbc.update("UPDATE nova_ad_delivery SET status='SENDING',next_attempt=?,lease_token='other-worker' WHERE id=?",TrafficValues.now().plusMinutes(1),id);worker.process(id);verifyNoInteractions(sender);jdbc.update("UPDATE nova_ad_delivery SET status='RETRY' WHERE id=?",id);worker.process(id);verifyNoInteractions(sender);}
    @Test void staleWorkerResultCannotOverrideNewLease(){long id=task();when(sender.send(anyMap(),anyMap(),anyMap())).thenAnswer(invocation->{jdbc.update("UPDATE nova_ad_delivery SET lease_token='replacement-worker' WHERE id=?",id);return new ConversionSender.Result(true,false,"OK");});worker.process(id);assertEquals("SENDING",delivery().get("status"));assertEquals("replacement-worker",delivery().get("lease_token"));}
    @Test void forgedRealModeCannotTransmitMockOrder(){long id=task();String user="delivery-user-"+UUID.randomUUID();String order=billing.createOrder(user,"coins-500",UUID.randomUUID().toString()).get("id").toString();billing.mockPay(user,order);jdbc.update("UPDATE nova_ad_event SET event_name='Purchase',content_id='coins-500',subject=?,order_id=?,value_minor=499,mode='live' WHERE id=?",user,order,delivery().get("event_id"));qualifyFinancialFixture();worker.process(id);assertEquals("SKIPPED",delivery().get("status"));verifyNoInteractions(sender);}
    @Test void verifiedRealPaymentUsesOrderSnapshotOnly(){long id=task();String user="delivery-user-"+UUID.randomUUID();String order=billing.createOrder(user,"coins-500",UUID.randomUUID().toString()).get("id").toString();billing.mockPay(user,order);jdbc.update("UPDATE nova_payment_order SET mode='live' WHERE id=?",order);jdbc.update("UPDATE nova_ad_event SET event_name='Purchase',content_id='coins-500',subject=?,order_id=?,value_minor=499,mode='live' WHERE id=?",user,order,delivery().get("event_id"));qualifyFinancialFixture();worker.process(id);assertEquals("SENT",delivery().get("status"));verify(sender).send(argThat(e->((Number)e.get("value_minor")).intValue()==499&&order.equals(e.get("order_id"))),anyMap(),anyMap());}
    @Test void disabledPixelPreventsEgress(){long id=task();jdbc.update("UPDATE nova_ad_pixel SET enabled=FALSE WHERE id=?",pixel);worker.process(id);assertEquals("SKIPPED",delivery().get("status"));verifyNoInteractions(sender);}
    @Test void unpaidOrderOrChangedPriceIsNotReportedAsPurchase(){long id=task();String user="delivery-user-"+UUID.randomUUID();String order=billing.createOrder(user,"coins-500",UUID.randomUUID().toString()).get("id").toString();jdbc.update("UPDATE nova_payment_order SET mode='live' WHERE id=?",order);jdbc.update("UPDATE nova_ad_event SET event_name='Purchase',content_id='coins-500',subject=?,order_id=?,value_minor=499,mode='live' WHERE id=?",user,order,delivery().get("event_id"));qualifyFinancialFixture();worker.process(id);assertEquals("SKIPPED",delivery().get("status"));jdbc.update("UPDATE nova_payment_order SET status='PAID' WHERE id=?",order);jdbc.update("UPDATE nova_ad_event SET value_minor=999999 WHERE id=?",delivery().get("event_id"));jdbc.update("UPDATE nova_ad_delivery SET status='PENDING',next_attempt=? WHERE id=?",TrafficValues.now().minusSeconds(1),id);worker.process(id);assertEquals("SKIPPED",delivery().get("status"));verifyNoInteractions(sender);}

    @Test void legacyLaterEventCannotBeSentOrManuallyRetried(){
        long original=task();String first=delivery().get("event_id").toString(),later=TrafficValues.uuid();
        jdbc.update("INSERT INTO nova_ad_event SELECT ?,?,event_name,visit_id,link_id,subject,order_id,value_minor,currency,mode,content_id,? FROM nova_ad_event WHERE id=?",later,"legacy:"+later,TrafficValues.now().plusSeconds(1),first);
        jdbc.update("INSERT INTO nova_ad_delivery(event_id,pixel_id,next_attempt,updated_at) VALUES (?,?,?,?)",later,pixel,TrafficValues.now(),TrafficValues.now());
        long duplicate=jdbc.queryForObject("SELECT id FROM nova_ad_delivery WHERE event_id=?",Long.class,later);
        worker.process(duplicate);assertEquals("SKIPPED",jdbc.queryForObject("SELECT status FROM nova_ad_delivery WHERE id=?",String.class,duplicate));
        jdbc.update("UPDATE nova_ad_delivery SET status='FAILED' WHERE id=?",duplicate);
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->traffic.retry(duplicate));verifyNoInteractions(sender);
        worker.process(original);assertEquals("SENT",delivery().get("status"));verify(sender,times(1)).send(anyMap(),anyMap(),anyMap());
    }

    @Test void historyMigrationSurvivesRestartAndNeverReplaysAlreadyReportedAccounts(){
        String first=delivery().get("event_id").toString();String user=jdbc.queryForObject("SELECT subject FROM nova_ad_event WHERE id=?",String.class,first),later=TrafficValues.uuid();
        jdbc.update("INSERT INTO nova_ad_event SELECT ?,?,event_name,visit_id,link_id,subject,order_id,value_minor,currency,mode,content_id,? FROM nova_ad_event WHERE id=?",later,"legacy:"+later,TrafficValues.now().plusSeconds(1),first);
        jdbc.update("INSERT INTO nova_ad_delivery(event_id,pixel_id,status,next_attempt,updated_at) VALUES (?,?,'SENT',?,?)",later,pixel,TrafficValues.now(),TrafficValues.now());
        jdbc.update("DELETE FROM nova_ad_first_conversion WHERE subject=?",user);jdbc.update("UPDATE nova_ad_first_migration SET completed=FALSE WHERE id=1");
        firstConversion.initializeHistory();firstConversion.initializeHistory();
        worker.process(task());assertEquals("SKIPPED",delivery().get("status"));verifyNoInteractions(sender);
        traffic.bindUser(user,false);assertEquals(2,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_event WHERE subject=?",Integer.class,user));
    }
    @Autowired FirstConversionService firstConversion;
}
