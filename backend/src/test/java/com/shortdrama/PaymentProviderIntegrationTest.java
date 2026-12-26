package com.shortdrama;

import com.shortdrama.service.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** 支付通道替换边界测试：伪造金额、未成功捕获均不发权益，不调用外部支付或广告平台。 */
@SpringBootTest(properties={"app.job-recovery-enabled=false","app.google-client-id=","app.google-client-secret=","app.traffic.queue-enabled=false","app.billing.mode=mock","app.billing.mock-conversions-enabled=false"})
@AutoConfigureMockMvc
@Transactional
class PaymentProviderIntegrationTest {
    @Autowired BillingService billing;@Autowired JdbcTemplate jdbc;
    @Autowired com.shortdrama.config.BillingProperties settings;
    @SpyBean MockPaymentProvider provider;
    // Other integration fixtures archive the demo plan. Re-enable it only in this rollback transaction.
    @BeforeEach void enableFixture() {
        jdbc.update("UPDATE nova_billing_product SET enabled=TRUE,deleted=FALSE WHERE id='coins-500'");
    }
    @AfterEach void clear(){reset(provider);}
    @Test void mismatchedCaptureCannotSettleOrGrantCoins(){
        String user="provider-test-"+UUID.randomUUID(),order=billing.createOrder(user,"coins-500",UUID.randomUUID().toString()).get("id").toString();
        doReturn(new PaymentProvider.Receipt(order,"test-wrong-amount",1,"USD","mock")).when(provider).capture(anyMap());
        assertThrows(ResponseStatusException.class,()->billing.pay(user,order));
        assertEquals("PENDING",billing.order(user,order).get("status"));assertEquals(0L,((Number)billing.account(user).get("coins")).longValue());
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_coin_ledger WHERE subject=?",Integer.class,user));
    }
    @Test void failedProviderLeavesOrderUnpaidAndSuccessCanRetryOnce(){
        String user="provider-test-"+UUID.randomUUID(),order=billing.createOrder(user,"coins-500",UUID.randomUUID().toString()).get("id").toString();
        doThrow(new IllegalStateException("capture unavailable")).when(provider).capture(anyMap());
        assertThrows(IllegalStateException.class,()->billing.pay(user,order));assertEquals("PENDING",billing.order(user,order).get("status"));
        reset(provider);assertEquals("capture",billing.checkout(user,order).get("action"));billing.pay(user,order);billing.pay(user,order);
        assertEquals(500L,((Number)billing.account(user).get("coins")).longValue());verify(provider,times(1)).capture(anyMap());
    }
    @Test void replacingProviderKeepsOrderSettlementAndEntitlements(){
        settings.setMode("paypal");
        try {
            String user="provider-replacement-"+UUID.randomUUID(),id=billing.createOrder(user,"coins-500",UUID.randomUUID().toString()).get("id").toString();
            assertEquals("paypal",billing.products().get("mode"));assertEquals("paypal",billing.order(user,id).get("mode"));
            assertEquals("redirect",billing.checkout(user,id).get("action"));
            assertThrows(ResponseStatusException.class,()->billing.mockPay(user,id));
            billing.pay(user,id);billing.pay(user,id);assertEquals(500L,((Number)billing.account(user).get("coins")).longValue());
            assertTrue(billing.order(user,id).get("provider_ref").toString().startsWith("replacement:"));
        } finally {settings.setMode("mock");}
    }
    /** 测试专用替代通道，只验证接口契约；不会创建真实 PayPal 请求。 */
    @TestConfiguration static class Replacement {
        @Bean PaymentProvider replacementProvider(){return new PaymentProvider(){
            public String mode(){return "paypal";}
            public Map<String,Object> checkout(Map<String,Object> order){Map<String,Object> result=new HashMap<>();result.put("action","redirect");result.put("checkoutUrl","https://example.test/approve");return result;}
            public Receipt capture(Map<String,Object> order){return new Receipt(order.get("id").toString(),"replacement:"+order.get("id"),((Number)order.get("price_minor")).intValue(),order.get("currency").toString(),mode());}
        };}
    }
}
