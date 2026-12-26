package com.shortdrama.service;

import java.util.Map;

/** 用户评论和管理员审核；作者可见自己的评论，其他人仅可见审核通过的内容。 */
public interface CommentService {
    Map<String,Object> published(int dramaId, int page, int size);
    Map<String,Object> visible(int dramaId, int page, int size, String viewerSubject);
    Map<String,Object> submit(int dramaId, String subject, Integer episode, String content);
    Map<String,Object> submit(int dramaId, String subject, Integer episode, String content, String replyToId);
    Map<String,Object> replies(int dramaId, String parentId, int page, int size, String viewerSubject);
    Map<String,Object> like(int dramaId, String id, String subject, boolean liked);
    Map<String,Object> search(Map<String,String> filters);
    Map<String,Object> review(String id, String expectedStatus, String status, String reason, String reviewer);
}
