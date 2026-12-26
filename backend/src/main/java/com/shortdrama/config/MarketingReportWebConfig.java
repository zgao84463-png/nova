package com.shortdrama.config;

import com.shortdrama.service.MarketingReportPages;
import javax.servlet.http.*;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.*;

@Configuration
public class MarketingReportWebConfig implements WebMvcConfigurer {
    private final MarketingReportPages pages;
    public MarketingReportWebConfig(MarketingReportPages pages){this.pages=pages;}

    @Override public void addInterceptors(InterceptorRegistry registry){
        registry.addInterceptor(new HandlerInterceptor(){
            @Override public void afterCompletion(HttpServletRequest request,HttpServletResponse response,Object handler,Exception ex){
                if(!"GET".equals(request.getMethod()) && response.getStatus()<400)pages.invalidate();
            }
        }).addPathPatterns("/api/admin/marketing/**","/api/admin/attribution","/api/admin/traffic/**",
                          "/api/admin/operators/**","/api/adminadmin/**");
    }
}
