package com.shortdrama.service;

import javax.servlet.http.HttpSession;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;

/** AdminAccessService 业务契约。实现位于 service.impl，调用方依赖接口。 */
public interface AdminAccessService {
    void login(String inputUser, String inputPassword, HttpSession session);

    boolean isAdmin(HttpSession session);

    boolean isAdmin(OidcUser ignored, HttpSession session);

    void requireAdmin(HttpSession session);

    void requireAny(HttpSession session, String... permissions);

    void logout(HttpSession session);
}
