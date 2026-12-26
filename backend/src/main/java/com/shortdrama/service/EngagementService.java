package com.shortdrama.service;

import java.util.*;

/** EngagementService 业务契约。实现位于 service.impl，调用方依赖接口。 */
public interface EngagementService {
    Map<Integer, long[]> counts(List<Integer> ids);

    Map<String, Object> summary(int id, String subject);

    Map<String, Object> like(int id, String subject, boolean enabled);
}
