package com.shortdrama.service;

import java.util.*;

/** AdminUserService 业务契约。实现位于 service.impl，调用方依赖接口。 */
public interface AdminUserService {
    Map<String, Object> list(String query, String status, int page, int size);

    void update(String subject,String displayName,String expectedDisplayName,String status,String expectedStatus);

    void delete(String subject);

    List<Map<String, Object>> activity(String subject);

    Map<String, Object> activityPage(String subject, int page, int size);

    Map<String, Object> consumptionPage(String subject, String type, int page, int size);
}
