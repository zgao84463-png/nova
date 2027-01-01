package com.shortdrama.service;

import java.time.*;
import java.util.*;

/** AdminSearchService 业务契约。实现位于 service.impl，调用方依赖接口。 */
public interface AdminSearchService {
    Map<String, Object> users(Map<String, String> values, RevenueAccess revenue);

    Map<String, Object> jobs(Map<String, String> values);
}
