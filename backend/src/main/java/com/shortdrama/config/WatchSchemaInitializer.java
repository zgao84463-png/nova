package com.shortdrama.config;

import javax.annotation.PostConstruct;
import org.springframework.context.annotation.DependsOn;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Additive playback measurement; old progress rows are not fabricated into sessions. */
@Component
@DependsOn("accountSchemaInitializer")
public class WatchSchemaInitializer {
    private final JdbcTemplate jdbc;
    public WatchSchemaInitializer(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @PostConstruct public void init() {
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_watch_session (" +
            "id CHAR(32) CHARACTER SET ascii COLLATE ascii_bin PRIMARY KEY," +
            "subject VARCHAR(255) CHARACTER SET ascii COLLATE ascii_bin NOT NULL," +
            "drama_id INT NOT NULL,episode_number INT NOT NULL,sequence_number INT NOT NULL," +
            "position_seconds DECIMAL(12,3) NOT NULL DEFAULT 0,max_position_seconds DECIMAL(12,3) NOT NULL DEFAULT 0," +
            "duration_seconds DECIMAL(12,3) NOT NULL DEFAULT 0,watched_seconds DECIMAL(12,3) NOT NULL DEFAULT 0," +
            "last_event VARCHAR(24) NOT NULL,exit_reason VARCHAR(24) NULL," +
            "started_at DATETIME(3) NOT NULL,occurred_at DATETIME(3) NOT NULL,ended_at DATETIME(3) NULL," +
            "received_at DATETIME(3) NOT NULL,updated_at DATETIME(3) NOT NULL," +
            "INDEX idx_watch_time(started_at,drama_id),INDEX idx_watch_drama(drama_id,started_at,episode_number)," +
            "INDEX idx_watch_user(subject,started_at),INDEX idx_watch_rate(subject,received_at)," +
            "CONSTRAINT fk_watch_drama FOREIGN KEY(drama_id) REFERENCES nova_drama(id) ON DELETE CASCADE" +
            ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
        if (jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='nova_watch_session' AND index_name='idx_watch_rate'", Integer.class) == 0)
            jdbc.execute("ALTER TABLE nova_watch_session ADD INDEX idx_watch_rate(subject,received_at)");
        if (jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='nova_account_activity' AND column_name='watch_session_id'", Integer.class) == 0)
            jdbc.execute("ALTER TABLE nova_account_activity ADD COLUMN watch_session_id CHAR(32) CHARACTER SET ascii COLLATE ascii_bin NULL");
        if (jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='nova_account_activity' AND index_name='idx_activity_watch'", Integer.class) == 0)
            jdbc.execute("ALTER TABLE nova_account_activity ADD UNIQUE INDEX idx_activity_watch(watch_session_id,event_name)");
    }
}
