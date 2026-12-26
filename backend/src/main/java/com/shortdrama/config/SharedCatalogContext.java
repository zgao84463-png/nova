package com.shortdrama.config;

import com.shortdrama.utils.*;
import java.util.*;

/** The catalogue schema is explicit; demos must never read or write the shared production catalogue. */
public final class SharedCatalogContext {
    private SharedCatalogContext() {}
    public static boolean enabled() { return !DemoDataSourceContext.isDemo() && !FrontendOrigins.setting("APP_SHARED_CATALOG_SCHEMA").isEmpty(); }
    public static String schema() {
        String value=FrontendOrigins.setting("APP_SHARED_CATALOG_SCHEMA");
        if(!value.matches("[A-Za-z][A-Za-z0-9_]{0,63}"))throw new IllegalStateException("Invalid shared catalogue schema");
        return value;
    }
    public static String table(String name) {
        if(!name.matches("nova_shared_[a-z_]+"))throw new IllegalArgumentException("Invalid catalogue table");
        return "`"+schema()+"`.`"+name+"`";
    }
    public static Map<String,String> databases() {
        Map<String,String> out=new TreeMap<>();out.put(BillingSites.PRIMARY,schema());out.putAll(SiteWorkspaceContext.databases());return out;
    }
    public static String commentSql(String sql) {
        if(!enabled())return sql;
        for(String name:Arrays.asList("comment_like","comment_review","comment","episode","drama"))
            sql=sql.replaceAll("\\bnova_"+name+"\\b",java.util.regex.Matcher.quoteReplacement(table("nova_shared_"+name)));
        return sql.replaceAll("\\bnova_user\\b",java.util.regex.Matcher.quoteReplacement(table("nova_shared_actor")));
    }
}
