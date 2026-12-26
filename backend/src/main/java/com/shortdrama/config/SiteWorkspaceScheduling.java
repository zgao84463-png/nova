package com.shortdrama.config;

import java.util.*;
import java.util.concurrent.*;
import org.springframework.context.annotation.*;
import org.springframework.scheduling.*;
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler;

/** Each scheduled pass uses an explicit database, including retries, conversions and log maintenance. */
@Configuration
public class SiteWorkspaceScheduling {
    @Bean(name="taskScheduler",destroyMethod="shutdown") public SiteScheduler scheduler(){return new SiteScheduler();}
    public static class SiteScheduler extends ThreadPoolTaskScheduler {
        public SiteScheduler(){setPoolSize(4);setThreadNamePrefix("website-scheduler-");setWaitForTasksToCompleteOnShutdown(true);setAwaitTerminationSeconds(30);}
        private Runnable scoped(Runnable work){return ()->{
            for(String site:SiteWorkspaceContext.sites())try(SiteWorkspaceContext.Scope ignored=SiteWorkspaceContext.use(site)){work.run();}
            catch(RuntimeException e){org.slf4j.LoggerFactory.getLogger(SiteScheduler.class).error("Website scheduled pass failed: {} / {}",site,e.getClass().getSimpleName());}
        };}
        @Override public ScheduledFuture<?> schedule(Runnable task,Trigger trigger){return super.schedule(scoped(task),trigger);}
        @Override public ScheduledFuture<?> schedule(Runnable task,Date start){return super.schedule(scoped(task),start);}
        @Override public ScheduledFuture<?> scheduleAtFixedRate(Runnable task,Date start,long period){return super.scheduleAtFixedRate(scoped(task),start,period);}
        @Override public ScheduledFuture<?> scheduleAtFixedRate(Runnable task,long period){return super.scheduleAtFixedRate(scoped(task),period);}
        @Override public ScheduledFuture<?> scheduleWithFixedDelay(Runnable task,Date start,long delay){return super.scheduleWithFixedDelay(scoped(task),start,delay);}
        @Override public ScheduledFuture<?> scheduleWithFixedDelay(Runnable task,long delay){return super.scheduleWithFixedDelay(scoped(task),delay);}
    }
}
