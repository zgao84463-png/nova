package com.shortdrama.config;

import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

@Component @Order(39)
public class ManualAttributionSchema implements CommandLineRunner {
    private final JdbcTemplate jdbc;
    private final DemoAdminProperties demo;
    public ManualAttributionSchema(JdbcTemplate jdbc, DemoAdminProperties demo){this.jdbc=jdbc;this.demo=demo;}
    private void create(String schema){
        String db=schema.isEmpty()?jdbc.queryForObject("SELECT DATABASE()",String.class):demo.getSchema();
        String collation=jdbc.queryForObject("SELECT collation_name FROM information_schema.columns WHERE table_schema=? AND table_name='nova_payment_order' AND column_name='subject'",String.class,db);
        if(collation==null||!collation.matches("utf8mb4_[a-zA-Z0-9_]+"))throw new IllegalStateException("Unsupported payment schema");
        jdbc.execute("CREATE TABLE IF NOT EXISTS "+schema+"nova_manual_attribution ("+
            "subject VARCHAR(255) PRIMARY KEY,assignment_id CHAR(32) NOT NULL UNIQUE,link_id BIGINT NOT NULL,"+
            "operator_id BIGINT NOT NULL,drama_id INT NOT NULL,reason VARCHAR(255) NOT NULL,assigned_by VARCHAR(128) NOT NULL,"+
            "assigned_at DATETIME(3) NOT NULL,order_count INT NOT NULL,paid_count INT NOT NULL,order_ids MEDIUMTEXT NOT NULL,"+
            "INDEX idx_manual_owner(operator_id,drama_id)) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE="+collation);
        String current=jdbc.queryForObject("SELECT table_collation FROM information_schema.tables WHERE table_schema=? AND table_name='nova_manual_attribution'",String.class,db);
        if(!collation.equals(current))jdbc.execute("ALTER TABLE "+schema+"nova_manual_attribution CONVERT TO CHARACTER SET utf8mb4 COLLATE "+collation);
    }
    @Override public void run(String... args){
        for(String site:SiteWorkspaceContext.sites())try(SiteWorkspaceContext.Scope scope=SiteWorkspaceContext.use(site)){create("");}
        if(demo.isEnabled() && jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=? AND table_name='nova_ad_order'",Integer.class,demo.getSchema())>0)
            create(DemoAdminProperties.identifier(demo.getSchema())+".");
    }
}
