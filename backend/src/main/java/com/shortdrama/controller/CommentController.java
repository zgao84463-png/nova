package com.shortdrama.controller;

import com.shortdrama.service.AccountIdentityService;
import com.shortdrama.service.CommentService;
import com.shortdrama.utils.R;
import javax.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/dramas/{dramaId}/comments")
public class CommentController {
    private final CommentService comments;
    private final AccountIdentityService identity;
    public CommentController(CommentService comments, AccountIdentityService identity) { this.comments = comments; this.identity = identity; }
    @GetMapping
    public R list(@PathVariable int dramaId, @RequestParam(defaultValue="1") int page, @RequestParam(defaultValue="20") int size, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return R.data(comments.visible(dramaId, page, size, identity.authenticated() ? identity.subject() : null));
    }
    @PostMapping
    public R submit(@PathVariable int dramaId, @RequestBody Submission request) {
        if (!identity.authenticated()) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Please sign in to comment.");
        return R.data(comments.submit(dramaId, identity.subject(), request.episode, request.content, request.replyToId));
    }
    @GetMapping("/{id}/replies")
    public R replies(@PathVariable int dramaId, @PathVariable String id, @RequestParam(defaultValue="1") int page, @RequestParam(defaultValue="20") int size, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return R.data(comments.replies(dramaId, id, page, size, identity.authenticated() ? identity.subject() : null));
    }
    @PutMapping("/{id}/like")
    public R like(@PathVariable int dramaId, @PathVariable String id, @RequestBody Like request) {
        if (!identity.authenticated()) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Please sign in to like a comment.");
        if (request.liked == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Like state is required.");
        return R.data(comments.like(dramaId, id, identity.subject(), request.liked));
    }
    public static class Submission { public String content; public Integer episode; public String replyToId; }
    public static class Like { public Boolean liked; }
}
