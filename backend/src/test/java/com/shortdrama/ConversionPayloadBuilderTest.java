package com.shortdrama;

import com.shortdrama.service.ConversionPayloadBuilder;
import java.util.*;
import java.time.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** 本地协议验证：平台映射、哈希、事件去重和模拟支付拦截，不执行网络请求。 */
class ConversionPayloadBuilderTest {
    private Map<String,Object> map(Object... args){Map<String,Object> m=new HashMap<>();for(int i=0;i<args.length;i+=2)m.put(args[i].toString(),args[i+1]);return m;}
    private Map<String,Object> event(){return map("id","stable-event","event_name","Purchase","mode","live","subject","verified-google-sub","created_at",LocalDateTime.of(2026,10,10,12,0),"value_minor",499,"currency","USD","order_id","server-order","content_id","coins-500","traffic_id","traffic-test");}
    private Map<String,Object> visit(){return map("visitor_id","fixed-visitor","source_url","https://example.com/","ip","127.0.0.1","ua","Test browser","created_at",LocalDateTime.of(2026,10,10,11,0));}
    @Test void metaAndTikTokUseStableEventAndHashedIdentity(){ConversionPayloadBuilder b=new ConversionPayloadBuilder();for(String p:Arrays.asList("facebook","tiktok")){Map<String,Object> result=b.payload(event(),map("platform",p,"pixel_code","123456789"),visit(),map("fbclid","ad-click","ttclid","tt-click"));String output=result.toString();assertTrue(output.contains("stable-event"));assertTrue(output.contains("value=4.99"));assertFalse(output.contains("verified-google-sub"));assertTrue(output.contains(ConversionPayloadBuilder.hash("verified-google-sub")));}}
    @Test void ga4ClientIdAndOrderRemainStable(){ConversionPayloadBuilder b=new ConversionPayloadBuilder();Map<String,Object> p=map("platform","google","pixel_code","G-TEST123");Map<String,Object> result=b.payload(event(),p,visit(),map("gclid","google-click"));assertEquals("fixed-visitor",result.get("client_id"));assertTrue(result.toString().contains("transaction_id=server-order"));assertTrue(result.toString().contains("name=purchase"));assertEquals(result,b.payload(event(),p,visit(),map("gclid","google-click")));}
    @Test void mockPaymentsCannotCreateExternalPurchasePayload(){Map<String,Object> e=event();e.put("mode","mock");assertThrows(IllegalArgumentException.class,()->new ConversionPayloadBuilder().payload(e,map("platform","facebook"),visit(),Collections.emptyMap()));}
    @Test void paywallMappingDoesNotClaimSubscriptionOrRevenue(){
        Map<String,Object> e=event();e.put("event_name","PaywallView");e.put("content_id","TIME:1:4");e.put("order_id","");e.put("value_minor",0);
        for(String platform:Arrays.asList("facebook","tiktok","google")){
            String result=new ConversionPayloadBuilder().payload(e,map("platform",platform,"pixel_code","test"),visit(),Collections.emptyMap()).toString();
            assertTrue(result.contains("paywall_kind=TIME"));assertFalse(result.contains("value="));assertFalse(result.contains("Subscribe"));
            assertTrue(result.contains(platform.equals("google")?"name=paywall_view":platform.equals("tiktok")?"event=ViewContent":"event_name=PaywallView"));
        }
    }
}
