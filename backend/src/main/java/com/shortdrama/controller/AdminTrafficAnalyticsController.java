package com.shortdrama.controller;

import com.shortdrama.service.AdminAccessService;
import com.shortdrama.service.RevenueAccess;
import com.shortdrama.service.TrafficAnalyticsService;
import com.shortdrama.service.TrafficAnalyticsService.Filter;
import com.shortdrama.utils.MarketingMetricAccess;
import com.shortdrama.utils.R;
import java.util.Map;
import javax.servlet.http.HttpSession;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/traffic/analytics")
public class AdminTrafficAnalyticsController {
    private final AdminAccessService access;
    private final TrafficAnalyticsService analytics;
    public AdminTrafficAnalyticsController(AdminAccessService access,TrafficAnalyticsService analytics) {this.access=access;this.analytics=analytics;}

    private RevenueAccess viewer(HttpSession session, String permission, Map<String,String> values) {
        access.requireAny(session,permission);
        RevenueAccess revenue=RevenueAccess.forAdmin(access.isAdmin(session));
        if(!revenue.allowsRenewals())MarketingMetricAccess.check(values);
        return revenue;
    }

    @GetMapping("/options") public R options(HttpSession s,@RequestParam Map<String,String> values) {
        return R.data(analytics.options(viewer(s,"traffic.view",values)));
    }
    @GetMapping("/report") public R report(HttpSession s,@RequestParam Map<String,String> values) {
        return R.data(analytics.report(new Filter(values,viewer(s,"traffic.view",values))));
    }
    @GetMapping("/groups") public R groups(HttpSession s,@RequestParam Map<String,String> values) {
        return R.data(analytics.groups(new Filter(values,viewer(s,"traffic.groups",values))));
    }
    @GetMapping("/details") public R details(HttpSession s,@RequestParam Map<String,String> values) {
        return R.data(analytics.details(new Filter(values,viewer(s,"traffic.details",values))));
    }
}
