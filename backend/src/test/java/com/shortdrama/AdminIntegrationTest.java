package com.shortdrama;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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

/** 后台权限和真实 MySQL CRUD 集成测试；业务写入由测试事务回滚。 */
@SpringBootTest(properties = {"app.job-recovery-enabled=false", "app.google-client-id=", "app.google-client-secret="})
@AutoConfigureMockMvc
@Transactional
class AdminIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;

    /** 使用独立管理员会话，无需邮箱或 Google 管理角色。 */
    private MockHttpSession admin() throws Exception {
        MockHttpSession session = new MockHttpSession();
        mvc.perform(post("/api/admin/login").session(session).with(csrf())
            .contentType("application/json").content("{\"username\":\"admin\",\"password\":\"123456\"}"))
            .andExpect(status().isOk());
        return session;
    }

    /** 返回接口 data 中的生成 ID。 */
    private long id(String body) throws Exception { return json.readTree(body).path("data").path("id").asLong(); }
    private int drama(MockHttpSession session) throws Exception {
        return (int) id(mvc.perform(post("/api/admin/dramas").session(session).with(csrf())
            .contentType("application/json")
            .content("{\"title\":\"后台事务测试剧\",\"genre\":\"测试题材\",\"tags\":[\"测试标签\",\"保留标签\"]}"))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }

    /** 验证未登录、错误密码及缺少 CSRF 的请求均无法操作后台。 */
    @Test void authorizationAndCsrf() throws Exception {
        mvc.perform(get("/api/admin/users")).andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/taxonomy")).andExpect(status().isForbidden());
        mvc.perform(post("/api/admin/login").with(csrf()).contentType("application/json")
            .content("{\"username\":\"admin\",\"password\":\"wrong\"}")).andExpect(status().isUnauthorized());
        MockHttpSession session = admin();
        mvc.perform(get("/api/admin/me").session(session)).andExpect(jsonPath("$.data.admin").value(true));
        mvc.perform(delete("/api/admin/dramas/1").session(session)).andExpect(status().isForbidden());
        mvc.perform(post("/api/admin/logout").session(session).with(csrf())).andExpect(status().isOk());
        mvc.perform(get("/api/admin/taxonomy").session(session)).andExpect(status().isForbidden());
    }

    @Test void editingMetadataPreservesNewPlaysUnlessViewsWereEdited() throws Exception {
        MockHttpSession session = admin();
        int id = drama(session);
        String path = "/api/admin/dramas/" + id;
        String views = "SELECT views FROM nova_drama WHERE id=?";
        assertEquals(0L, jdbc.queryForObject(views, Long.class, id));
        jdbc.update("UPDATE nova_drama SET views=107 WHERE id=?", id);
        // The editor opened at 100 views. Seven more plays arrived before the title was saved.
        mvc.perform(put(path).session(session).with(csrf()).contentType("application/json")
            .content("{\"title\":\"更新标题\",\"originalViews\":100,\"views\":100}")).andExpect(status().isOk());
        assertEquals(107L, jdbc.queryForObject(views, Long.class, id));
        mvc.perform(put(path).session(session).with(csrf()).contentType("application/json")
            .content("{\"title\":\"只改标题\"}")).andExpect(status().isOk());
        assertEquals(107L, jdbc.queryForObject(views, Long.class, id));
        mvc.perform(put(path).session(session).with(csrf()).contentType("application/json")
            .content("{\"title\":\"手动调整\",\"originalViews\":107,\"views\":0}")).andExpect(status().isOk());
        assertEquals(0L, jdbc.queryForObject(views, Long.class, id));
        mvc.perform(put(path).session(session).with(csrf()).contentType("application/json")
            .content("{\"title\":\"旧版表单\",\"views\":42}")).andExpect(status().isOk());
        mvc.perform(put(path).session(session).with(csrf()).contentType("application/json")
            .content("{\"title\":\"无效\",\"views\":-1}")).andExpect(status().isBadRequest());
        assertEquals(42L, jdbc.queryForObject(views, Long.class, id));
    }

    /** 完整验证新增、读取、更新、删除；结束任务与外键关联能够一并清理。 */
    @Test void dramaEpisodeCrudAndValidation() throws Exception {
        MockHttpSession session = admin();
        int dramaId = drama(session);
        String base = "/api/admin/dramas/" + dramaId;
        mvc.perform(get("/api/dramas/" + dramaId)).andExpect(status().isOk()).andExpect(jsonPath("$.data.title").value("后台事务测试剧"));
        mvc.perform(put(base).session(session).with(csrf()).contentType("application/json")
            .content("{\"title\":\"已修改\",\"rating\":\"9.8\",\"tags\":[]}")).andExpect(status().isOk());
        mvc.perform(get("/api/dramas/" + dramaId)).andExpect(jsonPath("$.data.title").value("已修改"));
        mvc.perform(post("/api/admin/dramas").session(session).with(csrf()).contentType("application/json")
            .content("{\"title\":\"\"}")).andExpect(status().isBadRequest());
        mvc.perform(put(base).session(session).with(csrf()).contentType("application/json")
            .content("{\"title\":\"测试\",\"rating\":\"abc\"}")).andExpect(status().isBadRequest());
        mvc.perform(put(base + "/episodes/2").session(session).with(csrf()).contentType("application/json")
            .content("{\"title\":\"测试第二集\",\"videoUrl\":\"https://example.com/test.mp4\"}")).andExpect(status().isOk());
        int episodeKey=jdbc.queryForObject("SELECT id FROM nova_episode WHERE drama_id=? AND number=2",Integer.class,dramaId);
        mvc.perform(put(base + "/episodes/2").session(session).with(csrf()).contentType("application/json")
            .content("{\"title\":\"重复新增\",\"videoUrl\":\"/api/media/other\"}")).andExpect(status().isConflict());
        mvc.perform(put(base + "/episodes/2").session(session).with(csrf()).contentType("application/json")
            .content("{\"episodeId\":"+episodeKey+",\"title\":\"已改剧集\",\"videoUrl\":\"/api/media/123\",\"sample\":false}")).andExpect(status().isOk());
        mvc.perform(get(base+"/episodes")).andExpect(status().isForbidden());
        mvc.perform(get(base+"/episodes").session(session)).andExpect(status().isOk())
           .andExpect(jsonPath("$.data[0].number").value(2)).andExpect(jsonPath("$.data[0].videoUrl").value("/api/media/123"));
        String compact=mvc.perform(get("/api/admin/dramas").param("compact","true").session(session))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        boolean found=false;
        for(com.fasterxml.jackson.databind.JsonNode item:json.readTree(compact).path("data")){
            assertFalse(item.has("episodes"));
            if(item.path("id").asInt()==dramaId){
                found=true;
                assertEquals("[2]",item.path("episodeNumbers").toString());
            }
        }
        assertTrue(found);
        mvc.perform(put(base + "/episodes/0").session(session).with(csrf()).contentType("application/json")
            .content("{\"title\":\"无效集数\",\"videoUrl\":\"/a.mp4\"}")).andExpect(status().isBadRequest());
        jdbc.update("INSERT INTO nova_transcode_job(drama_id,episode_number,title,original_name,source_path,status,created_by) VALUES (?,2,'测试任务','test.mp4','','COMPLETED','admin')", dramaId);
        mvc.perform(delete(base + "/episodes/2").session(session).with(csrf())).andExpect(status().isOk());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM nova_transcode_job WHERE drama_id=?", Integer.class, dramaId));
        jdbc.update("INSERT INTO nova_transcode_job(drama_id,episode_number,title,original_name,source_path,status,created_by) VALUES (?,1,'测试任务','test.mp4','','PROCESSING','admin')", dramaId);
        mvc.perform(delete(base).session(session).with(csrf())).andExpect(status().isConflict());
        jdbc.update("UPDATE nova_transcode_job SET status='FAILED' WHERE drama_id=?", dramaId);
        mvc.perform(delete(base).session(session).with(csrf())).andExpect(status().isOk());
        mvc.perform(get("/api/dramas/" + dramaId)).andExpect(status().isNotFound());
        mvc.perform(put(base).session(session).with(csrf()).contentType("application/json").content("{\"title\":\"不存在\"}")).andExpect(status().isNotFound());
    }

    /** 验证空闲类型可独立创建，重名冲突和重命名/删除关联更新。 */
    @Test void taxonomySynchronizesAssociations() throws Exception {
        MockHttpSession session = admin();
        int dramaId = drama(session);
        long unused = id(mvc.perform(post("/api/admin/taxonomy").session(session).with(csrf()).contentType("application/json")
            .content("{\"kind\":\"GENRE\",\"name\":\"未使用题材\"}")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        mvc.perform(post("/api/admin/taxonomy").session(session).with(csrf()).contentType("application/json")
            .content("{\"kind\":\"GENRE\",\"name\":\"未使用题材\"}")).andExpect(status().isConflict());
        long genre = jdbc.queryForObject("SELECT id FROM nova_taxonomy WHERE kind='GENRE' AND name='测试题材'", Long.class);
        long tag = jdbc.queryForObject("SELECT id FROM nova_taxonomy WHERE kind='TAG' AND name='测试标签'", Long.class);
        mvc.perform(put("/api/admin/taxonomy/" + genre).session(session).with(csrf()).contentType("application/json")
            .content("{\"name\":\"改名题材\"}")).andExpect(status().isOk());
        mvc.perform(put("/api/admin/taxonomy/" + tag).session(session).with(csrf()).contentType("application/json")
            .content("{\"name\":\"改名标签\"}")).andExpect(status().isOk());
        assertEquals("改名题材", jdbc.queryForObject("SELECT genre FROM nova_drama WHERE id=?", String.class, dramaId));
        JsonNode tags = json.readTree(jdbc.queryForObject("SELECT tags FROM nova_drama WHERE id=?", String.class, dramaId));
        assertEquals("改名标签", tags.get(0).asText());
        mvc.perform(delete("/api/admin/taxonomy/" + tag).session(session).with(csrf())).andExpect(status().isOk());
        tags = json.readTree(jdbc.queryForObject("SELECT tags FROM nova_drama WHERE id=?", String.class, dramaId));
        assertEquals(1, tags.size()); assertEquals("保留标签", tags.get(0).asText());
        mvc.perform(delete("/api/admin/taxonomy/" + genre).session(session).with(csrf())).andExpect(status().isOk());
        assertEquals("", jdbc.queryForObject("SELECT genre FROM nova_drama WHERE id=?", String.class, dramaId));
        mvc.perform(delete("/api/admin/taxonomy/" + unused).session(session).with(csrf())).andExpect(status().isOk());
    }

    /** 修改昵称不会被会话刷新覆盖；禁用后的个人数据和播放接口拒绝访问。 */
    @Test void userSearchRenameDisableAndDelete() throws Exception {
        MockHttpSession session = admin();
        int dramaId=drama(session);
        jdbc.update("INSERT INTO nova_episode(drama_id,number,title,video_url,sample) VALUES (?,1,'Episode 1','https://example.test/sample.mp4',TRUE)",dramaId);
        String subject = "nova-admin-crud-test";
        jdbc.update("INSERT INTO nova_user(subject,display_name,email,status) VALUES (?,'原始昵称','crud@example.com','ACTIVE')", subject);
        jdbc.update("INSERT INTO nova_favorite(subject,drama_id) VALUES (?,?)", subject,dramaId);
        jdbc.update("INSERT INTO nova_progress(subject,drama_id,episode_number,seconds) VALUES (?,?,1,10)", subject,dramaId);
        mvc.perform(get("/api/admin/users").session(session).param("q",subject)).andExpect(jsonPath("$.data.total").value(1))
            .andExpect(jsonPath("$.data.items[0].subject").value(subject));
        mvc.perform(put("/api/admin/users/" + subject).session(session).with(csrf()).contentType("application/json")
            .content("{\"displayName\":\"后台新昵称\",\"expectedDisplayName\":\"原始昵称\"}")).andExpect(status().isOk());
        mvc.perform(get("/api/auth/me").with(oidcLogin().idToken(t -> t.subject(subject))))
            .andExpect(jsonPath("$.data.user.name").value("后台新昵称"));
        mvc.perform(put("/api/admin/users/" + subject).session(session).with(csrf()).contentType("application/json")
            .content("{\"expectedStatus\":\"ACTIVE\",\"status\":\"DISABLED\"}")).andExpect(status().isOk());
        mvc.perform(put("/api/admin/users/"+subject).session(session).with(csrf()).contentType("application/json")
            .content("{\"displayName\":\"只改昵称\",\"expectedDisplayName\":\"后台新昵称\"}")).andExpect(status().isOk());
        mvc.perform(put("/api/admin/users/"+subject).session(session).with(csrf()).contentType("application/json")
            .content("{\"displayName\":\"过期昵称\",\"expectedDisplayName\":\"后台新昵称\"}")).andExpect(status().isConflict());
        mvc.perform(put("/api/admin/users/"+subject).session(session).with(csrf()).contentType("application/json")
            .content("{\"displayName\":\"旧表单\",\"status\":\"ACTIVE\"}")).andExpect(status().isConflict());
        assertEquals("只改昵称",jdbc.queryForObject("SELECT display_name FROM nova_user WHERE subject=?",String.class,subject));
        mvc.perform(get("/api/admin/users").session(session).param("q",subject).param("status","ACTIVE"))
            .andExpect(jsonPath("$.data.total").value(0));
        mvc.perform(get("/api/me/favorites").with(oidcLogin().idToken(t -> t.subject(subject)))).andExpect(status().isForbidden());
        mvc.perform(get("/api/dramas/"+dramaId+"/episodes/1/stream").with(oidcLogin().idToken(t -> t.subject(subject)))).andExpect(status().isForbidden());
        mvc.perform(delete("/api/admin/users/" + subject).session(session).with(csrf())).andExpect(status().isOk());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM nova_favorite WHERE subject=?", Integer.class, subject));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM nova_progress WHERE subject=?", Integer.class, subject));
        mvc.perform(delete("/api/admin/users/" + subject).session(session).with(csrf())).andExpect(status().isNotFound());
    }
}
