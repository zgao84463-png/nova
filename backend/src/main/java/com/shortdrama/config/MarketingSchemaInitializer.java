package com.shortdrama.config;

import com.shortdrama.service.MarketingAnalyticsService;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** 仅增加统计账本；不更改订单、像素回传和既有观看权限。 */
@Component @Order(38)
public class MarketingSchemaInitializer implements CommandLineRunner {
    private final JdbcTemplate jdbc;
    private final MarketingAnalyticsService analytics;
    public MarketingSchemaInitializer(JdbcTemplate jdbc,MarketingAnalyticsService analytics){this.jdbc=jdbc;this.analytics=analytics;}
    private String tableOptions(){
        String collation=jdbc.queryForObject("SELECT collation_name FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='nova_payment_order' AND column_name='subject'",String.class);
        if(collation==null||!collation.matches("utf8mb4_[A-Za-z0-9_]+"))throw new IllegalStateException("Unsupported payment subject collation");
        return " ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE="+collation;
    }
    private void initializeHiddenAccounts(String suffix){
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_marketing_hidden_account (operator_id BIGINT NOT NULL,account_id VARCHAR(100) NOT NULL,PRIMARY KEY(operator_id,account_id))"+suffix);
    }
    @Override public void run(String... args){
        String suffix=tableOptions();
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_marketing_account_total (operator_id BIGINT NOT NULL,account_id VARCHAR(100) NOT NULL,spend_day DATE NOT NULL,currency CHAR(3) NOT NULL,total_minor BIGINT NOT NULL,is_baseline BOOLEAN NOT NULL DEFAULT FALSE,updated_at DATETIME(3) NOT NULL,PRIMARY KEY(operator_id,account_id,spend_day,currency))"+suffix);
        for(String site:SiteWorkspaceContext.databases().keySet()){
            try(SiteWorkspaceContext.Scope ignored=SiteWorkspaceContext.use(site)){
                initializeHiddenAccounts(tableOptions());
            }
        }
        initializeHiddenAccounts(suffix);
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_marketing_spend (id BIGINT AUTO_INCREMENT PRIMARY KEY,operator_id BIGINT NOT NULL,spend_day DATE NOT NULL,dimension VARCHAR(8) NOT NULL,resource_id VARCHAR(100) NOT NULL,account_id VARCHAR(100) NOT NULL DEFAULT '',drama_id INT NULL,currency CHAR(3) NOT NULL,amount_minor BIGINT NOT NULL,updated_at DATETIME(3) NOT NULL,UNIQUE KEY uk_marketing_spend(operator_id,spend_day,dimension,resource_id,currency),INDEX idx_marketing_spend_day(spend_day,operator_id,dimension))"+suffix);
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_marketing_cohort (subject VARCHAR(255) PRIMARY KEY,operator_id BIGINT NOT NULL,account_id VARCHAR(100) NOT NULL DEFAULT '',drama_id INT NOT NULL,cohort_day DATE NOT NULL,first_visit CHAR(32) NOT NULL,captured_at DATETIME(3) NOT NULL,INDEX idx_marketing_cohort_day(cohort_day,operator_id,drama_id),INDEX idx_marketing_cohort_account(operator_id,account_id,cohort_day))"+suffix);
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_marketing_settings (id INT PRIMARY KEY,profit_roi DECIMAL(12,4) NOT NULL DEFAULT 1,watch_band DECIMAL(12,4) NOT NULL DEFAULT 0.1,zero_revenue_minor BIGINT NOT NULL DEFAULT 10000,high_spend_minor BIGINT NOT NULL DEFAULT 100000,low_roi DECIMAL(12,4) NOT NULL DEFAULT 0.2)"+suffix);
        jdbc.update("INSERT INTO nova_marketing_settings(id) VALUES (1) ON DUPLICATE KEY UPDATE id=id");
        if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='nova_payment_order' AND index_name='idx_marketing_paid'",Integer.class)==0)
            jdbc.execute("ALTER TABLE nova_payment_order ADD INDEX idx_marketing_paid(subject,status,paid_at,id), ALGORITHM=INPLACE, LOCK=NONE");
        analytics.initializeHistory();
    }
}
