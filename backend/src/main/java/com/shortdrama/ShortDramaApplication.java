package com.shortdrama;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

/**
 * NOVA 短剧服务的启动入口。
 * 启动 Spring Boot，并扫描当前包及子包中的控制器、业务服务和配置。
 */
@SpringBootApplication(exclude = org.springframework.boot.autoconfigure.session.SessionAutoConfiguration.class)
public class ShortDramaApplication {
    /**
     * 启动内嵌 Web 容器。
     * @param args 启动参数，可用于覆盖端口等应用配置
     */
    public static void main(String[] args) {
        SpringApplication.run(ShortDramaApplication.class, args);
    }
}
