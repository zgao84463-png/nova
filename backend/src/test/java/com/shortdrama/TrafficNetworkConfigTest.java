package com.shortdrama;

import com.shortdrama.config.TrafficNetworkConfig;
import com.sun.net.httpserver.HttpServer;
import java.net.*;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.http.*;
import static org.junit.jupiter.api.Assertions.*;

/** 本机真实 HTTP 401 回归测试，验证 JDK 请求工厂能读取认证错误正文，不接触真实广告平台。 */
class TrafficNetworkConfigTest {
    @Test void unauthorizedPostKeepsPlatformResponseBody() throws Exception {
        HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        String body="{\"error\":{\"code\":190}}";
        server.createContext("/events",exchange->{
            try {
                while(exchange.getRequestBody().read()!=-1) { }
                byte[] bytes=body.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type","application/json");
                exchange.getResponseHeaders().set("WWW-Authenticate","Bearer");
                exchange.sendResponseHeaders(401,bytes.length);
                exchange.getResponseBody().write(bytes);
            } finally { exchange.close(); }
        });
        server.start();
        try {
            HttpHeaders headers=new HttpHeaders();headers.setContentType(MediaType.APPLICATION_JSON);headers.setBearerAuth("test-only-token");
            ResponseEntity<String> result=new TrafficNetworkConfig().conversionRestTemplate("").exchange(
                "http://127.0.0.1:"+server.getAddress().getPort()+"/events",HttpMethod.POST,new HttpEntity<>("{\"data\":[]}",headers),String.class);
            assertEquals(401,result.getStatusCodeValue());assertEquals(body,result.getBody());
        } finally { server.stop(0); }
    }
}
