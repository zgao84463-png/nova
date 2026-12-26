package com.shortdrama.config;
import com.shortdrama.service.*;
import javax.servlet.http.*;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.*;
import org.springframework.web.servlet.config.annotation.*;
/** 每个请求重新读取权限；改权后现有会话立即受限，原控制器继续负责数据归属。 */
@Configuration
public class OperatorPermissionWebConfig implements WebMvcConfigurer,HandlerInterceptor {
    private final OperatorPermissionService permissions;private final OperatorService operators;private final AdminAccessService access;
    public OperatorPermissionWebConfig(OperatorPermissionService permissions,OperatorService operators,AdminAccessService access){this.permissions=permissions;this.operators=operators;this.access=access;}
    @Override public void addInterceptors(InterceptorRegistry registry){registry.addInterceptor(this).addPathPatterns("/api/admin/**");}
    @Override public boolean preHandle(HttpServletRequest request,HttpServletResponse response,Object handler){
        HttpSession s=request.getSession(false);if(access.isAdmin(s)||s==null||s.getAttribute("NOVA_OPERATOR_ID")==null)return true;
        String path=request.getServletPath(),key=null;if(path==null||path.isEmpty())path=request.getRequestURI().substring(request.getContextPath().length());boolean write=!"GET".equals(request.getMethod());
        if(path.startsWith("/api/admin/marketing/")){
            key="marketing.view";
            if(path.endsWith("/spend-entry")||path.endsWith("/spend-batch")||path.endsWith("/spend"))key="marketing.entry";
            else if(path.endsWith("/export"))key="marketing.export";
            else if(path.endsWith("/returns")||path.endsWith("/heatmap"))key="marketing.returns";
        }else if(path.startsWith("/api/admin/watch/"))key=path.endsWith("/sessions")?"watch.details":"watch.view";
        else if(path.startsWith("/api/admin/operator/library"))key=path.endsWith("/playback")?"library.preview":"library.view";
        else if(path.startsWith("/api/admin/operator/analytics/"))key=path.endsWith("/details")?"my-traffic.details":path.endsWith("/groups")?"my-traffic.groups":"my-traffic.view";
        else if(path.startsWith("/api/admin/operator/traffic/")){
            key="traffic.view";
            if(write){String[] parts=path.split("/");if(parts.length>5)key="traffic."+parts[5]+".manage";}
        }else if(path.equals("/api/admin/operator/links"))key="traffic.view";
        if(key!=null)permissions.require(operators.requireOperator(s),key);
        return true;
    }
}
