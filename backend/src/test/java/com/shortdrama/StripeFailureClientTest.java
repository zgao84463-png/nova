package com.shortdrama;

import com.shortdrama.service.*;
import com.shortdrama.service.impl.StripeClientImpl;
import com.shortdrama.config.StripeProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Collections;
import org.junit.jupiter.api.Test;
import org.springframework.http.*;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.client.RestTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.*;

class StripeFailureClientTest {
    @Test void directCollectionUsesOnlyNarrowInvoiceAndPaymentPaths(){
        StripeClientImpl client=new StripeClientImpl(new StripeProperties(),new ObjectMapper());
        MockRestServiceServer server=MockRestServiceServer.bindTo((RestTemplate)ReflectionTestUtils.getField(client,"http")).build();
        String[][] calls={{"GET","/v1/charges/ch_source"},{"GET","/v1/payment_methods/pm_saved"},{"POST","/v1/invoices/in_test/attach_payment"},{"POST","/v1/payment_intents/pi_test/confirm"}};
        for(String[] call:calls)server.expect(requestTo("https://api.stripe.com"+call[1])).andExpect(method(HttpMethod.valueOf(call[0]))).andExpect(header("Idempotency-Key","direct-once")).andRespond(withSuccess("{}",MediaType.APPLICATION_JSON));
        for(String[] call:calls)client.request(call[0],call[1],Collections.emptyMap(),"direct-once");
        for(String path:new String[]{"/v1/charges/ch_source","/v1/payment_methods/pm_saved"})assertThrows(IllegalArgumentException.class,()->client.request("POST",path,Collections.emptyMap(),null));
        for(String path:new String[]{"/v1/payment_intents/pi_test/confirm/extra","/v1/invoices/in_test/attach_payment/extra","/v1/charges/ch_source?expand[]=customer","/v1/payment_methods/pm_saved/attach"})assertThrows(IllegalArgumentException.class,()->client.request("POST",path,Collections.emptyMap(),null));
        server.verify();
    }
    @Test void recoveryPathsAreNarrowAndPreserveIdempotencyHeader(){
        StripeClientImpl client=new StripeClientImpl(new StripeProperties(),new ObjectMapper());
        MockRestServiceServer server=MockRestServiceServer.bindTo((RestTemplate)ReflectionTestUtils.getField(client,"http")).build();
        server.expect(requestTo("https://api.stripe.com/v1/invoices/in_recovery/pay")).andExpect(method(HttpMethod.POST)).andExpect(header("Idempotency-Key","recovery-step-1")).andRespond(withSuccess("{\"id\":\"in_recovery\"}",MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://api.stripe.com/v1/credit_notes")).andExpect(method(HttpMethod.POST)).andRespond(withSuccess("{\"id\":\"cn_recovery\"}",MediaType.APPLICATION_JSON));
        client.request("POST","/v1/invoices/in_recovery/pay",Collections.singletonMap("off_session","true"),"recovery-step-1");
        client.request("POST","/v1/credit_notes",Collections.emptyMap(),"credit-step-1");
        for(String path:new String[]{"/v1/credit_notes/cn_recovery/void","/v1/refunds","https://example.com/v1/invoices/in_test/pay","/v1/invoices/in_test/../pay"})assertThrows(IllegalArgumentException.class,()->client.request("POST",path,Collections.emptyMap(),"x"));
        assertThrows(IllegalArgumentException.class,()->client.request("DELETE","/v1/credit_notes/cn_recovery",Collections.emptyMap(),null));server.verify();
    }
    @Test void storesWhitelistedStripeCodesWhilePublicErrorStaysGeneric(){
        StripeClientImpl client=new StripeClientImpl(new StripeProperties(),new ObjectMapper());PaymentFailureService failures=mock(PaymentFailureService.class);ReflectionTestUtils.setField(client,"paymentFailures",failures);
        MockRestServiceServer server=MockRestServiceServer.bindTo((RestTemplate)ReflectionTestUtils.getField(client,"http")).build();
        server.expect(requestTo("https://api.stripe.com/v1/checkout/sessions")).andRespond(withStatus(HttpStatus.PAYMENT_REQUIRED).headers(new HttpHeaders(){{add("Request-Id","req_failureTest");}}).contentType(MediaType.APPLICATION_JSON).body("{\"error\":{\"type\":\"card_error\",\"code\":\"card_declined\",\"decline_code\":\"insufficient_funds\",\"message\":\"Card 4242 4242 4242 4242 cvv=123 person@example.com\",\"payment_intent\":{\"client_secret\":\"must-not-be-copied\"}}}"));
        StripeFailureException e=assertThrows(StripeFailureException.class,()->client.request("POST","/v1/checkout/sessions",Collections.emptyMap(),null));
        assertEquals("card_declined",e.code);assertEquals("insufficient_funds",e.declineCode);assertEquals("req_failureTest",e.requestId);assertEquals(402,e.providerStatus);
        assertFalse(e.providerMessage.contains("4242"));assertFalse(e.providerMessage.contains("123"));assertFalse(e.providerMessage.contains("person@example.com"));assertFalse(e.getReason().contains("insufficient"));
        verify(failures).apiFailure(eq("POST"),eq("/v1/checkout/sessions"),anyMap(),same(e));server.verify();
    }
    @Test void connectionFailureIsRecordedWithoutLeakingNetworkException(){
        StripeClientImpl client=new StripeClientImpl(new StripeProperties(),new ObjectMapper());PaymentFailureService failures=mock(PaymentFailureService.class);ReflectionTestUtils.setField(client,"paymentFailures",failures);
        MockRestServiceServer server=MockRestServiceServer.bindTo((RestTemplate)ReflectionTestUtils.getField(client,"http")).build();
        server.expect(anything()).andRespond(request->{throw new java.net.SocketTimeoutException("private internal detail");});
        StripeFailureException e=assertThrows(StripeFailureException.class,()->client.request("GET","/v1/payment_intents/pi_test",Collections.emptyMap(),null));
        assertEquals("api_connection_error",e.code);assertFalse(e.providerMessage.contains("private"));verify(failures).apiFailure(anyString(),anyString(),anyMap(),same(e));
    }
    @Test void diagnosticWriteFailureDoesNotReplaceOriginalProviderError(){
        StripeClientImpl client=new StripeClientImpl(new StripeProperties(),new ObjectMapper());PaymentFailureService failures=mock(PaymentFailureService.class);ReflectionTestUtils.setField(client,"paymentFailures",failures);
        doThrow(new IllegalStateException("database unavailable")).when(failures).apiFailure(anyString(),anyString(),anyMap(),any());
        MockRestServiceServer server=MockRestServiceServer.bindTo((RestTemplate)ReflectionTestUtils.getField(client,"http")).build();
        server.expect(anything()).andRespond(withStatus(HttpStatus.TOO_MANY_REQUESTS).body("not JSON"));
        StripeFailureException e=assertThrows(StripeFailureException.class,()->client.request("GET","/v1/invoices/in_test",Collections.emptyMap(),null));assertEquals("rate_limit",e.code);
    }
}
