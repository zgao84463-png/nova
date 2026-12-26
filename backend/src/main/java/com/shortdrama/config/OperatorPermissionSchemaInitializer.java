package com.shortdrama.config;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
@Component @Order(40)
public class OperatorPermissionSchemaInitializer implements CommandLineRunner {
    private final JdbcTemplate jdbc;
    public OperatorPermissionSchemaInitializer(JdbcTemplate jdbc){this.jdbc=jdbc;}
    @Override public void run(String... args){jdbc.execute("CREATE TABLE IF NOT EXISTS nova_operator_permission(operator_id BIGINT PRIMARY KEY,permissions TEXT NOT NULL,updated_at DATETIME(3) NOT NULL) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");}
}
