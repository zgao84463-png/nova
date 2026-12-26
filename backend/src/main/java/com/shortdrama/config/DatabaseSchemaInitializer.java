package com.shortdrama.config;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import javax.annotation.PostConstruct;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** 增量创建后台字典和任务表，将现有类型标签导入字典，不覆盖已有业务数据。 */
@Component
public class DatabaseSchemaInitializer {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    public DatabaseSchemaInitializer(JdbcTemplate jdbc, ObjectMapper json) { this.jdbc = jdbc; this.json = json; }

    /** 启动时按元数据判断是否升级；数据库权限或 SQL 错误不会被静默吞掉。 */
    @PostConstruct
    public void ensureSchema() {
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_comment (id CHAR(32) PRIMARY KEY, drama_id INT NOT NULL, subject VARCHAR(255) NOT NULL, episode_number INT NULL, content TEXT NOT NULL, status VARCHAR(20) NOT NULL DEFAULT 'PENDING', created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP, reviewed_at TIMESTAMP NULL DEFAULT NULL, reviewed_by VARCHAR(255) NOT NULL DEFAULT '', review_reason VARCHAR(500) NOT NULL DEFAULT '', INDEX idx_comment_public(drama_id,status,created_at,id), INDEX idx_comment_review(status,created_at,id), INDEX idx_comment_created(created_at,id), INDEX idx_comment_author(subject,created_at), CONSTRAINT fk_comment_drama FOREIGN KEY(drama_id) REFERENCES nova_drama(id) ON DELETE CASCADE) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_comment_review (id BIGINT PRIMARY KEY AUTO_INCREMENT, comment_id CHAR(32) NOT NULL, from_status VARCHAR(20) NOT NULL, to_status VARCHAR(20) NOT NULL, reason VARCHAR(500) NOT NULL DEFAULT '', reviewer VARCHAR(255) NOT NULL, created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP, INDEX idx_comment_review_history(comment_id,id), CONSTRAINT fk_comment_review FOREIGN KEY(comment_id) REFERENCES nova_comment(id) ON DELETE CASCADE) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
        // 仅增加展示基数与点赞关系，不修改既有收藏和真实播放计数。
        for (String column : Arrays.asList("like_base", "favorite_base", "view_base")) {
            ensureDramaDisplayBase(column);
        }
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_like (subject VARCHAR(255) NOT NULL, drama_id INT NOT NULL, created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP, PRIMARY KEY(subject,drama_id), INDEX idx_nova_like_drama(drama_id), CONSTRAINT fk_nova_like_drama FOREIGN KEY(drama_id) REFERENCES nova_drama(id) ON DELETE CASCADE) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
        Integer statusColumn = jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema = DATABASE() AND table_name = 'nova_user' AND column_name = 'status'", Integer.class);
        if (statusColumn == null || statusColumn == 0)
            jdbc.execute("ALTER TABLE nova_user ADD COLUMN status VARCHAR(20) NOT NULL DEFAULT 'ACTIVE'");
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_catalog_sequence (name VARCHAR(20) PRIMARY KEY, next_id BIGINT NOT NULL) ENGINE=InnoDB");
        jdbc.update("INSERT INTO nova_catalog_sequence(name, next_id) SELECT 'DRAMA', COALESCE(MAX(id), 0) + 1 FROM nova_drama ON DUPLICATE KEY UPDATE next_id = GREATEST(next_id, VALUES(next_id))");
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_transcode_job (" +
            "id BIGINT PRIMARY KEY AUTO_INCREMENT, drama_id INT NOT NULL, episode_number INT NOT NULL, " +
            "title VARCHAR(160) NOT NULL, original_name VARCHAR(255) NOT NULL, source_path VARCHAR(1024) NOT NULL DEFAULT '', " +
            "output_path VARCHAR(1024), status VARCHAR(20) NOT NULL, progress INT NOT NULL DEFAULT 0, " +
            "error_message VARCHAR(1000), created_by VARCHAR(255) NOT NULL, " +
            "created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP, updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP, " +
            "INDEX idx_nova_job_status(status), CONSTRAINT fk_nova_job_drama FOREIGN KEY (drama_id) REFERENCES nova_drama(id)" +
            ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_taxonomy (" +
            "id BIGINT PRIMARY KEY AUTO_INCREMENT, kind VARCHAR(10) NOT NULL, name VARCHAR(40) NOT NULL, " +
            "UNIQUE KEY uk_nova_taxonomy(kind, name)) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_bin");
        // 整剧素材目录与片库分离：未绑定短剧也能保存整部原片，目录 ID 永不随重命名改变。
        // 独立图片索引避免浏览素材库时扫描视频和 HLS 分片。
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_image_asset (" +
            "id CHAR(32) PRIMARY KEY, name VARCHAR(255) NOT NULL, object_key VARCHAR(1024) NOT NULL, " +
            "mime VARCHAR(40) NOT NULL, size BIGINT NOT NULL, width INT NOT NULL, height INT NOT NULL, " +
            "created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP" +
            ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_media_series (" +
            "id CHAR(32) PRIMARY KEY, title VARCHAR(120) NOT NULL, image VARCHAR(2048) NOT NULL DEFAULT '', " +
            "description TEXT NOT NULL, drama_id INT NULL, created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP, " +
            "updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP, " +
            "CONSTRAINT fk_nova_series_drama FOREIGN KEY (drama_id) REFERENCES nova_drama(id) ON DELETE SET NULL" +
            ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_media_asset (" +
            "id CHAR(32) PRIMARY KEY, series_id CHAR(32) NOT NULL, number INT NOT NULL, title VARCHAR(160) NOT NULL, " +
            "original_name VARCHAR(255) NOT NULL, source_key VARCHAR(1024) NOT NULL, size BIGINT NOT NULL, " +
            "status VARCHAR(20) NOT NULL, job_id BIGINT NULL, error_message VARCHAR(1000) NULL, " +
            "created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP, updated_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP, " +
            "UNIQUE KEY uk_nova_asset_number(series_id,number), INDEX idx_nova_asset_job(job_id), " +
            "CONSTRAINT fk_nova_asset_series FOREIGN KEY (series_id) REFERENCES nova_media_series(id) ON DELETE CASCADE, " +
            "CONSTRAINT fk_nova_asset_job FOREIGN KEY (job_id) REFERENCES nova_transcode_job(id) ON DELETE SET NULL" +
            ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
        for (Map<String, Object> drama : jdbc.queryForList("SELECT genre, tags FROM nova_drama")) {
            String genre = Objects.toString(drama.get("genre"), "").trim();
            if (!genre.isEmpty()) add("GENRE", genre);
            try {
                List<String> tags = json.readValue(Objects.toString(drama.get("tags"), "[]"), new TypeReference<List<String>>() {});
                for (String tag : tags) if (tag != null && !tag.trim().isEmpty()) add("TAG", tag.trim());
            } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
                throw new IllegalStateException("已有短剧标签格式无效", e);
            }
        }
    }


    /** 共享片库时改 nova_shared_drama；独立片库时改 nova_drama。不覆盖已有列。 */
    private void ensureDramaDisplayBase(String column) {
        if (SharedCatalogContext.enabled()) {
            String schema = SharedCatalogContext.schema();
            if (jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=? AND table_name='nova_shared_drama' AND column_name=?", Integer.class, schema, column) == 0)
                jdbc.execute("ALTER TABLE `" + schema + "`.`nova_shared_drama` ADD COLUMN `" + column + "` BIGINT NOT NULL DEFAULT 0");
            return;
        }
        if (jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='nova_drama' AND column_name=?", Integer.class, column) == 0)
            jdbc.execute("ALTER TABLE nova_drama ADD COLUMN " + column + " BIGINT NOT NULL DEFAULT 0");
    }

    /** 幂等导入字典项目，重复启动不会生成重复名称。 */
    private void add(String kind, String name) {
        jdbc.update("INSERT INTO nova_taxonomy(kind, name) VALUES (?, ?) ON DUPLICATE KEY UPDATE id = id", kind, name);
    }
}
