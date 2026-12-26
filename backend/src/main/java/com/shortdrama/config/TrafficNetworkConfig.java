package com.shortdrama.config;

import java.io.IOException;
import java.net.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.http.client.*;
import org.springframework.web.client.*;

/** 广告回传专用网络连接：有界超时、保留 TLS 校验、禁止重定向泄漏凭据，支持可选 HTTP 代理。 */
@Configuration
public class TrafficNetworkConfig {
    @Bean public RestTemplate conversionRestTemplate(@Value("${app.traffic.proxy-url:}") String proxyUrl) {
        SimpleClientHttpRequestFactory factory=new SimpleClientHttpRequestFactory(){
            @Override protected void prepareConnection(HttpURLConnection connection,String method) throws IOException {
                super.prepareConnection(connection,method);connection.setInstanceFollowRedirects(false);
            }
        };
        factory.setConnectTimeout(5000);factory.setReadTimeout(8000);
        // JDK 固定长度流式 POST 遇到 401 时会抛出 HttpRetryException，遮蔽平台错误正文。
        // 回传 JSON 较小，使用缓冲请求以读取认证失败响应；仍禁止重定向且保留 TLS 校验。
        factory.setOutputStreaming(false);
        if(!proxyUrl.trim().isEmpty()){
            URI uri=URI.create(proxyUrl.trim());
            if(!"http".equalsIgnoreCase(uri.getScheme())||uri.getHost()==null||uri.getPort()<1||uri.getPort()>65535||uri.getUserInfo()!=null||uri.getQuery()!=null||uri.getFragment()!=null||!(uri.getPath()==null||uri.getPath().isEmpty()||uri.getPath().equals("/")))throw new IllegalArgumentException("投流代理地址需为 http://主机:端口，不得包含凭据");
            factory.setProxy(new Proxy(Proxy.Type.HTTP,new InetSocketAddress(uri.getHost(),uri.getPort())));
        }
        RestTemplate rest=new RestTemplate(factory);
        // 错误响应也由协议适配器读取，只保留状态码和错误编号，避免异常消息中包含密钥 URL。
        rest.setErrorHandler(new ResponseErrorHandler(){public boolean hasError(ClientHttpResponse response){return false;}public void handleError(ClientHttpResponse response){}});
        return rest;
    }
}
