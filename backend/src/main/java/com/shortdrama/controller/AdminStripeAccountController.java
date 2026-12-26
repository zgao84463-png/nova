package com.shortdrama.controller;

import com.shortdrama.service.*;
import com.shortdrama.utils.R;
import javax.servlet.http.HttpSession;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/billing/stripe/accounts")
public class AdminStripeAccountController {
    private final AdminAccessService admin;private final StripeAccountService accounts;
    public AdminStripeAccountController(AdminAccessService admin,StripeAccountService accounts){this.admin=admin;this.accounts=accounts;}
    @GetMapping public R list(HttpSession session){admin.requireAdmin(session);return R.data(accounts.list());}
    @PostMapping public R add(HttpSession session,@RequestBody Form value){admin.requireAdmin(session);return R.data(accounts.save(null,value.name,value.secretKey,value.publishableKey,value.webhookSecret));}
    @PutMapping("/{id}") public R update(HttpSession session,@PathVariable("id") String id,@RequestBody Form value){admin.requireAdmin(session);return R.data(accounts.save(id,value.name,value.secretKey,value.publishableKey,value.webhookSecret));}
    @PostMapping("/{id}/activate") public R activate(HttpSession session,@PathVariable("id") String id){admin.requireAdmin(session);accounts.activate(id);return R.ok();}
    public static class Form {public String name,secretKey,publishableKey,webhookSecret;}
}
