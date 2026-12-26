package com.shortdrama.controller;

import com.shortdrama.service.*;
import com.shortdrama.utils.R;
import java.util.*;
import javax.servlet.http.HttpSession;
import org.springframework.web.bind.annotation.*;

/** 日志工作台：异常搜索、原因堆栈、归档查询及手动触发后台维护，全部校验管理员会话。 */
@RestController
@RequestMapping("/api/admin/logs")
public class AdminLogController {
    private final AdminAccessService access;private final SystemLogService logs;private final LogMaintenanceService maintenance;
    public AdminLogController(AdminAccessService access,SystemLogService logs,LogMaintenanceService maintenance){this.access=access;this.logs=logs;this.maintenance=maintenance;}
    @GetMapping public R list(HttpSession s,@RequestParam Map<String,String> values){access.requireAdmin(s);return R.data(logs.search(values,s.getId()));}
    @GetMapping("/status") public R status(HttpSession s){access.requireAdmin(s);return R.data(maintenance.status());}
    @GetMapping("/detail/{id}") public R detail(HttpSession s,@PathVariable String id){access.requireAdmin(s);return R.data(logs.detail(id));}
    @PostMapping("/maintenance") public R maintenance(HttpSession s){access.requireAdmin(s);maintenance.start();return R.ok();}
    @GetMapping("/archives") public R archives(HttpSession s,@RequestParam Map<String,String> values){access.requireAdmin(s);return R.data(maintenance.archives(values));}
    @GetMapping("/archives/{id}") public R archive(HttpSession s,@PathVariable String id,@RequestParam(defaultValue="1") int page,@RequestParam(defaultValue="20") int size,@RequestParam(defaultValue="") String q) throws Exception {access.requireAdmin(s);return R.data(maintenance.archivedDetail(id,page,size,q));}
}
