package com.shortdrama.config;

import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** 各站独立增加可空国家快照；保留旧 IP，历史无国家的记录不猜测或批量覆盖。 */
@Component
@Order(36)
public class TrafficCountrySchemaInitializer implements CommandLineRunner {
    private final JdbcTemplate jdbc;
    public TrafficCountrySchemaInitializer(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Override public void run(String... args) {
        for (String site : SiteWorkspaceContext.sites()) {
            try (SiteWorkspaceContext.Scope ignored = SiteWorkspaceContext.use(site)) {
                if (jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='nova_ad_visit' AND column_name='country_code'", Integer.class) == 0)
                    jdbc.execute("ALTER TABLE nova_ad_visit ADD COLUMN country_code CHAR(2) NULL, ALGORITHM=INPLACE, LOCK=NONE");
            }
        }
    }
}
