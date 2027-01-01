package com.shortdrama.service;

import java.time.*;
import java.util.*;

/** AdminOrderService 业务契约。实现位于 service.impl，调用方依赖接口。 */
public interface AdminOrderService {
    Map<String, Object> orders(Map<String, String> input, RevenueAccess revenue);

    Map<String, Object> report(Map<String, String> input, RevenueAccess revenue);

    Map<String, Object> options(RevenueAccess revenue);
}
