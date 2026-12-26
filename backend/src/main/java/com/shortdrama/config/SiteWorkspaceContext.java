package com.shortdrama.config;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.shortdrama.utils.BillingSites;
import com.shortdrama.utils.FrontendOrigins;
import java.nio.file.Path;
import java.util.*;

/** Explicit database scopes, also propagated to workers. Unknown sites never fall back to production. */
public final class SiteWorkspaceContext {
    private static final ThreadLocal<String> CURRENT=new ThreadLocal<>();
    private static volatile String cachedSetting;
    private static volatile Map<String,String> cachedDatabases=Collections.emptyMap();
    private SiteWorkspaceContext(){}
    public static synchronized Map<String,String> databases(){
        String setting=FrontendOrigins.setting("APP_SITE_DATABASES");
        if(setting.equals(cachedSetting))return cachedDatabases;
        if(setting.trim().isEmpty()){cachedDatabases=Collections.emptyMap();cachedSetting=setting;return cachedDatabases;}
        try {
            Map<String,String> values=new ObjectMapper().readValue(setting,new TypeReference<LinkedHashMap<String,String>>(){});
            Set<String> schemas=new HashSet<>();
            for(Map.Entry<String,String> entry:values.entrySet()) {
                if(!entry.getKey().matches("[a-z0-9]+(?:[.-][a-z0-9]+)*\\.[a-z]{2,}")||!BillingSites.keys().contains(entry.getKey())||BillingSites.PRIMARY.equals(entry.getKey())||!entry.getValue().matches("[a-zA-Z][a-zA-Z0-9_]{0,63}")||!schemas.add(entry.getValue()))throw new IllegalArgumentException("Invalid website database configuration");
            }
            cachedDatabases=Collections.unmodifiableMap(values);cachedSetting=setting;return cachedDatabases;
        }catch(Exception e){throw new IllegalStateException("Website database configuration is invalid",e);}
    }
    public static boolean enabled(){return !databases().isEmpty();}
    public static String current(){return Objects.toString(CURRENT.get(),BillingSites.PRIMARY);}
    public static List<String> sites(){List<String> sites=new ArrayList<>();sites.add(BillingSites.PRIMARY);sites.addAll(databases().keySet());return sites;}
    public static Scope use(String site){
        if(!sites().contains(site))throw new IllegalArgumentException("Website database is not configured");
        String before=CURRENT.get();CURRENT.set(site);return ()->{if(before==null)CURRENT.remove();else CURRENT.set(before);};
    }
    public static boolean primary(){return BillingSites.PRIMARY.equals(current());}
    public static String namespace(String prefix){return primary()?prefix:prefix+current()+"-";}
    public static Path directory(Path root){return primary()?root:root.resolve("sites").resolve(current());}
    public static Runnable capture(Runnable task){String site=current();return ()->{try(Scope ignored=use(site)){task.run();}};}
    public interface Scope extends AutoCloseable {@Override void close();}
}
