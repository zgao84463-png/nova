package com.shortdrama.config;

import ch.qos.logback.classic.*;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.ThrowableProxyUtil;
import ch.qos.logback.core.AppenderBase;
import com.shortdrama.service.SystemLogService;
import javax.annotation.PreDestroy;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.boot.web.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/** 接入应用 WARN/ERROR 及异步任务未捕获异常，避免逐层 catch 后丢失原始原因。 */
@Component
public class SystemLoggingConfig {
    private final SystemLogService logs;
    private AppenderBase<ILoggingEvent> appender;
    public SystemLoggingConfig(SystemLogService logs){this.logs=logs;}
    @EventListener(ApplicationReadyEvent.class) public void ready(ApplicationReadyEvent event){
        // MockMvc 不启动后台日志写线程；真实服务启动后才接入 root logger。
        if(!(event.getApplicationContext() instanceof ServletWebServerApplicationContext))return;
        logs.activate();LoggerContext context=(LoggerContext)LoggerFactory.getILoggerFactory();
        appender=new AppenderBase<ILoggingEvent>(){protected void append(ILoggingEvent e){
            if(!e.getLevel().isGreaterOrEqual(Level.WARN)||Boolean.TRUE.equals(SystemLogService.MUTED.get()))return;
            Throwable error=e.getThrowableProxy() instanceof ch.qos.logback.classic.spi.ThrowableProxy?((ch.qos.logback.classic.spi.ThrowableProxy)e.getThrowableProxy()).getThrowable():null;
            String message=e.getFormattedMessage();if(error==null&&e.getThrowableProxy()!=null)message+="\n"+ThrowableProxyUtil.asString(e.getThrowableProxy());
            logs.record(e.getLevel().toString(),"APPLICATION",e.getLoggerName(),message,error,0,0);
        }};appender.setContext(context);appender.setName("NOVA_STRUCTURED");appender.start();context.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME).addAppender(appender);
    }
    @PreDestroy public void stop(){if(appender!=null){((LoggerContext)LoggerFactory.getILoggerFactory()).getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME).detachAppender(appender);appender.stop();}}
}
