package com.shortdrama.controller;

import com.shortdrama.config.DemoDataSourceContext;
import com.shortdrama.service.AdminAccessService;
import com.shortdrama.service.StripeMonitorService;
import com.shortdrama.utils.R;
import javax.servlet.http.HttpServletResponse;
import javax.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/admin/stripe-monitor")
public class AdminStripeMonitorController {
    private final AdminAccessService admin;
    private final StripeMonitorService monitor;

    public AdminStripeMonitorController(AdminAccessService admin, StripeMonitorService monitor) {
        this.admin = admin;
        this.monitor = monitor;
    }

    private void authorize(HttpSession session, HttpServletResponse response) {
        response.setHeader("Cache-Control", "private, no-store");
        admin.requireAdmin(session);
        if (DemoDataSourceContext.isDemo())
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "演示后台不可访问 Stripe 监控");
    }

    @GetMapping("/site")
    public R site(HttpSession session, HttpServletResponse response,
                  @RequestParam(defaultValue="") String from, @RequestParam(defaultValue="") String to,
                  @RequestParam(defaultValue="USD") String currency) {
        authorize(session, response);
        return R.data(monitor.site(from, to, currency));
    }

    @GetMapping("/account")
    public R account(HttpSession session, HttpServletResponse response, @RequestParam(defaultValue="") String profile,
                     @RequestParam(defaultValue="false") boolean preview) {
        authorize(session, response);
        return R.data(monitor.account(profile, preview));
    }

    @GetMapping("/orders/{id}")
    public R order(HttpSession session, HttpServletResponse response, @PathVariable String id,
                   @RequestParam(required=false) Long failure) {
        authorize(session, response);
        return R.data(monitor.order(id, failure));
    }

    @GetMapping("/initial")
    public R initial(HttpSession session, HttpServletResponse response, @RequestParam String from,
                     @RequestParam String to, @RequestParam String currency,
                     @RequestParam(defaultValue="false") boolean stripeOnly,
                     @RequestParam(defaultValue="1") int page, @RequestParam(defaultValue="20") int size) {
        authorize(session, response);
        return R.data(monitor.initial(from, to, currency, stripeOnly, page, size));
    }

    @GetMapping("/records")
    public R records(HttpSession session, HttpServletResponse response, @RequestParam String from,
                     @RequestParam String to, @RequestParam String currency, @RequestParam String stage,
                     @RequestParam(defaultValue="events") String view,
                     @RequestParam(defaultValue="all") String settlement,
                     @RequestParam(defaultValue="false") boolean stripeOnly,
                     @RequestParam(defaultValue="1") int page, @RequestParam(defaultValue="20") int size) {
        authorize(session, response);
        return R.data(monitor.records(from,to,currency,stage,view,settlement,stripeOnly,page,size));
    }

    @GetMapping("/records/{ref}")
    public R record(HttpSession session, HttpServletResponse response, @PathVariable String ref, @RequestParam String profile) {
        authorize(session, response);
        return R.data(monitor.record(profile,ref));
    }
}
