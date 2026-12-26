package com.shortdrama.service;

import com.shortdrama.config.SiteWorkspaceContext;
import java.util.concurrent.*;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Touch only work actually running here, using the correct website's connection. */
@Component
public final class MediaActivity {
    public interface Scope extends AutoCloseable { @Override void close(); }
    private final ConcurrentMap<Object,Runnable> tasks=new ConcurrentHashMap<>();
    private static final org.slf4j.Logger LOG=org.slf4j.LoggerFactory.getLogger(MediaActivity.class);
    public Scope watch(Runnable heartbeat){
        String site=SiteWorkspaceContext.current();
        Object id=new Object();
        tasks.put(id,()->{if(site.equals(SiteWorkspaceContext.current()))heartbeat.run();});
        return ()->tasks.remove(id);
    }
    @Scheduled(initialDelay=60000,fixedDelay=60000)
    public void touch(){
        for(Runnable task:tasks.values())try{task.run();}
        catch(RuntimeException error){LOG.warn("Media heartbeat failed for {} ({})",SiteWorkspaceContext.current(),error.getClass().getSimpleName());}
    }
}
