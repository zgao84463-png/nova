package com.shortdrama.config;

import java.util.Arrays;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.oauth2.client.registration.*;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.client.endpoint.DefaultAuthorizationCodeTokenResponseClient;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.config.annotation.web.configuration.WebSecurityCustomizer;
import org.springframework.security.web.csrf.*;
import org.springframework.web.cors.*;
import org.springframework.web.client.RestTemplate;

/**
 * 配置 Google 登录、接口访问权限、跨域请求和 CSRF 防护。
 * 登录状态由服务端会话维护；游客使用随机 Cookie 保存权益，片源由支付服务检查访问权限。
 */
@Configuration
public class SecurityConfig {
    /** 非法方法及路径仍由严格防火墙拒绝，直接返回400，避免错误页二次抛错产生重复500。 */
    @Bean
    WebSecurityCustomizer rejectedRequests(com.shortdrama.service.SystemLogService logs,
            com.fasterxml.jackson.databind.ObjectMapper json) {
        return web -> web.requestRejectedHandler((request, response, exception) -> {
            logs.record("WARN", "SECURITY", "HttpFirewall", "请求被安全规则拒绝", exception, 400, 0);
            response.setStatus(400);
            response.setContentType("application/json;charset=UTF-8");
            json.writeValue(response.getWriter(), com.shortdrama.utils.R.error(400, "Invalid request.")
                .put("traceId", request.getAttribute("NOVA_TRACE_ID")));
        });
    }

