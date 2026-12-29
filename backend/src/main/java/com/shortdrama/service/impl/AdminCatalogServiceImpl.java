package com.shortdrama.service.impl;

import com.shortdrama.service.*;
import static com.shortdrama.utils.AdminCatalogValidation.*;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.shortdrama.dao.DramaDao;
import com.shortdrama.dao.EpisodeDao;
import com.shortdrama.entity.DramaEntity;
import com.shortdrama.entity.EpisodeEntity;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** 管理短剧和剧集；所有关联数据变更在事务中完成。 */
@Service("adminCatalogService")
public class AdminCatalogServiceImpl implements AdminCatalogService {
    @org.springframework.beans.factory.annotation.Autowired private com.shortdrama.service.SharedCatalogService sharedCatalog;
    private final DramaDao dramas;
    private final EpisodeDao episodes;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final AdminTaxonomyService taxonomy;

    public AdminCatalogServiceImpl(DramaDao dramas, EpisodeDao episodes, JdbcTemplate jdbc,
            ObjectMapper json, AdminTaxonomyService taxonomy) {
        this.dramas = dramas; this.episodes = episodes; this.jdbc = jdbc; this.json = json; this.taxonomy = taxonomy;
    }

    @Override
    @Transactional(readOnly = true)
    public List<Map<String, Object>> readOnlyLibrary() { return library(false); }

    @Override @Transactional(readOnly=true)
    public List<Map<String,Object>> librarySummary() { return library(true); }

    @Override @Transactional(readOnly=true)
    public List<Map<String,Object>> libraryEpisodes(int dramaId) {
        return jdbc.queryForList("SELECT number,title,sample FROM nova_episode WHERE drama_id=? ORDER BY number",dramaId);
    }

