package com.shortdrama.config;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 创建并暴露本地媒体存储目录；生产环境可改为挂载磁盘或对象存储适配层。 */
@Configuration
public class MediaStorageConfig {
    @Bean
    public Path mediaRoot(@Value("${app.media-root:./storage/media}") String root) {
        try {
            Path path = Paths.get(root).toAbsolutePath().normalize();
            Files.createDirectories(path.resolve("original"));
            Files.createDirectories(path.resolve("transcoded"));
            return path;
        } catch (Exception e) {
            throw new IllegalStateException("无法创建媒体存储目录", e);
        }
    }
}
