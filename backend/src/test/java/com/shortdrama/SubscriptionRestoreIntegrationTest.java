package com.shortdrama;

import com.shortdrama.service.*;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * 真实 MySQL + 桩 Stripe：只验证“撤销到期取消”这一条路径。
 * 期内取消（仍 active）→ 改回 cancel_at_period_end=false，不扣款；已终结的订阅不做任何改动。
 */
@SpringBootTest(properties={"app.job-recovery-enabled=false","app.google-client-id=","app.google-client-secret=",
    "app.billing.mode=stripe_test","app.stripe.secret-key=sk_test_123456789012345678901234567890",
    "app.stripe.publishable-key=pk_test_123456789012345678901234567890",
    "app.stripe.webhook-secret=whsec_123456789012345678901234567890",
    "app.stripe.restore.enabled=true","app.stripe.restore.dry-run=false"})
@Transactional
class SubscriptionRestoreIntegrationTest {
    @Autowired JdbcTemplate jdbc;@Autowired SubscriptionRestoreService restore;
    @MockBean StripeClient api;
    private String status;private boolean cancelAtPeriodEnd;private int updates;

    private static Map<String,Object> m(Object... a){Map<String,Object> r=new LinkedHashMap<>();for(int i=0;i<a.length;i+=2)r.put(a[i].toString(),a[i+1]);return r;}
    private String subject(){return "restore-it-"+UUID.randomUUID();}

    /** 只插入订阅行；恢复逻辑不需要订单与 checkout。 */
    private String subscriptionRow(String subject,String status,boolean cancelAtPeriodEnd){
        String sid="sub_"+UUID.randomUUID().toString().replace("-","").substring(0,20);
        jdbc.update("INSERT INTO nova_stripe_subscription(id,order_id,subject,customer_id,environment,status,cancel_at_period_end,updated_at) VALUES (?,?,?,?,?,?,?,?)",
            sid,UUID.randomUUID().toString().replace("-",""),subject,"cus_test","test",status,cancelAtPeriodEnd,LocalDateTime.now(ZoneOffset.UTC));
        return sid;
    }
    private Map<String,Object> stripeSubscription(){
        return m("id","sub_stub","livemode",false,"status",status,"cancel_at_period_end",cancelAtPeriodEnd,"customer","cus_test");
    }

    @BeforeEach void stubStripe(){
        status="active";cancelAtPeriodEnd=true;updates=0;
        when(api.request(anyString(),anyString(),anyMap(),nullable(String.class))).thenAnswer(call -> {
            String method=call.getArgument(0),path=call.getArgument(1);Map<String,String> form=call.getArgument(2);
            if("GET".equals(method)&&path.startsWith("/v1/subscriptions/sub_"))return stripeSubscription();
            if("POST".equals(method)&&path.startsWith("/v1/subscriptions/sub_")){
                updates++;
                assertEquals("false",form.get("cancel_at_period_end"));
                cancelAtPeriodEnd=false;
                return stripeSubscription();
            }
            throw new AssertionError(method+" "+path);
        });
    }

    @Test void uncancelsScheduledCancellationWithoutCharging() {
        String subject=subject(),sid=subscriptionRow(subject,"active",true);

        Map<String,Object> result=restore.restoreOne(sid,false);

        assertEquals("UNCANCEL",result.get("action"));assertTrue((Boolean)result.get("restored"));
        assertEquals(1,updates);
        // 只撤销标记：本地订阅回到正常续费，状态仍是 active
        Map<String,Object> row=jdbc.queryForMap("SELECT status,cancel_at_period_end FROM nova_stripe_subscription WHERE id=?",sid);
        assertEquals("active",row.get("status"));assertEquals(Boolean.FALSE,row.get("cancel_at_period_end"));
        // 留痕且幂等：再跑一次不再请求 Stripe
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_account_activity WHERE subject=? AND event_name='SUBSCRIPTION_RESTORED'",Integer.class,subject));
        assertEquals("SKIPPED",restore.restoreOne(sid,false).get("action"));
        assertEquals(1,updates);
        // 没有任何下单/发票动作
        verify(api,never()).request(eq("POST"),eq("/v1/subscriptions"),anyMap(),anyString());
        verify(api,never()).request(eq("POST"),eq("/v1/invoices"),anyMap(),anyString());
    }

    @Test void skipsTerminalSubscription() {
        String subject=subject(),sid=subscriptionRow(subject,"canceled",false);
        status="canceled";cancelAtPeriodEnd=false;

        Map<String,Object> result=restore.restoreOne(sid,false);

        assertEquals("SKIPPED",result.get("action"));assertEquals("already-canceled",result.get("reason"));
        assertEquals(0,updates);
    }

    @Test void skipsSubscriptionNotScheduledForCancellation() {
        String subject=subject(),sid=subscriptionRow(subject,"active",false);
        cancelAtPeriodEnd=false;

        Map<String,Object> result=restore.restoreOne(sid,false);

        assertEquals("SKIPPED",result.get("action"));assertEquals("not-scheduled-for-cancellation",result.get("reason"));
        assertEquals(0,updates);
    }

    @Test void dryRunReportsPlanWithoutCallingStripe() {
        String subject=subject(),sid=subscriptionRow(subject,"active",true);

        Map<String,Object> result=restore.restoreOne(sid,true);

        assertEquals("UNCANCEL",result.get("action"));assertFalse((Boolean)result.get("restored"));
        assertEquals(0,updates);
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_account_activity WHERE subject=? AND event_name='SUBSCRIPTION_RESTORED'",Integer.class,subject));
    }

    @Test void dailyPassPicksOnlyScheduledCancellations() {
        String scheduled=subscriptionRow(subject(),"active",true);
        String terminal=subscriptionRow(subject(),"canceled",false);

        assertTrue(restore.pending().contains(scheduled));
        assertFalse(restore.pending().contains(terminal));

        assertEquals(1,restore.restoreDue());
        assertFalse(restore.pending().contains(scheduled));
    }
}
