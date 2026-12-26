package com.shortdrama.config;

import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import com.shortdrama.service.FirstConversionService;

/** 投流增量建表：与原有账户、订单隔离，不覆盖历史业务数据。所有时间均保存为 UTC。 */
@Component
@Order(30)
public class TrafficSchemaInitializer implements CommandLineRunner {
    private final JdbcTemplate jdbc;
    private final FirstConversionService first;
    public TrafficSchemaInitializer(JdbcTemplate jdbc,FirstConversionService first) { this.jdbc=jdbc;this.first=first; }
    @Override public void run(String... args) {
        String suffix=" ENGINE=InnoDB DEFAULT CHARSET=utf8mb4";
        // 弹窗记录独立于广告触点，自然流量也可保存；唯一请求键保证网络重试不重复计数。
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_paywall_view (id CHAR(32) PRIMARY KEY,subject VARCHAR(255) NOT NULL,request_key VARCHAR(64) NOT NULL,kind VARCHAR(10) NOT NULL,content_id VARCHAR(80) NOT NULL,created_at DATETIME(3) NOT NULL,UNIQUE(subject,request_key),INDEX(subject,created_at))"+suffix);
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_ad_product (id BIGINT AUTO_INCREMENT PRIMARY KEY,name VARCHAR(80) NOT NULL,enabled BOOLEAN NOT NULL DEFAULT TRUE)"+suffix);
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_ad_pixel (id BIGINT AUTO_INCREMENT PRIMARY KEY,product_id BIGINT NOT NULL,name VARCHAR(80) NOT NULL,platform VARCHAR(20) NOT NULL,pixel_code VARCHAR(100) NOT NULL,secret TEXT NOT NULL,test_code VARCHAR(100) NOT NULL DEFAULT '',enabled BOOLEAN NOT NULL DEFAULT FALSE,INDEX(product_id))"+suffix);
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_ad_link (id BIGINT AUTO_INCREMENT PRIMARY KEY,traffic_id VARCHAR(40) NOT NULL UNIQUE,name VARCHAR(100) NOT NULL,platform VARCHAR(20) NOT NULL,account VARCHAR(100) NOT NULL DEFAULT '',operator_name VARCHAR(80) NOT NULL DEFAULT '',product_id BIGINT NOT NULL,pixel_id BIGINT NULL,drama_id INT NOT NULL,episode INT NOT NULL DEFAULT 1,remark VARCHAR(500) NOT NULL DEFAULT '',enabled BOOLEAN NOT NULL DEFAULT TRUE,deleted BOOLEAN NOT NULL DEFAULT FALSE,created_at DATETIME(3) NOT NULL)"+suffix);
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_ad_visitor (id CHAR(32) PRIMARY KEY,first_visit CHAR(32) NULL,last_visit CHAR(32) NULL,consent BOOLEAN NOT NULL DEFAULT TRUE,updated_at DATETIME(3) NOT NULL)"+suffix);
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_ad_visit (id CHAR(32) PRIMARY KEY,visitor_id CHAR(32) NOT NULL,link_id BIGINT NOT NULL,params TEXT NOT NULL,source_url VARCHAR(1000) NOT NULL,ip VARCHAR(80) NOT NULL,ua VARCHAR(512) NOT NULL,created_at DATETIME(3) NOT NULL,INDEX(link_id,created_at),INDEX(visitor_id,created_at))"+suffix);
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_ad_user (subject VARCHAR(255) PRIMARY KEY,first_visit CHAR(32) NOT NULL,last_visit CHAR(32) NOT NULL)"+suffix);
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_ad_order (order_id CHAR(32) PRIMARY KEY,visit_id CHAR(32) NOT NULL,created_at DATETIME(3) NOT NULL)"+suffix);
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_ad_event (id CHAR(32) PRIMARY KEY,dedupe_key VARCHAR(191) NOT NULL UNIQUE,event_name VARCHAR(40) NOT NULL,visit_id CHAR(32) NOT NULL,link_id BIGINT NOT NULL,subject VARCHAR(255) NOT NULL DEFAULT '',order_id CHAR(32) NOT NULL DEFAULT '',value_minor INT NOT NULL DEFAULT 0,currency CHAR(3) NOT NULL DEFAULT 'USD',mode VARCHAR(20) NOT NULL,content_id VARCHAR(80) NOT NULL DEFAULT '',created_at DATETIME(3) NOT NULL,INDEX(link_id,created_at),INDEX(visit_id))"+suffix);
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_ad_delivery (id BIGINT AUTO_INCREMENT PRIMARY KEY,event_id CHAR(32) NOT NULL,pixel_id BIGINT NOT NULL,status VARCHAR(20) NOT NULL DEFAULT 'PENDING',attempts INT NOT NULL DEFAULT 0,next_attempt DATETIME(3) NOT NULL,message VARCHAR(250) NOT NULL DEFAULT '',updated_at DATETIME(3) NOT NULL,UNIQUE(event_id,pixel_id),INDEX(status,next_attempt))"+suffix);
        if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='nova_ad_delivery' AND column_name='lease_token'",Integer.class)==0)jdbc.execute("ALTER TABLE nova_ad_delivery ADD COLUMN lease_token CHAR(32) NULL");
        // 历史生产表可能使用 unicode_ci，本地新表可能使用 general_ci；跨表比较必须一致。
        String collation=jdbc.queryForObject("SELECT table_collation FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='nova_ad_event'",String.class);
        if(collation==null||!collation.matches("utf8mb4_[a-zA-Z0-9_]+"))throw new IllegalStateException("Unsupported traffic table collation");
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_ad_first_conversion (subject VARCHAR(255) NOT NULL,event_name VARCHAR(40) NOT NULL,channel VARCHAR(10) NOT NULL,event_id CHAR(32) NULL,occurred_at DATETIME(3) NOT NULL,PRIMARY KEY(subject,event_name,channel))"+suffix+" COLLATE="+collation);
        if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='nova_ad_first_conversion' AND collation_name IS NOT NULL AND collation_name<>?",Integer.class,collation)>0)
            jdbc.execute("ALTER TABLE nova_ad_first_conversion CONVERT TO CHARACTER SET utf8mb4 COLLATE "+collation);
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_ad_first_migration (id INT PRIMARY KEY,completed BOOLEAN NOT NULL DEFAULT FALSE)"+suffix);
        if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema=DATABASE() AND table_name='nova_ad_event' AND index_name='idx_account_conversion'",Integer.class)==0)jdbc.execute("ALTER TABLE nova_ad_event ADD INDEX idx_account_conversion(subject,event_name,created_at)");
        first.initializeHistory();
    }
}
