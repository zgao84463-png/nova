package com.shortdrama;

import com.shortdrama.config.TrafficNetworkConfig;
import com.shortdrama.service.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.http.*;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

/** 用内存 HTTP 服务验证真实发送协议、结果分类、脱敏、重定向和超时；绝不联系真实广告账号。 */
class ConversionSenderTest {
    private MockRestServiceServer server;private ConversionSender sender;
    private Map<String,Object> map(Object... args){Map<String,Object> m=new HashMap<>();for(int i=0;i<args.length;i+=2)m.put(args[i].toString(),args[i+1]);return m;}
    private Map<String,Object> pixel(String platform){return map("platform",platform,"pixel_code",platform.equals("google")?"G-TEST12345":"123456789","secret","test-only-token");}
    private Map<String,Object> event(){return map("mode","live","event_name","CompleteRegistration");}
    private Map<String,Object> body(){return map("data",Collections.singletonList(map("event_name","CompleteRegistration","event_id","stable-event")));}
    @BeforeEach void setup(){RestTemplate rest=new TrafficNetworkConfig().conversionRestTemplate("");server=MockRestServiceServer.createServer(rest);sender=new ConversionSender(new ObjectMapper(),rest,"v23.0");}
    @AfterEach void verify(){server.verify();}
    private String meta(){return "https://graph.facebook.com/v23.0/123456789/events";}
    @Test void pixelCheckReadsMetaPixelWhenNoTestCodeIsSaved(){
        server.expect(requestTo("https://graph.facebook.com/v23.0/123456789?fields=id")).andExpect(method(HttpMethod.GET))
            .andExpect(header("Authorization","Bearer test-only-token"))
            .andRespond(withSuccess("{\"id\":\"123456789\"}",MediaType.APPLICATION_JSON));
        assertEquals("success",sender.checkPixel(pixel("facebook"),"https://example.test").get("status"));
    }
    @Test void savedMetaTestCodeStillUsesReadOnlyCheck(){
        Map<String,Object> pixel=pixel("facebook");pixel.put("test_code","TEST123");
        server.expect(requestTo("https://graph.facebook.com/v23.0/123456789?fields=id")).andExpect(method(HttpMethod.GET))
            .andExpect(header("Authorization","Bearer test-only-token"))
            .andRespond(withSuccess("{\"id\":\"123456789\"}",MediaType.APPLICATION_JSON));
        assertEquals("success",sender.checkPixel(pixel,"https://example.test").get("status"));
    }
    @Test void metaBlocksViewsEvenIfTheEnvelopeAndPayloadDisagree(){
        for(String name:Arrays.asList("PageView","ViewContent")){
            Map<String,Object> blocked=map("event_name",name);
            Map<String,Object> data=map("data",Collections.singletonList(blocked));
            assertFalse(sender.send(blocked,pixel("facebook"),data).success);
            assertFalse(sender.send(event(),pixel("facebook"),data).success);
            assertFalse(sender.send(blocked,pixel("facebook"),body()).success);
            assertFalse(sender.send(event(),pixel("facebook"),map("data",Arrays.asList(event(),blocked))).success);
        }
    }
    @Test void pixelCheckRequiresTikTokTestCodeBeforeSubmitting(){
        assertEquals("limited",sender.checkPixel(pixel("tiktok"),"https://example.test").get("status"));
    }
    @Test void pixelCheckUsesGa4ValidationEndpointWithoutClaimingCredentialVerification(){
        server.expect(requestTo("https://www.google-analytics.com/debug/mp/collect?measurement_id=G-TEST12345&api_secret=test-only-token"))
            .andExpect(jsonPath("$.events[0].name").value("pixel_config_test"))
            .andRespond(withSuccess("{\"validationMessages\":[]}",MediaType.APPLICATION_JSON));
        assertEquals("limited",sender.checkPixel(pixel("google"),"https://example.test").get("status"));
    }
    @Test void metaAcknowledgementAndServerTokenHeader(){server.expect(requestTo(meta())).andExpect(method(HttpMethod.POST)).andExpect(header("Authorization","Bearer test-only-token")).andExpect(content().json("{\"data\":[{\"event_name\":\"CompleteRegistration\",\"event_id\":\"stable-event\"}]}"))
        .andRespond(withSuccess("{\"events_received\":1,\"fbtrace_id\":\"trace\"}",MediaType.APPLICATION_JSON));ConversionSender.Result r=sender.send(event(),pixel("facebook"),body());assertTrue(r.success);assertFalse(r.retryable);}
    @Test void metaTransientErrorRetriesWithoutLeakingResponseText(){server.expect(requestTo(meta())).andRespond(withStatus(HttpStatus.BAD_REQUEST).body("{\"error\":{\"code\":2,\"is_transient\":true,\"message\":\"private response text\"}}").contentType(MediaType.APPLICATION_JSON));ConversionSender.Result r=sender.send(event(),pixel("facebook"),body());assertFalse(r.success);assertTrue(r.retryable);assertTrue(r.message.contains("错误码 2"));assertFalse(r.message.contains("private"));}
    @Test void badMetaTokenIsPermanent(){server.expect(requestTo(meta())).andRespond(withStatus(HttpStatus.BAD_REQUEST).body("{\"error\":{\"code\":190,\"message\":\"test-only-token\"}}").contentType(MediaType.APPLICATION_JSON));ConversionSender.Result r=sender.send(event(),pixel("facebook"),body());assertFalse(r.retryable);assertFalse(r.message.contains("test-only-token"));}
    @Test void metaRequiresPositiveReceiptCount(){server.expect(requestTo(meta())).andRespond(withSuccess("{\"events_received\":0}",MediaType.APPLICATION_JSON));assertFalse(sender.send(event(),pixel("facebook"),body()).success);}
    @Test void tikTokTokenHeaderAndCodeZeroAcknowledgement(){server.expect(requestTo("https://business-api.tiktok.com/open_api/v1.3/event/track/")).andExpect(header("Access-Token","test-only-token")).andRespond(withSuccess("{\"code\":0,\"message\":\"OK\"}",MediaType.APPLICATION_JSON));assertTrue(sender.send(event(),pixel("tiktok"),body()).success);}
    @Test void tikTokHttpSuccessWithApiErrorIsNotSuccess(){server.expect(requestTo("https://business-api.tiktok.com/open_api/v1.3/event/track/")).andRespond(withSuccess("{\"code\":40002,\"message\":\"private details\"}",MediaType.APPLICATION_JSON));ConversionSender.Result r=sender.send(event(),pixel("tiktok"),body());assertFalse(r.success);assertFalse(r.retryable);assertFalse(r.message.contains("private"));}
    @Test void ga4UsesEscapedApiSecretAndReportsAcceptanceOnly(){Map<String,Object> p=pixel("google");p.put("secret","test+=&");server.expect(requestTo("https://www.google-analytics.com/mp/collect?measurement_id=G-TEST12345&api_secret=test%2B%3D%26")).andRespond(withNoContent());ConversionSender.Result r=sender.send(event(),p,map("client_id","stable-visitor","events",Collections.emptyList()));assertTrue(r.success);assertTrue(r.message.contains("GA4 收集端"));assertFalse(r.message.contains("test"));}
    @Test void throttledAndServerFailureRetry(){for(HttpStatus status:Arrays.asList(HttpStatus.TOO_MANY_REQUESTS,HttpStatus.SERVICE_UNAVAILABLE))server.expect(requestTo(meta())).andRespond(withStatus(status).body("untrusted text"));assertTrue(sender.send(event(),pixel("facebook"),body()).retryable);assertTrue(sender.send(event(),pixel("facebook"),body()).retryable);}
    @Test void redirectIsNotFollowedAndNeverSuccessful(){HttpHeaders headers=new HttpHeaders();headers.setLocation(URI.create("https://untrusted.example/"));server.expect(requestTo(meta())).andRespond(withStatus(HttpStatus.TEMPORARY_REDIRECT).headers(headers));ConversionSender.Result r=sender.send(event(),pixel("facebook"),body());assertFalse(r.success);assertFalse(r.retryable);}
    @Test void mockPaymentsAndInjectedEndpointsNeverExecuteRequests(){Map<String,Object> e=event();e.put("mode","mock");assertFalse(sender.send(e,pixel("facebook"),body()).success);Map<String,Object> p=pixel("facebook");p.put("pixel_code","../evil");assertFalse(sender.send(event(),p,body()).success);p=pixel("facebook");p.put("secret","token\r\nInjected: bad");assertFalse(sender.send(event(),p,body()).success);}
    @Test void networkTimeoutMessageDoesNotExposeExceptionUrl(){server.expect(requestTo(meta())).andRespond(req->{throw new SocketTimeoutException("private URL and access token");});ConversionSender.Result r=sender.send(event(),pixel("facebook"),body());assertTrue(r.retryable);assertFalse(r.message.contains("private"));}
    @Test void unauthorizedTokenShowsCodeAndDoesNotRetry(){server.expect(requestTo(meta())).andRespond(withStatus(HttpStatus.UNAUTHORIZED).body("{\"error\":{\"code\":190,\"error_subcode\":463,\"message\":\"test-only-token\"}}").contentType(MediaType.APPLICATION_JSON));ConversionSender.Result r=sender.send(event(),pixel("facebook"),body());assertFalse(r.retryable);assertTrue(r.message.contains("Access Token"));assertTrue(r.message.contains("463"));assertFalse(r.message.contains("test-only-token"));}
    @Test void streamingAuthenticationFailureIsNotMisreportedAsNetworkFailure(){server.expect(requestTo(meta())).andRespond(req->{throw new HttpRetryException("private credentials",401);});ConversionSender.Result r=sender.send(event(),pixel("facebook"),body());assertFalse(r.retryable);assertTrue(r.message.contains("401"));assertFalse(r.message.contains("private"));}
    @Test void oversizedResponseIsBounded(){char[] chars=new char[70000];Arrays.fill(chars,'a');server.expect(requestTo(meta())).andRespond(withSuccess(new String(chars),MediaType.TEXT_PLAIN));assertTrue(sender.send(event(),pixel("facebook"),body()).message.contains("64KB"));}
    @Test void proxyAndVersionConfigurationIsValidated(){assertThrows(IllegalArgumentException.class,()->new TrafficNetworkConfig().conversionRestTemplate("http://user:password@127.0.0.1:7890"));assertThrows(IllegalArgumentException.class,()->new ConversionSender(new ObjectMapper(),new RestTemplate(),"../../evil"));}
}
