package com.shortdrama.service;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import org.springframework.stereotype.Component;

/** 平台协议适配器：构建稳定事件 ID 和服务器快照，网络发送由 ConversionSender 负责。 */
@Component
public class ConversionPayloadBuilder {
    /** 入队、重试和实际发送共用同一规则。历史事件仍可在后台预览。 */
    public static boolean canDeliver(String platform,String name) {
        if ("CompleteRegistration".equals(name)||"InitiateCheckout".equals(name)||"Purchase".equals(name))
            return "facebook".equals(platform)||"tiktok".equals(platform)||"google".equals(platform);
        return ("tiktok".equals(platform)||"google".equals(platform))
            && ("PageView".equals(name)||"ViewContent".equals(name));
    }
    public static String hash(String s) {try {byte[] bytes=MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8));StringBuilder out=new StringBuilder();for(byte b:bytes)out.append(String.format("%02x",b));return out.toString();}catch(Exception e){throw new IllegalStateException(e);}}
    private static Map<String,Object> map(Object... values) {Map<String,Object> m=new LinkedHashMap<>();for(int i=0;i<values.length;i+=2)m.put(values[i].toString(),values[i+1]);return m;}
    private static String s(Map<String,Object> m,String key) {return Objects.toString(m.get(key),"");}
    private static long time(Map<String,Object> e) {Object v=e.get("created_at");LocalDateTime t=v instanceof java.sql.Timestamp?((java.sql.Timestamp)v).toLocalDateTime():(LocalDateTime)v;return t.toEpochSecond(ZoneOffset.UTC);}
    /** 事件时间和 event_id 来自数据库快照，重试不生成新事件编号，模拟事件禁止生成广告载荷。 */
    public Map<String,Object> payload(Map<String,Object> e,Map<String,Object> pixel,Map<String,Object> visit,Map<String,Object> params) {
        if("mock".equals(e.get("mode")))throw new IllegalArgumentException("模拟支付禁止回传");
        String name=s(e,"event_name"),p=s(pixel,"platform"),identity=s(e,"subject").isEmpty()?s(visit,"visitor_id"):s(e,"subject");
        if(!Arrays.asList("PageView","ViewContent","PaywallView","CompleteRegistration","InitiateCheckout","Purchase","Subscribe").contains(name))throw new IllegalArgumentException("事件名称无效");
        Map<String,Object> properties=map("currency",e.get("currency"),"value",((Number)e.get("value_minor")).doubleValue()/100,"content_ids",Collections.singletonList(s(e,"content_id")),"content_type","product");
        // 弹窗展示没有成交金额；TikTok 使用标准 ViewContent，并附带独立漏斗阶段。
        if(name.equals("PaywallView")){properties.remove("currency");properties.remove("value");properties.put("funnel_stage","paywall");properties.put("paywall_kind",s(e,"content_id").split(":")[0]);}
        if(name.equals("InitiateCheckout"))properties.put("payment_mode","intent_mock".equals(e.get("mode"))?"mock":"live");
        if(Arrays.asList("Purchase","Subscribe").contains(name))properties.put("payment_mode","mock_live".equals(e.get("mode"))?"mock":"live");
        if(!s(e,"order_id").isEmpty())properties.put("order_id",e.get("order_id"));
        if(p.equals("facebook")) {
            Map<String,Object> user=map("external_id",Collections.singletonList(hash(identity)),"client_ip_address",visit.get("ip"),"client_user_agent",visit.get("ua"));
            if(!s(params,"fbp").isEmpty())user.put("fbp",params.get("fbp"));
            if(!s(params,"fbc").isEmpty())user.put("fbc",params.get("fbc"));else if(!s(params,"fbclid").isEmpty())user.put("fbc","fb.1."+(time(visit)*1000)+"."+params.get("fbclid"));
            Map<String,Object> result=map("data",Collections.singletonList(map("event_name",name,"event_time",time(e),"event_id",e.get("id"),"action_source","website","event_source_url",visit.get("source_url"),"user_data",user,"custom_data",properties)));
            boolean dailyLivePurchase="Purchase".equals(name)&&"live".equals(e.get("mode"))
                    &&s(e,"dedupe_key").startsWith(FirstConversionService.FACEBOOK_PURCHASE_PREFIX);
            if(!dailyLivePurchase&&!s(pixel,"test_code").isEmpty())result.put("test_event_code",pixel.get("test_code"));
            return result;
        }
        if(p.equals("tiktok")) {
            Map<String,Object> user=map("external_id",hash(identity),"ip",visit.get("ip"),"user_agent",visit.get("ua"));if(!s(params,"ttclid").isEmpty())user.put("ttclid",params.get("ttclid"));
            String ttName=name.equals("Purchase")?"CompletePayment":name.equals("PageView")?"Pageview":name.equals("PaywallView")?"ViewContent":name;
            Map<String,Object> result=map("event_source","web","event_source_id",pixel.get("pixel_code"),"data",Collections.singletonList(map("event",ttName,"event_time",time(e),"event_id",e.get("id"),"user",user,"page",map("url",visit.get("source_url")),"properties",properties)));
            if(!s(pixel,"test_code").isEmpty())result.put("test_event_code",pixel.get("test_code"));return result;
        }
        Map<String,String> names=new HashMap<>();names.put("PageView","page_view");names.put("ViewContent","view_item");names.put("PaywallView","paywall_view");names.put("CompleteRegistration","sign_up");names.put("InitiateCheckout","begin_checkout");names.put("Purchase","purchase");names.put("Subscribe","subscribe");
        Map<String,Object> ga=map("currency",e.get("currency"),"value",((Number)e.get("value_minor")).doubleValue()/100,"event_id",e.get("id"),"traffic_id",e.get("traffic_id"),"page_location",visit.get("source_url"),"engagement_time_msec",1,"session_id",Long.parseLong(hash(s(visit,"visitor_id")).substring(0,12),16));
        if(!s(e,"order_id").isEmpty())ga.put("transaction_id",e.get("order_id"));
        if(name.equals("PaywallView")){ga.remove("currency");ga.remove("value");ga.put("funnel_stage","paywall");ga.put("paywall_kind",s(e,"content_id").split(":")[0]);}
        if(properties.containsKey("payment_mode"))ga.put("payment_mode",properties.get("payment_mode"));
        ga.put("items",Collections.singletonList(map("item_id",s(e,"content_id"),"quantity",1)));
        for(String key:Arrays.asList("campaign_id","campaign_name","adset_id","ad_id","gclid","utm_source","utm_medium","utm_campaign"))if(params.containsKey(key))ga.put(key,params.get(key));
        if(name.equals("CompleteRegistration")) {
            String method=s(e,"content_id");
            ga.put("method",AccountIdentityService.GUEST_CHECKOUT_REGISTRATION.equals(method)?"Guest checkout":"email".equals(method)?"Email":"Google");
        }
        // Google 实现为 GA4 Measurement Protocol，并不等同 Google Ads 离线转化上传。
        return map("client_id",s(visit,"visitor_id"),"user_id",hash(identity),"timestamp_micros",time(e)*1000000L,"events",Collections.singletonList(map("name",names.get(name),"params",ga)));
    }
}
