package com.shortdrama;

import static org.hamcrest.Matchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/**
 * 基于 MockMvc 与实际 MySQL 的接口集成测试。
 * 每次事务独立创建测试片库；每个测试在事务中执行并回滚写入，
 * OIDC 身份由测试工具模拟，不会调用真实 Google 登录。
 */
@SpringBootTest(properties = {"app.job-recovery-enabled=false", "app.google-client-id=", "app.google-client-secret="})
@AutoConfigureMockMvc
@Transactional
class ApiIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
    @Autowired com.shortdrama.service.AdminCatalogService catalog;
    private int drama;private String title,genre;
    @BeforeEach void fixture(){String key=java.util.UUID.randomUUID().toString();title="api-title-"+key;genre="api-"+key;drama=TestCatalogFixture.create(catalog,jdbc,title,genre);TestCatalogFixture.create(catalog,jdbc,"second-"+key,genre);}
    /**
     * 验证目录筛选、404 处理和公开选集接口不泄露视频地址。
     */
    @Test void catalogFiltersAndNotFound() throws Exception {
        mvc.perform(get("/api/dramas/page").param("q","  "+title+"  ").param("genre",genre).param("sort","rating"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(1))
            .andExpect(jsonPath("$.data.items[0].id").value(drama));
        mvc.perform(get("/api/dramas/page").param("q",title).param("genre","!"+genre))
            .andExpect(jsonPath("$.data.total").value(0)).andExpect(jsonPath("$.data.items",empty()));
        mvc.perform(get("/api/dramas/"+drama)).andExpect(jsonPath("$.data.episodes").value(2))
            .andExpect(jsonPath("$.data.episodeList[0].number").value(1))
            .andExpect(jsonPath("$.data.episodeList[0].sample").value(true))
            .andExpect(jsonPath("$.data.episodeList[1].title").value("Episode 2"))
            .andExpect(jsonPath("$.data.episodeList[1].video_url").doesNotExist());
        mvc.perform(get("/api/dramas")).andExpect(status().isOk()).andExpect(jsonPath("$.data", hasSize(jdbc.queryForObject("SELECT COUNT(*) FROM nova_drama", Integer.class))));
        mvc.perform(get("/api/dramas").param("q", title)).andExpect(jsonPath("$.data", hasSize(1)));
        mvc.perform(get("/api/dramas").param("genre", genre)).andExpect(jsonPath("$.data", hasSize(2)));
        mvc.perform(get("/api/dramas/2147483647")).andExpect(status().isNotFound());
        mvc.perform(get("/api/dramas/"+drama)).andExpect(jsonPath("$.data.episodeList", hasSize(jdbc.queryForObject("SELECT COUNT(*) FROM nova_episode WHERE drama_id=?", Integer.class,drama))))
            .andExpect(jsonPath("$.data.episodeList[0].videoUrl").doesNotExist());
    }
    @Test void favoritesPageIsOrderedFilteredBoundedAndPrivate() throws Exception {
        int second=jdbc.queryForObject("SELECT MAX(id) FROM nova_drama WHERE genre=?",Integer.class,genre);
        String owner="favorites-"+genre;
        for(int id:new int[]{second,drama}) {
            mvc.perform(put("/api/me/favorites/"+id).with(oidcLogin().idToken(t->t.subject(owner))).with(csrf()))
                .andExpect(status().isOk());
        }
        String path="/api/me/favorites/page";
        mvc.perform(get(path).with(oidcLogin().idToken(t->t.subject(owner))).param("genre",genre).param("size","1"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.items",hasSize(1))).andExpect(jsonPath("$.data.total").value(2))
            .andExpect(jsonPath("$.data.pages").value(2)).andExpect(jsonPath("$.data.items[0].id").value(drama))
            .andExpect(jsonPath("$.data.items[0].videoUrl").doesNotExist());
        mvc.perform(get(path).with(oidcLogin().idToken(t->t.subject(owner))).param("page","99").param("size","1"))
            .andExpect(jsonPath("$.data.page").value(2)).andExpect(jsonPath("$.data.items[0].id").value(second));
        mvc.perform(get(path).with(oidcLogin().idToken(t->t.subject(owner))).param("q",title))
            .andExpect(jsonPath("$.data.total").value(1)).andExpect(jsonPath("$.data.items[0].id").value(drama));
        mvc.perform(get(path).with(oidcLogin().idToken(t->t.subject("other-"+genre))).param("subject",owner))
            .andExpect(jsonPath("$.data.items",empty())).andExpect(jsonPath("$.data.total").value(0));
        mvc.perform(get(path).param("subject",owner)).andExpect(jsonPath("$.data.items",empty()));
        mvc.perform(get(path).param("size","49")).andExpect(status().isBadRequest());
        mvc.perform(get(path).param("page","0")).andExpect(status().isBadRequest());
    }
    /**
     * 验证游客访问个人接口受限，已登录但缺少 CSRF 令牌的写操作也被拒绝。
     */
    @Test void anonymousAndForgedRequestsAreDenied() throws Exception {
        mvc.perform(get("/api/auth/me")).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.authenticated").value(false)).andExpect(jsonPath("$.data.googleEnabled").value(false));
        mvc.perform(get("/api/me/favorites")).andExpect(status().isOk());
        mvc.perform(get("/api/dramas/"+drama+"/episodes/1/stream")).andExpect(status().isOk());
        mvc.perform(put("/api/me/favorites/"+drama).with(oidcLogin())).andExpect(status().isForbidden());
        mvc.perform(get("/api/auth/csrf")).andExpect(jsonPath("$.data.token", not(emptyString())));
    }
    /**
     * 使用两个模拟身份验证收藏幂等与账户隔离，并检查进度保存、参数校验和片源查询。
     */
    @Test void favoritesAndProgressAreIsolatedAndIdempotent() throws Exception {
        mvc.perform(put("/api/me/favorites/"+drama).with(oidcLogin().idToken(t -> t.subject("nova-test-alice"))).with(csrf())).andExpect(status().isOk());
        mvc.perform(put("/api/me/favorites/"+drama).with(oidcLogin().idToken(t -> t.subject("nova-test-alice"))).with(csrf())).andExpect(status().isOk());
        mvc.perform(get("/api/me/favorites").with(oidcLogin().idToken(t -> t.subject("nova-test-alice")))).andExpect(jsonPath("$.data", contains(drama)));
        mvc.perform(get("/api/me/favorites").with(oidcLogin().idToken(t -> t.subject("nova-test-bob")))).andExpect(jsonPath("$.data", empty()));
        mvc.perform(put("/api/me/progress/"+drama).with(oidcLogin().idToken(t -> t.subject("nova-test-alice"))).with(csrf())
            .contentType("application/json").content("{\"episode\":2,\"seconds\":32.5}")).andExpect(status().isOk());
        mvc.perform(get("/api/me/progress").with(oidcLogin().idToken(t -> t.subject("nova-test-alice"))))
            .andExpect(jsonPath("$.data[0].episode").value(2)).andExpect(jsonPath("$.data[0].seconds").value(32.5));
        mvc.perform(get("/api/me/progress").with(oidcLogin().idToken(t -> t.subject("nova-test-bob")))).andExpect(jsonPath("$.data", empty()));
        mvc.perform(put("/api/me/progress/"+drama).with(oidcLogin()).with(csrf()).contentType("application/json")
            .content("{\"episode\":2,\"seconds\":-1}")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/dramas/"+drama+"/episodes/2/stream").with(oidcLogin())).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.sample").value(true)).andExpect(jsonPath("$.data.url", startsWith("https://")));
        mvc.perform(get("/api/dramas/"+drama+"/episodes/99/stream").with(oidcLogin())).andExpect(status().isNotFound());
        mvc.perform(delete("/api/me/favorites/"+drama).with(oidcLogin().idToken(t -> t.subject("nova-test-alice"))).with(csrf())).andExpect(status().isOk());
        mvc.perform(get("/api/me/favorites").with(oidcLogin().idToken(t -> t.subject("nova-test-alice")))).andExpect(jsonPath("$.data", empty()));
    }
    /**
     * 验证退出操作同样要求 CSRF 令牌，合法退出返回 HTTP 204。
     */
    @Test void logoutRequiresCsrf() throws Exception {
        mvc.perform(post("/api/logout").with(oidcLogin())).andExpect(status().isForbidden());
        mvc.perform(post("/api/logout").with(oidcLogin()).with(csrf())).andExpect(status().isNoContent());
    }
    /** 认证后的下一次请求仅凭会话恢复身份，无需再次注入模拟登录。 */
    @Test void authenticatedIdentitySurvivesNextRequestUsingSession() throws Exception {
        org.springframework.test.web.servlet.MvcResult loginResult = mvc.perform(get("/api/auth/me")
                .with(oidcLogin().idToken(t -> t.subject("nova-test-session"))))
            .andExpect(jsonPath("$.data.authenticated").value(true)).andReturn();
        org.springframework.mock.web.MockHttpSession session =
            (org.springframework.mock.web.MockHttpSession) loginResult.getRequest().getSession(false);
        org.junit.jupiter.api.Assertions.assertNotNull(session);
        mvc.perform(get("/api/auth/me").session(session))
            .andExpect(jsonPath("$.data.authenticated").value(true))
            .andExpect(jsonPath("$.data.user.name").exists());
        mvc.perform(get("/api/me/favorites").session(session)).andExpect(status().isOk());
        mvc.perform(post("/api/logout").session(session).with(csrf())).andExpect(status().isNoContent());
        org.junit.jupiter.api.Assertions.assertTrue(session.isInvalid());
    }
}
