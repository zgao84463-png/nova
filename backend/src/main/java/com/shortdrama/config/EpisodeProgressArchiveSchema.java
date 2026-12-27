package com.shortdrama.config;

import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** V1, additive only. An explicit shared episode removal is the only archive writer. */
@Component
@Order(98)
public class EpisodeProgressArchiveSchema implements CommandLineRunner {
    private final JdbcTemplate jdbc;
    public EpisodeProgressArchiveSchema(JdbcTemplate jdbc) { this.jdbc=jdbc; }

    @Override public void run(String... args) {
        if(!SharedCatalogContext.enabled())return;
        for(String site:SharedCatalogContext.databases().keySet()) {
            try(SiteWorkspaceContext.Scope ignored=SiteWorkspaceContext.use(site)) {
                String collation=jdbc.queryForObject("SELECT collation_name FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='nova_user' AND column_name='subject'",String.class);
                if(collation==null || !collation.matches("(ascii|utf8mb4|utf8mb3|utf8)_[A-Za-z0-9_]+"))
                    throw new IllegalStateException("Unsupported viewer identifier collation");
                jdbc.execute("CREATE TABLE IF NOT EXISTS nova_episode_progress_archive ("+
                    "episode_id INT NOT NULL,drama_id INT NOT NULL,episode_number INT NOT NULL,"+
                    "subject VARCHAR(255) CHARACTER SET "+collation.split("_")[0]+" COLLATE "+collation+" NOT NULL,"+
                    "seconds DOUBLE NOT NULL,updated_at TIMESTAMP NOT NULL,retired_at TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP,"+
                    "PRIMARY KEY(episode_id,subject),INDEX idx_archived_episode(drama_id,episode_number),"+
                    "FOREIGN KEY(subject) REFERENCES nova_user(subject) ON DELETE CASCADE"+
                    ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
            }
        }
    }
}
