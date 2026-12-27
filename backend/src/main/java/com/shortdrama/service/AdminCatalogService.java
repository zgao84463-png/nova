package com.shortdrama.service;

import com.shortdrama.entity.DramaEntity;
import com.shortdrama.entity.EpisodeEntity;
import java.util.*;

/** AdminCatalogService 业务契约。实现位于 service.impl，调用方依赖接口。 */
public interface AdminCatalogService {
    /** 只读片库元数据，不含视频源地址、任务或内部展示基数。 */
    List<Map<String, Object>> readOnlyLibrary();
    List<Map<String, Object>> librarySummary();
    List<Map<String, Object>> libraryEpisodes(int dramaId);

    DramaEntity create(DramaEntity value, List<String> tags);

    void update(int id, DramaEntity value, List<String> tags);

    void delete(int id);

    void saveEpisode(int dramaId, int number, EpisodeEntity value);

    void deleteEpisode(int dramaId, int number, Integer episodeId);

    Map<String, Object> tags();
}
