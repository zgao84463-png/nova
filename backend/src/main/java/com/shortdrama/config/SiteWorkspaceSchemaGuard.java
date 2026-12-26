package com.shortdrama.config;

import java.util.*;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** Deployment prepares isolated schemas. Refuse incomplete databases instead of reading the old site. */
@Component @Order(99)
public class SiteWorkspaceSchemaGuard implements CommandLineRunner {
    private final JdbcTemplate jdbc;
    public SiteWorkspaceSchemaGuard(JdbcTemplate jdbc){this.jdbc=jdbc;}
    @Override public void run(String... args){
        String primary=jdbc.queryForObject("SELECT DATABASE()",String.class);
        Set<String> source=new HashSet<>(jdbc.queryForList("SELECT table_name FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name LIKE 'nova\\_%'",String.class));
        for(Map.Entry<String,String> entry:SiteWorkspaceContext.databases().entrySet())try(SiteWorkspaceContext.Scope ignored=SiteWorkspaceContext.use(entry.getKey())) {
            if(!entry.getValue().equals(jdbc.queryForObject("SELECT DATABASE()",String.class)))throw new IllegalStateException("Website database routing mismatch");
            Set<String> tables=new HashSet<>(jdbc.queryForList("SELECT table_name FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name LIKE 'nova\\_%'",String.class));
            if(!tables.containsAll(source))throw new IllegalStateException("Website schema upgrade is incomplete");
            for(String table:source){
                List<String> expected=jdbc.queryForList("SELECT CONCAT(column_name,':',column_type,':',is_nullable) FROM information_schema.columns WHERE table_schema=? AND table_name=? ORDER BY ordinal_position",String.class,primary,table);
                List<String> actual=jdbc.queryForList("SELECT CONCAT(column_name,':',column_type,':',is_nullable) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name=? ORDER BY ordinal_position",String.class,table);
                if(!expected.equals(actual))throw new IllegalStateException("Website schema columns differ: "+table);
            }
            for(String table:Arrays.asList("nova_ad_operator","nova_operator_permission","nova_stripe_account_profile","nova_stripe_account_audit")){
                Map<String,Object> view=jdbc.queryForMap("SELECT is_updatable,view_definition FROM information_schema.views WHERE table_schema=DATABASE() AND table_name=?",table);
                String definition=Objects.toString(view.get("view_definition"),"");
                if(!"YES".equals(view.get("is_updatable"))||!definition.contains("`"+primary+"`.`"+table+"`"))throw new IllegalStateException("Shared website view does not reference primary data");
            }
            for(String table:Arrays.asList("nova_stripe_settings","nova_marketing_settings","nova_homepage"))if(jdbc.queryForObject("SELECT COUNT(*) FROM "+table+" WHERE id=1",Integer.class)!=1)throw new IllegalStateException("Website singleton configuration missing");
        }
    }
}
