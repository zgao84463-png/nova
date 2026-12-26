package com.shortdrama.config;

import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component
@Order(38)
public class PlaybackQualitySchema implements CommandLineRunner {
    private final JdbcTemplate jdbc;
    public PlaybackQualitySchema(JdbcTemplate jdbc) { this.jdbc=jdbc; }

    @Override public void run(String... args) {
        for(String site:SiteWorkspaceContext.sites()) {
            try(SiteWorkspaceContext.Scope ignored=SiteWorkspaceContext.use(site)) {
                jdbc.execute("CREATE TABLE IF NOT EXISTS nova_playback_quality ("+
                    "visit_id CHAR(32) PRIMARY KEY,created_at DATETIME(3) NOT NULL,link_id BIGINT NOT NULL,"+
                    "drama_id INT NOT NULL,operator_name VARCHAR(100) NOT NULL,channel VARCHAR(24) NOT NULL,"+
                    "device VARCHAR(12) NOT NULL,country VARCHAR(8) NOT NULL,playing_ms INT,frame_ms INT,"+
                    "blocked BOOLEAN NOT NULL DEFAULT FALSE,failed BOOLEAN NOT NULL DEFAULT FALSE,"+
                    "observed BOOLEAN NOT NULL DEFAULT FALSE,stalled BOOLEAN NOT NULL DEFAULT FALSE,"+
                    "cache_hit BOOLEAN,INDEX(created_at)) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
            }
        }
    }
}
