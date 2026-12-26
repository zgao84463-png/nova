package com.shortdrama.controller;

import com.shortdrama.service.*;
import com.shortdrama.utils.R;
import java.util.*;
import javax.servlet.http.HttpSession;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/billing/recovery-history")
public class RenewalRecoveryHistoryController {
    private final AdminAccessService access;
    private final RenewalRecoveryHistoryService history;
    public RenewalRecoveryHistoryController(AdminAccessService access,RenewalRecoveryHistoryService history){this.access=access;this.history=history;}
    @GetMapping public R search(HttpSession session,@RequestParam Map<String,String> filters){
        access.requireAdmin(session);return R.data(history.search(filters));
    }
    @PostMapping("/enqueue") public R enqueue(HttpSession session,@RequestBody EnqueueRequest request){
        access.requireAdmin(session);
        return R.data(history.enqueue(request.environment,request.failureIds,String.valueOf(session.getAttribute("NOVA_ADMIN_NAME"))));
    }
    @GetMapping("/selection") public R selection(HttpSession session,@RequestParam Map<String,String> filters){
        access.requireAdmin(session);return R.data(history.selection(filters));
    }
    public static class EnqueueRequest {
        public String environment;
        public List<Long> failureIds;
    }
}
