package com.shortdrama.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shortdrama.config.StripeMonitorKey;
import com.shortdrama.service.StripeAccountService.Credentials;
import com.stripe.StripeClient;
import com.stripe.model.Charge;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ConcurrentLinkedQueue;
import org.junit.jupiter.api.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class StripeMonitorReaderTest {
    private HttpServer server;
    private StripeMonitorReader reader;
    private final Queue<String> requests = new ConcurrentLinkedQueue<>();
    private final Queue<String> originalPaths = new ConcurrentLinkedQueue<>();
    private final StripeMonitorKey keys = mock(StripeMonitorKey.class);
    private final Credentials original = new Credentials("a","legacy-config","rk_live_"+UUID.randomUUID().toString().replace("-",""),"","");
    private final Credentials monitor = new Credentials("a","acct_monitor","rk_live_"+UUID.randomUUID().toString().replace("-",""),"","");
    private volatile String otherAccountFor="";
    private final String demoKey = "rk_test_" + UUID.randomUUID().toString().replace("-", "");
    private final Credentials demo = new Credentials("primary","acct_monitor",demoKey,"","");
    private final ObjectMapper json = new ObjectMapper();

    @BeforeEach void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String bearer = exchange.getRequestHeaders().getFirst("Authorization");
            if (("Bearer " + original.secret).equals(bearer)) originalPaths.add(path);
            requests.add(exchange.getRequestMethod()+" "+URLDecoder.decode(exchange.getRequestURI().toString(),"UTF-8"));
            int status = 200;
            String body;
            switch (path) {
                case "/v1/account": body="{\"id\":\"acct_monitor\",\"object\":\"account\",\"charges_enabled\":true,\"payouts_enabled\":false,\"email\":\"private@example.test\",\"requirements\":{\"currently_due\":[\"privateField\"],\"past_due\":[]}}"; break;
                case "/v1/balance": body="{\"object\":\"balance\",\"available\":[{\"currency\":\"usd\",\"amount\":-25}],\"pending\":[{\"currency\":\"jpy\",\"amount\":10}]}"; break;
                case "/v1/charges": body=list(path,"{\"id\":\"ch_private\",\"object\":\"charge\",\"status\":\"succeeded\",\"currency\":\"usd\",\"amount_captured\":105,\"payment_intent\":\"pi_private\",\"created\":102,\"metadata\":{\"order\":\"privateOrder\"}}"); break;
                case "/v1/refunds": status=403;body="{\"error\":{\"type\":\"invalid_request_error\",\"message\":\"privateError\"}}";break;
                case "/v1/events": body=list(path,"{\"object\":\"event\",\"type\":\"invoice.payment_failed\",\"pending_webhooks\":2,\"data\":{\"object\":{\"id\":\"privateObject\"}}}");break;
                case "/v1/disputes": body=list(path,"{\"object\":\"dispute\",\"status\":\"needs_response\",\"evidence_details\":{\"due_by\":1711111111}}");break;
                case "/v1/payouts": status=429;body="{\"error\":{\"type\":\"invalid_request_error\",\"message\":\"privateError\"}}";break;
                default: status=404;body="{}";
            }
            if (path.equals("/v1/charges") && exchange.getRequestURI().getQuery().contains("starting_after="))
                body=list(path,"{\"id\":\"ch_previous\",\"object\":\"charge\",\"status\":\"failed\",\"failure_code\":\"card_declined\",\"payment_intent\":\"pi_private\",\"created\":101}")
                    .replace("\"has_more\":true","\"has_more\":false");
            if (path.equals("/v1/account") && ("Bearer " + otherAccountFor).equals(bearer))
                body=body.replace("acct_monitor","acct_other");
            byte[] bytes=body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type","application/json");
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        });
        server.start();
        reader = new StripeMonitorReader(keys) {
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

    @Test void financialRequestsUseOnlyDedicatedClientAfterBothIdentitiesMatch() throws Exception {
        when(keys.load(original,"live")).thenReturn(monitor);
        Map<String,Object> result=reader.read(original,"live");
        assertEquals(true,result.get("dedicated"));
        assertEquals(Collections.singletonList("/v1/account"),new ArrayList<>(originalPaths));
        assertEquals(9,requests.size());
        assertTrue(requests.stream().allMatch(path -> path.startsWith("GET /v1/")));
        String response=json.writeValueAsString(result);
        assertFalse(response.contains(original.secret) || response.contains(monitor.secret) || response.contains("acct_"));
        assertSame(result, reader.read(original,"live"));
        Credentials rotated = new Credentials("a","acct_monitor",monitor.secret+"rotated","","");
        when(keys.load(original,"live")).thenReturn(rotated);
        assertNotSame(result,reader.read(original,"live"));
        assertEquals(2,originalPaths.size());
        assertEquals(18,requests.size());
    }
    @Test void wrongDedicatedOrLegacyIdentityStopsBeforeReadingAnyFinancialData() {
        when(keys.load(original,"live")).thenReturn(monitor);
        otherAccountFor=monitor.secret;
        assertEquals(Collections.singletonMap("error","mismatch"),reader.read(original,"live"));
        assertEquals(2,requests.size());
        // Rotating the original credential invalidates the previous 60-second error snapshot.
        Credentials changed = new Credentials("a","legacy-config",original.secret+"rotated","","");
        when(keys.load(changed,"live")).thenReturn(monitor);
        otherAccountFor=changed.secret;
        assertEquals(Collections.singletonMap("error","mismatch"),reader.read(changed,"live"));
        assertEquals(4,requests.size());
        assertTrue(requests.stream().allMatch("GET /v1/account"::equals));
    }
    @Test void corruptMonitoringConfigDoesNotFallBackToThePaymentKey() {
        when(keys.load(original,"live")).thenThrow(new IllegalStateException("private failure"));
        assertEquals(Collections.singletonMap("error","monitor_credential"),reader.read(original,"live"));
        assertTrue(requests.isEmpty());
    }

    @Test void sdkOnlyReadsAndWhitelistsFieldsEvenOnPartialDenials() throws Exception {
        Map<String,Object> result=reader.read(demo,"test");
        String payload=json.writeValueAsString(result);
        assertEquals(8, requests.size(),requests.toString());
        assertTrue(requests.stream().anyMatch(s -> s.contains("starting_after=ch_private") && s.contains("created[gte]")));
        assertTrue(payload.contains("card_declined"));
        assertTrue(payload.contains("\"recovered\":1"));
        assertTrue(requests.stream().anyMatch(s -> s.contains("/charges?") && s.contains("created[lte]")));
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

    private Charge charge(String payment, long time, String status) {
        Charge c = new Charge();
        if (payment != null) c.setPaymentIntent(payment);
        c.setCreated(time);
        c.setStatus(status);
        return c;
    }

    @Test void separatesRepeatedFailuresFromSubsequentSuccessWithoutReturningIds() throws Exception {
        StripeMonitorReader.AttemptSummary attempts = new StripeMonitorReader.AttemptSummary();
        attempts.observe(charge("pi_one",30,"succeeded"));
        Charge first = charge("pi_one",20,"failed");
        first.setFailureCode("card_declined");
        Charge.Outcome outcome = new Charge.Outcome();
        outcome.setReason("insufficient_funds");
        first.setOutcome(outcome);
        Map<String,Object> row = attempts.observe(first);
        assertEquals("insufficient_funds",row.get("failure"));
        assertFalse(json.writeValueAsString(row).contains("pi_one"));
        attempts.observe(charge("pi_one",10,"failed"));
        attempts.observe(charge("pi_two",80,"failed"));
        attempts.observe(charge("pi_two",70,"succeeded"));
        attempts.observe(charge("pi_two",90,"pending"));
        attempts.observe(charge(null,45,"failed"));
        attempts.observe(charge("not_an_intent",41,"failed"));
        Map<String,Object> totals = attempts.totals();
        assertEquals(2,totals.get("failedIntents"));
        assertEquals(1,totals.get("repeatFailures"));
        assertEquals(2,totals.get("unlinkedFailures"));
        assertEquals(1,totals.get("recovered"));
        assertFalse(json.writeValueAsString(totals).contains("pi_"));
    }
}
