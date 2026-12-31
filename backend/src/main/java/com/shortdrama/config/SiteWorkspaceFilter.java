package com.shortdrama.config;

import com.shortdrama.utils.BillingSites;
import java.io.IOException;
import java.util.*;
import javax.servlet.*;
import javax.servlet.http.*;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Public data follows Host. Only an authenticated workspace may select a different admin database. */
@Component @Order(Ordered.HIGHEST_PRECEDENCE+2)
public class SiteWorkspaceFilter extends OncePerRequestFilter {
    @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain)throws ServletException,IOException {
        if(!SiteWorkspaceContext.enabled()){chain.doFilter(request,response);return;}
        String site=request.getServerName().toLowerCase(Locale.ROOT);if(site.startsWith("www."))site=site.substring(4);
        if(Arrays.asList("localhost","127.0.0.1","0:0:0:0:0:0:0:1").contains(site))site=BillingSites.PRIMARY;
        String path=request.getRequestURI(),selected=request.getHeader("X-Nova-Site");
        if((selected==null||selected.isEmpty())&&"GET".equals(request.getMethod())&&path.equals("/api/admin/storage/preview"))selected=request.getParameter("workspace_site");
        if(selected!=null&&!selected.isEmpty()&&path.startsWith("/api/admin/")) {
            HttpSession session=request.getSession(false);
            boolean authenticated=session!=null&&(Boolean.TRUE.equals(session.getAttribute("NOVA_ADMIN_AUTH"))||session.getAttribute("NOVA_OPERATOR_ID")!=null||session.getAttribute(com.shortdrama.service.StaffAccessService.ID)!=null);
            if(!authenticated&&!selected.equals(site)&&!path.equals("/api/admin/login")){response.sendError(403,"Sign in to select a website");return;}
            site=selected;
        }
        if(!SiteWorkspaceContext.sites().contains(site)){response.sendError(400,"Website database is not configured");return;}
        try(SiteWorkspaceContext.Scope ignored=SiteWorkspaceContext.use(site)) {
            response.setHeader("X-Nova-Site",site);chain.doFilter(request,response);
        }
    }
}
