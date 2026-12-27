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
    /** 旧页面没有编辑意图时只允许新增，避免重号覆盖。 */
    @PutMapping("/products/{id}") public R product(HttpSession session,@PathVariable String id,@RequestParam(defaultValue="novadramasshort.com") String site,@RequestParam(defaultValue="false") boolean edit,@RequestBody BillingService.Product value) {
        access.requireAdmin(session);
        if(edit) sites.edit(site,id,value); else sites.create(site,id,value);
        return R.ok();
    }
    @PutMapping("/products/{id}/enabled")
    public R availability(HttpSession session,@PathVariable String id,@RequestParam(defaultValue="novadramasshort.com") String site,@RequestBody Availability value) {
        access.requireAdmin(session);
        if(value.enabled==null)throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.BAD_REQUEST,"请选择上架或下架");
        sites.setEnabled(site,id,value.enabled);
        return R.ok();
    }
    public static class Availability { public Boolean enabled; }
    @DeleteMapping("/products/{id}") public R deleteProduct(HttpSession session,@PathVariable String id,@RequestParam(defaultValue="novadramasshort.com") String site) { access.requireAdmin(session);sites.delete(site,id);return R.ok(); }
    @GetMapping("/orders") public R orders(HttpSession session,@RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="") String q,@RequestParam(defaultValue="20") int size) { access.requireAdmin(session);return R.data(billing.adminOrders(page,q,size)); }
    @GetMapping("/pricing/{id}") public R pricing(HttpSession session,@PathVariable int id) { access.requireAdmin(session);java.util.Map<String,Object> rule=billing.pricing(id);rule.put("dramaId",id);return R.data(rule); }
    @PutMapping("/pricing/{id}") public R pricing(HttpSession session,@PathVariable int id,@RequestBody Pricing value) { access.requireAdmin(session);if(value.dramaId==null || value.dramaId!=id || value.freeEpisodes==null || value.coinPrice==null)
            throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.CONFLICT,"请重新读取本剧定价后再保存");
        billing.savePricing(id,value.freeEpisodes,value.coinPrice);return R.ok(); }
    /** 单部短剧的免费集数和单集金币价格。 */
    public static class Pricing { public Integer dramaId,freeEpisodes,coinPrice; }
}
