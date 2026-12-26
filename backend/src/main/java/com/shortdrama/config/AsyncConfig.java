package com.shortdrama.config;

import java.util.concurrent.Executor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableAsync;

/** 为转码任务提供独立后台线程，避免占用 Web 请求线程。 */
@Configuration
@EnableAsync
public class AsyncConfig {
    @Bean(name = "videoExecutor")
    public Executor videoExecutor(TranscodeProperties settings) {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setTaskDecorator(SiteWorkspaceContext::capture);
        executor.setCorePoolSize(settings.getWorkers()); executor.setMaxPoolSize(settings.getWorkers()); executor.setQueueCapacity(500);
        executor.setThreadNamePrefix("hls-transcode-"); executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(60); executor.initialize(); return executor;
    }
}
