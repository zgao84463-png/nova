package com.shortdrama.controller;

import com.shortdrama.service.AdminAccessService;
import com.shortdrama.service.TrafficAnalyticsService;
import com.shortdrama.utils.R;
import java.util.Map;
import javax.servlet.http.HttpSession;
import org.springframework.web.bind.annotation.*;

/** 投流详细分析与分页查询入口；所有查询必须使用独立管理员会话。 */
@RestController
@RequestMapping("/api/admin/traffic/analytics")
public class AdminTrafficAnalyticsController {
    private final AdminAccessService access;
    private final TrafficAnalyticsService analytics;
    public AdminTrafficAnalyticsController(AdminAccessService access,TrafficAnalyticsService analytics) {this.access=access;this.analytics=analytics;}
    @GetMapping("/options") public R options(HttpSession s) {access.requireAny(s,"traffic.view");return R.data(analytics.options());}
    @GetMapping("/report") public R report(HttpSession s,@RequestParam Map<String,String> values) {access.requireAny(s,"traffic.view");return R.data(analytics.report(values));}
    @GetMapping("/groups") public R groups(HttpSession s,@RequestParam Map<String,String> values) {access.requireAny(s,"traffic.groups");return R.data(analytics.groups(values));}
    @GetMapping("/details") public R details(HttpSession s,@RequestParam Map<String,String> values) {access.requireAny(s,"traffic.details");return R.data(analytics.details(values));}
}
