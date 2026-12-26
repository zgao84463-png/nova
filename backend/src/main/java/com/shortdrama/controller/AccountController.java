package com.shortdrama.controller;
import com.shortdrama.service.*;
import com.shortdrama.utils.R;
import javax.validation.Valid;
import javax.validation.constraints.*;
import java.util.*;
import javax.servlet.http.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.*;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.*;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
/**
 * 会话及个人片库接口：查询登录状态、收藏和保存观看进度。
 * 邮箱和 Google 身份来自认证会话，游客来自随机 Cookie；不接受客户端指定用户 ID。
 */
@RestController
@RequestMapping("/api")
@Transactional
public class AccountController {
    private final LibraryService library;
    private final BillingService billing;
    private final CatalogService catalog;
    private final AccountIdentityService identity;
    private final EmailAuthService emailAuth;
    /**
     * 是否配置了 Google 客户端凭据；该标记不代表凭据已通过远程验证。
     */
    private final boolean googleEnabled;
    /**
     * 注入业务服务，并根据配置是否齐全确定前端是否显示可用登录入口。
     */
    public AccountController(LibraryService library, BillingService billing, CatalogService catalog,AccountIdentityService identity,EmailAuthService emailAuth,
            @Value("${app.google-client-id:}") String id, @Value("${app.google-client-secret:}") String secret) {
        this.billing=billing; this.library = library; this.catalog = catalog;this.identity=identity;this.emailAuth=emailAuth;
        this.googleEnabled = !id.trim().isEmpty() && !secret.trim().isEmpty();
    }
    /**
     * 向前端提供 CSRF 令牌及请求头名称，供后续写操作携带。
     */
    @GetMapping("/auth/csrf") public R csrf(CsrfToken csrf) {
        Map<String, String> data = new LinkedHashMap<>();
        data.put("token", csrf.getToken()); data.put("headerName", csrf.getHeaderName()); return R.data(data);
    }
    /**
     * 返回当前会话状态。游客的 user 为 null；已登录时同步 Google 个人资料。
     */
    @GetMapping("/auth/me") public R me(@RequestParam(value="firstDrama",required=false) String firstDrama,
                                       HttpServletResponse response) {
        response.setHeader("Cache-Control","private, no-store");
        String subject=identity.subject();
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("authenticated", identity.authenticated()); data.put("googleEnabled", googleEnabled);data.put("guest",!identity.authenticated());
        if (identity.authenticated()) data.put("user", identity.profile(subject));
        else if (identity.checkoutGuest(subject)) data.put("checkoutGuest", Collections.singletonMap("subject",subject));
        // 推广首集复用本次新建的身份。原有付费、站点上架和片源检查均由同一服务执行。
        if (!identity.authenticated() && !data.containsKey("checkoutGuest") && firstDrama!=null
                && firstDrama.matches("[1-9][0-9]{0,9}") && Long.parseLong(firstDrama)<=Integer.MAX_VALUE) {
            int id=Integer.parseInt(firstDrama);
            try {
                billing.requireWatch(subject,id,1);
                Map<String,Object> stream=new LinkedHashMap<>(catalog.stream(id,1));
                stream.put("dramaId",id);
                data.put("firstStream",stream);
            } catch (ResponseStatusException unavailable) {
                // 下架、缺集或需要付费时仍返回有效会话，交给正常选集流程处理。
                if (unavailable.getStatus().is5xxServerError()) throw unavailable;
            }
        }
        return R.data(data);
    }
    /** 注册、登录保留 CSRF；认证成功轮换会话 ID，并清除旧 CSRF Token。 */
    @PostMapping("/auth/register") public R register(HttpServletRequest req,HttpServletResponse res,@Valid @RequestBody EmailAuthService.Credentials value){emailAuth.rate(req,value.email);return establish(req,res,emailAuth.register(value),true);}
    @PostMapping("/auth/login") public R login(HttpServletRequest req,HttpServletResponse res,@Valid @RequestBody EmailAuthService.Credentials value){emailAuth.rate(req,value.email);EmailAuthService.LoginResult result=emailAuth.login(value);return establish(req,res,result.subject,result.newAccount);}
    private R establish(HttpServletRequest req,HttpServletResponse res,String subject,boolean newAccount){
        req.getSession();req.changeSessionId();SecurityContext context=SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new UsernamePasswordAuthenticationToken(new AccountIdentityService.EmailPrincipal(subject),null,Collections.singletonList(new SimpleGrantedAuthority("ROLE_USER"))));
        SecurityContextHolder.setContext(context);req.getSession().setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,context);
        CookieCsrfTokenRepository repository=CookieCsrfTokenRepository.withHttpOnlyFalse();repository.setCookieName("NOVA_XSRF_TOKEN");repository.saveToken(null,req,res);
        Map<String,Object> data=new LinkedHashMap<>();data.put("authenticated",true);data.put("newAccount",newAccount);data.put("user",identity.profile(subject));return R.data(data);
    }
    /**
     * 查询当前游客或登录账户收藏的短剧 ID 列表。
     */
    @GetMapping("/me/favorites") public R favorites() { return R.data(library.favorites(identity.subject())); }
    /** 仅查询当前会话的收藏，不能由 URL 指定账号。 */
    @GetMapping("/me/favorites/page")
    public R favoritePage(@RequestParam(defaultValue="") String q, @RequestParam(defaultValue="") String genre,
                          @RequestParam(defaultValue="1") int page, @RequestParam(defaultValue="24") int size) {
        return R.data(catalog.favoritePage(identity.subject(), q, genre, page, size));
    }
    /**
     * 确认短剧存在并同步用户后添加收藏；数据库唯一键保证重复收藏不产生多条记录。
     */
    @PutMapping("/me/favorites/{id}") public R save(@PathVariable int id) {
        catalog.requireDrama(id); library.favorite(identity.subject(), id, true); return R.ok();
    }
    /**
     * 取消当前账户对指定短剧的收藏，不影响其他账户。
     */
    @DeleteMapping("/me/favorites/{id}") public R remove(@PathVariable int id) {
        library.favorite(identity.subject(), id, false); return R.ok();
    }
    /**
     * 读取当前账户各部短剧的最近观看集数与播放秒数。
     */
    @GetMapping("/me/progress") public R progress() { return R.data(library.progress(identity.subject())); }
    /**
     * 保存观看进度的请求体。
     * 通过 Bean Validation 检查集数与时间范围，剧集是否存在由片库服务继续校验。
     */
    public static class Progress {
        /**
         * 从 1 开始的集数，对应 nova_episode.number。
         */
        @Min(1) private int episode;
        /**
         * 已播放秒数，允许小数；请求范围限制为 0 到 86400 秒。
         */
        @DecimalMin("0") @DecimalMax("86400") private double seconds;
        public int getEpisode() { return episode; }
        public void setEpisode(int episode) { this.episode = episode; }
        public double getSeconds() { return seconds; }
        public void setSeconds(double seconds) { this.seconds = seconds; }
    }
    /**
     * 保存当前账户在指定短剧中的最新观看位置。
     * 额外拒绝非有限秒数，确认剧集存在后以用户和短剧为维度写入数据库。
     */
    @PutMapping("/me/progress/{id}") public R saveProgress(
            @PathVariable int id, @Valid @RequestBody Progress value) {
        if (!Double.isFinite(value.getSeconds())) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "播放时间无效");
        catalog.validateEpisode(id, value.getEpisode());
        library.progress(identity.subject(), id, value.getEpisode(), value.getSeconds()); return R.ok();
    }
}
