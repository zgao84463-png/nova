package com.shortdrama.config;

import java.util.Arrays;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.CacheControl;
import org.springframework.web.servlet.config.annotation.ResourceHandlerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

/** 为带内容哈希的 Vue 构建资源配置长期缓存，页面和用户接口仍保持原缓存策略。 */
@Configuration
@ConditionalOnProperty(name = "app.serve-frontend", havingValue = "true")
public class FrontendAssetConfig implements WebMvcConfigurer {
    private final String[] locations;

    /** 复用部署配置的静态目录，不访问数据库、媒体目录或任何私有配置文件。 */
    public FrontendAssetConfig(@Value("${spring.web.resources.static-locations:classpath:/static/}") String locations) {
        this.locations = Arrays.stream(locations.split(",")).map(String::trim)
            .map(location -> location + (location.endsWith("/") ? "" : "/") + "assets/")
            .toArray(String[]::new);
    }

    /** 只缓存版本化的 /assets 文件；HTML 不长期缓存，部署后可以立即获取新入口。 */
    @Override
    public void addResourceHandlers(ResourceHandlerRegistry registry) {
        registry.addResourceHandler("/assets/**").addResourceLocations(locations)
            .setCacheControl(CacheControl.maxAge(30, TimeUnit.DAYS).cachePublic());
    }
}
