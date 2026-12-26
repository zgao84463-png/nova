package com.shortdrama;

import com.shortdrama.service.*;
import com.shortdrama.service.impl.BillingServiceImpl;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.dao.DeadlockLoserDataAccessException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CheckoutDeadlockRetryTest {
    private BillingServiceImpl billing;
    private PaymentProvider provider;
    @BeforeEach void setup(){
        PaymentGateway gateway=mock(PaymentGateway.class);provider=mock(PaymentProvider.class);
        billing=spy(new BillingServiceImpl(null,null,null,null,gateway,null));
        Map<String,Object> order=new HashMap<>();order.put("id","same-order");order.put("status","PENDING");
        doReturn(order).when(billing).order("user","same-order");
        when(gateway.forOrder(anyMap())).thenReturn(provider);
    }
    @Test void onlyCommittedPaymentOverridesExhaustedDeadlocks() {
        com.shortdrama.service.BillingService service=mock(com.shortdrama.service.BillingService.class);
        com.shortdrama.service.AccountIdentityService auth=mock(com.shortdrama.service.AccountIdentityService.class);
        when(auth.purchaseSubject()).thenReturn("user");
        com.shortdrama.controller.BillingController endpoint=new com.shortdrama.controller.BillingController(service,auth,null);
        Map<String,Object> pending=new HashMap<>();pending.put("status","PENDING");pending.put("mode","stripe_live");
        Map<String,Object> paid=new HashMap<>(pending);paid.put("status","PAID");
        when(service.order("user","order")).thenReturn(pending,paid,pending);
        when(service.pay("user","order")).thenThrow(new DeadlockLoserDataAccessException("test",null));
        assertSame(paid,endpoint.capture("order").get("data"));
        verify(service,times(3)).pay("user","order");
        assertThrows(DeadlockLoserDataAccessException.class,()->endpoint.capture("order"));
        verify(service,times(6)).pay("user","order");
    }
    @Test void otherProvidersAreNeverRecaptured() {
        com.shortdrama.service.BillingService service=mock(com.shortdrama.service.BillingService.class);
        com.shortdrama.service.AccountIdentityService auth=mock(com.shortdrama.service.AccountIdentityService.class);
        when(auth.purchaseSubject()).thenReturn("user");
        when(service.order("user","order")).thenReturn(Collections.singletonMap("mode","other"));
        when(service.pay("user","order")).thenThrow(new DeadlockLoserDataAccessException("test",null));
        com.shortdrama.controller.BillingController endpoint=new com.shortdrama.controller.BillingController(service,auth,null);
        assertThrows(DeadlockLoserDataAccessException.class,()->endpoint.capture("order"));
        verify(service).pay("user","order");
    }
    @Test void retriesRolledBackDeadlockWithTheSameOrder(){
        Map<String,Object> response=Collections.singletonMap("action","stripe_elements");
        when(provider.checkout(anyMap())).thenThrow(new DeadlockLoserDataAccessException("test",null)).thenReturn(response);
        assertSame(response,billing.checkout("user","same-order"));
        verify(provider,times(2)).checkout(argThat(order->"same-order".equals(order.get("id"))));
    }
    @Test void stopsAfterThreeDeadlocks(){
        when(provider.checkout(anyMap())).thenThrow(new DeadlockLoserDataAccessException("test",null));
        assertThrows(DeadlockLoserDataAccessException.class,()->billing.checkout("user","same-order"));
        verify(provider,times(3)).checkout(anyMap());
    }
    @Test void doesNotRetryBankOrStripeErrors(){
        StripeFailureException declined=new StripeFailureException("Declined","card_declined","insufficient_funds","card_error","Declined","req_test",402);
        when(provider.checkout(anyMap())).thenThrow(declined);
        assertSame(declined,assertThrows(StripeFailureException.class,()->billing.checkout("user","same-order")));
        verify(provider).checkout(anyMap());
    }
    @Test void doesNotRetryWithinAnExistingTransaction(){
        when(provider.checkout(anyMap())).thenThrow(new DeadlockLoserDataAccessException("test",null));
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try{assertThrows(DeadlockLoserDataAccessException.class,()->billing.checkout("user","same-order"));}
        finally{TransactionSynchronizationManager.setActualTransactionActive(false);}
        verify(provider).checkout(anyMap());
    }
    @Test void interruptStopsRetryAndPreservesInterruptFlag(){
        when(provider.checkout(anyMap())).thenThrow(new DeadlockLoserDataAccessException("test",null));
        Thread.currentThread().interrupt();
        try{
            assertThrows(DeadlockLoserDataAccessException.class,()->billing.checkout("user","same-order"));
            assertTrue(Thread.currentThread().isInterrupted());verify(provider).checkout(anyMap());
        }finally{Thread.interrupted();}
    }
}
