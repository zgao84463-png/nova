package com.shortdrama.config;

import com.shortdrama.service.MarketingReportPages;
import com.shortdrama.service.MarketingRollupService;
import javax.servlet.http.*;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.*;

@Configuration
public class MarketingReportWebConfig implements WebMvcConfigurer {
    private final MarketingReportPages pages;
    private final MarketingRollupService rollups;
    public MarketingReportWebConfig(MarketingReportPages pages,MarketingRollupService rollups){
        this.pages=pages;this.rollups=rollups;
    }

    @Override public void addInterceptors(InterceptorRegistry registry){
        registry.addInterceptor(new HandlerInterceptor(){
            @Override public void afterCompletion(HttpServletRequest request,HttpServletResponse response,Object handler,Exception ex){
                if("GET".equals(request.getMethod()) || response.getStatus()>=400) return;
                String path=request.getRequestURI();
                if(path.contains("/marketing/exports")) return;
                pages.invalidate();
                if(path.contains("/attribution") || path.contains("/traffic/") || path.contains("/operators/"))
                    rollups.invalidate();
            }
        }).addPathPatterns("/api/admin/marketing/**","/api/admin/attribution","/api/admin/traffic/**",
                          "/api/admin/operators/**","/api/adminadmin/**");
    }
}
