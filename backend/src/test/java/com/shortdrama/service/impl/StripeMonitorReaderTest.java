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
import java.util.concurrent.*;
import java.util.regex.*;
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
    private final ExecutorService handlers = Executors.newFixedThreadPool(8);
    private final CountDownLatch chargeReady = new CountDownLatch(4), releaseCharges = new CountDownLatch(1);
    private boolean holdCharges, failOlder, clean;
    private volatile boolean wrongInvoiceCustomer;
    private volatile String failingPath="";
    private volatile int failureStatus=503;
    private final String demoKey = "rk_test_" + UUID.randomUUID().toString().replace("-", "");
    private final Credentials demo = new Credentials("primary","acct_monitor",demoKey,"","");
    private final ObjectMapper json = new ObjectMapper();

    @BeforeEach void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.setExecutor(handlers);
        server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            String bearer = exchange.getRequestHeaders().getFirst("Authorization");
            if (("Bearer " + original.secret).equals(bearer)) originalPaths.add(path);
            requests.add(exchange.getRequestMethod()+" "+URLDecoder.decode(exchange.getRequestURI().toString(),"UTF-8"));
            int status = 200;
            String body;
            String payment="{\"object\":\"payment_intent\",\"livemode\":false,\"id\":\"pi_matched\",\"customer\":\"cus_correct\",\"status\":\"succeeded\",\"latest_charge\":\"ch_ok\",\"last_payment_error\":{\"charge\":\"ch_declined\",\"decline_code\":\"generic_decline\"}}";
            String charge="{\"object\":\"charge\",\"id\":\"ch_previous\",\"payment_intent\":\"pi_matched\",\"customer\":\"cus_correct\",\"livemode\":false,\"amount\":1400,\"amount_captured\":1400,\"currency\":\"usd\",\"status\":\"succeeded\",\"payment_method_details\":{\"type\":\"card\",\"card\":{\"brand\":\"visa\",\"last4\":\"4321\",\"three_d_secure\":{\"result\":\"authenticated\",\"version\":\"2.2.0\"}}},\"metadata\":{\"extra\":\"private\"}}";
            switch (path) {
                case "/v1/charges/ch_previous":body=charge;break;
                case "/v1/disputes/du_case":
                    body="{\"id\":\"du_case\",\"object\":\"dispute\",\"livemode\":false,\"payment_intent\":\"pi_matched\",\"reason\":\"duplicate\",\"charge\":"+charge+
                        ",\"evidence_details\":{\"has_evidence\":true,\"submission_count\":0},\"balance_transactions\":[{\"object\":\"balance_transaction\",\"currency\":\"usd\",\"amount\":-1400,\"net\":-1500,\"fee\":100}]}";
                    break;
                case "/v1/invoices/in_correct":
                    body="{\"object\":\"invoice\",\"id\":\"in_correct\",\"livemode\":false,\"customer\":\"cus_correct\",\"billing_reason\":\"subscription_cycle\",\"amount_paid\":1400,\"status\":\"paid\"}";
                    if (wrongInvoiceCustomer) body=body.replace("cus_correct","cus_different");
                    break;
                case "/v1/invoice_payments":body=list(path,"{\"object\":\"invoice_payment\",\"id\":\"inpay_ok\",\"invoice\":\"in_correct\",\"livemode\":false,\"status\":\"paid\",\"payment\":{\"type\":\"payment_intent\",\"payment_intent\":"+payment+"}}").replace("\"has_more\":true","\"has_more\":false");break;
                case "/v1/payment_intents/pi_matched":body=payment;break;
                case "/v1/checkout/sessions/cs_test_valid":body="{\"object\":\"checkout.session\",\"livemode\":false,\"id\":\"cs_test_valid\",\"customer\":\"cus_correct\",\"client_reference_id\":\"order\",\"payment_intent\":null}";break;
                case "/v1/account": body="{\"id\":\"acct_monitor\",\"object\":\"account\",\"charges_enabled\":true,\"payouts_enabled\":false,\"email\":\"private@example.test\",\"requirements\":{\"currently_due\":[\"privateField\"],\"past_due\":[]}}"; break;
                case "/v1/balance": body="{\"object\":\"balance\",\"available\":[{\"currency\":\"usd\",\"amount\":-25}],\"pending\":[{\"currency\":\"jpy\",\"amount\":10}]}"; break;
                case "/v1/charges": body=list(path,"{\"id\":\"ch_private\",\"object\":\"charge\",\"status\":\"succeeded\",\"currency\":\"usd\",\"amount_captured\":105,\"payment_intent\":\"pi_private\",\"created\":102,\"metadata\":{\"order\":\"privateOrder\"}}"); break;
                case "/v1/refunds": status=403;body="{\"error\":{\"type\":\"invalid_request_error\",\"message\":\"privateError\"}}";break;
                case "/v1/events": body=list(path,"{\"object\":\"event\",\"type\":\"invoice.payment_failed\",\"pending_webhooks\":2,\"data\":{\"object\":{\"id\":\"privateObject\"}}}");break;
                case "/v1/disputes": body=list(path,"{\"object\":\"dispute\",\"id\":\"du_case\",\"status\":\"needs_response\",\"evidence_details\":{\"due_by\":1711111111}}");break;
                case "/v1/payouts": status=429;body="{\"error\":{\"type\":\"invalid_request_error\",\"message\":\"privateError\"}}";break;
                default: status=404;body="{}";
            }
            if (path.equals("/v1/charges") && exchange.getRequestURI().getQuery().contains("payment_intent=pi_matched")) {
                body=list(path,"{\"id\":\"ch_ok\",\"object\":\"charge\",\"payment_intent\":\"pi_matched\",\"livemode\":false,\"status\":\"succeeded\",\"customer\":\"cus_correct\",\"disputed\":true},{\"id\":\"ch_declined\",\"object\":\"charge\",\"payment_intent\":\"pi_matched\",\"livemode\":false,\"status\":\"failed\",\"customer\":\"cus_correct\",\"failure_code\":\"card_declined\",\"outcome\":{\"type\":\"issuer_declined\",\"reason\":\"insufficient_funds\",\"network_decline_code\":\"51\"}}")
                    .replace("\"has_more\":true","\"has_more\":false");
            } else if (path.equals("/v1/disputes") && exchange.getRequestURI().getQuery().contains("payment_intent=pi_matched")) {
                body=list(path,"{\"object\":\"dispute\",\"id\":\"du_verified\",\"payment_intent\":\"pi_matched\",\"status\":\"needs_response\",\"livemode\":false,\"reason\":\"duplicate\",\"payment_method_details\":{\"card\":{\"network\":\"visa\",\"network_reason_code\":\"12.6\"}}}")
                    .replace("\"has_more\":true","\"has_more\":false");
            } else if (path.equals("/v1/charges")) {
                String query=exchange.getRequestURI().getQuery();
                Matcher m=Pattern.compile("created\\[lte\\]=(\\d+)").matcher(query);
                boolean older=m.find() && Long.parseLong(m.group(1)) < System.currentTimeMillis()/1000-7200;
                chargeReady.countDown();
                if (holdCharges) {
                    try { releaseCharges.await(3, TimeUnit.SECONDS); }
                    catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                }
                if (older) {
                    body="{\"object\":\"list\",\"data\":[],\"has_more\":false}";
                    if (failOlder) {status=403;body="{\"error\":{\"type\":\"invalid_request_error\",\"message\":\"privateError\"}}";}
                }
            }
            if (clean && status != 200) {
                status=200;
                body="{\"object\":\"list\",\"data\":[],\"has_more\":false}";
            }
            if (path.equals("/v1/charges") && exchange.getRequestURI().getQuery().contains("starting_after="))
                body=list(path,"{\"id\":\"ch_previous\",\"object\":\"charge\",\"status\":\"failed\",\"failure_code\":\"card_declined\",\"payment_intent\":\"pi_private\",\"created\":101}")
                    .replace("\"has_more\":true","\"has_more\":false");
            if (path.equals("/v1/account") && ("Bearer " + otherAccountFor).equals(bearer))
                body=body.replace("acct_monitor","acct_other");
            if (path.equals(failingPath)) {
                status=failureStatus;
                body="{\"error\":{\"type\":\"api_error\",\"message\":\"temporary fault\"}}";
            }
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
    @AfterEach void stop(){ releaseCharges.countDown(); reader.shutdown();server.stop(0);handlers.shutdownNow(); }

    @Test void detailHandlesAreAccountBoundAndNoRawProviderObjectsAreReturned() throws Exception {
        com.fasterxml.jackson.databind.JsonNode summary = json.valueToTree(reader.read(demo,"test"));
        String charge=summary.at("/charges/rows/1/detailRef").asText();
        String dispute=summary.at("/disputes/rows/0/detailRef").asText();
        assertTrue(charge.matches("[a-f0-9]{32}") && dispute.matches("[a-f0-9]{32}"));
        int calls=requests.size();
        assertEquals("expired_record",reader.record(demo,"test","ch_previous").get("error"));
        Credentials other=new Credentials("other","acct_monitor",demo.secret,"","");
        assertEquals("expired_record",reader.record(other,"test",charge).get("error"));
        assertEquals("expired_record",reader.record(new Credentials("primary","acct_monitor",demo.secret+"updated","",""),"test",dispute).get("error"));
        assertEquals(calls,requests.size());
        Map<String,Object> result=reader.record(demo,"test",dispute);
        String safe=json.writeValueAsString(result);
        assertTrue(safe.contains("duplicate") && safe.contains("authenticated") && safe.contains("subscription_cycle"),safe);
        assertTrue(safe.contains("\"net\":-1500") && safe.contains("\"hasEvidence\":true"));
        assertFalse(safe.contains("private") || safe.contains("4321") || safe.contains("cus_correct") || safe.contains(demo.secret));
        assertSame(result,reader.record(demo,"test",dispute));
        wrongInvoiceCustomer=true;
        assertEquals(Collections.singletonMap("error","order_mismatch"),reader.record(demo,"test",charge));
        assertTrue(requests.stream().allMatch(s->s.startsWith("GET /v1/")));
    }

    @Test void invoiceReportDistinguishesDeclineFromLaterChargeback() throws Exception {
        StripeOrderEvidence invoice = new StripeOrderEvidence("site","order","cus_correct","","in_correct","",false);
        Map<String,Object> result = reader.order(demo,"test",invoice);
        String report=json.writeValueAsString(result);
        assertTrue(report.contains("insufficient_funds") && report.contains("generic_decline") && report.contains("51"),report);
        assertTrue(report.contains("12.6") && report.contains("duplicate") && report.contains("du_verified"));
        assertFalse(report.contains("cus_correct") || report.contains("ch_ok"));
        assertEquals(4,requests.size());
        assertTrue(requests.stream().allMatch(x -> x.startsWith("GET /v1/")));
        assertSame(result,reader.order(demo,"test",invoice));
        assertEquals(4,requests.size());
        assertEquals("order_mismatch",reader.order(demo,"test",
            new StripeOrderEvidence("site","other","cus_wrong","","","pi_matched",false)).get("error"));
        assertEquals("order_mismatch",reader.order(demo,"test",
            new StripeOrderEvidence("site","other","cus_correct","","in_wrong","",false)).get("error"));
        assertEquals("order_mismatch",reader.order(demo,"test",
            new StripeOrderEvidence("site","other","cus_correct","cs_test_valid","","",false)).get("error"));
        assertEquals(true,reader.order(demo,"test",
            new StripeOrderEvidence("site","order","cus_correct","cs_test_valid","","",false)).get("unlinked"));
    }

    @Test void financialRequestsUseOnlyDedicatedClientAfterBothIdentitiesMatch() throws Exception {
        when(keys.load(original,"live")).thenReturn(monitor);
        Map<String,Object> result=reader.read(original,"live");
        assertEquals(true,result.get("dedicated"));
        assertEquals(Collections.singletonList("/v1/account"),new ArrayList<>(originalPaths));
        assertEquals(12,requests.size());
        assertTrue(requests.stream().allMatch(path -> path.startsWith("GET /v1/")));
        String response=json.writeValueAsString(result);
        assertFalse(response.contains(original.secret) || response.contains(monitor.secret) || response.contains("acct_"));
        assertSame(result, reader.read(original,"live"));
        Credentials rotated = new Credentials("a","acct_monitor",monitor.secret+"rotated","","");
        when(keys.load(original,"live")).thenReturn(rotated);
        assertNotSame(result,reader.read(original,"live"));
        assertEquals(2,originalPaths.size());
        assertEquals(24,requests.size());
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
        assertEquals(11, requests.size(),requests.toString());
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
        assertEquals(11, requests.size());
        reader.read(new Credentials(demo.profile,demo.account,demoKey+"new","",""),"test");
        assertEquals(22,requests.size());
        assertEquals(Collections.singletonMap("error","mismatch"),
            reader.read(new Credentials("other","acct_wrong",demoKey,"",""),"test"));
        assertTrue(requests.size()>=23);
    }

    @Test void previewIsReadyBeforePagingAndConcurrentTabsShareOneLoad() throws Exception {
        holdCharges=true;
        clean=true;
        when(keys.load(original,"live")).thenReturn(monitor);
        CompletableFuture<Map<String,Object>> full=CompletableFuture.supplyAsync(() -> reader.read(original,"live"));
        assertTrue(chargeReady.await(2,TimeUnit.SECONDS));
        Map<String,Object> quick=reader.read(original,"live",true);
        assertEquals(true,quick.get("partial"));
        assertEquals(true,quick.get("dedicated"));
        assertTrue(quick.containsKey("access") && quick.containsKey("balance"));
        assertFalse(quick.containsKey("charges") || full.isDone());
        assertSame(quick,reader.read(original,"live",true));
        releaseCharges.countDown();
        Map<String,Object> done=full.get(3,TimeUnit.SECONDS);
        assertTrue(done.containsKey("charges"));
        assertFalse(done.containsKey("partial"));
        assertSame(done,reader.read(original,"live",true));
        assertEquals(12,requests.size());
        List<long[]> windows=new ArrayList<>();
        for (String url : requests) if (url.startsWith("GET /v1/charges?") && !url.contains("starting_after=")) {
            Matcher a=Pattern.compile("created\\[gte\\]=(\\d+)").matcher(url), b=Pattern.compile("created\\[lte\\]=(\\d+)").matcher(url);
            assertTrue(a.find() && b.find());
            windows.add(new long[]{Long.parseLong(a.group(1)),Long.parseLong(b.group(1))});
        }
        windows.sort(Comparator.comparingLong(x -> x[0]));
        assertEquals(4,windows.size());
        for (int i=0;i<4;i++) assertEquals(i==0 ? 21600L : 21599L,windows.get(i)[1]-windows.get(i)[0]);
        for(int i=1;i<3;i++)assertEquals(windows.get(i-1)[1]+1,windows.get(i)[0]);
        assertEquals(86400,windows.get(3)[1]-windows.get(0)[0]);
    }

    @Test void oneMissingTimeWindowNeverRendersAsACompleteTotal() {
        failOlder=true;
        Map<String,Object> result=reader.read(demo,"test");
        assertEquals(Collections.singletonMap("error","permission"), result.get("charges"));
        assertTrue(result.containsKey("balance"));
    }

    @Test void aFailedPreviewAndFullReadShareOneAttemptThenTheNextRefreshCanRecover() throws Exception {
        clean=true;
        holdCharges=true;
        failingPath="/v1/balance";
        Map<String,Object> preview=reader.read(demo,"test",true);
        assertEquals(true,preview.get("partial"));
        assertEquals("unavailable",json.valueToTree(preview).at("/balance/error").asText());
        failingPath="";
        releaseCharges.countDown();
        Map<String,Object> first=reader.read(demo,"test");
        assertEquals("unavailable",json.valueToTree(first).at("/balance/error").asText());
        assertEquals(1,requests.stream().filter(r -> r.equals("GET /v1/balance")).count());
        Map<String,Object> recovered=reader.read(demo,"test");
        assertTrue(json.valueToTree(recovered).at("/balance/available").isArray());
        assertSame(recovered,reader.read(demo,"test",true));
        assertEquals(2,requests.stream().filter(r -> r.equals("GET /v1/balance")).count());
    }

    @Test void accountRefreshRecoversAfterChargeFailureButHonorsRateLimits() {
        clean=true;
        failingPath="/v1/charges";
        Map<String,Object> first=reader.read(demo,"test");
        assertEquals("unavailable",json.valueToTree(first).at("/charges/error").asText());
        failingPath="";
        assertTrue(json.valueToTree(reader.read(demo,"test")).at("/charges/rows").isArray());

        Credentials limited=new Credentials("other","acct_monitor",demo.secret,"","");
        failureStatus=429;
        failingPath="/v1/charges";
        Map<String,Object> denied=reader.read(limited,"test");
        assertEquals("limited",json.valueToTree(denied).at("/charges/error").asText());
        failingPath="";
        int count=requests.size();
        assertSame(denied,reader.read(limited,"test"));
        assertEquals(count,requests.size());
    }

    @Test void temporaryIdentityFailureNeverReleasesFinancialDataAndCanBeRetried() throws Exception {
        clean=true;
        when(keys.load(original,"live")).thenReturn(monitor);
        failingPath="/v1/account";
        assertEquals(Collections.singletonMap("error","unavailable"),reader.read(original,"live"));
        assertTrue(requests.stream().allMatch(r -> r.equals("GET /v1/account")));
        failingPath="";
        assertTrue(reader.read(original,"live").containsKey("charges"));
        assertEquals(4,requests.stream().filter(r -> r.equals("GET /v1/account")).count());
    }

    @Test void retriesTransientDisputeAndInvoiceErrorsWithoutLosingTheReference() {
        String ref=json.valueToTree(reader.read(demo,"test")).at("/disputes/rows/0/detailRef").asText();
        failingPath="/v1/disputes/du_case";
        assertEquals("unavailable",reader.record(demo,"test",ref).get("error"));
        failingPath="/v1/invoice_payments";
        Map<String,Object> partial=reader.record(demo,"test",ref);
        assertTrue(partial.containsKey("charge") && partial.containsKey("dispute"));
        assertEquals("unavailable",partial.get("invoiceError"));
        failingPath="";
        Map<String,Object> complete=reader.record(demo,"test",ref);
        assertTrue(complete.containsKey("invoice"));
        int calls=requests.size();
        assertSame(complete,reader.record(demo,"test",ref));
        assertEquals(calls,requests.size());
        assertEquals(3,requests.stream().filter(r -> r.startsWith("GET /v1/disputes/du_case")).count());
    }

    @Test void orderAndItsNestedDisputeCanRecoverOnTheNextRead() {
        StripeOrderEvidence order=new StripeOrderEvidence("site","order","cus_correct","","in_correct","",false);
        failingPath="/v1/invoice_payments";
        assertEquals("unavailable",reader.order(demo,"test",order).get("error"));
        failingPath="/v1/disputes";
        Map<String,Object> partial=reader.order(demo,"test",order);
        assertEquals("unavailable",partial.get("disputeError"));
        assertTrue(partial.containsKey("history"));
        failingPath="";
        Map<String,Object> complete=reader.order(demo,"test",order);
        assertFalse(complete.containsKey("disputeError"));
        assertEquals("duplicate",json.valueToTree(complete).at("/disputes/0/reason").asText());
        assertSame(complete,reader.order(demo,"test",order));
    }

    @Test void repeatReadsRespectPermissionAndRateLimitErrors() {
        com.fasterxml.jackson.databind.JsonNode snapshot=json.valueToTree(reader.read(demo,"test"));
        String ref=snapshot.at("/disputes/rows/0/detailRef").asText();
        failingPath="/v1/disputes/du_case";
        failureStatus=403;
        Map<String,Object> denied=reader.record(demo,"test",ref);
        assertEquals("permission",denied.get("error"));
        StripeOrderEvidence order=new StripeOrderEvidence("site","order","cus_correct","","in_correct","",false);
        failingPath="/v1/invoice_payments";
        failureStatus=429;
        Map<String,Object> limited=reader.order(demo,"test",order);
        assertEquals("limited",limited.get("error"));
        failingPath="";
        int requestsBefore=requests.size();
        assertSame(denied,reader.record(demo,"test",ref));
        assertSame(limited,reader.order(demo,"test",order));
        assertEquals(requestsBefore,requests.size());
    }

    @Test void cacheRefreshReturnsThePreviousVerifiedResultOnlyForTheSameCredential() throws Exception {
        clean=true;
        Map<String,Object> first=reader.read(demo,"test");
        Object cache=org.springframework.test.util.ReflectionTestUtils.getField(reader,"snapshots");
        ((com.github.benmanes.caffeine.cache.Cache<?,?>)cache).invalidateAll();
        holdCharges=true;
        Map<String,Object> preview=reader.read(demo,"test",true);
        assertEquals(true,preview.get("refreshing"));
        assertEquals(first.get("generatedAt"),preview.get("generatedAt"));
        assertFalse(first.containsKey("refreshing"));
        releaseCharges.countDown();
        assertNotSame(first,reader.read(demo,"test"));
        Map<String,Object> other=reader.read(new Credentials("b","acct_monitor",demo.secret+"key","",""),"test",true);
        assertFalse(other.containsKey("refreshing"));
    }

    private Charge charge(String payment, long time, String status) {
        Charge c = new Charge();
        if (payment != null) c.setPaymentIntent(payment);
        c.setCreated(time);
        c.setStatus(status);
        return c;
    }

    @Test void perChargePositionsReconcileWithTheSummaryAndDoNotDiscloseIntentIds() throws Exception {
        StripeMonitorReader.AttemptSummary summary = new StripeMonitorReader.AttemptSummary();
        Map<String,Object> latest=summary.observe(charge("pi_group",40,"failed"));
        summary.observe(charge("pi_group",30,"succeeded"));
        Map<String,Object> tied=summary.observe(charge("pi_group",20,"failed"));
        Map<String,Object> first=summary.observe(charge("pi_group",20,"failed"));
        Map<String,Object> other=summary.observe(charge("pi_second",10,"failed"));
        Map<String,Object> missing=summary.observe(charge(null,10,"failed"));
        Map<String,Object> totals=summary.totals();
        assertEquals(2,totals.get("failedIntents"));
        assertEquals(2,totals.get("repeatFailures"));
        assertEquals(1,totals.get("recovered"));
        assertEquals(1,totals.get("unlinkedFailures"));
        assertEquals(3,latest.get("failureIndex"));
        assertEquals(2,tied.get("failureIndex"));
        assertEquals(1,first.get("failureIndex"));
        assertEquals(3,first.get("failureCount"));
        assertEquals(1,other.get("failureCount"));
        assertEquals(0,missing.get("failureIndex"));
        assertEquals(30L,first.get("recoveredAt"));
        assertFalse(latest.containsKey("recoveredAt") || other.containsKey("recoveredAt"));
        assertFalse(json.writeValueAsString(Arrays.asList(latest,tied,first,other,missing,totals)).contains("pi_"));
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
