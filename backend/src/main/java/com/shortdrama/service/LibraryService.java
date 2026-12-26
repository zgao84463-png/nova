package com.shortdrama.service;
import java.util.*;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
/**
 * 个人片库业务契约，负责 Google 用户资料、收藏及观看进度。
 * subject 参数必须来源于经过身份验证的 Google sub，而非用户提交的任意标识。
 */
public interface LibraryService {
    /**
     * 新增或同步 Google 用户资料，返回供前端展示的姓名、邮箱和头像。
     */
    Map<String, String> user(OidcUser principal);
    /**
     * 按收藏时间降序返回指定用户的短剧 ID 列表。
     */
    List<Integer> favorites(String subject);
    /**
     * 设置收藏状态。
     * @param subject 已验证的 Google 用户标识
     * @param id 短剧主键
     * @param enabled true 添加收藏，false 取消收藏
     */
    void favorite(String subject, int id, boolean enabled);
    /**
     * 按更新时间降序返回用户的观看进度，每部短剧只保留最近一次位置。
     */
    List<Map<String, Object>> progress(String subject);
    /**
     * 新增或覆盖一部短剧的观看进度；用户和剧集应在调用前完成校验。
     * @param subject 已验证的 Google 用户标识
     * @param id 短剧主键
     * @param episode 从 1 开始的集数
     * @param seconds 已播放秒数
     */
    void progress(String subject, int id, int episode, double seconds);
}
