package com.shortdrama.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** 注册 R2 配置，S3 客户端由存储服务按需创建。 */
@Configuration
@EnableConfigurationProperties(R2Properties.class)
public class R2Config { }
