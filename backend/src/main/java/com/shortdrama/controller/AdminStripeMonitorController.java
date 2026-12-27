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
    public R account(HttpSession session, HttpServletResponse response, @RequestParam(defaultValue="") String profile) {
        authorize(session, response);
        return R.data(monitor.account(profile));
    }
}
