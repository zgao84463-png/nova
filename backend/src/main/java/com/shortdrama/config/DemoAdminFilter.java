package com.shortdrama.config;

import java.io.IOException;
import javax.servlet.*;
import javax.servlet.http.*;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.context.request.*;
import com.shortdrama.service.SystemLogService;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE+10)
public class DemoAdminFilter extends OncePerRequestFilter {
    private final DemoAdminProperties properties;
    public DemoAdminFilter(DemoAdminProperties properties){this.properties=properties;}
    public static boolean matches(String path){return path.equals("/api/adminadmin")||path.startsWith("/api/adminadmin/");}
    @Override protected void doFilterInternal(HttpServletRequest req,HttpServletResponse res,FilterChain chain) throws ServletException,IOException {
        DemoDataSourceContext.clear();
        String path=req.getRequestURI().substring(req.getContextPath().length());
        if(!matches(path)){
            // CSRF stays on its original route and production datasource, but demo token fetches must not enqueue access-log writes.
            boolean demoCsrf=path.equals("/api/auth/csrf")&&"1".equals(req.getHeader("X-Nova-Demo-Admin"));
            Boolean previousMute=SystemLogService.MUTED.get();
            if(demoCsrf)SystemLogService.MUTED.set(true);
            try{chain.doFilter(req,res);}finally{DemoDataSourceContext.clear();if(demoCsrf){if(previousMute==null)SystemLogService.MUTED.remove();else SystemLogService.MUTED.set(previousMute);}}return;
        }
        if(!properties.isEnabled()){res.sendError(404);return;}
        // Stripe monitoring is never available in the demo workspace. Do not open a session,
        // take the demo refresh lock, or route to a database just to reject a forbidden read.
        if(path.equals("/api/adminadmin/stripe-monitor") || path.startsWith("/api/adminadmin/stripe-monitor/")){
            res.setStatus(HttpServletResponse.SC_FORBIDDEN);
            res.setHeader("Cache-Control","private, no-store");
            res.setContentType("application/json;charset=UTF-8");
            res.getWriter().write("{\"code\":403,\"msg\":\"演示后台不可访问 Stripe 监控\"}");
            return;
        }
        HttpServletRequest wrapped=new RewrittenRequest(req);
        RequestAttributes previous=RequestContextHolder.getRequestAttributes();
        Boolean muted=SystemLogService.MUTED.get();
        ServletRequestAttributes current=new ServletRequestAttributes(wrapped,res);
        boolean refresh=path.equals("/api/adminadmin/demo/refresh");
        java.util.concurrent.locks.Lock lock=refresh?com.shortdrama.service.impl.DemoAdminServiceImpl.LOCK.writeLock():com.shortdrama.service.impl.DemoAdminServiceImpl.LOCK.readLock();
        lock.lock();
        try{
            RequestContextHolder.setRequestAttributes(current);DemoDataSourceContext.enter(wrapped);
            // Request logs otherwise enqueue a production write on the global logging executor.
            SystemLogService.MUTED.set(true);
            String suffix=path.substring("/api/adminadmin".length());
            boolean read="GET".equals(req.getMethod())||"HEAD".equals(req.getMethod())||"OPTIONS".equals(req.getMethod());
            boolean allowedPost="POST".equals(req.getMethod()) && (suffix.equals("/login")||suffix.equals("/logout")||suffix.equals("/demo/refresh"));
            if((!read&&!allowedPost)||suffix.equals("/storage/objects")||suffix.equals("/storage/preview")||suffix.startsWith("/logs/archives/")||suffix.endsWith("/playback")){
                res.setStatus(403);res.setContentType("application/json;charset=UTF-8");
                res.getWriter().write("{\"code\":403,\"msg\":\"演示后台只读，不执行支付、上传或后台任务\"}");return;
            }
            chain.doFilter(wrapped,res);
        }finally{
            try{current.requestCompleted();}finally{
                DemoDataSourceContext.clear();RequestContextHolder.setRequestAttributes(previous);
                if(muted==null)SystemLogService.MUTED.remove();else SystemLogService.MUTED.set(muted);
                lock.unlock();
            }
        }
    }
    public static class RewrittenRequest extends HttpServletRequestWrapper {
        public RewrittenRequest(HttpServletRequest request){super(request);}
        private String rewrite(String path){return matches(path)?"/api/admin"+path.substring("/api/adminadmin".length()):path;}
        @Override public String getContextPath(){return super.getContextPath();}
        @Override public String getRequestURI(){return getContextPath()+rewrite(super.getRequestURI().substring(getContextPath().length()));}
        @Override public String getServletPath(){String path=super.getServletPath();return rewrite(path.isEmpty()?super.getRequestURI().substring(getContextPath().length()):path);}
        @Override public String getPathInfo(){return null;}
        @Override public StringBuffer getRequestURL(){String original=super.getRequestURL().toString();return new StringBuffer(original.substring(0,original.length()-super.getRequestURI().length())+getRequestURI());}
        @Override public boolean isAsyncSupported(){return false;}
    }
}
