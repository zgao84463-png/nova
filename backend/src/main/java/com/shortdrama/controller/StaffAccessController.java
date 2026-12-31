package com.shortdrama.controller;

import com.shortdrama.config.DemoDataSourceContext;
import com.shortdrama.service.AdminAccessService;
import com.shortdrama.service.StaffAccessService;
import com.shortdrama.utils.R;
import javax.servlet.http.HttpSession;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/admin/access")
public class StaffAccessController {
    private final AdminAccessService access;
    private final StaffAccessService staff;

    public StaffAccessController(AdminAccessService access, StaffAccessService staff) {
        this.access = access;
        this.staff = staff;
    }

    private String administrator(HttpSession session) {
        access.requireAdmin(session);
        if (DemoDataSourceContext.isDemo()) throw new ResponseStatusException(HttpStatus.FORBIDDEN,"演示后台不可管理权限");
        return String.valueOf(session.getAttribute("NOVA_ADMIN_NAME"));
    }

    @GetMapping
    public R directory(HttpSession session) {
        administrator(session);
        return R.data(staff.directory());
    }

    @PostMapping("/roles")
    public R createRole(@RequestBody StaffAccessService.RoleForm form, HttpSession session) {
        staff.saveRole(null,form,administrator(session));
        return R.ok();
    }

    @PutMapping("/roles/{id}")
    public R updateRole(@PathVariable long id, @RequestBody StaffAccessService.RoleForm form, HttpSession session) {
        staff.saveRole(id,form,administrator(session));
        return R.ok();
    }

    @DeleteMapping("/roles/{id}")
    public R deleteRole(@PathVariable long id, @RequestParam long revision, HttpSession session) {
        staff.deleteRole(id,revision,administrator(session));
        return R.ok();
    }

    @PostMapping("/staff")
    public R createStaff(@RequestBody StaffAccessService.StaffForm form, HttpSession session) {
        staff.saveStaff(null,form,administrator(session));
        return R.ok();
    }

    @PutMapping("/staff/{id}")
    public R updateStaff(@PathVariable long id, @RequestBody StaffAccessService.StaffForm form, HttpSession session) {
        staff.saveStaff(id,form,administrator(session));
        return R.ok();
    }
}
