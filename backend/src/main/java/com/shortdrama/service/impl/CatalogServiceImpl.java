package com.shortdrama.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shortdrama.dao.*;
import com.shortdrama.entity.*;
import com.shortdrama.service.CatalogService;
import java.io.IOException;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/**
 * 基于 MyBatis-Plus 的片库服务实现。
 * 继承 ServiceImpl 使用 DramaDao 查询短剧，通过 EpisodeDao 读取关联剧集，
 * 并将数据库实体转换为前端需要的展示结构。
 */
@Service
public class CatalogServiceImpl extends ServiceImpl<DramaDao, DramaEntity> implements CatalogService {
    @org.springframework.beans.factory.annotation.Autowired private com.shortdrama.service.SharedCatalogService sharedCatalog;
    @org.springframework.beans.factory.annotation.Autowired private com.shortdrama.service.PosterService posters;
    private final EpisodeDao episodeDao;
    private final ObjectMapper json;
    private final com.shortdrama.service.R2StorageService storage;
    private final com.shortdrama.dao.TranscodeJobDao jobs;
    private final com.shortdrama.service.EngagementService engagement;
    /**
     * 注入剧集 Mapper 与 JSON 转换器。
     */
    public CatalogServiceImpl(EpisodeDao episodeDao, ObjectMapper json, com.shortdrama.service.R2StorageService storage, com.shortdrama.dao.TranscodeJobDao jobs, com.shortdrama.service.EngagementService engagement) { this.episodeDao = episodeDao; this.json = json; this.storage = storage; this.jobs = jobs; this.engagement = engagement; }
    /**
     * 构造参数化查询条件，关键词的多个 OR 条件放在同一分组中，
     * 确保题材过滤与关键词过滤同时生效；排序字段仅从代码中的固定选项选择。
     */
    private QueryWrapper<DramaEntity> filter(String query, String genre) {
        QueryWrapper<DramaEntity> wrapper = new QueryWrapper<>();
        if(com.shortdrama.config.SharedCatalogContext.enabled())wrapper.apply("EXISTS (SELECT 1 FROM nova_catalog_local p WHERE p.id=nova_drama.id AND p.published=TRUE)");
        if (genre != null && !genre.trim().isEmpty() && !genre.equals("全部")) wrapper.eq("genre", genre);
        if (query != null && !query.trim().isEmpty()) wrapper.apply("(title LIKE {0} OR en LIKE {0} OR tags LIKE {0} OR EXISTS (SELECT 1 FROM nova_catalog_chinese_title t WHERE t.drama_id=nova_drama.id AND BINARY t.source_title=BINARY nova_drama.title AND t.chinese_title<>'' AND t.chinese_title LIKE {0}))", "%"+query.trim()+"%");
        return wrapper;
    }
    @Override public List<Map<String, Object>> list(String query, String genre, String sort) {
        QueryWrapper<DramaEntity> wrapper = filter(query, genre);
        if (sort.equals("popular")) wrapper.last("ORDER BY (IFNULL(views,0)+IFNULL(view_base,0)) DESC");
        else if (sort.equals("rating")) wrapper.orderByDesc("rating");
        else wrapper.orderByAsc("id");
        return views(baseMapper.selectList(wrapper));
    }
    @Override public Map<String, Object> page(String query, String genre, String sort, int page, int size) {
        return page(filter(query, genre), sort, page, size);
    }

    @Override public Map<String, Object> favoritePage(String subject, String query, String genre, int page, int size) {
        QueryWrapper<DramaEntity> favorites = filter(query, genre)
            .apply("EXISTS (SELECT 1 FROM nova_favorite f WHERE f.subject={0} AND f.drama_id=nova_drama.id)", subject);
        return page(favorites, "featured", page, size);
    }

