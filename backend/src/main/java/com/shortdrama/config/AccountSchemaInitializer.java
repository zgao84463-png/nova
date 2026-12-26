package com.shortdrama.config;

import javax.annotation.PostConstruct;
import org.springframework.context.annotation.DependsOn;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** 增量创建邮箱凭据、游客身份、行为与登录限流表，不修改原有 Google 身份。 */
@Component
@DependsOn("billingSchemaInitializer")
public class AccountSchemaInitializer {
    private final JdbcTemplate jdbc;
    public AccountSchemaInitializer(JdbcTemplate jdbc) { this.jdbc=jdbc; }
    @PostConstruct public void init() {
        if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='nova_user' AND column_name='account_kind'",Integer.class)==0)
            jdbc.execute("ALTER TABLE nova_user ADD COLUMN account_kind VARCHAR(20) NOT NULL DEFAULT 'GOOGLE'");
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_email_account (email VARCHAR(254) COLLATE utf8mb4_bin PRIMARY KEY,subject VARCHAR(255) CHARACTER SET ascii COLLATE ascii_bin NOT NULL UNIQUE,password_hash VARCHAR(100) NOT NULL,CONSTRAINT fk_nova_email_user FOREIGN KEY(subject) REFERENCES nova_user(subject) ON DELETE CASCADE) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_guest_identity (token_hash CHAR(64) PRIMARY KEY,subject VARCHAR(255) NOT NULL UNIQUE,claimed BOOLEAN NOT NULL DEFAULT FALSE,expires_at DATETIME(3) NOT NULL) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_account_activity (id BIGINT AUTO_INCREMENT PRIMARY KEY,subject VARCHAR(255) NOT NULL,event_name VARCHAR(40) NOT NULL,content_id VARCHAR(100) NOT NULL DEFAULT '',created_at DATETIME(3) NOT NULL,INDEX(subject,created_at)) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
        for (String site : SiteWorkspaceContext.sites()) {
            try (SiteWorkspaceContext.Scope ignored = SiteWorkspaceContext.use(site)) {
                if (jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema=DATABASE()" +
                        " AND table_name='nova_account_activity' AND index_name='idx_activity_registration'", Integer.class) == 0)
                    jdbc.execute("ALTER TABLE nova_account_activity ADD INDEX idx_activity_registration(event_name,content_id), ALGORITHM=INPLACE, LOCK=NONE");
            }
        }
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_auth_rate (rate_key CHAR(64) PRIMARY KEY,window_at DATETIME(3) NOT NULL,attempts INT NOT NULL) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
    }
}
