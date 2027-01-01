package com.shortdrama.controller;

import com.shortdrama.service.*;
import com.shortdrama.utils.R;
import java.util.*;
import javax.servlet.http.HttpSession;
import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/marketing/exports")
public class AdminMarketingExportController {
    private final AdminAccessService access;
    private final OperatorService operators;
    private final OperatorPermissionService permissions;
    private final MarketingExportService exports;
    public AdminMarketingExportController(AdminAccessService access,OperatorService operators,
            OperatorPermissionService permissions,MarketingExportService exports) {
        this.access=access;
        this.operators=operators;
        this.permissions=permissions;
        this.exports=exports;
    }
    private MarketingScope scope(HttpSession session) {
        if (access.isAdmin(session)) return MarketingScope.ADMIN;
        if (session.getAttribute(StaffAccessService.ID)!=null) {
            access.requireAny(session,"marketing.export");
            return MarketingScope.staff((Long)session.getAttribute(StaffAccessService.ID));
        }
        long id=operators.requireOperator(session);
        permissions.require(id,"marketing.export");
        return MarketingScope.operator(id);
    }
    @PostMapping("/{kind}")
    public ResponseEntity<R> submit(@PathVariable String kind,@RequestBody Map<String,String> query,HttpSession session) {
        return ResponseEntity.accepted().cacheControl(CacheControl.noStore())
            .body(R.data(exports.submit(session.getId(),scope(session),kind,query)));
    }
    @GetMapping
    public ResponseEntity<R> list(HttpSession session) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(R.data(exports.list(session.getId(),scope(session))));
    }
    @GetMapping("/{id}/file")
    public ResponseEntity<byte[]> file(@PathVariable String id,HttpSession session) {
        byte[] csv=exports.download(session.getId(),scope(session),id);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .contentType(MediaType.parseMediaType("text/csv;charset=UTF-8"))
            .header(HttpHeaders.CONTENT_DISPOSITION,"attachment; filename=marketing.csv").body(csv);
    }
}