    private List<Map<String,Object>> library(boolean summary) {
        Map<Integer,Boolean> publication=com.shortdrama.config.SharedCatalogContext.enabled()
            ? sharedCatalog.publication() : Collections.emptyMap();
        Map<Integer, List<Map<String, Object>>> grouped = new HashMap<>();
        Map<Integer,Integer> counts = new HashMap<>();
        if(summary) {
            jdbc.query("SELECT drama_id, COUNT(*) AS total FROM nova_episode GROUP BY drama_id",
                (org.springframework.jdbc.core.RowCallbackHandler) rs->counts.put(rs.getInt(1),rs.getInt(2)));
        } else {
            for (EpisodeEntity episode : episodes.selectList(new QueryWrapper<EpisodeEntity>()
                    .select("drama_id", "number", "title", "sample").orderByAsc("number"))) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("number", episode.getNumber());
                item.put("title", episode.getTitle());
                item.put("sample", episode.getSample());
                grouped.computeIfAbsent(episode.getDramaId(), id -> new ArrayList<>()).add(item);
            }
        }
        List<Map<String, Object>> result = new ArrayList<>();
        for (DramaEntity drama : dramas.selectList(new QueryWrapper<DramaEntity>()
                .select("id", "title", "en", "genre", "description", "image", "rating", "status", "tags")
                .orderByAsc("id"))) {
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", drama.getId()); item.put("title", drama.getTitle()); item.put("en", drama.getEn());
            item.put("genre", drama.getGenre()); item.put("description", drama.getDescription());
            item.put("image", drama.getImage()); item.put("rating", drama.getRating());
            item.put("status", drama.getStatus()); item.put("tags", drama.getTags());
            item.put("published",publication.getOrDefault(drama.getId(),true));
            if(summary) item.put("episodeCount",counts.getOrDefault(drama.getId(),0));
            else item.put("episodes", grouped.getOrDefault(drama.getId(), Collections.emptyList()));
            result.add(item);
        }
        return result;
    }

    /** 新建短剧，使用数据库序列表的行锁分配主键，避免并发重复 ID，并保留已有外键。 */
    @Override
    @Transactional
    public DramaEntity create(DramaEntity value, List<String> tags) {
        if (value.getViews() == null) value.setViews(0L);
        normalize(value, tags);
        if(com.shortdrama.config.SharedCatalogContext.enabled()) return sharedCatalog.create(value);
        jdbc.update("UPDATE nova_catalog_sequence SET next_id = next_id + 1 WHERE name = 'DRAMA'");
        value.setId(jdbc.queryForObject("SELECT next_id - 1 FROM nova_catalog_sequence WHERE name = 'DRAMA'", Integer.class));
        dramas.insert(value);
        return value;
    }

    /** 修改完整短剧资料；不存在的 ID 返回 404。 */
    @Override
    @Transactional
    public void update(int id, DramaEntity value, List<String> tags) {
        requireDrama(id);
        DramaEntity old = dramas.selectById(id);
        // 兼容旧版后台表单：未提交基数字段时保留原设置。
        if (value.getLikeBase() == null) value.setLikeBase(old.getLikeBase());
        if (value.getFavoriteBase() == null) value.setFavoriteBase(old.getFavoriteBase());
        if (value.getViewBase() == null) value.setViewBase(old.getViewBase());
        normalize(value, tags);
        value.setId(id);
        if(com.shortdrama.config.SharedCatalogContext.enabled()) sharedCatalog.update(id,value); else dramas.updateById(value);
    }

    /** 禁止删除正在转码的内容；清理任务、观看进度、收藏及剧集后删除短剧。 */
    @Override
    @Transactional
    public void delete(int id) {
        requireDrama(id);
        if(com.shortdrama.config.SharedCatalogContext.enabled()){sharedCatalog.published(id,false);return;}
        checkJobs(id, null);
        jdbc.update("DELETE FROM nova_transcode_job WHERE drama_id = ?", id);
        jdbc.update("DELETE FROM nova_progress WHERE drama_id = ?", id);
        jdbc.update("DELETE FROM nova_favorite WHERE drama_id = ?", id);
        episodes.delete(new QueryWrapper<EpisodeEntity>().eq("drama_id", id));
        dramas.deleteById(id);
    }

    /** 按短剧和集数新增或编辑；同一集转码期间禁止覆盖元数据。 */
    @Override
    @Transactional
    public void saveEpisode(int dramaId, int number, EpisodeEntity value) {
        requireDrama(dramaId);
        if (number < 1) bad("集数必须是正整数");
        checkJobs(dramaId, number);
        value.setTitle(text(value.getTitle(), 160, "剧集标题", true));
        value.setVideoUrl(text(value.getVideoUrl(), 2048, "视频地址", true));
        if (!validUrl(value.getVideoUrl())) bad("视频地址必须是站内路径或 HTTP/HTTPS 地址");
        value.setSample(Boolean.TRUE.equals(value.getSample()));
        value.setDramaId(dramaId); value.setNumber(number);
        try {
            if(com.shortdrama.config.SharedCatalogContext.enabled()) {
                sharedCatalog.saveEpisode(dramaId,number,value);
            } else if(value.getId()==null) {
                episodes.insert(value);
            } else {
                requireEpisode(dramaId,number,value.getId());
                episodes.updateById(value);
            }
        } catch(org.springframework.dao.DuplicateKeyException conflict) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,"第 "+number+" 集已存在，原片源未改动。请保留输入并核对现有剧集");
        }
    }

    private int requireEpisode(int dramaId,int number,Integer expected) {
        List<Integer> ids=jdbc.queryForList("SELECT id FROM nova_episode WHERE drama_id=? AND number=? FOR UPDATE",Integer.class,dramaId,number);
        if(ids.isEmpty())throw new ResponseStatusException(HttpStatus.NOT_FOUND,"剧集不存在");
        if(expected!=null && !expected.equals(ids.get(0)))
            throw new ResponseStatusException(HttpStatus.CONFLICT,"剧集已重建，请刷新后再操作");
        return ids.get(0);
    }

    /** 共享片库按原分集主键归档两站进度，单站保留原有行为。 */
    @Override
    @Transactional
    public void deleteEpisode(int dramaId, int number, Integer expected) {
        requireDrama(dramaId);
        int episodeId=requireEpisode(dramaId,number,expected);
        checkJobs(dramaId, number);
        if(com.shortdrama.config.SharedCatalogContext.enabled()) {
            sharedCatalog.deleteEpisode(dramaId,number,episodeId);
            return;
        }
        jdbc.update("DELETE FROM nova_transcode_job WHERE drama_id = ? AND episode_number = ?", dramaId, number);
        jdbc.update("DELETE FROM nova_progress WHERE drama_id = ? AND episode_number = ?", dramaId, number);
        episodes.deleteById(episodeId);
    }

    /** 返回管理表单使用的全部类型与标签，包括尚未关联短剧的项目。 */
    @Override
    public Map<String, Object> tags() { return taxonomy.options(); }

    /** 校验字段并填充可选项默认值，防止空评分或 null 写入非空数据库列。 */
    private void normalize(DramaEntity value, List<String> tags) {
        value.setTitle(text(value.getTitle(), 120, "短剧标题", true));
        value.setEn(text(value.getEn(), 160, "英文标题", false));
        value.setGenre(text(value.getGenre(), 40, "类型", false));
        value.setDescription(text(value.getDescription(), 10000, "简介", false));
        value.setImage(text(value.getImage(), 2048, "海报地址", false));
        if (!value.getImage().isEmpty() && !validUrl(value.getImage())) bad("海报地址必须是站内路径或 HTTP/HTTPS 地址");
        value.setStatus(text(value.getStatus(), 30, "展示角标", false));
        String color = text(value.getColor(), 20, "主题色", false);
        if (color.isEmpty()) color = "#e7b67d";
        if (!color.matches("#[0-9a-fA-F]{6}")) bad("主题色格式无效");
        value.setColor(color);
        String rating = text(value.getRating(), 10, "评分", false);
        try {
            BigDecimal score = new BigDecimal(rating.isEmpty() ? "0" : rating);
            if (score.compareTo(BigDecimal.ZERO) < 0 || score.compareTo(BigDecimal.TEN) > 0 || score.stripTrailingZeros().scale() > 1) bad("评分应为 0～10，最多一位小数");
            value.setRating(score.toPlainString());
        } catch (NumberFormatException e) { bad("评分格式无效"); }
        if (value.getViews() != null && value.getViews() < 0) bad("播放量不能为负数");
        value.setLikeBase(counter(value.getLikeBase(), "点赞展示基数"));
        value.setFavoriteBase(counter(value.getFavoriteBase(), "收藏展示基数"));
        value.setViewBase(counter(value.getViewBase(), "播放展示基数"));
        List<String> labels = new ArrayList<>();
        if (tags != null) for (String tag : tags) {
            String clean = text(tag, 40, "标签", true);
            if (!labels.contains(clean)) labels.add(clean);
        }
        if (labels.size() > 30) bad("每部短剧最多添加 30 个标签");
        try { value.setTags(json.writeValueAsString(labels)); }
        catch (Exception e) { bad("标签格式无效"); }
        if (!value.getGenre().isEmpty()) taxonomy.ensure("GENRE", value.getGenre());
        for (String tag : labels) taxonomy.ensure("TAG", tag);
    }

    /** 检查短剧是否存在。 */
    private void requireDrama(int id) {
        if (jdbc.queryForList("SELECT id FROM nova_drama WHERE id=? FOR UPDATE", id).isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "短剧不存在");
    }

    /** 活跃任务仍会写入剧集，因此删除或编辑前需要等待任务完成。 */
    private void checkJobs(int id, Integer number) {
        String sql = "SELECT COUNT(*) FROM nova_transcode_job WHERE drama_id = ? AND status IN ('UPLOADING','QUEUED','PROCESSING','DELETING','DELETE_FAILED')";
        Integer count = number == null ? jdbc.queryForObject(sql, Integer.class, id)
            : jdbc.queryForObject(sql + " AND episode_number = ?", Integer.class, id, number);
        if (count != null && count > 0) throw new ResponseStatusException(HttpStatus.CONFLICT, "内容正在上传或转码，请等待任务结束");
    }

    /** 通用短文本校验，供上传和管理表单复用。 */
    
    
    
    /** 限制为非负安全整数；最终展示数量在服务端统计，客户端不能伪造实际互动量。 */
    
}
