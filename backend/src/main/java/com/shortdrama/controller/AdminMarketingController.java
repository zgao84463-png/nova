package com.shortdrama.controller;

import com.shortdrama.service.*;
import com.shortdrama.utils.*;
import java.util.*;
import javax.servlet.http.HttpSession;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController @RequestMapping("/api/admin/marketing")
public class AdminMarketingController {
    private final AdminAccessService access;
    private final OperatorService operators;
    private final MarketingAnalyticsService analytics;
    private final MarketingSpendEntryService entry;
    public AdminMarketingController(AdminAccessService access,OperatorService operators,MarketingAnalyticsService analytics,MarketingSpendEntryService entry){this.access=access;this.operators=operators;this.analytics=analytics;this.entry=entry;}
    @GetMapping("/spend-entry") public R entry(@RequestParam Map<String,String> q,HttpSession s){return R.data(entry.entry(q,scope(s,q)));}
    @DeleteMapping("/spend-entry") public R hideAccount(@RequestParam Map<String,String> q,HttpSession s){
        entry.hideAccount(q,scope(s,Collections.emptyMap()));
        return R.ok();
    }
    @PostMapping("/spend-batch") public R batch(@RequestBody Map<String,Object> v,HttpSession s){return R.data(entry.save(v,scope(s,Collections.emptyMap())));}
    private Long scope(HttpSession session,Map<String,String> query){
        if(access.isAdmin(session))return null;
        long owner=operators.requireOperator(session);MarketingMetricAccess.check(query);return owner;
    }
    @GetMapping("/options") public R options(HttpSession s){return R.data(analytics.options(scope(s,Collections.emptyMap())));}
    @GetMapping("/report") public R report(@RequestParam Map<String,String> q,HttpSession s){return R.data(analytics.page(q,scope(s,q),s.getId()));}
    @GetMapping("/roi-summary") public R roiSummary(@RequestParam Map<String,String> q,HttpSession s){return R.data(analytics.roiSummary(q,scope(s,q)));}
    @GetMapping("/roi-summary/export") public ResponseEntity<String> exportRoiSummary(@RequestParam Map<String,String> q,HttpSession s){
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("text/csv;charset=UTF-8")).header("Content-Disposition","attachment; filename=roi-summary.csv").body(analytics.exportRoiSummary(q,scope(s,q)));
    }
    @GetMapping("/returns") public R returns(@RequestParam Map<String,String> q,HttpSession s){return R.data(analytics.returns(q,scope(s,q)));}
    @PostMapping("/spend") public R save(@RequestBody Map<String,Object> v,HttpSession s){return R.data(analytics.saveSpend(v,scope(s,Collections.emptyMap())));}
    @GetMapping("/export") public ResponseEntity<String> export(@RequestParam Map<String,String> q,HttpSession s){
        String csv=analytics.export(q,scope(s,q));
        return ResponseEntity.ok().contentType(MediaType.parseMediaType("text/csv;charset=UTF-8")).header("Content-Disposition","attachment; filename=marketing-roi.csv").body(csv);
    }
    @GetMapping("/payments") public R payments(@RequestParam Map<String,String> q,HttpSession s){
        scope(s,q);if(!access.isAdmin(s))throw new ResponseStatusException(HttpStatus.FORBIDDEN,MarketingMetricAccess.DENIED);
        return R.data(analytics.payments(q));
    }
    @GetMapping("/payment-customers") public R paymentCustomers(@RequestParam Map<String,String> q,HttpSession s){
        access.requireAdmin(s);
        return R.data(analytics.paymentCustomers(q));
    }
    @GetMapping("/heatmap") public R heatmap(@RequestParam Map<String,String> q,HttpSession s){return R.data(analytics.heatmap(q,scope(s,q)));}
    @GetMapping("/renewal-insights") public R renewals(@RequestParam Map<String,String> q,HttpSession s){scope(s,q);if(!access.isAdmin(s))throw new ResponseStatusException(HttpStatus.FORBIDDEN,MarketingMetricAccess.DENIED);return R.data(analytics.renewalInsights(q));}
    @GetMapping("/settings") public R settings(HttpSession s){scope(s,Collections.emptyMap());return R.data(analytics.settings());}
    @PutMapping("/settings") public R settings(@RequestBody Map<String,Object> v,HttpSession s){access.requireAdmin(s);analytics.saveSettings(v);return R.data(analytics.settings());}
}
