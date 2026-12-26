package com.shortdrama.service.impl;
import com.shortdrama.utils.AdminCatalogValidation;

import com.shortdrama.service.*;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import org.springframework.context.annotation.DependsOn;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** 类型与标签字典：保存独立项目，重命名和删除时同步短剧关联。 */
@Service("adminTaxonomyService")
@DependsOn("databaseSchemaInitializer")
public class AdminTaxonomyServiceImpl implements AdminTaxonomyService {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    public AdminTaxonomyServiceImpl(JdbcTemplate jdbc, ObjectMapper json) { this.jdbc = jdbc; this.json = json; }

    /** 查询字典及使用数量；标签以 JSON 数组方式精确匹配。 */
    @Override
    public List<Map<String, Object>> list() {
        List<Map<String, Object>> items = jdbc.queryForList("SELECT id, kind, name FROM nova_taxonomy ORDER BY kind, id");
        List<Map<String, Object>> dramas = jdbc.queryForList("SELECT genre, tags FROM nova_drama");
        for (Map<String, Object> item : items) {
            int count = 0;
            for (Map<String, Object> drama : dramas) {
                if ("GENRE".equals(item.get("kind")) ? item.get("name").equals(drama.get("genre"))
                    : labels(drama.get("tags")).contains(item.get("name"))) count++;
            }
            item.put("usageCount", count);
        }
        return items;
    }

    /** 返回前端选择器使用的名称数组。 */
    @Override
    public Map<String, Object> options() {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("genres", jdbc.queryForList("SELECT name FROM nova_taxonomy WHERE kind = 'GENRE' ORDER BY id", String.class));
        result.put("tags", jdbc.queryForList("SELECT name FROM nova_taxonomy WHERE kind = 'TAG' ORDER BY id", String.class));
        return result;
    }

    /** 新增字典项目；同类型重名返回可读的冲突提示。 */
    @Override
    @Transactional
    public Map<String, Object> create(String kind, String name) {
        checkKind(kind);
        String clean = AdminCatalogValidation.text(name, 40, "名称", true);
        GeneratedKeyHolder key = new GeneratedKeyHolder();
        try {
            jdbc.update(connection -> {
                java.sql.PreparedStatement statement = connection.prepareStatement(
                    "INSERT INTO nova_taxonomy(kind, name) VALUES (?, ?)", java.sql.Statement.RETURN_GENERATED_KEYS);
                statement.setString(1, kind); statement.setString(2, clean); return statement;
            }, key);
        } catch (DuplicateKeyException e) { throw new ResponseStatusException(HttpStatus.CONFLICT, "名称已存在"); }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("id", key.getKey()); result.put("kind", kind); result.put("name", clean); result.put("usageCount", 0);
        return result;
    }

    /** 保存短剧时自动登记新标签，已有名称保持不变。 */
    @Override
    public void ensure(String kind, String name) {
        jdbc.update("INSERT INTO nova_taxonomy(kind, name) VALUES (?, ?) ON DUPLICATE KEY UPDATE id = id", kind, name);
    }

    /** 锁定字典记录后重命名，同步替换所有短剧中的名称，避免出现旧关联。 */
    @Override
    @Transactional
    public void rename(long id, String name) {
        Map<String, Object> item = require(id);
        String clean = AdminCatalogValidation.text(name, 40, "名称", true);
        if (clean.equals(item.get("name"))) return;
        try { jdbc.update("UPDATE nova_taxonomy SET name = ? WHERE id = ?", clean, id); }
        catch (DuplicateKeyException e) { throw new ResponseStatusException(HttpStatus.CONFLICT, "名称已存在"); }
        replace(item, clean);
    }

    /** 删除类型会将短剧设为未分类；删除标签仅移除该标签。 */
    @Override
    @Transactional
    public void delete(long id) {
        Map<String, Object> item = require(id);
        replace(item, null);
        jdbc.update("DELETE FROM nova_taxonomy WHERE id = ?", id);
    }

    /** 将字典名称变更同步到短剧 JSON 标签或题材字段。 */
    private void replace(Map<String, Object> item, String next) {
        String old = (String) item.get("name");
        if ("GENRE".equals(item.get("kind"))) {
            jdbc.update("UPDATE nova_drama SET genre = ? WHERE genre = ?", next == null ? "" : next, old);
        } else {
            for (Map<String, Object> drama : jdbc.queryForList("SELECT id, tags FROM nova_drama FOR UPDATE")) {
                List<String> values = labels(drama.get("tags"));
                if (!values.contains(old)) continue;
                List<String> updated = new ArrayList<>();
                for (String value : values) {
                    String label = value.equals(old) ? next : value;
                    if (label != null && !updated.contains(label)) updated.add(label);
                }
                try { jdbc.update("UPDATE nova_drama SET tags = ? WHERE id = ?", json.writeValueAsString(updated), drama.get("id")); }
                catch (com.fasterxml.jackson.core.JsonProcessingException e) { throw new IllegalStateException("标签保存失败", e); }
            }
        }
    }

    /** 读取并锁定待修改记录。 */
    private Map<String, Object> require(long id) {
        List<Map<String, Object>> result = jdbc.queryForList("SELECT id, kind, name FROM nova_taxonomy WHERE id = ? FOR UPDATE", id);
        if (result.isEmpty()) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "类型或标签不存在");
        return result.get(0);
    }
    private void checkKind(String kind) {
        if (!"GENRE".equals(kind) && !"TAG".equals(kind)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "字典类型无效");
    }
    private List<String> labels(Object value) {
        try { return json.readValue(value == null ? "[]" : value.toString(), new TypeReference<List<String>>() {}); }
        catch (Exception e) { throw new IllegalStateException("数据库标签格式无效", e); }
    }
}