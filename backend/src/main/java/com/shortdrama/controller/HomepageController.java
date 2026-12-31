package com.shortdrama.controller;

import com.shortdrama.service.AdminAccessService;
import com.shortdrama.service.HomepageService;
import com.shortdrama.utils.R;
import javax.servlet.http.HttpSession;
import org.springframework.web.bind.annotation.*;

/** 首页展示与后台配置接口；写入同时受管理员会话和全局 CSRF 校验保护。 */
@RestController
public class HomepageController {
    private final HomepageService homepage;
    private final AdminAccessService access;
    public HomepageController(HomepageService homepage,AdminAccessService access) { this.homepage=homepage;this.access=access; }
    @GetMapping("/api/home") public R home() { return R.data(homepage.home()); }
    @GetMapping("/api/admin/home") public R config(HttpSession session) { access.requireAny(session,"home.view");return R.data(homepage.config()); }
    @PutMapping("/api/admin/home") public R save(@RequestBody HomepageService.Config config,HttpSession session) {
        access.requireAny(session,"home.edit");return R.data(homepage.save(config));
    }
}
