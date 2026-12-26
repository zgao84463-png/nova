package com.shortdrama.config;

import java.util.*;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Refuse partial catalogue migrations before the application accepts traffic. */
@Component @Order(100)
public class SharedCatalogSchemaGuard implements CommandLineRunner {
    private final JdbcTemplate jdbc;
    public SharedCatalogSchemaGuard(JdbcTemplate jdbc){this.jdbc=jdbc;}
    @Override public void run(String... args){
        if(!SharedCatalogContext.enabled())return;
        if(!SharedCatalogContext.schema().equals(jdbc.queryForObject("SELECT DATABASE()",String.class)))throw new IllegalStateException("Shared catalogue must use the primary schema");
        long expected=jdbc.queryForObject("SELECT COUNT(*) FROM "+SharedCatalogContext.table("nova_shared_drama"),Long.class);
        for(Map.Entry<String,String> site:SharedCatalogContext.databases().entrySet()){
            String schema=site.getValue();
            for(String[] view:new String[][]{{"nova_drama","nova_shared_drama"},{"nova_episode","nova_shared_episode"},{"nova_taxonomy","nova_shared_taxonomy"}}){
                Map<String,Object> row=jdbc.queryForMap("SELECT is_updatable,view_definition FROM information_schema.views WHERE table_schema=? AND table_name=?",schema,view[0]);
                String sql=Objects.toString(row.get("view_definition"),"");
                if(!"YES".equals(row.get("is_updatable"))||!sql.contains(SharedCatalogContext.table(view[1])))throw new IllegalStateException("Shared catalogue view mismatch: "+view[0]);
            }
            long actual=jdbc.queryForObject("SELECT COUNT(*) FROM `"+schema+"`.nova_catalog_local l JOIN "+SharedCatalogContext.table("nova_shared_drama")+" d ON d.id=l.shared_id",Long.class);
            if(actual!=expected)throw new IllegalStateException("Shared catalogue mapping incomplete");
        }
    }
}