    private Map<String, Object> page(QueryWrapper<DramaEntity> filter, String sort, int page, int size) {
        if (page < 1 || size < 1 || size > 48)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "分页参数无效");
        long total = baseMapper.selectCount(filter);
        int pages = (int) Math.max(1, (total + size - 1) / size);
        int current = Math.min(page, pages);
        List<Map<String, Object>> items = Collections.emptyList();
        if (total > 0) {
            sortAndLimit(filter, sort, size, (long)(current - 1) * size);
            items = views(baseMapper.selectList(filter));
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("items", items); result.put("total", total);
        result.put("page", current); result.put("size", size); result.put("pages", pages);
        return result;
    }
    @Override public List<Integer> leadingIds(String genre, String sort, int limit) {
        if (limit < 1 || limit > 48)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "分页参数无效");
        QueryWrapper<DramaEntity> query = filter("", genre).select("id");
        sortAndLimit(query, sort, limit, 0);
        return baseMapper.selectList(query).stream().map(DramaEntity::getId).collect(Collectors.toList());
    }
    /** LIMIT 和 OFFSET 仅由经过校验的分页整数生成，排序选项来自固定列表。 */
    private void sortAndLimit(QueryWrapper<DramaEntity> filter, String sort, int size, long offset) {
        if ("popular".equals(sort)) filter.last("ORDER BY (IFNULL(views,0)+IFNULL(view_base,0)) DESC, id ASC LIMIT " + size + " OFFSET " + offset);
        else {
            if ("rating".equals(sort)) filter.orderByDesc("rating").orderByAsc("id");
            else if ("latest".equals(sort)) filter.orderByDesc("id");
            else filter.orderByAsc("id");
            filter.last("LIMIT " + size + " OFFSET " + offset);
        }
    }
    @Override public List<String> genres() {
        return baseMapper.selectList(filter("", "").select("genre").isNotNull("genre").ne("genre", "").groupBy("genre").orderByAsc("genre"))
            .stream().map(DramaEntity::getGenre).collect(Collectors.toList());
    }
    @Override public List<Map<String, Object>> selected(List<Integer> ids) {
        if (ids.isEmpty()) return Collections.emptyList();
        Map<Integer, DramaEntity> found = baseMapper.selectList(filter("", "").in("id",ids)).stream()
            .collect(Collectors.toMap(DramaEntity::getId, d -> d));
        return views(ids.stream().map(found::get).filter(Objects::nonNull).collect(Collectors.toList()));
    }
    /** 批量统计集数，首页和分页不再为每张海报单独执行 COUNT。 */
    private List<Map<String, Object>> views(List<DramaEntity> entities) {
        if (entities.isEmpty()) return Collections.emptyList();
        List<Integer> ids = entities.stream().map(DramaEntity::getId).collect(Collectors.toList());
        Map<Integer, Long> counts = new HashMap<>();
        episodeDao.selectMaps(new QueryWrapper<EpisodeEntity>().select("drama_id", "COUNT(*) AS episode_count")
            .in("drama_id", ids).groupBy("drama_id"))
            .forEach(row -> counts.put(((Number)row.get("drama_id")).intValue(), ((Number)row.get("episode_count")).longValue()));
        Map<Integer, long[]> interactions = engagement.counts(ids);
        return entities.stream().map(d -> { Map<String,Object> value = metadata(d, interactions.get(d.getId())); value.put("episodes", counts.getOrDefault(d.getId(), 0L)); return value; }).collect(Collectors.toList());
    }
    /**
     * 按主键查询短剧，并统一处理不存在的情况。
     */
    private DramaEntity publishedDrama(int id) {
        requirePublished(id);
        DramaEntity drama = baseMapper.selectById(id);
        if (drama == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "短剧不存在");
        return drama;
    }
    @Override public void requireDrama(int id) { publishedDrama(id); }
    @Override public Map<String, Object> get(int id) { return view(publishedDrama(id)); }
    @Override public Map<String, Object> detail(int id) {
        DramaEntity drama = publishedDrama(id);
        List<Map<String,Object>> episodes = episodeMetadata(id);
        Map<String,Object> result = metadata(drama, engagement.counts(Collections.singletonList(id)).get(id));
        result.put("episodes", (long)episodes.size());
        result.put("episodeList", episodes);
        return result;
    }
    /**
     * 查询选集列表，只返回集数、标题和示例标记，避免在公开接口暴露片源。
     */
    @Override public List<Map<String, Object>> episodes(int id) {
        requireDrama(id);
        return episodeMetadata(id);
    }
    private List<Map<String, Object>> episodeMetadata(int id) {
        return episodeDao.selectList(new QueryWrapper<EpisodeEntity>().select("number","title","sample")
            .eq("drama_id", id).orderByAsc("number"))
            .stream().map(e -> { Map<String, Object> m = new LinkedHashMap<>(); m.put("number", e.getNumber()); m.put("title", e.getTitle()); m.put("sample", e.getSample()); return m; }).collect(Collectors.toList());
    }
    /**
     * 使用短剧 ID 与集数联合定位剧集，防止读取到其他短剧的同序号剧集。
     */
    private void requirePublished(int id){if(com.shortdrama.config.SharedCatalogContext.enabled()&&!sharedCatalog.published(id))throw new ResponseStatusException(HttpStatus.NOT_FOUND,"短剧未在本站上架");}
    private EpisodeEntity episode(int id, int number) {
        requirePublished(id);
        EpisodeEntity e = episodeDao.selectOne(new QueryWrapper<EpisodeEntity>().eq("drama_id", id).eq("number", number));
        if (e == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "剧集不存在");
        return e;
    }
    /**
     * 复用剧集查询完成存在性校验，供观看进度写入前调用。
     */
    @Override public void validateEpisode(int id, int number) { episode(id, number); }
    /**
     * CDN 模式返回数据库中的 MP4/HLS 地址；代理模式兼容历史媒体入口。
     */
    @Override public Map<String, Object> stream(int id, int number) {
        EpisodeEntity e = episode(id, number);
        Map<String, Object> result = new LinkedHashMap<>();
        String url = e.getVideoUrl();
        if (storage.proxyPlayback() && (url.startsWith(storage.publicUrl("nova/hls/")) || url.startsWith(storage.publicUrl("nova/series/")))) {
            TranscodeJobEntity job = jobs.selectOne(new QueryWrapper<TranscodeJobEntity>().eq("drama_id", id).eq("episode_number", number).eq("status", "COMPLETED").orderByDesc("id").last("LIMIT 1"));
            if (job != null && job.getOutputPath() != null && job.getOutputPath().startsWith("r2:") && url.equals(storage.publicUrl(job.getOutputPath().substring(3))))
                url = "/api/media/" + job.getId() + "/hls/index.m3u8";
        }
        result.put("url", url); result.put("type", e.getVideoUrl().split("\\?", 2)[0].endsWith(".m3u8") ? "application/vnd.apple.mpegurl" : "video/mp4"); result.put("sample", e.getSample());
        return result;
    }
    /**
     * 将实体转换为展示数据：把 JSON 标签字符串解码为数组，
     * 并实时统计关联剧集数量，避免依赖重复存储的总集数字段。
     */
    private Map<String, Object> view(DramaEntity d) {
        Map<String, Object> result = metadata(d, engagement.counts(Collections.singletonList(d.getId())).get(d.getId()));
        result.put("episodes", episodeDao.selectCount(new QueryWrapper<EpisodeEntity>().eq("drama_id", d.getId())));
        return result;
    }
    private Map<String, Object> metadata(DramaEntity d, long[] interactions) {
        Map<String, Object> result = json.convertValue(d, new TypeReference<Map<String, Object>>() {});
        if (posters!=null && d.getImage()!=null) {
            Map<String,String> sizes=posters.variants(d.getImage(),false);
            if (!sizes.isEmpty()) result.put("posterSizes",sizes);
        }
        long realViews = d.getViews() == null ? 0L : d.getViews();
        long viewBase = d.getViewBase() == null ? 0L : d.getViewBase();
        result.put("viewBase", viewBase);
        result.put("views", realViews + viewBase);
        result.put("likeCount", (d.getLikeBase() == null ? 0 : d.getLikeBase()) + interactions[0]);
        result.put("favoriteCount", (d.getFavoriteBase() == null ? 0 : d.getFavoriteBase()) + interactions[1]);
        try { result.put("tags", json.readValue(d.getTags(), new TypeReference<List<String>>() {})); }
        catch (IOException e) { throw new IllegalStateException("Invalid drama tags", e); }
        return result;
    }
}