    /**
     * 构建安全过滤器链。
     * 公开接口与受保护接口在此集中声明，未登录和无权限请求返回 JSON 错误。
     * @param http Spring Security 提供的安全配置构建器
     * @param frontend 登录完成后跳回的前端站点地址
     * @param clientId Google OAuth 客户端 ID，留空时不启用 Google 登录
     * @param secret Google OAuth 客户端密钥
     * @param redirectUri Google 授权后回调的后端地址
     * @param googleRestTemplate Google 服务端请求使用的网络配置
     * @param googleOidcUserService Google 用户资料读取服务
     * @param googleLoginHandler 同步用户并返回可识别的登录结果
     * @return 应用于请求的安全过滤器链
     * @throws Exception 安全配置构建失败时抛出
     */
    @Bean
    SecurityFilterChain security(HttpSecurity http,
            @Value("${app.frontend-url}") String frontend,
            @Value("${app.google-client-id:}") String clientId,
            @Value("${app.google-client-secret:}") String secret,
            @Value("${app.oauth-redirect-uri}") String redirectUri,
            @Qualifier("googleRestTemplate") RestTemplate googleRestTemplate, OidcUserService googleOidcUserService,
            GoogleLoginHandler googleLoginHandler) throws Exception {
        /*
         * CSRF Cookie 可供前端读取并回传到 X-XSRF-TOKEN 请求头；
         * 它不是登录凭据。NOVA_SESSION 会话 Cookie 的 HttpOnly 设置由应用配置管理。
         */
        CookieCsrfTokenRepository csrfRepository = CookieCsrfTokenRepository.withHttpOnlyFalse();
        csrfRepository.setCookieName("NOVA_XSRF_TOKEN");
        http.cors(cors -> {}).csrf(csrf -> csrf
                .csrfTokenRepository(csrfRepository).ignoringAntMatchers("/api/billing/stripe/webhook"))
            .authorizeRequests(auth -> auth
                /* Java 直连部署时公开 Vue 页面和构建资源；后台数据仍由接口校验管理员身份。 */
                .antMatchers("/adminadmin", "/adminadmin/**", "/api/adminadmin/**", "/", "/index.html", "/assets/**", "/favicon.svg", "/nova-oauth-logo.png",
                    "/discover", "/ranking", "/favorites", "/admin", "/admin/home", "/admin/traffic",
                    "/disputes", "/api/disputes/**", "/admin/disputes", "/admin/storage", "/admin/billing", "/admin/orders", "/admin/logs", "/admin/comments", "/admin/operators", "/admin/my-traffic", "/about", "/terms", "/privacy", "/cookies",
                    "/copyright", "/youth-protection", "/admin/watch", "/admin/marketing").permitAll()
                .antMatchers("/api/auth/**", "/api/admin/**", "/api/traffic/**", "/api/client-errors", "/api/images/*", "/api/billing/**", "/api/me/**", "/api/media/**", "/api/health", "/error").permitAll()
                /*
                 * 片源接口允许游客请求，控制器解析本站身份并逐集检查支付权益。
                 */
                .antMatchers("/api/dramas/*/episodes/*/stream", "/api/dramas/*/engagement", "/api/dramas/*/comments", "/api/dramas/*/comments/*/replies", "/api/dramas/*/comments/*/like").permitAll()
                .antMatchers("/api/home", "/api/dramas", "/api/dramas/*", "/oauth2/**", "/login/**").permitAll()
                .anyRequest().authenticated())
            .exceptionHandling(errors -> errors.authenticationEntryPoint((req, res, e) -> {
                res.setStatus(401); res.setContentType("application/json;charset=UTF-8");
                res.getWriter().write("{\"message\":\"Please sign in.\"}");
            }).accessDeniedHandler((req, res, e) -> {
                res.setStatus(403); res.setContentType("application/json;charset=UTF-8");
                res.getWriter().write("{\"message\":\"请求验证失败，请刷新页面后重试\"}");
            }))
            /*
             * 退出时销毁服务端会话、清除认证信息和会话 Cookie，返回 HTTP 204。
             */
            .logout(logout -> logout.logoutUrl("/api/logout")
                .invalidateHttpSession(true).clearAuthentication(true).deleteCookies("NOVA_SESSION", "NOVA_XSRF_TOKEN", "NOVA_GUEST")
                .logoutSuccessHandler((req, res, auth) -> res.setStatus(204)));
        /*
         * 只有配置了客户端 ID 与密钥，才注册 Google 授权码登录流程。
         * openid 启用 OIDC 身份验证，sub 是 Google 为用户提供的稳定身份标识。
         * 固定声明提供方端点，避免启动阶段依赖远程元数据发现。
         */
        if (!clientId.trim().isEmpty() && !secret.trim().isEmpty()) {
            ClientRegistration google = ClientRegistration.withRegistrationId("google")
                .clientId(clientId).clientSecret(secret).clientName("Google")
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri(redirectUri).scope("openid", "profile", "email")
                .authorizationUri("https://accounts.google.com/o/oauth2/v2/auth")
                .tokenUri("https://oauth2.googleapis.com/token")
                .userInfoUri("https://openidconnect.googleapis.com/v1/userinfo")
                .userNameAttributeName("sub").jwkSetUri("https://www.googleapis.com/oauth2/v3/certs")
                .issuerUri("https://accounts.google.com").build();
            DefaultAuthorizationCodeTokenResponseClient tokenClient = new DefaultAuthorizationCodeTokenResponseClient();
            tokenClient.setRestOperations(googleRestTemplate);
            http.oauth2Login(login -> login
                .clientRegistrationRepository(new InMemoryClientRegistrationRepository(google))
                .tokenEndpoint(token -> token.accessTokenResponseClient(tokenClient))
                .userInfoEndpoint(info -> info.oidcUserService(googleOidcUserService))
                .successHandler(googleLoginHandler)
                .failureHandler(googleLoginHandler));
        }
        return http.build();
    }

    /**
     * 允许配置中的单一前端来源携带会话 Cookie 访问接口。
     * 仅开放业务所需方法及请求头，携带凭据的跨域请求不能使用通配来源。
     * @param frontend 获准访问后端的前端 Origin
     * @return 应用于所有路径的跨域配置
     */
    @Bean(name="corsConfigurationSource")
    CorsConfigurationSource cors(@Value("${app.frontend-url}") String frontend) {
        CorsConfiguration config = new CorsConfiguration();
        config.setAllowedOrigins(com.shortdrama.utils.FrontendOrigins.include(Arrays.asList(frontend)));
        config.setAllowedMethods(Arrays.asList("GET", "POST", "PUT", "DELETE", "OPTIONS"));
        config.setAllowedHeaders(Arrays.asList("Content-Type", "X-XSRF-TOKEN", "Range", "X-Nova-Demo-Admin"));
        config.setExposedHeaders(Arrays.asList("Content-Length", "Content-Range", "Accept-Ranges"));
        config.setAllowCredentials(true);
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", config);
        return source;
    }
}
