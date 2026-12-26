package com.shortdrama.config;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
@Component @Order(39)
public class CatalogTitleSchemaInitializer implements CommandLineRunner {
    private final JdbcTemplate jdbc;
    public CatalogTitleSchemaInitializer(JdbcTemplate jdbc){this.jdbc=jdbc;}
    @Override public void run(String... args){
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_catalog_chinese_title (drama_id INT PRIMARY KEY,source_title VARCHAR(160) NOT NULL,chinese_title VARCHAR(240) NOT NULL DEFAULT '',attempts INT NOT NULL DEFAULT 0,next_attempt DATETIME(3) NOT NULL,updated_at DATETIME(3) NOT NULL) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
        jdbc.update("INSERT IGNORE INTO nova_catalog_chinese_title(drama_id,source_title,next_attempt,updated_at) SELECT 0,CAST(COALESCE(MAX(id),0) AS CHAR),UTC_TIMESTAMP(3),UTC_TIMESTAMP(3) FROM nova_drama");
    }
}
