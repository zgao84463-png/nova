package com.shortdrama.config;
import com.shortdrama.utils.TrafficValues;

import com.shortdrama.service.SystemLogService;
import java.io.IOException;
import java.util.Map;
import javax.servlet.*;
import javax.servlet.http.*;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** 为请求分配服务器追踪编号，记录状态及耗时，不采集密码、支付请求体或广告查询参数。 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE+20)
public class RequestLogFilter extends OncePerRequestFilter {
    private final SystemLogService logs;
    public RequestLogFilter(SystemLogService logs){this.logs=logs;}
    @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain) throws ServletException,IOException {
        Map<String,String> previous=MDC.getCopyOfContextMap();String trace=TrafficValues.uuid();long started=System.nanoTime();Throwable failure=null;
        MDC.put("traceId",trace);MDC.put("method",request.getMethod());MDC.put("path",request.getRequestURI());request.setAttribute("NOVA_TRACE_ID",trace);response.setHeader("X-Trace-ID",trace);
        HttpSession session=request.getSession(false);MDC.put("actor",session!=null&&Boolean.TRUE.equals(session.getAttribute("NOVA_ADMIN_AUTH"))?"ADMIN":session!=null&&session.getAttribute(com.shortdrama.service.StaffAccessService.ID)!=null?"STAFF":"VISITOR");
        try{chain.doFilter(request,response);}catch(IOException|ServletException|RuntimeException e){failure=e;logs.record("ERROR","HTTP","RequestLogFilter","请求过滤链未捕获异常",e,500,0);throw e;}
        finally {
            String path=request.getRequestURI();if(path.startsWith("/api/")&&!path.startsWith("/api/admin/logs")&&!path.equals("/api/health")&&!path.equals("/api/client-errors")&&!path.equals("/api/traffic/playback-startup")){
                int status=failure!=null?500:response.getStatus();logs.record(status>=500?"ERROR":status>=400?"WARN":"INFO","ACCESS","HTTP",request.getMethod()+" "+path,null,status,(System.nanoTime()-started)/1000000);
            }
            if(previous==null)MDC.clear();else MDC.setContextMap(previous);
        }
    }
}
