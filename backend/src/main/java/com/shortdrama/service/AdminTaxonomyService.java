package com.shortdrama.service;

import java.util.*;

/** AdminTaxonomyService 业务契约。实现位于 service.impl，调用方依赖接口。 */
public interface AdminTaxonomyService {
    List<Map<String, Object>> list();

    Map<String, Object> options();

    Map<String, Object> create(String kind, String name);

    void ensure(String kind, String name);

    void rename(long id, String name);

    void delete(long id);
}
