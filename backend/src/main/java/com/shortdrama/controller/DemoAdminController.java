package com.shortdrama.controller;

import com.shortdrama.config.DemoDataSourceContext;
import com.shortdrama.service.*;
import com.shortdrama.utils.R;
import javax.servlet.http.HttpSession;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;

/** Only reachable through the demo filter; the production spelling always returns 404. */
@RestController
@RequestMapping("/api/admin/demo")
public class DemoAdminController {
    private final AdminAccessService access;private final DemoAdminService demo;
    public DemoAdminController(AdminAccessService access,DemoAdminService demo){this.access=access;this.demo=demo;}
    private void check(HttpSession session){if(!DemoDataSourceContext.isDemo())throw new ResponseStatusException(HttpStatus.NOT_FOUND);access.requireAdmin(session);}
    @GetMapping("/status") public R status(HttpSession session){check(session);return R.data(demo.status());}
    @PostMapping("/refresh") public R refresh(HttpSession session){check(session);return R.data(demo.refresh());}
}
