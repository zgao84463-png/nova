package com.shortdrama.service.impl;

import com.shortdrama.service.*;

import java.util.*;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** 短剧点赞与收藏展示数量：管理员基数加真实去重记录，状态变更使用数据库行锁串行处理。 */
@Service("engagementService")
public class EngagementServiceImpl implements EngagementService {
    @org.springframework.beans.factory.annotation.Autowired private com.shortdrama.service.SharedCatalogService sharedCatalog;
    private final JdbcTemplate jdbc;
    public EngagementServiceImpl(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    /** 批量统计片库互动，避免首页每张封面单独查询点赞、收藏数量。 */
    @Override
    public Map<Integer, long[]> counts(List<Integer> ids) {
        if(com.shortdrama.config.SharedCatalogContext.enabled()) return sharedCatalog.counts(ids);
        Map<Integer, long[]> result = new HashMap<>();
        if (ids.isEmpty()) return result;
        ids.forEach(id -> result.put(id, new long[2]));
        String placeholders = ids.stream().map(id -> "?").collect(Collectors.joining(","));
        String[] tables = {"nova_like", "nova_favorite"};
        for (int slot = 0; slot < tables.length; slot++) {
            for (Map<String,Object> row : jdbc.queryForList("SELECT drama_id,COUNT(*) AS total FROM " + tables[slot] + " WHERE drama_id IN (" + placeholders + ") GROUP BY drama_id", ids.toArray()))
                result.get(((Number) row.get("drama_id")).intValue())[slot] = ((Number) row.get("total")).longValue();
        }
        return result;
    }

    /** 查询展示数量与当前账号状态；匿名读取不创建新账号。 */
    @Override
    public Map<String,Object> summary(int id, String subject) {
        List<Map<String,Object>> rows = jdbc.queryForList("SELECT like_base,favorite_base FROM nova_drama WHERE id=?", id);
        if (rows.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "短剧不存在");
        long[] counts = counts(Collections.singletonList(id)).get(id);
        Map<String,Object> result = new LinkedHashMap<>();
        result.put("likeCount", ((Number) rows.get(0).get("like_base")).longValue() + counts[0]);
        result.put("favoriteCount", ((Number) rows.get(0).get("favorite_base")).longValue() + counts[1]);
        result.put("liked", subject != null && jdbc.queryForObject("SELECT COUNT(*) FROM nova_like WHERE subject=? AND drama_id=?", Integer.class, subject, id) > 0);
        result.put("saved", subject != null && jdbc.queryForObject("SELECT COUNT(*) FROM nova_favorite WHERE subject=? AND drama_id=?", Integer.class, subject, id) > 0);
        return result;
    }

    /** 设置目标状态而非盲目加减计数，重复提交和取消操作不会重复计数或产生负数。 */
    @Override
    @Transactional
    public Map<String,Object> like(int id, String subject, boolean enabled) {
        if (jdbc.queryForList("SELECT id FROM nova_drama WHERE id=? FOR UPDATE", id).isEmpty())
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "短剧不存在");
        if (enabled) jdbc.update("INSERT INTO nova_like(subject,drama_id) VALUES (?,?) ON DUPLICATE KEY UPDATE drama_id=VALUES(drama_id)", subject, id);
        else jdbc.update("DELETE FROM nova_like WHERE subject=? AND drama_id=?", subject, id);
        return summary(id, subject);
    }
}
