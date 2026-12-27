package com.shortdrama.controller;
import com.shortdrama.service.*;
import com.shortdrama.utils.R;
import java.util.*;
import javax.servlet.http.HttpSession;
import org.springframework.web.bind.annotation.*;
@RestController @RequestMapping("/api/admin")
public class AdminOperatorPermissionController {
    private final AdminAccessService access;private final OperatorService operators;private final OperatorPermissionService permissions;private final AdminCatalogService catalog;
    public AdminOperatorPermissionController(AdminAccessService access,OperatorService operators,OperatorPermissionService permissions,AdminCatalogService catalog){this.access=access;this.operators=operators;this.permissions=permissions;this.catalog=catalog;}
    @GetMapping("/operator/watch-catalog") public R watchCatalog(HttpSession s){permissions.require(operators.requireOperator(s),"watch.view");return R.data(catalog.readOnlyLibrary());}
    @GetMapping("/operator/permissions") public R current(HttpSession s){return R.data(permissions.configuration(operators.requireOperator(s)));}
    @GetMapping("/operators/permission-options") public R options(HttpSession s){access.requireAdmin(s);return R.data(permissions.menus());}
    @GetMapping("/operators/{id}/permissions") public R get(@PathVariable long id,HttpSession s){access.requireAdmin(s);return R.data(permissions.configuration(id));}
    @PutMapping("/operators/{id}/permissions") public R save(@PathVariable long id,@RequestBody List<String> values,HttpSession s){access.requireAdmin(s);permissions.save(id,values);return R.data(permissions.configuration(id));}
}
