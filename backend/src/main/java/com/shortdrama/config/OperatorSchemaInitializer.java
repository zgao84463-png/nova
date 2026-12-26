package com.shortdrama.config;

import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** 增量维护投手及资源归属；历史共享配置不自动转让给子账户。 */
@Component
@Order(36)
public class OperatorSchemaInitializer implements CommandLineRunner {
    private final JdbcTemplate jdbc;
    public OperatorSchemaInitializer(JdbcTemplate jdbc) {this.jdbc=jdbc;}
    @Override public void run(String... args) {
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_ad_operator (id BIGINT AUTO_INCREMENT PRIMARY KEY,username VARCHAR(64) NOT NULL UNIQUE,name VARCHAR(80) NOT NULL,password_hash VARCHAR(100) NOT NULL,enabled BOOLEAN NOT NULL DEFAULT TRUE,session_version BIGINT NOT NULL DEFAULT 1,failed_attempts INT NOT NULL DEFAULT 0,locked_until DATETIME(3) NULL,created_at DATETIME(3) NOT NULL,last_login DATETIME(3) NULL) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
        if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='nova_ad_link' AND column_name='operator_id'",Integer.class)==0)
            jdbc.execute("ALTER TABLE nova_ad_link ADD COLUMN operator_id BIGINT NULL, ADD INDEX idx_ad_link_operator (operator_id), ALGORITHM=INPLACE, LOCK=NONE");
        for(String table:new String[]{"nova_ad_product","nova_ad_pixel"})
            if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name=? AND column_name='operator_id'",Integer.class,table)==0)
                jdbc.execute("ALTER TABLE "+table+" ADD COLUMN operator_id BIGINT NULL, ADD INDEX idx_operator (operator_id), ALGORITHM=INPLACE, LOCK=NONE");
    }
}
