package com.shortdrama.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shortdrama.service.StripeAccountService.Credentials;
import com.stripe.StripeClient;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ConcurrentLinkedQueue;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;

class StripeMonitorReaderTest {
    private HttpServer server;
    private StripeMonitorReader reader;
    private final Queue<String> requests = new ConcurrentLinkedQueue<>();
    private final String demoKey = "rk_test_" + UUID.randomUUID().toString().replace("-", "");
    private final Credentials demo = new Credentials("primary","acct_monitor",demoKey,"","");
    private final ObjectMapper json = new ObjectMapper();

    @BeforeEach void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            requests.add(exchange.getRequestMethod()+" "+URLDecoder.decode(exchange.getRequestURI().toString(),"UTF-8"));
            int status = 200;
            String body;
            switch (path) {
                case "/v1/account": body="{\"id\":\"acct_monitor\",\"object\":\"account\",\"charges_enabled\":true,\"payouts_enabled\":false,\"email\":\"private@example.test\",\"requirements\":{\"currently_due\":[\"privateField\"],\"past_due\":[]}}"; break;
                case "/v1/balance": body="{\"object\":\"balance\",\"available\":[{\"currency\":\"usd\",\"amount\":-25}],\"pending\":[{\"currency\":\"jpy\",\"amount\":10}]}"; break;
                case "/v1/charges": body=list(path,"{\"id\":\"ch_private\",\"object\":\"charge\",\"status\":\"succeeded\",\"currency\":\"usd\",\"amount_captured\":105,\"metadata\":{\"order\":\"privateOrder\"}}"); break;
                case "/v1/refunds": status=403;body="{\"error\":{\"type\":\"invalid_request_error\",\"message\":\"privateError\"}}";break;
                case "/v1/events": body=list(path,"{\"object\":\"event\",\"type\":\"invoice.payment_failed\",\"pending_webhooks\":2,\"data\":{\"object\":{\"id\":\"privateObject\"}}}");break;
                case "/v1/disputes": body=list(path,"{\"object\":\"dispute\",\"status\":\"needs_response\",\"evidence_details\":{\"due_by\":1711111111}}");break;
                case "/v1/payouts": status=429;body="{\"error\":{\"type\":\"invalid_request_error\",\"message\":\"privateError\"}}";break;
                default: status=404;body="{}";
            }
            if (path.equals("/v1/charges") && exchange.getRequestURI().getQuery().contains("starting_after="))
                body=list(path,"{\"id\":\"ch_previous\",\"object\":\"charge\",\"status\":\"failed\",\"failure_code\":\"card_declined\"}")
                    .replace("\"has_more\":true","\"has_more\":false");
            byte[] bytes=body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type","application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        reader = new StripeMonitorReader() {
            @Override StripeClient client(String key) {
                return StripeClient.builder().setApiKey(key).setApiBase("http://127.0.0.1:"+server.getAddress().getPort())
                    .setMaxNetworkRetries(0).setConnectTimeout(1000).setReadTimeout(2000).build();
            }
        };
    }
    private String list(String url,String data) {
        return "{\"object\":\"list\",\"url\":\""+url+"\",\"data\":["+data+"],\"has_more\":true}";
    }
    @AfterEach void stop(){ reader.shutdown();server.stop(0); }

    @Test void sdkOnlyReadsAndWhitelistsFieldsEvenOnPartialDenials() throws Exception {
        Map<String,Object> result=reader.read(demo,"test");
        String payload=json.writeValueAsString(result);
        assertEquals(8, requests.size(),requests.toString());
        assertTrue(requests.stream().anyMatch(s -> s.contains("starting_after=ch_private") && s.contains("created[gte]")));
        assertTrue(payload.contains("card_declined"));
        assertTrue(requests.stream().allMatch(s -> s.startsWith("GET /v1/")), requests.toString());
        assertTrue(requests.stream().anyMatch(s -> s.contains("/events?") && s.contains("delivery_success=false")
            && s.contains("created[gte]") && s.contains("limit=100")));
        assertFalse(payload.contains("private"),payload);
        assertFalse(payload.contains(demoKey));
        assertFalse(payload.contains("acct_monitor"));
        assertTrue(payload.contains("\"chargesEnabled\":true"),payload);
        assertTrue(payload.contains("\"captured\":105"));
        assertTrue(payload.contains("\"amount\":-25"));
        assertTrue(payload.contains("\"pending\":2"));
        assertTrue(payload.contains("\"due\":1711111111"));
        assertTrue(payload.contains("\"more\":true"));
        assertTrue(payload.contains("\"refunds\":{\"error\":\"permission\"}"));
        assertTrue(payload.contains("\"payouts\":{\"error\":\"limited\"}"));
    }

    @Test void credentialChangeInvalidatesCacheAndOtherEnvironmentsNeverUseIt() {
        Map<String,Object> first=reader.read(demo,"test");
        assertSame(first,reader.read(demo,"test"));
        assertEquals("unconfigured",reader.read(demo,"live").get("error"));
        assertEquals(8, requests.size());
        reader.read(new Credentials(demo.profile,demo.account,demoKey+"new","",""),"test");
        assertEquals(16,requests.size());
        assertEquals(Collections.singletonMap("error","mismatch"),
            reader.read(new Credentials("other","acct_wrong",demoKey,"",""),"test"));
        assertEquals(24,requests.size());
    }
}
