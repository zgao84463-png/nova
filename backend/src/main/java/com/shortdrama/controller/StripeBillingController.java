package com.shortdrama.controller;
import com.shortdrama.service.*;
import com.shortdrama.utils.R;
import javax.servlet.http.HttpSession;
import org.springframework.web.bind.annotation.*;

/** Only the raw-body Stripe notification bypasses CSRF; user/admin mutations retain CSRF and ownership checks. */
@RestController
public class StripeBillingController {
    private final StripeBillingService stripe;private final AccountIdentityService identity;private final AdminAccessService admin;private final SiteWebhookService webhooks;
    public StripeBillingController(StripeBillingService stripe,AccountIdentityService identity,AdminAccessService admin,SiteWebhookService webhooks){this.stripe=stripe;this.identity=identity;this.admin=admin;this.webhooks=webhooks;}
    private String subject(){return identity.checkoutSubject();}
    @PostMapping("/api/billing/stripe/webhook") public R webhook(@RequestBody byte[] payload,@RequestHeader(value="Stripe-Signature",required=false) String signature){webhooks.receive(payload,signature);return R.ok();}
    @GetMapping("/api/billing/subscriptions") @org.springframework.transaction.annotation.Transactional
    public R mine(@RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="20") int size){return R.data(stripe.subscriptions(subject(),page,size,"",""));}
    // 用户端不再提供取消自动续费入口；订阅取消只保留管理员路径（下方 /api/admin/...）。
    @GetMapping("/api/admin/billing/stripe") public R settings(HttpSession session){admin.requireAdmin(session);return R.data(stripe.settings());}
    @PutMapping("/api/admin/billing/stripe") public R settings(HttpSession session,@RequestBody Settings value){admin.requireAdmin(session);stripe.saveSettings(value.defaultType,value.enabled);return R.ok();}
    @GetMapping("/api/admin/billing/subscriptions") public R all(HttpSession session,@RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="20") int size,@RequestParam(defaultValue="") String q,@RequestParam(defaultValue="") String status){admin.requireAdmin(session);return R.data(stripe.subscriptions(null,page,size,q,status));}
    @PostMapping("/api/admin/billing/subscriptions/{id}/cancel") public R cancel(HttpSession session,@PathVariable String id){admin.requireAdmin(session);stripe.cancelSubscription(null,id);return R.ok();}
    public static class Settings {public String defaultType;public boolean enabled;}
}
