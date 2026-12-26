package com.shortdrama;

import com.shortdrama.service.BillingService;
import com.shortdrama.service.StripeClient;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Different wallets must not gap-lock each other's not-yet-created checkout rows. */
@SpringBootTest(properties={"app.job-recovery-enabled=false","app.google-client-id=","app.google-client-secret=","app.billing.mode=stripe_test",
    "app.stripe.secret-key=sk_test_123456789012345678901234567890","app.stripe.publishable-key=pk_test_123456789012345678901234567890","app.stripe.webhook-secret=whsec_123456789012345678901234567890"})
class StripeCheckoutConcurrencyIntegrationTest {
    @Autowired JdbcTemplate jdbc;
    @Autowired BillingService billing;
    @MockBean StripeClient api;
    private final List<String> orders=Arrays.asList("fffffffffffffffffffffffffffffff1","fffffffffffffffffffffffffffffff2");
    private final List<String> users=Arrays.asList("checkout-gap-test-1","checkout-gap-test-2");
    private final Map<String,Map<String,Object>> sessions=new ConcurrentHashMap<>();
    private ExecutorService pool;

    private static Map<String,Object> map(Object... values){
        Map<String,Object> result=new LinkedHashMap<>();
        for(int i=0;i<values.length;i+=2)result.put(values[i].toString(),values[i+1]);
        return result;
    }
    @BeforeEach void setup(){
        jdbc.update("UPDATE nova_stripe_settings SET enabled=TRUE WHERE id=1");
        for(int i=0;i<2;i++){
            jdbc.update("INSERT INTO nova_wallet(subject) VALUES (?)",users.get(i));
            jdbc.update("INSERT INTO nova_payment_order(id,subject,request_key,product_id,title,kind,price_minor,currency,coins,duration_hours,mode,created_at,expires_at) VALUES (?,?,?,'gap-test','Checkout concurrency','COINS',499,'USD',500,0,'stripe_test',UTC_TIMESTAMP(3),DATE_ADD(UTC_TIMESTAMP(3),INTERVAL 1 HOUR))",orders.get(i),users.get(i),UUID.randomUUID().toString());
            jdbc.update("INSERT INTO nova_stripe_customer(subject,environment,customer_id) VALUES (?,'test',?)",users.get(i),"cus_gap_test_"+i);
        }
        pool=Executors.newFixedThreadPool(2);
        CyclicBarrier bothCreated=new CyclicBarrier(2);
        when(api.request(anyString(),anyString(),anyMap(),nullable(String.class))).thenAnswer(call->{
            String path=call.getArgument(1);Map<String,String> form=call.getArgument(2);
            if(path.equals("/v1/checkout/sessions")){
                String oid=form.get("client_reference_id");
                Map<String,Object> session=map("id","cs_gap_"+oid,"livemode",false,"client_secret","secret_123456789012345678901234567890","status","open","customer",form.get("customer"),"expires_at",Instant.now().plusSeconds(3600).getEpochSecond());
                sessions.put("cs_gap_"+oid,session);
                bothCreated.await(10,TimeUnit.SECONDS);
                return session;
            }
            if(path.startsWith("/v1/checkout/sessions/"))return sessions.get(path.substring(path.lastIndexOf('/')+1));
            if(path.startsWith("/v1/customers/cus_gap_test_"))return map("email","");
            throw new AssertionError(path);
        });
    }
    @AfterEach void cleanup() throws Exception{
        if(pool!=null){pool.shutdownNow();pool.awaitTermination(15,TimeUnit.SECONDS);}
        for(int i=0;i<2;i++){
            jdbc.update("DELETE FROM nova_stripe_checkout WHERE order_id=?",orders.get(i));
            jdbc.update("DELETE FROM nova_stripe_order_account WHERE order_id=?",orders.get(i));
            jdbc.update("DELETE FROM nova_stripe_customer WHERE subject=?",users.get(i));
            jdbc.update("DELETE FROM nova_payment_order WHERE id=?",orders.get(i));
            jdbc.update("DELETE FROM nova_wallet WHERE subject=?",users.get(i));
        }
    }
    @Test void cancellationCanFinishWhileProviderIsSlowAndLateReplyCannotReopenOrder() throws Exception{
        CountDownLatch started=new CountDownLatch(1),resume=new CountDownLatch(1);
        String order=orders.get(0),user=users.get(0);
        doAnswer(call->{
            assertFalse(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());
            started.countDown();
            assertTrue(resume.await(10,TimeUnit.SECONDS));
            return map("id","cs_delayed","livemode",false,"customer","cus_gap_test_0","status","open",
                    "client_secret","test_session_secret_1234567890123456","expires_at",Instant.now().plusSeconds(3600).getEpochSecond());
        }).when(api).request(eq("POST"),eq("/v1/checkout/sessions"),anyMap(),anyString());
        Future<?> result=pool.submit(()->billing.checkout(user,order));
        try{
            assertTrue(started.await(5,TimeUnit.SECONDS));
            pool.submit(()->{
                billing.account(user);
                billing.cancel(user,order);
            }).get(4,TimeUnit.SECONDS);
        }finally{resume.countDown();}
        ExecutionException failed=assertThrows(ExecutionException.class,()->result.get(5,TimeUnit.SECONDS));
        assertTrue(failed.getCause() instanceof org.springframework.web.server.ResponseStatusException);
        assertEquals("CANCELLED",billing.order(user,order).get("status"));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_stripe_checkout WHERE order_id=?",Integer.class,order));
    }

