package com.shortdrama;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.stream.Stream;

/** 验证外部前端构建产物可公开读取，页面刷新与后台接口权限、CSRF 防护互不干扰。 */
@SpringBootTest(properties = {"app.serve-frontend=true",
    "spring.web.resources.static-locations=file:../frontend/dist/", "app.job-recovery-enabled=false",
    "app.google-client-id=", "app.google-client-secret=", "app.traffic.queue-enabled=false"})
@AutoConfigureMockMvc
class FrontendHostingIntegrationTest {
    @Autowired MockMvc mvc;

    @Test void publicPagesCanBeRefreshedWithoutAuthentication() throws Exception {
        for (String path : new String[]{"/", "/discover", "/ranking", "/favorites", "/admin",
            "/admin/home", "/admin/traffic", "/admin/storage", "/admin/billing", "/admin/orders", "/about", "/terms",
            "/privacy", "/cookies", "/copyright", "/youth-protection"}) {
            mvc.perform(get(path)).andExpect(status().isOk()).andExpect(forwardedUrl("/index.html"));
        }
        mvc.perform(get("/index.html")).andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("text/html"))
            .andExpect(content().string(containsString("id=\"app\"")));
        mvc.perform(get("/favicon.svg")).andExpect(status().isOk());
    }

    @Test void missingResourcesAndApisAreNeverReplacedByTheFrontend() throws Exception {
        mvc.perform(get("/assets/missing-deployment-file.js")).andExpect(status().isNotFound());
        mvc.perform(get("/config/application-prod.yml")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/unknown-deployment-api")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/admin/overview")).andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/home")).andExpect(status().isForbidden());
    }

    @Test void servingAdminHtmlDoesNotRemoveAdminOrCsrfChecks() throws Exception {
        MockHttpSession session = new MockHttpSession();
        session.setAttribute("NOVA_ADMIN_AUTH", true);
        mvc.perform(get("/api/admin/me").session(session)).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.admin").value(true));
        mvc.perform(post("/api/admin/login").contentType("application/json")
            .content("{\"username\":\"invalid\",\"password\":\"invalid\"}"))
            .andExpect(status().isForbidden());
        mvc.perform(post("/api/admin/login").with(csrf()).contentType("application/json")
            .content("{\"username\":\"invalid\",\"password\":\"invalid\"}"))
            .andExpect(status().isUnauthorized());
    }

    @Test void onlyVersionedAssetsReceivePublicLongTermCaching() throws Exception {
        String name;
        try (Stream<Path> files = Files.list(Paths.get("../frontend/dist/assets"))) {
            name = files.filter(path -> path.toString().endsWith(".js")).findFirst().get().getFileName().toString();
        }
        mvc.perform(get("/assets/" + name)).andExpect(status().isOk())
            .andExpect(header().string("Cache-Control", "max-age=2592000, public"));
        mvc.perform(get("/index.html")).andExpect(status().isOk())
            .andExpect(header().string("Cache-Control", containsString("no-store")));
        mvc.perform(get("/api/auth/me")).andExpect(status().isOk())
            .andExpect(header().string("Cache-Control", containsString("no-store")));
    }
}
