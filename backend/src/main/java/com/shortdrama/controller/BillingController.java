package com.shortdrama.controller;

import com.shortdrama.service.*;
import com.shortdrama.utils.R;
import com.shortdrama.utils.BillingSites;
import com.shortdrama.utils.PaymentDeadlockRetry;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import com.shortdrama.utils.MetaBotTraffic;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/** 网站支付接口，用户只能查询和结算自己的订单，写接口继续要求 CSRF。 */
@RestController
@RequestMapping("/api/billing")
@org.springframework.transaction.annotation.Transactional
public class BillingController {
    private final BillingService billing; private final AccountIdentityService identity;
    private final TrafficService traffic;
    public BillingController(BillingService billing,AccountIdentityService identity,TrafficService traffic) { this.billing=billing;this.identity=identity;this.traffic=traffic; }
    /** 套餐可公开浏览。 */
    @GetMapping("/products") public R products(javax.servlet.http.HttpServletResponse response) {
        response.setHeader("Cache-Control","private, no-store");
        return R.data(billing.products(identity.existingSubject()));
    }
    /** 每次财务请求检查当前账户状态，不接受客户端指定账户。 */
    private String subject() {
        return identity.checkoutSubject();
    }
    @PostMapping("/guest-checkout") public R guestCheckout() {
        if (!BillingSites.guestCheckoutEnabled()) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"Sign in to purchase.");
        if (MetaBotTraffic.currentRequestExcluded()) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        String subject=identity.subject();
        if (identity.authenticated()) return R.data(Collections.emptyMap());
        if (!identity.checkoutGuest(subject)) {
            identity.activity(subject,"REGISTER",AccountIdentityService.GUEST_CHECKOUT_REGISTRATION);
            traffic.bindUser(subject,true,AccountIdentityService.GUEST_CHECKOUT_REGISTRATION);
        }
        return R.data(Collections.singletonMap("subject",subject));
    }
    @GetMapping("/account") public R account() { return R.data(billing.account(subject())); }
    @GetMapping("/history") public R history() { return R.data(billing.history(subject())); }
    /** 套餐价格、币量和时间由服务器读取，不信任前端传入金额。 */
    @Transactional(isolation=org.springframework.transaction.annotation.Isolation.READ_COMMITTED)
    @PostMapping("/orders") public R create(@RequestBody OrderRequest value) { return R.data(billing.createOrder(identity.purchaseSubject(),value.productId,value.requestKey)); }
    @GetMapping("/orders/{id}") public R order(@PathVariable String id) { return R.data(billing.order(subject(),id)); }
    /** 明确的模拟支付接口，真实模式下拒绝调用；重复提交不重复增加金币和时长。 */
    @PostMapping("/orders/{id}/mock-pay") public R pay(@PathVariable String id) { return R.data(billing.mockPay(identity.purchaseSubject(),id)); }
    /** 通道无关的结账与捕获接口，后续替换 PayPal 不再改动前端订单路径。 */
    // Checkout must start the provider's own READ_COMMITTED transaction. Keeping the
    // controller's default transaction here would make the provider join REPEATABLE_READ
    // and would also disable BillingServiceImpl's fresh-transaction deadlock retry.
    @org.springframework.transaction.annotation.Transactional(propagation=org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED)
    @PostMapping("/orders/{id}/checkout") public R checkout(@PathVariable String id) { return R.data(billing.checkout(identity.purchaseSubject(),id)); }
    // Finish identity work before acquiring financial locks. Stripe pay only reconciles an
    // existing checkout. Never repeat a capture for a different payment provider.
    @Transactional(propagation=Propagation.NOT_SUPPORTED)
    @PostMapping("/orders/{id}/pay") public R capture(@PathVariable String id) {
        String owner=identity.purchaseSubject();
        Map<String,Object> current=billing.order(owner,id);
        if(!String.valueOf(current.get("mode")).startsWith("stripe")) return R.data(billing.pay(owner,id));
        if("PAID".equals(current.get("status"))) return R.data(current);
        try {
            return R.data(PaymentDeadlockRetry.run(()->billing.pay(owner,id)));
        } catch(org.springframework.dao.DeadlockLoserDataAccessException conflict) {
            // A concurrent signed webhook may have committed while our transaction rolled back.
            Map<String,Object> latest=billing.order(owner,id);
            if("PAID".equals(latest.get("status"))) return R.data(latest);
            throw conflict;
        }
    }
    @PostMapping("/orders/{id}/cancel") public R cancel(@PathVariable String id) { billing.cancel(subject(),id);return R.ok(); }
    /** 付费单集需用户主动确认，切换集数和自动播放不会自动扣币。 */
    @PostMapping("/dramas/{id}/episodes/{episode}/unlock") public R unlock(@PathVariable int id,@PathVariable int episode) { return R.data(billing.unlock(subject(),id,episode)); }
    /** 报价使用服务端当前定价与用户权益，免费和已购集不计费。 */
    @PostMapping("/dramas/{id}/episodes/batch-quote") public R batchQuote(@PathVariable int id,@RequestBody BatchRequest value) { return R.data(billing.batchQuote(subject(),id,value.episodes)); }
    /** 明确确认后整批扣币；金额字段只是报价校验条件，不能改写服务器计算的价格。 */
    @PostMapping("/dramas/{id}/episodes/batch-unlock") public R batchUnlock(@PathVariable int id,@RequestBody BatchRequest value) { return R.data(billing.unlockBatch(subject(),id,value.episodes,value.expectedCost,value.expectedCoinPrice)); }
    /** 批量请求只包含集数及确认的报价，不接受客户端用户身份。 */
    public static class BatchRequest { public List<Integer> episodes; public Long expectedCost; public Integer expectedCoinPrice; }
    /** 创建订单的最小请求体，不含金额和用户 ID。 */
    public static class OrderRequest { public String productId,requestKey; }
}
