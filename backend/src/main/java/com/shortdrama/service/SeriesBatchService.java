package com.shortdrama.service;

import java.util.*;

/** SeriesBatchService 业务契约。实现位于 service.impl，调用方依赖接口。 */
public interface SeriesBatchService {
    Map<String, Object> retry(String seriesId, BatchRequest request, String username);

    Map<String, Object> delete(String seriesId, BatchRequest request);

    public static class BatchRequest { public List<String> assetIds; }
}
