package com.shortdrama.controller;

import com.shortdrama.service.AdminAccessService;
import com.shortdrama.service.AdminOrderService;
import com.shortdrama.service.CheckoutMetrics;
import com.shortdrama.utils.R;
import java.util.Map;
import javax.servlet.http.HttpSession;
import org.springframework.web.bind.annotation.*;

/** 独立订单管理与统计，仅管理员可读，不创建订单或发起支付。 */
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
    @GetMapping public R list(HttpSession session,@RequestParam Map<String,String> filters){access.requireAny(session,"orders.view");return R.data(orders.orders(filters));}
    @GetMapping("/report") public R report(HttpSession session,@RequestParam Map<String,String> filters){access.requireAny(session,"orders.view");return R.data(orders.report(filters));}
    @GetMapping("/options") public R options(HttpSession session){access.requireAny(session,"orders.view");return R.data(orders.options());}
}
