package com.shortdrama.controller;

import com.shortdrama.service.AdminAccessService;
import com.shortdrama.service.AdminOrderService;
import com.shortdrama.service.CheckoutMetrics;
import com.shortdrama.service.RevenueAccess;
import com.shortdrama.utils.R;
import java.util.Map;
import javax.servlet.http.HttpSession;
import org.springframework.web.bind.annotation.*;

/** 只读订单管理与统计。 */
@RestController
@RequestMapping("/api/admin/orders")
public class AdminOrderController {
    private final AdminAccessService access;private final AdminOrderService orders;
    private final CheckoutMetrics metrics;
    public AdminOrderController(AdminAccessService access,AdminOrderService orders,CheckoutMetrics metrics){
        this.access=access;this.orders=orders;this.metrics=metrics;
    }
    @GetMapping("/checkout-timings") public R timings(HttpSession session,@RequestParam(defaultValue="false") boolean test){
        access.requireAny(session,"orders.view");
        return R.data(metrics.report(test));
    }
    private RevenueAccess orderAccess(HttpSession session) {
        access.requireAny(session,"orders.view");
        return RevenueAccess.forAdmin(access.isAdmin(session));
    }
    @GetMapping public R list(HttpSession session,@RequestParam Map<String,String> filters){return R.data(orders.orders(filters,orderAccess(session)));}
    @GetMapping("/report") public R report(HttpSession session,@RequestParam Map<String,String> filters){return R.data(orders.report(filters,orderAccess(session)));}
    @GetMapping("/options") public R options(HttpSession session){return R.data(orders.options(orderAccess(session)));}
}
