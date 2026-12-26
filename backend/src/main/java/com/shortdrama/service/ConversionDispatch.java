package com.shortdrama.service;

import com.shortdrama.config.SiteWorkspaceContext;
import java.util.*;
import java.util.concurrent.*;
import javax.annotation.PreDestroy;
import org.springframework.stereotype.Component;

/** One serial lane per site. Jobs stay in MySQL until their individual lease is acquired. */
@Component
public final class ConversionDispatch {
    private static final org.slf4j.Logger LOG=org.slf4j.LoggerFactory.getLogger(ConversionDispatch.class);
    private final Set<String> running=ConcurrentHashMap.newKeySet();
    private final ExecutorService pool=Executors.newFixedThreadPool(
        Math.max(2,Math.min(8,SiteWorkspaceContext.sites().size())),r->{
            Thread t=new Thread(r,"ad-delivery");t.setDaemon(true);return t;
        });
    public boolean submit(Runnable pass){
        String site=SiteWorkspaceContext.current();
        if(!running.add(site))return false;
        try{
            pool.execute(SiteWorkspaceContext.capture(()->{
                try{pass.run();}
                catch(RuntimeException e){LOG.warn("Delivery pass failed for {} ({})",site,e.getClass().getSimpleName());}
                finally{running.remove(site);}
            }));
            return true;
        }catch(RejectedExecutionException stopped){running.remove(site);return false;}
    }
    @PreDestroy public void stop(){
        pool.shutdown();
        try{if(!pool.awaitTermination(25,TimeUnit.SECONDS))pool.shutdownNow();}
        catch(InterruptedException interrupted){pool.shutdownNow();Thread.currentThread().interrupt();}
    }
}
