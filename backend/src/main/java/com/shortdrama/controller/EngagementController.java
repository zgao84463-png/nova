package com.shortdrama.controller;

import com.shortdrama.service.AccountIdentityService;
import com.shortdrama.service.EngagementService;
import com.shortdrama.utils.R;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

/** 公开读取短剧互动数量，点赞写入要求真实登录和现有 CSRF 校验；用户身份仅取自会话。 */
@RestController
@RequestMapping("/api")
@Transactional
public class EngagementController {
    private final EngagementService engagement;
    private final AccountIdentityService identity;
    public EngagementController(EngagementService engagement, AccountIdentityService identity) {
        this.engagement = engagement; this.identity = identity;
    }
    /** 返回当前短剧的点赞、收藏数量及登录账号的状态。 */
    @GetMapping("/dramas/{id}/engagement")
    public R summary(@PathVariable int id) {
        return R.data(engagement.summary(id, identity.authenticated() ? identity.subject() : null));
    }
    /** 幂等点赞或取消点赞，不接受客户端提供的用户 ID 或计数值。 */
    @PutMapping("/me/likes/{id}")
    public R like(@PathVariable int id, @RequestBody LikeRequest request) {
        if (!identity.authenticated()) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Please sign in to like this drama.");
        if (request.enabled == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Missing like state.");
        return R.data(engagement.like(id, identity.subject(), request.enabled));
    }
    /** 目标点赞状态，避免重试请求重复累加。 */
    public static class LikeRequest { public Boolean enabled; }
}
