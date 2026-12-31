package com.shortdrama.controller;

import com.shortdrama.config.SiteWorkspaceContext;
import com.shortdrama.service.*;
import com.shortdrama.utils.R;
import java.util.*;
import javax.servlet.http.HttpSession;
import org.springframework.web.bind.annotation.*;

@RestController
public class SiteWorkspaceController {
    @org.springframework.beans.factory.annotation.Autowired private StaffAccessService staff;
    private final AdminAccessService access;private final OperatorService operators;private final SiteBillingService billing;
    public SiteWorkspaceController(AdminAccessService access,OperatorService operators,SiteBillingService billing){this.access=access;this.operators=operators;this.billing=billing;}
    @GetMapping("/api/admin/sites") public R sites(HttpSession session) {
        Map<String,Object> employee=access.isAdmin(session)?null:staff.current(session);
        if(!access.isAdmin(session) && employee==null)operators.requireOperator(session);
        Map<String,Object> result=new LinkedHashMap<>();result.put("enabled",SiteWorkspaceContext.enabled());result.put("current",SiteWorkspaceContext.current());
        List<Map<String,Object>> sites=billing.sites();if(SiteWorkspaceContext.enabled())sites.removeIf(s->!SiteWorkspaceContext.sites().contains(s.get("key")));
        if (employee!=null) {
            Map<?,?> allowed=(Map<?,?>)employee.get("permissions");
            sites.removeIf(site -> !allowed.containsKey(site.get("key")));
            if (!allowed.containsKey(SiteWorkspaceContext.current()) && !sites.isEmpty())
                result.put("current",sites.get(0).get("key"));
        }
        result.put("items",sites);return R.data(result);
    }
}
