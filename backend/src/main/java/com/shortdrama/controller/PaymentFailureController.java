package com.shortdrama.controller;

import com.shortdrama.service.*;
import com.shortdrama.utils.R;
import java.util.Map;
import javax.servlet.http.HttpSession;
import org.springframework.web.bind.annotation.*;

@RestController
public class PaymentFailureController {
    private final PaymentFailureService failures;private final AccountIdentityService identity;private final AdminAccessService access;
    public PaymentFailureController(PaymentFailureService failures,AccountIdentityService identity,AdminAccessService access){this.failures=failures;this.identity=identity;this.access=access;}
    @PostMapping("/api/billing/orders/{id}/failures") @org.springframework.transaction.annotation.Transactional
    public R report(@PathVariable String id,@RequestBody PaymentFailureService.ClientReport report){
        failures.clientFailure(identity.checkoutSubject(),id,report);return R.ok();
    }
    @GetMapping("/api/admin/billing/failures") public R list(HttpSession session,@RequestParam Map<String,String> filters){access.requireAdmin(session);return R.data(failures.search(filters));}
}
