package com.shortdrama.controller;

import com.shortdrama.service.AdminAccessService;
import com.shortdrama.service.CommentService;
import com.shortdrama.utils.R;
import java.util.Map;
import javax.servlet.http.HttpSession;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/comments")
public class AdminCommentController {
    private final AdminAccessService access;
    private final CommentService comments;
    public AdminCommentController(AdminAccessService access, CommentService comments) { this.access = access; this.comments = comments; }
    @GetMapping
    public R list(HttpSession session, @RequestParam Map<String,String> filters) { access.requireAdmin(session); return R.data(comments.search(filters)); }
    @PutMapping("/{id}/review")
    public R review(HttpSession session, @PathVariable String id, @RequestBody Review request) {
        access.requireAdmin(session);
        return R.data(comments.review(id, request.expectedStatus, request.status, request.reason, String.valueOf(session.getAttribute("NOVA_ADMIN_NAME"))));
    }
    public static class Review { public String expectedStatus; public String status; public String reason; }
}
