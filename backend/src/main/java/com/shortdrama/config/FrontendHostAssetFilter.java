package com.shortdrama.config;

import com.shortdrama.utils.FrontendOrigins;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import javax.servlet.*;
import javax.servlet.http.*;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Public static assets for explicitly configured hosts. Country and crawler filters still run first. */
@Component @Order(Ordered.HIGHEST_PRECEDENCE+40)
public class FrontendHostAssetFilter extends OncePerRequestFilter {
    private static final Set<String> PAGES=new HashSet<>(Arrays.asList("/","/index.html","/disputes","/admin/disputes","/discover","/ranking","/favorites","/about","/terms","/privacy","/cookies","/copyright","/youth-protection"));
    @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain)throws ServletException,IOException{
        String root=FrontendOrigins.setting("APP_FRONTEND_SITES_DIR"),host=request.getServerName().toLowerCase(Locale.ROOT),path=request.getRequestURI();
        boolean asset=path.startsWith("/assets/")||"/favicon.svg".equals(path);
        if(root.isEmpty()||!FrontendOrigins.includeHost(false,host)||!host.matches("[a-z0-9.-]+")||!(PAGES.contains(path)||asset)||!("GET".equals(request.getMethod())||"HEAD".equals(request.getMethod()))){chain.doFilter(request,response);return;}
        Path base=Paths.get(root).toAbsolutePath().normalize(),site=base.resolve(host).normalize();
        if(!Files.isDirectory(site)){chain.doFilter(request,response);return;}
        if(path.contains("%")||path.contains("\\")||path.contains("..")||path.contains("//")){response.sendError(400);return;}
        Path file=site.resolve(asset?path.substring(1):"index.html").normalize();
        if(!file.startsWith(site)||!Files.isRegularFile(file)||!file.toRealPath().startsWith(site.toRealPath())){response.sendError(404);return;}
        String name=file.getFileName().toString();
        String type;
        if(!asset) type="text/html";
        else if(name.endsWith(".js")) type="application/javascript";
        else if(name.endsWith(".css")) type="text/css";
        else if(name.endsWith(".svg")) type="image/svg+xml";
        else type=Files.probeContentType(file);
        if(type==null)type="application/octet-stream";
        response.setContentType(type+(type.startsWith("text/")||name.endsWith(".js")?";charset=UTF-8":""));response.setHeader("X-Content-Type-Options","nosniff");
        response.setHeader("Cache-Control",asset?"public, max-age=2592000, immutable":"no-store");response.setHeader("X-Frontend-Site",host);response.setHeader("Referrer-Policy","strict-origin-when-cross-origin");response.setContentLengthLong(Files.size(file));
        if(!"HEAD".equals(request.getMethod()))Files.copy(file,response.getOutputStream());
    }
}
