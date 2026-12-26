package com.shortdrama.config;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component @Order(82)
public class DisputeSchema implements CommandLineRunner {
    private final JdbcTemplate jdbc;
    public DisputeSchema(JdbcTemplate jdbc){this.jdbc=jdbc;}
    public void run(String... args){
        for(String site:SiteWorkspaceContext.sites())try(SiteWorkspaceContext.Scope ignored=SiteWorkspaceContext.use(site)){
            String end=" ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci";
            jdbc.execute("CREATE TABLE IF NOT EXISTS nova_dispute_case ("+
                "case_key CHAR(32) PRIMARY KEY,dispute_id VARCHAR(128) CHARACTER SET ascii COLLATE ascii_bin NOT NULL UNIQUE,"+
                "profile_id VARCHAR(32) NOT NULL,site VARCHAR(128) NOT NULL,order_id VARCHAR(32) NOT NULL,"+
                "charge_id VARCHAR(128) NOT NULL,payment_intent VARCHAR(128) NOT NULL,invoice_id VARCHAR(128) NOT NULL,"+
                "status VARCHAR(64) NOT NULL,reason VARCHAR(80) NOT NULL,brand VARCHAR(48) NOT NULL,case_type VARCHAR(48) NOT NULL,"+
                "created BIGINT NOT NULL,due BIGINT NULL,amount BIGINT NOT NULL,currency VARCHAR(12) NOT NULL,"+
                "facts TEXT NOT NULL,seen BIGINT NOT NULL,INDEX idx_dispute_time(created,case_key),INDEX idx_dispute_queue(status,due))"+end);
            jdbc.execute("CREATE TABLE IF NOT EXISTS nova_dispute_history (id BIGINT AUTO_INCREMENT PRIMARY KEY,"+
                "case_key CHAR(32) NOT NULL,status VARCHAR(64) NOT NULL,submissions INT NOT NULL,observed BIGINT NOT NULL,INDEX(case_key,id))"+end);
            jdbc.execute("CREATE TABLE IF NOT EXISTS nova_dispute_access (id INT PRIMARY KEY,password_hash VARCHAR(100) NOT NULL,"+
                "version_no BIGINT NOT NULL,expires BIGINT NOT NULL,last_login BIGINT NULL,changed BIGINT NOT NULL)"+end);
            jdbc.execute("CREATE TABLE IF NOT EXISTS nova_dispute_sync (profile_id VARCHAR(32) PRIMARY KEY,last_attempt BIGINT NOT NULL,"+
                "last_success BIGINT NULL,problem VARCHAR(64) NOT NULL,records_seen INT NOT NULL DEFAULT 0)"+end);
        }
    }
}
