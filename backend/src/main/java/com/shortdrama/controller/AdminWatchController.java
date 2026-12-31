package com.shortdrama.controller;

import com.shortdrama.service.AdminAccessService;
import com.shortdrama.service.WatchAnalyticsService;
import com.shortdrama.service.OperatorService;
import com.shortdrama.utils.R;
import java.util.Map;
import javax.servlet.http.HttpSession;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/watch")
public class AdminWatchController {
    private final AdminAccessService access;
    private final WatchAnalyticsService analytics;
    private final OperatorService operators;
    public AdminWatchController(AdminAccessService access, WatchAnalyticsService analytics, OperatorService operators) { this.access = access; this.analytics = analytics; this.operators = operators; }
    /** 管理员及有效投手均可查看全站报表；不按投手或推广链接缩小范围。 */
    private void requireViewer(HttpSession session, String key) {
        if(session.getAttribute(com.shortdrama.service.StaffAccessService.ID)!=null) access.requireAny(session,key);
        else if (!access.isAdmin(session)) operators.requireOperator(session);
    }
    @GetMapping("/report") public R report(HttpSession session, @RequestParam Map<String,String> filters) { requireViewer(session,"watch.view"); return R.data(analytics.report(filters)); }
    @GetMapping("/groups") public R groups(HttpSession session, @RequestParam Map<String,String> filters) { requireViewer(session,"watch.view"); return R.data(analytics.groups(filters)); }
    @GetMapping("/sessions") public R sessions(HttpSession session, @RequestParam Map<String,String> filters) { requireViewer(session,"watch.details"); return R.data(analytics.sessions(filters)); }
}
