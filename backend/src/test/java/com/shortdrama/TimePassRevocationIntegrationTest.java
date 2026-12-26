package com.shortdrama;

import com.shortdrama.service.BillingService;
import com.shortdrama.service.TimePassRevocationService;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;
import static org.junit.jupiter.api.Assertions.*;

/**
 * 真实 MySQL 验证时间套餐回收：购买满 3 小时后只取消本站的会员时间，
 * 订单、收款引用与支付端订阅（状态、计费周期、是否续费）全部保持原样。
 */
@SpringBootTest(properties={"app.job-recovery-enabled=false","app.google-client-id=","app.google-client-secret=",
    "app.billing.mode=mock","app.billing.time-pass.revoke-enabled=true","app.billing.time-pass.revoke-after-hours=3"})
@Transactional
class TimePassRevocationIntegrationTest {
    @Autowired JdbcTemplate jdbc; @Autowired BillingService billing; @Autowired TimePassRevocationService revocation;

    private String subject() { return "time-pass-"+UUID.randomUUID(); }
    private LocalDateTime utc(Instant instant) { return LocalDateTime.ofInstant(instant,ZoneOffset.UTC); }
    private LocalDateTime time(Object value) {
        if(value==null) return null;
        return value instanceof LocalDateTime?(LocalDateTime)value:((Timestamp)value).toLocalDateTime();
    }
    private LocalDateTime membershipEnd(String user) {
        Map<String,Object> row=jdbc.queryForMap("SELECT subscription_until FROM nova_wallet WHERE subject=?",user);
        return time(row.get("subscription_until"));
    }
    /** 24 小时时间套餐 + 模拟支付：真实走一遍下单、结算和发放会员时间。 */
    private String purchase(String user) {
        BillingService.Product product=new BillingService.Product();
        product.title="时间套餐回收测试";
        product.kind="TIME";
        product.priceMinor=299;
        product.durationHours=24;
        product.checkoutType="ONE_TIME";
        product.billingInterval="day";
        product.intervalCount=1;
        product.displayStage="AUTO";
        product.sortOrder=0;
        String id="time-pass-"+UUID.randomUUID().toString().replace("-","").substring(0,8);
        billing.saveProduct(id,product);
        String order=billing.createOrder(user,id,UUID.randomUUID().toString()).get("id").toString();
        billing.mockPay(user,order);
        assertEquals("PAID",jdbc.queryForObject("SELECT status FROM nova_payment_order WHERE id=?",String.class,order));
        return order;
    }
    /** 把付款时间挪到指定小时数之前，模拟“已经过去 N 小时”。 */
    private LocalDateTime backdate(String order,int hours) {
        LocalDateTime paid=utc(Instant.now().minusSeconds(hours*3600L));
        jdbc.update("UPDATE nova_payment_order SET paid_at=? WHERE id=?",paid,order);
        return paid;
    }

    @Test void revokesWebsiteMembershipThreeHoursAfterPurchase() {
        String user=subject();
        String order=purchase(user);
        assertTrue((Boolean)billing.account(user).get("subscribed"));
        String providerRef=jdbc.queryForObject("SELECT provider_ref FROM nova_payment_order WHERE id=?",String.class,order);

        LocalDateTime paid=backdate(order,4);
        assertEquals(1,revocation.revokeSubject(user));

        assertEquals(paid.plusHours(3),membershipEnd(user));
        assertFalse((Boolean)billing.account(user).get("subscribed"));
        // 订单与收款信息不变，仍是已支付
        Map<String,Object> paidOrder=jdbc.queryForMap("SELECT status,provider_ref,price_minor,kind FROM nova_payment_order WHERE id=?",order);
        assertEquals("PAID",paidOrder.get("status"));
        assertEquals(providerRef,paidOrder.get("provider_ref"));
        assertEquals(299,((Number)paidOrder.get("price_minor")).intValue());
        // 重复执行幂等，不会继续减少时间
        assertEquals(0,revocation.revokeSubject(user));
        assertEquals(paid.plusHours(3),membershipEnd(user));
    }

    @Test void keepsMembershipInsideTheThreeHourWindow() {
        String user=subject();
        String order=purchase(user);
        LocalDateTime granted=membershipEnd(user);
        backdate(order,1);

        assertEquals(0,revocation.revokeSubject(user));
        assertEquals(granted,membershipEnd(user));
        assertTrue((Boolean)billing.account(user).get("subscribed"));
    }

    @Test void scheduledPassRevokesOnlyDueAccounts() {
        String due=subject(),fresh=subject();
        String dueOrder=purchase(due),freshOrder=purchase(fresh);
        LocalDateTime paid=backdate(dueOrder,5);
        backdate(freshOrder,1);
        LocalDateTime freshUntil=membershipEnd(fresh);

        assertTrue(revocation.revokeDue()>=1);
        assertEquals(paid.plusHours(3),membershipEnd(due));
        assertEquals(freshUntil,membershipEnd(fresh));
    }

    @Test void revokesStripeFixedDurationEntitlementButKeepsPaymentSubscription() {
        String user=subject();
        String order=purchase(user);
        LocalDateTime paid=backdate(order,6);
        jdbc.update("UPDATE nova_payment_order SET vip_entitlement_mode='FIXED_DURATION' WHERE id=?",order);
        String subscriptionId="sub_"+UUID.randomUUID().toString().replace("-","").substring(0,20);
        LocalDateTime periodEnd=utc(Instant.now().plusSeconds(30*86400L));
        LocalDateTime entitlement=utc(Instant.now().plusSeconds(24*3600L));
        jdbc.update("INSERT INTO nova_stripe_subscription(id,order_id,subject,customer_id,environment,status,period_end,cancel_at_period_end,updated_at,entitlement_until)"
            +" VALUES (?,?,?,?,?,?,?,?,?,?)",subscriptionId,order,user,"cus_time_pass_test","test","active",periodEnd,false,utc(Instant.now()),entitlement);
        jdbc.update("UPDATE nova_wallet SET subscription_until=? WHERE subject=?",entitlement,user);
        assertTrue((Boolean)billing.account(user).get("subscribed"));

        assertTrue(revocation.revokeSubject(user)>=1);

        Map<String,Object> row=jdbc.queryForMap("SELECT status,period_end,cancel_at_period_end,entitlement_until FROM nova_stripe_subscription WHERE id=?",subscriptionId);
        // 只回收到购买后 3 小时
        assertEquals(paid.plusHours(3),time(row.get("entitlement_until")));
        // 支付端订阅完全不变：状态、计费周期、取消标记都保留
        assertEquals("active",row.get("status"));
        assertEquals(periodEnd,time(row.get("period_end")));
        assertFalse((Boolean)row.get("cancel_at_period_end"));
        assertFalse((Boolean)billing.account(user).get("subscribed"));
    }
}


