package com.shortdrama.config;

import com.shortdrama.service.LibraryService;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.ConnectException;
import javax.servlet.http.*;
import org.slf4j.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.*;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.web.authentication.*;
import org.springframework.stereotype.Component;

/**
 * Google 登录结果处理器：成功后同步本站用户，失败后返回可识别的原因。
 * 不记录授权码、令牌、客户端密钥或用户资料，避免敏感信息进入日志和重定向 URL。
 */
@Component
public class GoogleLoginHandler implements AuthenticationSuccessHandler, AuthenticationFailureHandler {
    private static final Logger log = LoggerFactory.getLogger(GoogleLoginHandler.class);
    private final LibraryService library;
    private final String frontend;
    public GoogleLoginHandler(LibraryService library, @Value("${app.frontend-url}") String frontend) {
        this.library = library; this.frontend = frontend;
    }
    /** 身份校验成功后先同步数据库，再返回前端。Spring Security 负责保存认证会话。 */
    @Override public void onAuthenticationSuccess(HttpServletRequest request, HttpServletResponse response,
            Authentication authentication) throws IOException {
        try {
            String target=java.util.Objects.toString(request.getAttribute("NOVA_OAUTH_TARGET_SITE"),SiteWorkspaceContext.current());
            try(SiteWorkspaceContext.Scope ignored=SiteWorkspaceContext.use(target)){library.user((OidcUser) authentication.getPrincipal());}
        } catch (RuntimeException e) {
            SecurityContextHolder.clearContext();
            HttpSession session = request.getSession(false);
            if (session != null) session.invalidate();
            log.warn("Google login user persistence failed: {}", e.getClass().getSimpleName());
            response.sendRedirect(frontend + "/?login=error&reason=user_save_failed");
            return;
        }
        log.info("Google OAuth login succeeded and user synchronized");
        response.sendRedirect(frontend + "/?login=success");
    }
    /** 给前端返回有限的原因标记，不把原始异常内容暴露给用户。 */
    @Override public void onAuthenticationFailure(HttpServletRequest request, HttpServletResponse response,
            AuthenticationException exception) throws IOException {
        OAuth2AuthenticationException oauthException = exception instanceof OAuth2AuthenticationException
            ? (OAuth2AuthenticationException) exception : null;
        String code = oauthException != null && oauthException.getError() != null
            ? oauthException.getError().getErrorCode() : "authentication_failed";
        String reason = "authentication_failed";
        if ("authorization_request_not_found".equals(code)) reason = "session_missing";
        else if ("invalid_client".equals(code) || "unauthorized_client".equals(code)) reason = "client_config";
        else if ("access_denied".equals(code)) reason = "access_denied";
        else if ("invalid_token_response".equals(code)) reason = "google_connection";
        for (Throwable cause = exception; cause != null; cause = cause.getCause()) {
            if (cause instanceof SocketTimeoutException || cause instanceof ConnectException) {
                reason = "google_connection"; break;
            }
        }
        // OAuth 异常消息可能包含远端响应，只记录受限错误码与根因类型。
        Throwable root = exception;
        while (root.getCause() != null && root.getCause() != root) root = root.getCause();
        String safeCode = code != null && code.matches("[a-z_]{1,64}") ? code : "unknown";
        log.warn("Google OAuth login failed: reason={}, code={}, exception={}, rootType={}",
            new Object[] { reason, safeCode, exception.getClass().getSimpleName(), root.getClass().getSimpleName() });
        response.sendRedirect(frontend + "/?login=error&reason=" + reason);
    }
}
