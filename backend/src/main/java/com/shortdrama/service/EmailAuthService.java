package com.shortdrama.service;

import java.time.*;
import java.util.*;
import javax.servlet.http.HttpServletRequest;
import javax.validation.constraints.*;

/** EmailAuthService 业务契约。实现位于 service.impl，调用方依赖接口。 */
public interface EmailAuthService {
    void rate(HttpServletRequest request, String email);

    String register(Credentials value);

    LoginResult login(Credentials value);

    public static class LoginResult {
        public final String subject;public final boolean newAccount;
        public LoginResult(String subject,boolean newAccount){this.subject=subject;this.newAccount=newAccount;}
    }

    public static class Credentials {@NotBlank @Email @Size(max=254) public String email;@Deprecated public String password;}
}
