package com.shortdrama.config;

import javax.annotation.PostConstruct;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.context.annotation.DependsOn;

/** 幂等建表：Meta 机器人判定记录。只新增表，不修改已有表；回滚旧版本时保留无害。 */
@Component
@DependsOn("paymentFailureSchemaInitializer")
public class BotTrafficSchemaInitializer {
    private final JdbcTemplate jdbc;
    public BotTrafficSchemaInitializer(JdbcTemplate jdbc){this.jdbc=jdbc;}
    @PostConstruct public void init(){
        String collation=jdbc.queryForObject("SELECT collation_name FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='nova_payment_order' AND column_name='id'",String.class);
        if(collation==null||!collation.matches("utf8mb4_[A-Za-z0-9_]+"))throw new IllegalStateException("Unsupported payment collation");
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_bot_traffic (id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,created_at DATETIME(3) NOT NULL,action VARCHAR(8) NOT NULL,kind VARCHAR(24) NOT NULL,status SMALLINT NOT NULL DEFAULT 0,ip VARCHAR(64) NOT NULL DEFAULT '',country CHAR(2) NULL,method VARCHAR(10) NOT NULL DEFAULT '',host VARCHAR(128) NOT NULL DEFAULT '',path VARCHAR(512) NOT NULL DEFAULT '',ua VARCHAR(512) NOT NULL DEFAULT '',INDEX(created_at,id),INDEX(kind,created_at),INDEX(ip,created_at)) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE="+collation);
    }
}
