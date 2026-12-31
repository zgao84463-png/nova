package com.shortdrama.service;

import com.fasterxml.jackson.databind.*;
import java.io.*;
import java.net.*;
import java.util.*;
import org.springframework.beans.factory.annotation.*;
import org.springframework.http.*;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;
import javax.net.ssl.SSLException;

/** 获得授权后的平台 HTTPS 回传：固定接收主机，密钥仅服务端使用，结果不包含原始响应或请求凭据。 */
@Component
public class ConversionSender {
    private final ObjectMapper json;private final RestTemplate rest;private final String metaVersion;
    public ConversionSender(ObjectMapper json,@Qualifier("conversionRestTemplate") RestTemplate rest,@Value("${app.traffic.meta-api-version:v23.0}") String metaVersion){
        if(!metaVersion.matches("v[0-9]{1,2}\\.[0-9]"))throw new IllegalArgumentException("Meta API 版本格式无效");this.json=json;this.rest=rest;this.metaVersion=metaVersion;
    }
    /** 区分可重试网络失败、不可重试凭据/协议错误，以及平台确认接收。 */
    public static class Result {
        public final boolean success,retryable;public final String message;
        public Result(boolean success,boolean retryable,String message){this.success=success;this.retryable=retryable;this.message=message;}
    }
    private Result failure(boolean retryable,String message){return new Result(false,retryable,message);}
    private boolean validCode(String platform,String code){
        return Arrays.asList("facebook","tiktok","google").contains(platform)&&
            code.matches(platform.equals("facebook")?"[0-9]{5,40}":platform.equals("google")?"G-[A-Z0-9]{4,40}":"[A-Za-z0-9_-]{5,100}");
    }
    private boolean validSecret(String secret){
        return !secret.trim().isEmpty()&&!secret.contains("\r")&&!secret.contains("\n");
    }
    private Map<String,Object> checkResult(String status,String message){
        Map<String,Object> result=new LinkedHashMap<>();
        result.put("status",status);
        result.put("message",message);
        return result;
    }
    /** Validate the saved configuration through the platform's read-only or test endpoint. */
    public Map<String,Object> checkPixel(Map<String,Object> pixel,String siteUrl){
        String platform=Objects.toString(pixel.get("platform"),"");
        String code=Objects.toString(pixel.get("pixel_code"),"");
        String secret=Objects.toString(pixel.get("secret"),"");
        String testCode=Objects.toString(pixel.get("test_code"),"");
        if(!validCode(platform,code))return checkResult("failed","平台或像素 ID 配置无效");
        if(!validSecret(secret))return checkResult("failed","请先填写并保存回传密钥");
        if(!testCode.matches("[A-Za-z0-9_-]{0,100}"))return checkResult("failed","测试事件代码格式无效");
        // Facebook 测试只检查像素权限，即使保存了测试代码也不构造浏览事件。
        if("facebook".equals(platform))return checkMetaAccess(code,secret);
        if("tiktok".equals(platform)&&testCode.isEmpty())return checkResult("limited","请先保存 TikTok 测试事件代码，再验证平台接收");
        String eventId=UUID.randomUUID().toString();
        if("google".equals(platform))return checkGa4(code,secret,eventId);

        long time=java.time.Instant.now().getEpochSecond();
        Map<String,Object> data=new LinkedHashMap<>();
        data.put("event_time",time);
        data.put("event_id",eventId);
        String externalId=ConversionPayloadBuilder.hash(eventId);
        Map<String,Object> payload=new LinkedHashMap<>();
        data.put("event_source","web");
        data.put("event_source_id",code);
        data.put("event","Pageview");
        data.put("page",Collections.singletonMap("url",siteUrl));
        data.put("user",Collections.singletonMap("external_id",externalId));
        payload.put("test_event_code",testCode);
        payload.put("data",Collections.singletonList(data));
        Result result=send(Collections.emptyMap(),pixel,payload);
        return checkResult(result.success?"success":"failed",result.success?"平台已接收测试事件":result.message);
    }
    private Map<String,Object> checkMetaAccess(String code,String secret){
        try{
            URI uri=new URI("https://graph.facebook.com/"+metaVersion+"/"+code+"?fields=id");
            return rest.execute(uri,HttpMethod.GET,request->request.getHeaders().setBearerAuth(secret),response->{
                int status=response.getRawStatusCode();
                JsonNode body=checkResponse(response.getBody());
                if(status>=200&&status<300&&code.equals(body.path("id").asText()))
                    return checkResult("success","Meta 已确认此密钥可访问该像素，本次未发送事件");
                int errorCode=body.path("error").path("code").asInt(-1);
                if(status==401||errorCode==190)return checkResult("failed","Meta Access Token 无效或已过期");
                if(status==400||status==403||status==404)
                    return checkResult("limited","Meta 未确认像素读取权限，请核对像素 ID 和密钥权限");
                return checkResult("failed","Meta 像素检查失败（HTTP "+status+"）");
            });
        }catch(Exception error){return checkResult("failed",networkFailure(error).message);}
    }
    private Map<String,Object> checkGa4(String code,String secret,String eventId){
        try{
            URI uri=new URI("https://www.google-analytics.com/debug/mp/collect?measurement_id="+code+"&api_secret="+URLEncoder.encode(secret,"UTF-8"));
            Map<String,Object> event=Collections.singletonMap("name","pixel_config_test");
            Map<String,Object> payload=new LinkedHashMap<>();
            payload.put("client_id",eventId);
            payload.put("validation_behavior","ENFORCE_RECOMMENDATIONS");
            payload.put("events",Collections.singletonList(event));
            return rest.execute(uri,HttpMethod.POST,request->{
                request.getHeaders().setContentType(MediaType.APPLICATION_JSON);
                json.writeValue(request.getBody(),payload);
            },response->{
                int status=response.getRawStatusCode();
                if(status<200||status>=300)return checkResult("failed","GA4 调试接口请求失败（HTTP "+status+"）");
                JsonNode messages=checkResponse(response.getBody()).path("validationMessages");
                if(!messages.isArray()||messages.size()>0)return checkResult("failed","GA4 调试接口未通过事件格式验证");
                return checkResult("limited","GA4 事件格式已通过。调试接口无法确认 API Secret 与测量 ID 是否匹配");
            });
        }catch(Exception error){return checkResult("failed",networkFailure(error).message);}
    }
    private JsonNode checkResponse(InputStream input) throws IOException{
        byte[] bytes=new byte[65537];
        int offset=0,read;
        while(offset<bytes.length&&(read=input.read(bytes,offset,bytes.length-offset))>0)offset+=read;
        if(offset==0||offset==bytes.length)return json.createObjectNode();
        try{
            JsonNode body=json.readTree(bytes,0,offset);
            return body==null?json.createObjectNode():body;
        }catch(com.fasterxml.jackson.core.JsonProcessingException error){return json.createObjectNode();}
    }
    /** URI 无后台自定义端点；GA4 API Secret 必须按协议放在 query，但绝不写入日志或返回前端。 */
    private URI endpoint(String platform,String code,String secret) throws Exception {
        if(platform.equals("facebook"))return new URI("https://graph.facebook.com/"+metaVersion+"/"+code+"/events");
        if(platform.equals("tiktok"))return new URI("https://business-api.tiktok.com/open_api/v1.3/event/track/");
        return new URI("https://www.google-analytics.com/mp/collect?measurement_id="+code+"&api_secret="+URLEncoder.encode(secret,"UTF-8"));
    }
    /** 不使用不可信的服务端响应文本；返回有限错误码，网络异常只报告异常类型。 */
    public Result send(Map<String,Object> event,Map<String,Object> pixel,Map<String,Object> payload){
        if("mock".equals(event.get("mode")))return failure(false,"模拟支付禁止回传");
        String platform=Objects.toString(pixel.get("platform"),""),code=Objects.toString(pixel.get("pixel_code"),""),secret=Objects.toString(pixel.get("secret"),"");
        if(!validCode(platform,code))return failure(false,"平台或像素 ID 配置无效");
        if(!validSecret(secret))return failure(false,"回传密钥配置无效");
        if("facebook".equals(platform)){
            Object data=payload.get("data");
            if(!(data instanceof List) || ((List<?>)data).size()!=1 || !(((List<?>)data).get(0) instanceof Map))
                return failure(false,"Facebook 事件格式无效");
            Object name=((Map<?,?>)((List<?>)data).get(0)).get("event_name");
            if(!ConversionPayloadBuilder.canDeliver(platform,Objects.toString(name,"")) || !name.equals(event.get("event_name")))
                return failure(false,"Facebook 仅回传正式注册、发起结账和购买");
        }
        try{
            URI uri=endpoint(platform,code,secret);byte[] bytes=json.writeValueAsBytes(payload);
            Result result=rest.execute(uri,HttpMethod.POST,request->{
                request.getHeaders().setContentType(MediaType.APPLICATION_JSON);request.getHeaders().setContentLength(bytes.length);
                if(platform.equals("facebook"))request.getHeaders().setBearerAuth(secret);
                if(platform.equals("tiktok"))request.getHeaders().set("Access-Token",secret);
                request.getBody().write(bytes);
            },response->{
                int status=response.getRawStatusCode();
                if(status>=300&&status<400)return failure(false,"平台返回重定向，已阻止继续发送");
                if(platform.equals("google")&&status>=200&&status<300)return new Result(true,false,"GA4 收集端已接受；请在 GA4 验证事件与归因");
                ByteArrayOutputStream buffer=new ByteArrayOutputStream();try(InputStream in=response.getBody()){
                    byte[] chunk=new byte[2048];int n;while((n=in.read(chunk))!=-1){if(buffer.size()+n>65536)return failure(true,"平台响应超过 64KB 限制");buffer.write(chunk,0,n);}
                }
                JsonNode body=null;try{if(buffer.size()>0)body=json.readTree(buffer.toByteArray());}catch(Exception ignored){/* 非 JSON 错误页只报告 HTTP 状态。 */}
                boolean transientStatus=status==408||status==429||status>=500;
                if(platform.equals("facebook")){
                    JsonNode err=body==null?null:body.get("error");
                    if(status>=200&&status<300&&err==null&&body!=null&&body.path("events_received").asInt()>0)return new Result(true,false,"Meta 已确认接收事件");
                    boolean retry=transientStatus||err!=null&&(err.path("is_transient").asBoolean()||Arrays.asList(1,2,4,17,32,613).contains(err.path("code").asInt(-1)));
                    if(status==401||status==403||err!=null&&err.path("code").asInt(-1)==190)retry=false;
                    String detail=err==null?"；未确认事件接收":"；错误码 "+err.path("code").asInt(-1);
                    if(err!=null&&err.has("error_subcode"))detail+="；子码 "+err.path("error_subcode").asInt(-1);
                    if(status==401||err!=null&&err.path("code").asInt(-1)==190)detail+="；Access Token 无效或已过期，请重新配置";
                    else if(status==403)detail+="；请检查像素权限与 Access Token";
                    return failure(retry,"Meta HTTP "+status+detail);
                }
                if(platform.equals("tiktok")){
                    int apiCode=body==null?-1:body.path("code").asInt(-1);
                    if(status>=200&&status<300&&apiCode==0)return new Result(true,false,"TikTok 已确认接收事件");
                    return failure(transientStatus||apiCode>=50000&&apiCode<60000||apiCode==40100,"TikTok HTTP "+status+"；错误码 "+apiCode);
                }
                return failure(transientStatus,"GA4 HTTP "+status);
            });return result==null?failure(true,"平台未返回可识别结果"):result;
        }catch(Exception e){return networkFailure(e);}
    }

    /** 仅按异常类型/状态码分类，不输出可能包含 Token、用户信息或请求地址的异常消息。 */
    private Result networkFailure(Exception error) {
        org.slf4j.LoggerFactory.getLogger(ConversionSender.class).warn("广告平台网络或协议调用失败",com.shortdrama.service.LogSanitizer.safeThrowable(error));
        Throwable cause=error;
        for(int depth=0;cause!=null&&depth<16;depth++,cause=cause.getCause()) {
            if(cause instanceof HttpRetryException) {
                int status=((HttpRetryException)cause).responseCode();
                if(status==401||status==403)return failure(false,"平台认证被拒绝（HTTP "+status+"），请检查 Access Token 和像素权限");
            }
            if(cause instanceof UnknownHostException)return failure(true,"回传 DNS 解析失败，请检查服务器网络");
            if(cause instanceof SSLException)return failure(true,"回传 TLS 连接失败，请检查证书和服务器时间");
            if(cause instanceof SocketTimeoutException)return failure(true,"回传连接或读取超时，请检查服务器网络");
            if(cause instanceof ConnectException)return failure(true,"回传连接失败，请检查服务器网络或代理配置");
        }
        return failure(true,"回传网络或协议异常："+error.getClass().getSimpleName());
    }
}
