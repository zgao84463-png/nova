package com.shortdrama.config;

import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.stereotype.Component;

/** Independent, additive schema also used by the release preflight and isolated test databases. */
@Component
@Order(41)
public class StudioAccessSchema implements CommandLineRunner {
    private final DataSource primary;

    public StudioAccessSchema(@Qualifier("productionDataSource") DataSource primary) {
        this.primary = primary;
    }

    @Override public void run(String... args) {
        new ResourceDatabasePopulator(new ClassPathResource("db/studio-rbac-v1.sql")).execute(primary);
    }
}
