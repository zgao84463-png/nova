package com.shortdrama.service.impl;

import com.shortdrama.config.*;
import com.shortdrama.service.PosterService;
import com.shortdrama.service.R2StorageService;
import com.shortdrama.utils.BillingSites;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.*;
import javax.annotation.PreDestroy;
import org.slf4j.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Only server-selected homepage artwork can start a job. Never fetch a user URL.
 * The request thread reads a bounded memory cache; the worker verifies sizes on
 * owned storage and publishes an index entry only after all writes succeed.
 */
@Service
public class PosterServiceImpl implements PosterService {
    private static final Logger LOG=LoggerFactory.getLogger(PosterServiceImpl.class);
    private final JdbcTemplate jdbc;
    private final R2StorageService storage;
    private final R2Properties config;
    private final boolean enabled;
    private final ThreadPoolExecutor worker;
    private final Set<String> initialized=new HashSet<>(); // worker only
    private final Set<String> pending=ConcurrentHashMap.newKeySet();
    private final Map<String,Result> cache=Collections.synchronizedMap(new LinkedHashMap<String,Result>(128,.75f,true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String,Result> e) {return size()>4096;}
    });
    private static final class Result {
        final Map<String,String> variants;
        final long retryAfter;
        Result(Map<String,String> variants,long retryAfter) {
            this.variants=Collections.unmodifiableMap(variants);
            this.retryAfter=retryAfter;
        }
    }
    public PosterServiceImpl(JdbcTemplate jdbc,R2StorageService storage,R2Properties config,
            @Value("${app.posters.enabled:true}") boolean enabled) {
        this.jdbc=jdbc;
        this.storage=storage;
        this.config=config;
        this.enabled=enabled;
        worker=new ThreadPoolExecutor(1,1,30,TimeUnit.SECONDS,new ArrayBlockingQueue<>(96),task->{
            Thread thread=new Thread(task,"homepage-posters");
            thread.setDaemon(true);
            return thread;
        });
        worker.allowCoreThreadTimeOut(true);
    }

    static final class Source {
        final String site, key;
        Source(String site,String key){this.site=site;this.key=key;}
    }
    Source resolve(String source) {
        if (source==null || source.length()>1024 || source.contains("..") || source.contains("%")) return null;
        URI uri;
        try {uri=URI.create(source);} catch(IllegalArgumentException bad){return null;}
        String current=SiteWorkspaceContext.current(),host=uri.getHost();
        if (uri.getRawQuery()!=null || uri.getRawFragment()!=null || uri.getRawUserInfo()!=null ||
                uri.getPort()!=-1 || uri.getPath()==null || !uri.getPath().startsWith("/") ||
                (host==null && (uri.isAbsolute() || uri.getRawAuthority()!=null)) ||
                (host!=null && !"https".equalsIgnoreCase(uri.getScheme()))) return null;
        String path=uri.getPath().substring(1);
        if (path.matches("api/images/[a-f0-9]{32}")) {
            String owner=host==null?current:host;
            if (!SiteWorkspaceContext.sites().contains(owner)) return null;
            if (!current.equals(owner) && !SharedCatalogContext.enabled()) return null;
            return new Source(owner,path);
        }
        if (host==null) return null;
        String configured=config.getPublicDomain().replaceFirst("^https?://","").replaceFirst("/+$","");
        if (!host.equalsIgnoreCase(configured) && !"cdn.novadramasshort.com".equalsIgnoreCase(host)) return null;
        String owner=BillingSites.PRIMARY;
        if (path.startsWith("sites/")) {
            String[] parts=path.split("/",3);
            if (parts.length!=3 || !SiteWorkspaceContext.sites().contains(parts[1])) return null;
            owner=parts[1];path=parts[2];
        }
        if (!owner.equals(current) && !SharedCatalogContext.enabled()) return null;
        if (!path.matches("nova/(?:imports/(?:[A-Za-z0-9_.-]+/){1,6}covers/[A-Za-z0-9_.-]+|images/[0-9a-f]{32})\\.(?i:jpg|jpeg|png)"))return null;
        return new Source(owner,path);
    }
    @Override public Map<String,String> variants(String url,boolean prepare) {
        if (!enabled || !config.isEnabled() || DemoDataSourceContext.isDemo() || url==null) return Collections.emptyMap();
        String cacheKey=SiteWorkspaceContext.current()+"|"+url;
        Result result=cache.get(cacheKey);
        if (result!=null && result.retryAfter>System.currentTimeMillis()) return result.variants;
        if (!prepare) return Collections.emptyMap();
        Source source=resolve(url);
        if (source==null || !pending.add(cacheKey))return Collections.emptyMap();
        try {
            worker.execute(()->{
                try (SiteWorkspaceContext.Scope ignored=SiteWorkspaceContext.use(source.site)) {
                    cache.put(cacheKey,new Result(prepare(source),Long.MAX_VALUE));
                } catch(Exception e) {
                    cache.put(cacheKey,new Result(Collections.emptyMap(),System.currentTimeMillis()+15*60_000L));
                    LOG.warn("Poster variants deferred for {} ({})",source.site,e.getClass().getSimpleName());
                } finally {pending.remove(cacheKey);}
            });
        } catch(RejectedExecutionException full) {pending.remove(cacheKey);}
        return Collections.emptyMap();
    }
    private Map<String,String> prepare(Source source) throws Exception {
        if (!initialized.contains(source.site)) {
            jdbc.execute("CREATE TABLE IF NOT EXISTS studio_poster_sizes (source_hash CHAR(64) CHARACTER SET ascii PRIMARY KEY,"+
                "widths VARCHAR(64) NOT NULL,built_at DATETIME(3) NOT NULL) ENGINE=InnoDB");
            initialized.add(source.site);
        }
        byte[] hash=MessageDigest.getInstance("SHA-256").digest(("v1/"+source.site+"/"+source.key).getBytes(StandardCharsets.UTF_8));
        String id=new String(org.springframework.security.crypto.codec.Hex.encode(hash)),prefix="nova/posters/v1/"+id+"/";
        List<String> saved=jdbc.queryForList("SELECT widths FROM studio_poster_sizes WHERE source_hash=?",String.class,id);
        if (!saved.isEmpty()) return urls(prefix,saved.get(0));
        String key=source.key;
        if (key.startsWith("api/images/")) {
            List<String> keys=jdbc.queryForList("SELECT object_key FROM nova_image_asset WHERE id=?",String.class,key.substring("api/images/".length()));
            if (keys.isEmpty() || !keys.get(0).matches("nova/images/[0-9a-f]{32}\\.(jpg|png)"))return Collections.emptyMap();
            key=keys.get(0);
        }
        long length=storage.head(key).contentLength();
        if (length<=0 || length>10L*1024*1024) return Collections.emptyMap();
        Path directory=Files.createTempDirectory("studio-poster-");
        Path src=directory.resolve("source");
        try {
            storage.download(key,src);
            if (Files.size(src)!=length) throw new IOException("Poster size changed");
            String widths=PosterEncoder.encode(src,(width,file)->{
                String output=prefix+width+".jpg";
                storage.put(output,file,"image/jpeg");
                if (storage.head(output).contentLength()!=Files.size(file)) throw new IOException("Poster verification failed");
            });
            jdbc.update("INSERT IGNORE INTO studio_poster_sizes(source_hash,widths,built_at) VALUES(?,?,UTC_TIMESTAMP(3))",id,widths);
            return urls(prefix,widths);
        } finally {
            Files.deleteIfExists(src);
            Files.deleteIfExists(directory);
        }
    }
    private Map<String,String> urls(String prefix,String widths) {
        Set<String> ready=new HashSet<>(Arrays.asList(widths.split(",")));
        Map<String,String> out=new LinkedHashMap<>();
        for(int width:PosterEncoder.WIDTHS) if(ready.contains(Integer.toString(width)))
            out.put(Integer.toString(width),storage.publicUrl(prefix+width+".jpg"));
        return out;
    }
    @PreDestroy public void stop(){worker.shutdownNow();}
}