    @Test void simultaneousBrowserClicksOnlyCreateOneProviderSession() throws Exception{
        String order=orders.get(0),user=users.get(0);
        CountDownLatch start=new CountDownLatch(1);
        doAnswer(call->{
            assertFalse(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());
            Map<String,Object> result=map("id","cs_reuse","livemode",false,"customer","cus_gap_test_0","status","open",
                    "client_secret","test_session_secret_1234567890123456","expires_at",Instant.now().plusSeconds(3600).getEpochSecond());
            sessions.put("cs_reuse",result);
            return result;
        }).when(api).request(eq("POST"),eq("/v1/checkout/sessions"),anyMap(),anyString());
        Callable<Map<String,Object>> click=()->{start.await();return billing.checkout(user,order);};
        Future<Map<String,Object>> a=pool.submit(click),b=pool.submit(click);
        start.countDown();
        assertEquals("stripe_elements",a.get(8,TimeUnit.SECONDS).get("action"));
        assertEquals("stripe_elements",b.get(8,TimeUnit.SECONDS).get("action"));
        verify(api,times(1)).request(eq("POST"),eq("/v1/checkout/sessions"),anyMap(),eq("nova-checkout-"+order));
    }

    @RepeatedTest(10) void differentUsersCreateCheckoutsInTheSameIndexGapWithoutDeadlock() throws Exception{
        List<Future<Map<String,Object>>> results=new ArrayList<>();
        for(int i=0;i<2;i++){
            final int index=i;
            results.add(pool.submit(()->billing.checkout(users.get(index),orders.get(index))));
        }
        for(Future<Map<String,Object>> result:results)assertEquals("stripe_elements",result.get(20,TimeUnit.SECONDS).get("action"));
        for(int i=0;i<2;i++){
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_stripe_checkout WHERE order_id=?",Integer.class,orders.get(i)));
            assertEquals("PENDING",jdbc.queryForObject("SELECT status FROM nova_payment_order WHERE id=?",String.class,orders.get(i)));
            assertEquals(0L,jdbc.queryForObject("SELECT coins FROM nova_wallet WHERE subject=?",Long.class,users.get(i)));
            assertEquals("stripe_elements",billing.checkout(users.get(i),orders.get(i)).get("action"));
        }
        verify(api,times(2)).request(eq("POST"),eq("/v1/checkout/sessions"),anyMap(),anyString());
    }
}
