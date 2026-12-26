package com.shortdrama;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;

/** Guard all SpringBootTest contexts before any bean or schema initializer can connect. */
public class SafeLocalDatabaseTestInitializer implements EnvironmentPostProcessor,Ordered {
    @Override public int getOrder(){return Ordered.LOWEST_PRECEDENCE;}
    @Override public void postProcessEnvironment(ConfigurableEnvironment environment,SpringApplication app){
        if(!"true".equals(System.getProperty("demo.integration")))return;
        String url=environment.getProperty("spring.datasource.url","");
        if(!url.matches("jdbc:mysql://(127\\.0\\.0\\.1|localhost):[0-9]+/t450_adminadmin_test_[0-9_]+\\?.*"))throw new IllegalStateException("Refusing test startup outside isolated loopback database");
        String poolUrl=environment.getProperty("spring.datasource.hikari.jdbc-url",url);
        if(!poolUrl.equals(url))throw new IllegalStateException("Refusing conflicting Hikari URL");
    }
}
