package com.shortdrama.config;

import javax.annotation.PostConstruct;
import org.springframework.context.annotation.DependsOn;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Additive upgrade: existing comments remain top-level comments, with no fabricated likes. */
@Component
@DependsOn("databaseSchemaInitializer")
public class CommentThreadSchemaInitializer {
    private final JdbcTemplate jdbc;
    public CommentThreadSchemaInitializer(JdbcTemplate jdbc) { this.jdbc = jdbc; }
    @PostConstruct public void init() {
        String collation = jdbc.queryForObject("SELECT collation_name FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='nova_comment' AND column_name='id'", String.class);
        if (collation == null || !collation.matches("utf8mb4_[A-Za-z0-9_]+")) throw new IllegalStateException("Unsupported comment collation");
        for (String name : new String[]{"parent_id", "reply_to_id"})
            if (jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='nova_comment' AND column_name=?", Integer.class, name) == 0)
                jdbc.execute("ALTER TABLE nova_comment ADD COLUMN " + name + " CHAR(32) CHARACTER SET utf8mb4 COLLATE " + collation + " NULL");
        if (jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='nova_comment' AND index_name='idx_comment_thread'", Integer.class) == 0)
            jdbc.execute("ALTER TABLE nova_comment ADD INDEX idx_comment_thread(parent_id,status,created_at,id)");
        for (String[] fk : new String[][]{{"fk_comment_parent","parent_id","CASCADE"},{"fk_comment_reply_to","reply_to_id","SET NULL"}})
            if (jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.table_constraints WHERE constraint_schema=DATABASE() AND table_name='nova_comment' AND constraint_name=?", Integer.class, fk[0]) == 0)
                jdbc.execute("ALTER TABLE nova_comment ADD CONSTRAINT " + fk[0] + " FOREIGN KEY(" + fk[1] + ") REFERENCES nova_comment(id) ON DELETE " + fk[2]);
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_comment_like (comment_id CHAR(32) NOT NULL,subject VARCHAR(255) NOT NULL,created_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,PRIMARY KEY(comment_id,subject),INDEX idx_comment_like_subject(subject),CONSTRAINT fk_comment_like_comment FOREIGN KEY(comment_id) REFERENCES nova_comment(id) ON DELETE CASCADE) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=" + collation);
    }
}
