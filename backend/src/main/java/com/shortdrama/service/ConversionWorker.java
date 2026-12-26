package com.shortdrama.service;
import com.shortdrama.utils.TrafficValues;

import java.util.*;
import com.shortdrama.config.BillingProperties;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;

/** 持久化像素回传：授权校验、订单校验、租约防并发、平台确认及有界重试；不阻塞业务请求。 */
@Configuration
@EnableScheduling
public class ConversionWorker {
    private static final org.slf4j.Logger log=org.slf4j.LoggerFactory.getLogger(ConversionWorker.class);
    private final JdbcTemplate jdbc;private final ConversionPayloadBuilder builder;private final TrafficService traffic;private final ConversionSender sender;private final boolean enabled,deliveryEnabled;
    private final BillingProperties billing;
    private final FirstConversionService firstConversion;
    private final ConversionDispatch dispatch;
    private final ConversionQueueService queue;
    public ConversionWorker(ConversionDispatch dispatch,ConversionQueueService queue,JdbcTemplate jdbc,ConversionPayloadBuilder builder,TrafficService traffic,ConversionSender sender,@Value("${app.traffic.queue-enabled:true}") boolean enabled,@Value("${app.traffic.delivery-enabled:true}") boolean deliveryEnabled,BillingProperties billing,FirstConversionService firstConversion){this.dispatch=dispatch;this.queue=queue;this.jdbc=jdbc;this.builder=builder;this.traffic=traffic;this.sender=sender;this.enabled=enabled;this.deliveryEnabled=deliveryEnabled;this.billing=billing;this.firstConversion=firstConversion;}
    @Scheduled(initialDelay=60000,fixedDelayString="${app.traffic.poll-ms:2000}") public void tick() {
        if(enabled)dispatch.submit(this::drain);
    }
    private void drain(){
        long began=System.nanoTime();
        jdbc.update("UPDATE nova_ad_delivery SET status='RETRY',message='工作进程中断，等待恢复' WHERE status='SENDING' AND next_attempt<?",TrafficValues.now());
        for(long id:queue.due()){
            if(Thread.currentThread().isInterrupted()||System.nanoTime()-began>12_000_000_000L)break;
            process(id);
        }
    }
    /** 有界重试和租约保护；停用配置、撤回授权后停止准备。 */
    public void process(long id) {
        String lease=TrafficValues.uuid();
        if(jdbc.update("UPDATE nova_ad_delivery SET status='SENDING',lease_token=?,attempts=attempts+1,next_attempt=?,updated_at=? WHERE id=? AND status IN ('PENDING','RETRY') AND next_attempt<=?",lease,TrafficValues.now().plusMinutes(2),TrafficValues.now(),id,TrafficValues.now())==0)return;
        try {
            Map<String,Object> d=jdbc.queryForMap("SELECT * FROM nova_ad_delivery WHERE id=?",id);
            Map<String,Object> e=jdbc.queryForMap("SELECT e.*,l.traffic_id FROM nova_ad_event e JOIN nova_ad_link l ON l.id=e.link_id WHERE e.id=?",d.get("event_id"));
            if(!ConversionPayloadBuilder.isConversionEvent(e.get("event_name").toString())){finish(id,lease,"SKIPPED","该事件仅供站内统计");return;}
            if(!firstConversion.allows(e)){finish(id,lease,"SKIPPED","该事件不符合归因或去重条件");return;}
            List<Map<String,Object>> pixels=jdbc.queryForList("SELECT p.* FROM nova_ad_pixel p JOIN nova_ad_product a ON a.id=p.product_id JOIN nova_ad_link l ON l.product_id=p.product_id WHERE p.id=? AND p.enabled=TRUE AND a.enabled=TRUE AND l.id=? AND l.enabled=TRUE AND l.deleted=FALSE AND l.platform=p.platform AND (l.pixel_id IS NULL OR l.pixel_id=p.id)",d.get("pixel_id"),e.get("link_id"));
            Map<String,Object> v=jdbc.queryForMap("SELECT * FROM nova_ad_visit WHERE id=?",e.get("visit_id"));
            if(com.shortdrama.utils.MetaBotTraffic.crawlerUserAgent(Objects.toString(v.get("ua"),""))){finish(id,lease,"SKIPPED","Meta 爬虫流量不回传");return;}
            boolean consent=jdbc.queryForObject("SELECT consent FROM nova_ad_visitor WHERE id=?",Boolean.class,v.get("visitor_id"));
            if(!consent||pixels.isEmpty()||"mock".equals(e.get("mode"))){finish(id,lease,"SKIPPED","已停用、撤回授权或模拟事件");return;}
            if(!validOrder(e)){finish(id,lease,"SKIPPED","订单未验证、模拟回传已关闭或事件与服务器快照不一致");return;}
            Map<String,Object> pixel=pixels.get(0);Object raw=e.get("created_at");java.time.LocalDateTime created=raw instanceof java.sql.Timestamp?((java.sql.Timestamp)raw).toLocalDateTime():(java.time.LocalDateTime)raw;
            if(created.isBefore(TrafficValues.now().minusHours(pixel.get("platform").equals("google")?72:168))||created.isAfter(TrafficValues.now().plusMinutes(5))){finish(id,lease,"FAILED","事件时间超出平台回传窗口");return;}
            Map<String,Object> payload=builder.payload(e,pixel,v,traffic.decode(v.get("params").toString()));
            if(!deliveryEnabled){finish(id,lease,"READY","全局回传已暂停；协议准备完成");return;}
            ConversionSender.Result result=sender.send(e,pixel,payload);
            if(result.success)finish(id,lease,"SENT",result.message);else failure(id,lease,((Number)d.get("attempts")).intValue(),result.retryable,result.message);
        }catch(Exception e){log.error("像素回传工作进程异常，delivery="+id,LogSanitizer.safeThrowable(e));Map<String,Object> d=jdbc.queryForMap("SELECT attempts FROM nova_ad_delivery WHERE id=?",id);failure(id,lease,((Number)d.get("attempts")).intValue(),true,"回传工作进程异常："+e.getClass().getSimpleName());}
    }
    /** 下单意向不要求已付款；成交必须已结算，模拟联调还需要明确开关及标记。 */
    private boolean validOrder(Map<String,Object> event){
        String name=event.get("event_name").toString();if(!ConversionPayloadBuilder.isConversionEvent(name))return false;
        if(name.equals("CompleteRegistration") && AccountIdentityService.GUEST_CHECKOUT_REGISTRATION.equals(event.get("content_id")))return false;
        if(name.equals("CompleteRegistration")||name.equals("PageView")||name.equals("ViewContent"))return "live".equals(event.get("mode"));
        List<Map<String,Object>> orders=jdbc.queryForList("SELECT o.* FROM nova_payment_order o WHERE o.id=? AND o.subject=? AND o.price_minor=? AND o.currency=? AND o.product_id=? AND o.price_minor>0 AND "+SubmittedCardPayment.activePurchase("o"),event.get("order_id"),event.get("subject"),event.get("value_minor"),event.get("currency"),event.get("content_id"));
        if(orders.isEmpty())return false;
        Map<String,Object> order=orders.get(0);if("stripe_test".equals(order.get("mode")))return false;boolean mock="mock".equals(order.get("mode"));
        if(name.equals("InitiateCheckout"))return (!mock || billing.isMockConversionsEnabled()) &&
            (mock?"intent_mock":"live").equals(event.get("mode"));
        boolean allowed=mock?billing.isMockConversionsEnabled()&&"mock_live".equals(event.get("mode")):"live".equals(event.get("mode"));
        return allowed&&"PAID".equals(order.get("status"));
    }
    private void failure(long id,String lease,int n,boolean retryable,String message){log.warn("像素投递失败，delivery={}，原因={}",id,message);jdbc.update("UPDATE nova_ad_delivery SET status=?,next_attempt=?,message=?,updated_at=? WHERE id=? AND status='SENDING' AND lease_token=?",retryable&&n<5?"RETRY":"FAILED",TrafficValues.now().plusSeconds(30L*(1L<<Math.min(n,6))),message,TrafficValues.now(),id,lease);}
    private void finish(long id,String lease,String status,String message) {jdbc.update("UPDATE nova_ad_delivery SET status=?,message=?,updated_at=? WHERE id=? AND status='SENDING' AND lease_token=?",status,message,TrafficValues.now(),id,lease);}
}
