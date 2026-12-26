package com.shortdrama.controller;

import com.shortdrama.service.*;
import com.shortdrama.utils.R;
import javax.servlet.http.HttpSession;
import org.springframework.web.bind.annotation.*;

/** 独立管理员的支付管理：套餐上下架、短剧金币定价与订单查询。 */
@RestController
@RequestMapping("/api/admin/billing")
public class AdminBillingController {
    private final AdminAccessService access; private final BillingService billing;private final SiteBillingService sites;
    public AdminBillingController(AdminAccessService access,BillingService billing,SiteBillingService sites) { this.access=access;this.billing=billing;this.sites=sites; }
    @GetMapping("/sites") public R sites(HttpSession session) { access.requireAdmin(session);return R.data(sites.sites()); }
    @GetMapping("/products") public R products(HttpSession session,@RequestParam(defaultValue="novadramasshort.com") String site) { access.requireAdmin(session);return R.data(sites.products(site)); }
    /** 新增或更新套餐，已有订单快照不随后台调价变化。 */
    @PutMapping("/products/{id}") public R product(HttpSession session,@PathVariable String id,@RequestParam(defaultValue="novadramasshort.com") String site,@RequestBody BillingService.Product value) { access.requireAdmin(session);sites.save(site,id,value);return R.ok(); }
    @DeleteMapping("/products/{id}") public R deleteProduct(HttpSession session,@PathVariable String id,@RequestParam(defaultValue="novadramasshort.com") String site) { access.requireAdmin(session);sites.delete(site,id);return R.ok(); }
    @GetMapping("/orders") public R orders(HttpSession session,@RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="") String q,@RequestParam(defaultValue="20") int size) { access.requireAdmin(session);return R.data(billing.adminOrders(page,q,size)); }
    @GetMapping("/pricing/{id}") public R pricing(HttpSession session,@PathVariable int id) { access.requireAdmin(session);return R.data(billing.pricing(id)); }
    @PutMapping("/pricing/{id}") public R pricing(HttpSession session,@PathVariable int id,@RequestBody Pricing value) { access.requireAdmin(session);billing.savePricing(id,value.freeEpisodes,value.coinPrice);return R.ok(); }
    /** 单部短剧的免费集数和单集金币价格。 */
    public static class Pricing { public int freeEpisodes,coinPrice; }
}
