package com.shortdrama.controller;

import com.shortdrama.service.*;
import com.shortdrama.utils.R;
import java.util.Map;
import javax.servlet.http.HttpSession;
import org.springframework.web.bind.annotation.*;

/** 结构化管理查询，使用独立管理员会话。 */
@RestController
@RequestMapping("/api/admin/search")
public class AdminSearchController {
    private final AdminAccessService access;
    private final AdminSearchService search;
    private final TrafficService traffic;
    public AdminSearchController(AdminAccessService access,AdminSearchService search,TrafficService traffic){this.access=access;this.search=search;this.traffic=traffic;}
    @GetMapping("/users") public R users(HttpSession session,@RequestParam Map<String,String> values){access.requireAny(session,"users.view");return R.data(search.users(values,RevenueAccess.forAdmin(access.isAdmin(session))));}
    @GetMapping("/jobs") public R jobs(HttpSession session,@RequestParam Map<String,String> values){access.requireAdmin(session);return R.data(search.jobs(values));}
    @GetMapping("/links") public R links(HttpSession session,@RequestParam Map<String,String> values){access.requireAdmin(session);return R.data(traffic.linksPage(values));}
}
