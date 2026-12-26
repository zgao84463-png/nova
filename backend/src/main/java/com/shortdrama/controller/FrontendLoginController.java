package com.shortdrama.controller;

import com.shortdrama.service.FrontendLoginService;
import com.shortdrama.utils.*;
import java.util.*;
import javax.servlet.http.*;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.*;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.web.bind.annotation.*;

@RestController
public class FrontendLoginController {
    private final FrontendLoginService login;
    public FrontendLoginController(FrontendLoginService login){this.login=login;}
    @PostMapping("/api/auth/frontend-login")
    public R exchange(@RequestBody Map<String,String> value,HttpServletRequest request,HttpServletResponse response){
        Authentication authentication=login.consume(FrontendOrigins.requested(request),value.get("code"),value.get("verifier"));
        request.getSession();request.changeSessionId();SecurityContext context=SecurityContextHolder.createEmptyContext();context.setAuthentication(authentication);SecurityContextHolder.setContext(context);
        request.getSession().setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,context);
        CookieCsrfTokenRepository csrf=CookieCsrfTokenRepository.withHttpOnlyFalse();csrf.setCookieName("NOVA_XSRF_TOKEN");csrf.saveToken(null,request,response);
        response.setHeader("Cache-Control","no-store");return R.data(Collections.singletonMap("authenticated",true));
    }
}
