package com.shortdrama.config;

import javax.annotation.PostConstruct;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.context.annotation.DependsOn;

@Component
@DependsOn("stripeSchemaInitializer")
public class PaymentFailureSchemaInitializer {
    private final JdbcTemplate jdbc;
    public PaymentFailureSchemaInitializer(JdbcTemplate jdbc){this.jdbc=jdbc;}
    @PostConstruct public void init(){
        String collation=jdbc.queryForObject("SELECT collation_name FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='nova_payment_order' AND column_name='id'",String.class);
        if(collation==null||!collation.matches("utf8mb4_[A-Za-z0-9_]+"))throw new IllegalStateException("Unsupported payment collation");
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_payment_failure (id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,dedupe_key VARCHAR(160) NOT NULL UNIQUE,order_id CHAR(32) NULL,subject VARCHAR(255) NULL,environment VARCHAR(8) NOT NULL,source VARCHAR(16) NOT NULL,stage VARCHAR(32) NOT NULL,event_type VARCHAR(100) NOT NULL DEFAULT '',code VARCHAR(100) NOT NULL DEFAULT '',decline_code VARCHAR(100) NOT NULL DEFAULT '',error_type VARCHAR(100) NOT NULL DEFAULT '',message VARCHAR(700) NOT NULL DEFAULT '',reason VARCHAR(255) NOT NULL,advice VARCHAR(255) NOT NULL,request_id VARCHAR(100) NOT NULL DEFAULT '',payment_intent_id VARCHAR(100) NOT NULL DEFAULT '',invoice_id VARCHAR(100) NOT NULL DEFAULT '',subscription_id VARCHAR(100) NOT NULL DEFAULT '',amount_minor BIGINT NULL,currency VARCHAR(8) NOT NULL DEFAULT '',attempt_count INT NULL,next_retry_at DATETIME(3) NULL,happened_at DATETIME(3) NOT NULL,created_at DATETIME(3) NOT NULL,INDEX(order_id,id),INDEX(subject,created_at),INDEX(happened_at,id),INDEX(environment,source)) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE="+collation);
    }
}
