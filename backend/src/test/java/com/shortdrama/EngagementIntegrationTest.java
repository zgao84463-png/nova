package com.shortdrama;

import com.shortdrama.service.AdminCatalogService;
import com.shortdrama.service.EngagementService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 真实 MySQL 验证互动去重、基数兼容及权限；每个测试结束回滚，不发送支付或广告事件。 */
@SpringBootTest(properties={"app.job-recovery-enabled=false","app.google-client-id=","app.google-client-secret="})
@AutoConfigureMockMvc
@Transactional
class EngagementIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired AdminCatalogService catalog;
    @Autowired EngagementService engagement;
    int drama;
    @BeforeEach void fixture() {
        drama=TestCatalogFixture.create(catalog,jdbc,"互动测试","互动题材");
    }
    private MockHttpSession admin() throws Exception {
        MockHttpSession session=new MockHttpSession();
        mvc.perform(post("/api/admin/login").session(session).with(csrf()).contentType("application/json")
            .content("{\"username\":\"admin\",\"password\":\"123456\"}")).andExpect(status().isOk());
        return session;
    }
    /** 展示基数与真实记录相加；同账号重试和重复取消均幂等，不影响他人。 */
    @Test void distinctLikesAndSaves() throws Exception {
        mvc.perform(get("/api/dramas/"+drama+"/engagement"))
            .andExpect(jsonPath("$.data.likeCount").value(0)).andExpect(jsonPath("$.data.favoriteCount").value(0));
        jdbc.update("UPDATE nova_drama SET like_base=205000,favorite_base=505000 WHERE id=?",drama);
        String like="/api/me/likes/"+drama;
        for(int n=0;n<2;n++) mvc.perform(put(like).with(oidcLogin().idToken(t->t.subject("engage-a"))).with(csrf())
            .contentType("application/json").content("{\"enabled\":true}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.likeCount").value(205001)).andExpect(jsonPath("$.data.liked").value(true));
        mvc.perform(put(like).with(oidcLogin().idToken(t->t.subject("engage-b"))).with(csrf())
            .contentType("application/json").content("{\"enabled\":true}"))
            .andExpect(jsonPath("$.data.likeCount").value(205002));
        mvc.perform(put("/api/me/favorites/"+drama).with(oidcLogin().idToken(t->t.subject("engage-a"))).with(csrf())).andExpect(status().isOk());
        mvc.perform(get("/api/dramas/"+drama+"/engagement"))
            .andExpect(jsonPath("$.data.likeCount").value(205002)).andExpect(jsonPath("$.data.favoriteCount").value(505001))
            .andExpect(jsonPath("$.data.liked").value(false)).andExpect(jsonPath("$.data.saved").value(false));
        mvc.perform(get("/api/dramas/"+drama)).andExpect(jsonPath("$.data.likeCount").value(205002));
        for(int n=0;n<2;n++) mvc.perform(put(like).with(oidcLogin().idToken(t->t.subject("engage-a"))).with(csrf())
            .contentType("application/json").content("{\"enabled\":false}"))
            .andExpect(jsonPath("$.data.likeCount").value(205001)).andExpect(jsonPath("$.data.liked").value(false));
        catalog.delete(drama);
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_like WHERE drama_id=?",Integer.class,drama));
    }
    /** 匿名不能点赞，真实登录也需要 CSRF；缺失状态或剧集返回明确错误。 */
    @Test void permissionsAndValidation() throws Exception {
        String path="/api/me/likes/"+drama;
        mvc.perform(put(path).with(csrf()).contentType("application/json").content("{\"enabled\":true}")).andExpect(status().isUnauthorized());
        mvc.perform(put(path).with(oidcLogin()).contentType("application/json").content("{\"enabled\":true}")).andExpect(status().isForbidden());
        mvc.perform(put(path).with(oidcLogin()).with(csrf()).contentType("application/json").content("{}")) .andExpect(status().isBadRequest());
        mvc.perform(put("/api/me/likes/2147483647").with(oidcLogin()).with(csrf()).contentType("application/json").content("{\"enabled\":true}")) .andExpect(status().isNotFound());
        mvc.perform(get("/api/dramas/2147483647/engagement")).andExpect(status().isNotFound());
    }
    /** 旧后台省略字段保留基数，非法值拒绝，更新不清除互动，删用户仅清除该用户记录。 */
    @Test void adminBasesAndUserCleanup() throws Exception {
        MockHttpSession session=admin();
        String path="/api/admin/dramas/"+drama;
        engagement.like(drama,"engage-admin",true);
        jdbc.update("INSERT INTO nova_user(subject,display_name,email,status) VALUES ('engage-admin','测试','engage@example.test','ACTIVE')");
        mvc.perform(put(path).session(session).with(csrf()).contentType("application/json")
            .content("{\"title\":\"互动设置\",\"likeBase\":20,\"favoriteBase\":30}")).andExpect(status().isOk());
        mvc.perform(put(path).session(session).with(csrf()).contentType("application/json")
            .content("{\"title\":\"旧后台兼容\"}")).andExpect(status().isOk());
        mvc.perform(get("/api/dramas/"+drama+"/engagement")).andExpect(jsonPath("$.data.likeCount").value(21)).andExpect(jsonPath("$.data.favoriteCount").value(30));
        for(String invalid:new String[]{"-1","1000000000001"})
            mvc.perform(put(path).session(session).with(csrf()).contentType("application/json")
                .content("{\"title\":\"非法值\",\"likeBase\":"+invalid+"}")).andExpect(status().isBadRequest());
        mvc.perform(delete("/api/admin/users/engage-admin").session(session).with(csrf())).andExpect(status().isOk());
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_like WHERE subject='engage-admin'",Integer.class));
        assertEquals(20L,engagement.summary(drama,null).get("likeCount"));
    }
}
