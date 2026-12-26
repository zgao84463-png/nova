package com.shortdrama.controller;

import com.shortdrama.service.AdminAccessService;
import com.shortdrama.service.ManualAttributionService;
import com.shortdrama.utils.R;
import javax.servlet.http.HttpSession;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/attribution")
public class ManualAttributionController {
    private final AdminAccessService access;
    private final ManualAttributionService service;
    public ManualAttributionController(AdminAccessService access,ManualAttributionService service){this.access=access;this.service=service;}
    @GetMapping public R preview(HttpSession session,@RequestParam String subject){
        access.requireAdmin(session);
        return R.data(service.preview(subject));
    }
    public static class Assignment {
        public String subject,reason,site;
        public long operatorId;
        public int dramaId,expectedOrders;
    }
    @PostMapping public R assign(HttpSession session,@RequestBody Assignment body){
        access.requireAdmin(session);
        return R.data(service.assign(body.subject,body.operatorId,body.dramaId,body.expectedOrders,body.reason,body.site));
    }
}
