package com.shortdrama;

import static org.hamcrest.Matchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest(properties = {"app.job-recovery-enabled=false", 
    "app.google-client-id=test-client.apps.googleusercontent.com",
    "app.google-client-secret=test-only-not-a-real-secret"
})
/**
 * Google OAuth2 配置测试，使用非真实客户端凭据验证授权入口。
 * 只检查应用生成的重定向响应，不执行 Google 账户授权或令牌交换。
 */
@AutoConfigureMockMvc
class GoogleOAuthConfigurationTest {
    @Autowired MockMvc mvc;
    /**
     * 验证授权入口指向 Google，包含 state、openid 范围及预期的回调地址。
     */
    @Test void configuredGoogleFlowUsesStateAndExpectedCallback() throws Exception {
        mvc.perform(get("/api/auth/me")).andExpect(jsonPath("$.data.googleEnabled").value(true));
        mvc.perform(get("/oauth2/authorization/google"))
            .andExpect(status().is3xxRedirection())
            .andExpect(header().string("Location", startsWith("https://accounts.google.com/o/oauth2/v2/auth?")))
            .andExpect(header().string("Location", containsString("state=")))
            .andExpect(header().string("Location", containsString("openid")))
            .andExpect(header().string("Location", containsString("redirect_uri=http://localhost:8085/login/oauth2/code/google")));
    }
}
