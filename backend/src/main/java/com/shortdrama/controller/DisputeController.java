package com.shortdrama.controller;

import com.shortdrama.config.DemoDataSourceContext;
import com.shortdrama.service.*;
import com.shortdrama.utils.R;
import java.util.*;
import javax.servlet.http.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class DisputeController {
    private final DisputeReviewService reviews;
    private final AdminAccessService access;
    private final AdminLoginLimiter limiter=new AdminLoginLimiter();
    public DisputeController(DisputeReviewService reviews, AdminAccessService access){this.reviews=reviews;this.access=access;}
    private static final String COOKIE="NOVA_DISPUTE_REVIEW";
    private void headers(HttpServletResponse response){
        response.setHeader("Cache-Control","private, no-store");
        response.setHeader("X-Robots-Tag","noindex, nofollow");
        if(DemoDataSourceContext.isDemo())throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Review unavailable");
    }
    private void admin(HttpServletRequest req,HttpServletResponse res){
        headers(res);access.requireAdmin(req.getSession(false));
    }
    private void cookie(HttpServletResponse res,String value,int age){
        res.addHeader("Set-Cookie",COOKIE+"="+value+"; Path=/api/disputes; Max-Age="+age+"; HttpOnly; Secure; SameSite=Strict");
    }
    public static class Login {public String username,password;}
    @PostMapping("/api/disputes/login")
    public R login(@RequestBody Login body,HttpServletRequest req,HttpServletResponse res){
        headers(res);
        String source=AdminLoginLimiter.source(req);
        if(!limiter.acquire(source,System.nanoTime()))throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,"Please wait before trying again.");
        boolean success=false;
        try{
            String token=reviews.login(body.username,body.password);
            cookie(res,token,3600);success=true;
            return R.ok();
        }finally{limiter.release(source,success);}
    }
    @PostMapping("/api/disputes/logout")
    public R logout(@CookieValue(value=COOKIE,defaultValue="") String token,HttpServletResponse res){
        headers(res);reviews.logout(token);cookie(res,"",0);return R.ok();
    }
    @GetMapping("/api/disputes/cases")
    public R list(@CookieValue(value=COOKIE,defaultValue="") String token,@RequestParam Map<String,String> filters,HttpServletResponse res){
        headers(res);reviews.authorize(token);return R.data(reviews.list(filters,false));
    }
    @GetMapping("/api/disputes/cases/{key}")
    public R detail(@CookieValue(value=COOKIE,defaultValue="") String token,@PathVariable String key,HttpServletResponse res){
        headers(res);reviews.authorize(token);return R.data(reviews.detail(key,false));
    }
    @GetMapping("/api/admin/disputes/cases")
    public R adminList(HttpServletRequest req,HttpServletResponse res,@RequestParam Map<String,String> filters){
        admin(req,res);return R.data(reviews.list(filters,true));
    }
    @GetMapping("/api/admin/disputes/cases/{key}")
    public R adminDetail(HttpServletRequest req,HttpServletResponse res,@PathVariable String key){
        admin(req,res);return R.data(reviews.detail(key,true));
    }
    @GetMapping("/api/admin/disputes/access")
    public R account(HttpServletRequest req,HttpServletResponse res){
        admin(req,res);return R.data(reviews.access());
    }
    @PostMapping("/api/admin/disputes/access/{action}")
    public R configure(HttpServletRequest req,HttpServletResponse res,@PathVariable String action){
        admin(req,res);
        if(!"rotate".equals(action)&&!"disable".equals(action))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid action");
        return R.data(reviews.configure("rotate".equals(action)));
    }
    @PostMapping("/api/admin/disputes/sync")
    public R sync(HttpServletRequest req,HttpServletResponse res){
        admin(req,res);return R.data(Collections.singletonMap("started",reviews.synchronize()));
    }
}
