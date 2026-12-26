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

    /** Use the event table's indexed collation, not the server's current UTF-8 default. */
    public static String visitCollation(JdbcTemplate jdbc) {
        String name=String.valueOf(jdbc.queryForMap(
            "SHOW FULL COLUMNS FROM nova_ad_event WHERE Field='visit_id'").get("Collation"));
        if(!name.matches("utf8mb4_[A-Za-z0-9_]+"))throw new IllegalStateException("Unsupported event visit collation");
        return name;
    }

    @Override public void run(String... args) {
        for(String site:SiteWorkspaceContext.sites()) {
            try(SiteWorkspaceContext.Scope ignored=SiteWorkspaceContext.use(site)) {
                jdbc.execute("CREATE TABLE IF NOT EXISTS nova_playback_quality ("+
                    "visit_id CHAR(32) CHARACTER SET utf8mb4 COLLATE "+visitCollation(jdbc)+" PRIMARY KEY,created_at DATETIME(3) NOT NULL,link_id BIGINT NOT NULL,"+
                    "drama_id INT NOT NULL,operator_name VARCHAR(100) NOT NULL,channel VARCHAR(24) NOT NULL,"+
                    "device VARCHAR(12) NOT NULL,country VARCHAR(8) NOT NULL,playing_ms INT,frame_ms INT,"+
                    "blocked BOOLEAN NOT NULL DEFAULT FALSE,failed BOOLEAN NOT NULL DEFAULT FALSE,"+
                    "observed BOOLEAN NOT NULL DEFAULT FALSE,stalled BOOLEAN NOT NULL DEFAULT FALSE,"+
                    "cache_hit BOOLEAN,INDEX(created_at),INDEX ix_quality_link_time(link_id,created_at)) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
            }
        }
    }
}
