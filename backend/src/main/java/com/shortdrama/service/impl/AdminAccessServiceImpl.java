package com.shortdrama.service.impl;

import com.shortdrama.service.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import javax.servlet.http.HttpSession;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/** 独立管理员账号鉴权，不依赖 Google 用户、邮箱白名单或业务用户表。 */
@Service("adminAccessService")
public class AdminAccessServiceImpl implements AdminAccessService {
    private final String username;
    private final String password;
    private final OperatorService operators;
    private final StaffAccessService staff;
    public AdminAccessServiceImpl(@Value("${app.admin-username:}") String username, @Value("${app.admin-password:}") String password, OperatorService operators, StaffAccessService staff) {
        this.staff=staff;
        this.operators=operators;
        this.username = username == null ? "" : username.trim();
        this.password = password == null ? "" : password;
    }
    /** 验证配置中的后台账号并创建服务端会话。 */
    @Override
    public void login(String inputUser, String inputPassword, HttpSession session) {
        logout(session);
        if (username.isEmpty() || password.isEmpty() || inputUser == null || inputPassword == null ||
            !username.equals(inputUser) || !MessageDigest.isEqual(password.getBytes(StandardCharsets.UTF_8), inputPassword.getBytes(StandardCharsets.UTF_8)))
            {if(staff.login(inputUser,inputPassword,session) || operators.login(inputUser,inputPassword,session))return;
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "后台账号或密码错误，或账号已停用/暂时锁定");}
        session.setAttribute("NOVA_ADMIN_AUTH", Boolean.TRUE);
        session.setAttribute("NOVA_ADMIN_NAME", username);
    }
    @Override
    public boolean isAdmin(HttpSession session) { return session != null && Boolean.TRUE.equals(session.getAttribute("NOVA_ADMIN_AUTH")); }
    @Override
    public boolean isAdmin(OidcUser ignored, HttpSession session) { return isAdmin(session); }
    @Override
    public void requireAdmin(HttpSession session) { if (!isAdmin(session)) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "需要管理员登录"); }
    @Override public void requireAny(HttpSession session, String... permissions) {
        if (isAdmin(session)) return;
        if (session==null || session.getAttribute(StaffAccessService.ID)==null) requireAdmin(session);
        staff.requireAny(session,permissions);
    }
    @Override
    public void logout(HttpSession session) { if (session != null) for(String key:new String[]{"NOVA_ADMIN_AUTH","NOVA_ADMIN_NAME","NOVA_OPERATOR_ID","NOVA_OPERATOR_VERSION",StaffAccessService.ID,StaffAccessService.REVISION})session.removeAttribute(key); }
}
