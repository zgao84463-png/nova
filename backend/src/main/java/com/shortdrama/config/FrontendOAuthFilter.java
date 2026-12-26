package com.shortdrama.config;

import com.shortdrama.service.FrontendLoginService;
import com.shortdrama.utils.FrontendOrigins;
import java.io.IOException;
import java.net.*;
import java.util.*;
import javax.servlet.*;
import javax.servlet.http.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Keep the existing Google callback; bind the optional frontend handoff to its OAuth state. */
@Component @Order(Ordered.HIGHEST_PRECEDENCE+30)
public class FrontendOAuthFilter extends OncePerRequestFilter {
    private static final String KEY="NOVA_FRONTEND_OAUTH";
    private final FrontendLoginService login;private final String frontend;
    public FrontendOAuthFilter(FrontendLoginService login,@Value("${app.frontend-url}") String frontend){this.login=login;this.frontend=frontend.replaceAll("/$","");}
    private static String parameter(String url,String name){try{String query=URI.create(url).getRawQuery();if(query!=null)for(String part:query.split("&")){String[] kv=part.split("=",2);if(kv.length==2&&name.equals(URLDecoder.decode(kv[0],"UTF-8")))return URLDecoder.decode(kv[1],"UTF-8");}}catch(Exception ignored){}return "";}
    @Override protected void doFilterInternal(HttpServletRequest request,HttpServletResponse response,FilterChain chain)throws ServletException,IOException{
        boolean start="/oauth2/authorization/google".equals(request.getRequestURI())&&request.getParameter("frontend")!=null;
        boolean callback="/login/oauth2/code/google".equals(request.getRequestURI());
        if(!start&&!callback){chain.doFilter(request,response);return;}
        final String target=start?FrontendOrigins.normalize(request.getParameter("frontend")):"";
        final String challenge=start?Objects.toString(request.getParameter("challenge"),""):"";
        if(start&&(!FrontendOrigins.allowed(target,frontend)||!challenge.matches("[A-Za-z0-9_-]{43}"))){response.sendError(400,"Invalid frontend login request");return;}
        HttpSession session=request.getSession(false);Object saved=callback&&session!=null?session.getAttribute(KEY):null;
        final String[] transfer=saved instanceof String[]?(String[])saved:null;
        if(callback&&session!=null)session.removeAttribute(KEY);
        final boolean bound=transfer!=null&&transfer.length==4&&transfer[2].equals(request.getParameter("state"))&&Long.parseLong(transfer[3])>System.currentTimeMillis()&&FrontendOrigins.allowed(transfer[0],frontend);
        if(bound&&SiteWorkspaceContext.enabled())request.setAttribute("NOVA_OAUTH_TARGET_SITE",URI.create(transfer[0]).getHost().replaceFirst("^www\\.",""));
        chain.doFilter(request,new HttpServletResponseWrapper(response){
            @Override public void sendRedirect(String location)throws IOException{
                if(start){
                    URI uri=URI.create(location);String state=parameter(location,"state");
                    if("https".equals(uri.getScheme())&&"accounts.google.com".equals(uri.getHost())&&!state.isEmpty())request.getSession().setAttribute(KEY,new String[]{target,challenge,state,Long.toString(System.currentTimeMillis()+600000)});
                }else if(bound){
                    response.setHeader("Referrer-Policy","no-referrer");response.setHeader("Cache-Control","no-store");
                    if((frontend+"/?login=success").equals(location)){
                        Authentication authentication=SecurityContextHolder.getContext().getAuthentication();
                        String code=login.issue(transfer[0],transfer[1],authentication);
                        if(SiteWorkspaceContext.enabled()&&!URI.create(transfer[0]).getHost().replaceFirst("^www\\.","").equals(SiteWorkspaceContext.current())){
                            SecurityContextHolder.clearContext();HttpSession central=request.getSession(false);if(central!=null)central.invalidate();
                        }
                        super.sendRedirect(transfer[0]+"/?login_code="+code);return;
                    }
                    if(location.startsWith(frontend+"/?login=error&reason=")){String reason=parameter(location,"reason");if(reason.matches("[a-z_]{1,64}")){super.sendRedirect(transfer[0]+"/?login=error&reason="+reason);return;}}
                }
                super.sendRedirect(location);
            }
        });
    }
}
