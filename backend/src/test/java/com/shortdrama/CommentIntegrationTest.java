package com.shortdrama;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shortdrama.service.AdminCatalogService;
import com.shortdrama.service.CommentService;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 真实 MySQL/安全过滤器验证审核隔离；测试数据在事务结束时回滚，不发送外部回传。 */
@SpringBootTest(properties={"app.job-recovery-enabled=false", "app.google-client-id=", "app.google-client-secret=", "app.traffic.queue-enabled=false", "app.traffic.delivery-enabled=false"})
@AutoConfigureMockMvc
@Transactional
class CommentIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired AdminCatalogService catalog;
    @Autowired CommentService comments;
    @Autowired ObjectMapper json;
    int drama;
    @BeforeEach void fixture() {
        drama = TestCatalogFixture.create(catalog, jdbc, "评论测试", "测试");
        jdbc.update("INSERT INTO nova_user(subject,display_name,email,status,account_kind) VALUES ('comment-test','reader@example.test','reader@example.test','ACTIVE','EMAIL')");
    }
    private String path() { return "/api/dramas/" + drama + "/comments"; }
    private MockHttpSession admin() { MockHttpSession session = new MockHttpSession(); session.setAttribute("NOVA_ADMIN_AUTH", true); session.setAttribute("NOVA_ADMIN_NAME", "reviewer-test"); return session; }
    private void review(String id, String expected, String target) throws Exception {
        mvc.perform(put("/api/admin/comments/" + id + "/review").session(admin()).with(csrf()).contentType("application/json")
            .content("{\"expectedStatus\":\"" + expected + "\",\"status\":\"" + target + "\",\"reason\":\"test note\"}"))
            .andExpect(status().isOk());
    }

    @Test void pendingIsPrivateApprovalPublishesAndHidingRemovesImmediately() throws Exception {
        String body = "{\"content\":\"Great story <script>alert(1)</script>\",\"episode\":1,\"status\":\"APPROVED\",\"subject\":\"somebody-else\"}";
        String response = mvc.perform(post(path()).with(oidcLogin().idToken(t -> t.subject("comment-test").claim("email", "reader@example.test"))).with(csrf())
            .contentType("application/json").content(body)).andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("PENDING")).andReturn().getResponse().getContentAsString();
        String id = json.readTree(response).at("/data/id").asText();
        assertEquals("Great story <script>alert(1)</script>", json.readTree(response).at("/data/content").asText());
        assertTrue(json.readTree(response).at("/data/own").asBoolean());
        assertEquals("SELF", json.readTree(response).at("/data/visibility").asText());
        assertEquals("comment-test", jdbc.queryForObject("SELECT subject FROM nova_comment WHERE id=?", String.class, id));
        mvc.perform(get(path())).andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(0)).andExpect(jsonPath("$.data.items").isEmpty());
        mvc.perform(get(path()).with(oidcLogin())).andExpect(jsonPath("$.data.total").value(0));
        mvc.perform(get(path()).with(oidcLogin().idToken(t -> t.subject("comment-test").claim("email", "reader@example.test").claim("name", "reader@example.test"))))
            .andExpect(header().string("Cache-Control", "no-store")).andExpect(jsonPath("$.data.total").value(1))
            .andExpect(jsonPath("$.data.items[0].id").value(id)).andExpect(jsonPath("$.data.items[0].own").value(true))
            .andExpect(jsonPath("$.data.items[0].visibility").value("SELF"))
            .andExpect(jsonPath("$.data.items[0].status").doesNotExist()).andExpect(jsonPath("$.data.items[0].ownerSubject").doesNotExist());
        mvc.perform(get(path()).param("subject", "comment-test").param("viewerSubject", "comment-test"))
            .andExpect(jsonPath("$.data.total").value(0));
        mvc.perform(get(path()).with(oidcLogin()).param("subject", "comment-test"))
            .andExpect(jsonPath("$.data.total").value(0));
        mvc.perform(get("/api/admin/comments").session(admin()).param("status", "PENDING").param("dramaId", "" + drama).param("q", "Great story"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(1)).andExpect(jsonPath("$.data.items[0].email").value("reader@example.test"));
        review(id, "PENDING", "APPROVED");
        mvc.perform(get(path())).andExpect(header().string("Cache-Control", "no-store")).andExpect(jsonPath("$.data.total").value(1))
            .andExpect(jsonPath("$.data.items[0].author").value("Viewer")).andExpect(jsonPath("$.data.items[0].email").doesNotExist())
            .andExpect(jsonPath("$.data.items[0].subject").doesNotExist()).andExpect(jsonPath("$.data.items[0].reviewReason").doesNotExist());
        mvc.perform(get(path())).andExpect(jsonPath("$.data.items[0].own").value(false))
            .andExpect(jsonPath("$.data.items[0].visibility").value("PUBLIC"))
            .andExpect(jsonPath("$.data.items[0].ownerSubject").doesNotExist());
        mvc.perform(get(path()).with(oidcLogin().idToken(t -> t.subject("comment-test"))))
            .andExpect(jsonPath("$.data.total").value(1)).andExpect(jsonPath("$.data.items[0].visibility").value("PUBLIC"));
        review(id, "APPROVED", "HIDDEN");
        mvc.perform(get(path())).andExpect(jsonPath("$.data.total").value(0));
        mvc.perform(get(path()).with(oidcLogin().idToken(t -> t.subject("comment-test"))))
            .andExpect(jsonPath("$.data.total").value(1)).andExpect(jsonPath("$.data.items[0].visibility").value("SELF"));
        assertEquals(2, jdbc.queryForObject("SELECT COUNT(*) FROM nova_comment_review WHERE comment_id=?", Integer.class, id));
        assertEquals("reviewer-test", jdbc.queryForObject("SELECT reviewed_by FROM nova_comment WHERE id=?", String.class, id));
    }

    @Test void loginCsrfAndAdminPermissionsAreEnforced() throws Exception {
        mvc.perform(post(path()).with(csrf()).contentType("application/json").content("{\"content\":\"hi\"}")).andExpect(status().isUnauthorized());
        mvc.perform(post(path()).with(oidcLogin()).contentType("application/json").content("{\"content\":\"hi\"}")).andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/comments")).andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/comments").with(oidcLogin())).andExpect(status().isForbidden());
        String id = comments.submit(drama, "comment-test", 1, "Private").get("id").toString();
        for (boolean user : new boolean[]{false, true}) {
            org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request = put("/api/admin/comments/" + id + "/review").with(csrf()).contentType("application/json").content("{\"expectedStatus\":\"PENDING\",\"status\":\"APPROVED\"}");
            if (user) request.with(oidcLogin());
            mvc.perform(request).andExpect(status().isForbidden());
        }
        mvc.perform(put("/api/admin/comments/" + id + "/review").session(admin()).contentType("application/json").content("{\"expectedStatus\":\"PENDING\",\"status\":\"APPROVED\"}")).andExpect(status().isForbidden());
        jdbc.update("UPDATE nova_user SET status='DISABLED' WHERE subject='comment-test'");
        mvc.perform(post(path()).with(oidcLogin().idToken(t -> t.subject("comment-test"))).with(csrf()).contentType("application/json").content("{\"content\":\"hi\"}")).andExpect(status().isForbidden());
        assertEquals(0L, comments.published(drama, 1, 20).get("total"));
    }

    @Test void validationDuplicateSuppressionAndRateLimit() throws Exception {
        for (String content : Arrays.asList("", "  \n ", String.join("", Collections.nCopies(1001, "文")), "bad\u0000text")) {
            mvc.perform(post(path()).with(oidcLogin().idToken(t -> t.subject("comment-test"))).with(csrf()).contentType("application/json")
                .content(json.writeValueAsString(Collections.singletonMap("content", content)))).andExpect(status().isBadRequest());
        }
        mvc.perform(post(path()).with(oidcLogin().idToken(t -> t.subject("comment-test"))).with(csrf()).contentType("application/json").content("{\"content\":\"hi\",\"episode\":99999}")).andExpect(status().isBadRequest());
        Map<String,Object> first = comments.submit(drama, "comment-test", 1, "same");
        Map<String,Object> duplicate = comments.submit(drama, "comment-test", 1, "same");
        assertEquals(first, duplicate);
        assertEquals("same", duplicate.get("content"));
        for (int n = 1; n < 10; n++) comments.submit(drama, "comment-test", 1, "unique " + n);
        mvc.perform(post(path()).with(oidcLogin().idToken(t -> t.subject("comment-test"))).with(csrf()).contentType("application/json").content("{\"content\":\"eleventh\"}")).andExpect(status().isTooManyRequests());
    }

    @Test void paginationFiltersRejectionAndStaleReview() throws Exception {
        String first = comments.submit(drama, "comment-test", 1, "Need review").get("id").toString();
        review(first, "PENDING", "REJECTED");
        mvc.perform(get(path())).andExpect(jsonPath("$.data.total").value(0));
        mvc.perform(put("/api/admin/comments/" + first + "/review").session(admin()).with(csrf()).contentType("application/json").content("{\"expectedStatus\":\"PENDING\",\"status\":\"APPROVED\"}")).andExpect(status().isConflict());
        for (int n = 0; n < 3; n++) { String id = comments.submit(drama, "comment-test", 2, "Published " + n).get("id").toString(); comments.review(id, "PENDING", "APPROVED", "", "admin"); }
        mvc.perform(get(path()).param("size", "2").param("page", "2")).andExpect(jsonPath("$.data.total").value(3)).andExpect(jsonPath("$.data.items.length()").value(1));
        mvc.perform(get(path()).param("size", "2").param("page", "99")).andExpect(jsonPath("$.data.page").value(2));
        mvc.perform(get(path()).with(oidcLogin().idToken(t -> t.subject("comment-test"))).param("size", "2").param("page", "99"))
            .andExpect(jsonPath("$.data.total").value(4)).andExpect(jsonPath("$.data.page").value(2))
            .andExpect(jsonPath("$.data.items.length()").value(2));
        mvc.perform(get("/api/admin/comments").session(admin()).param("dramaId", "" + drama).param("q", "reader@example.test").param("status", "REJECTED")).andExpect(jsonPath("$.data.total").value(1));
        mvc.perform(get("/api/admin/comments").session(admin()).param("from", "2026-11-02").param("to", "2026-10-01")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/admin/comments").session(admin()).param("status", "hack")).andExpect(status().isBadRequest());
        mvc.perform(get(path()).param("size", "101")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/dramas/2147483647/comments")).andExpect(status().isNotFound());
    }

    @Test void unicodeContentIsReturnedAsTextForAuthorAndModerator() throws Exception {
        String content = "你好，剧情很好看！\n第二行 😀 <b>只是文本</b>";
        String response = mvc.perform(post(path()).with(oidcLogin().idToken(t -> t.subject("comment-test"))).with(csrf())
            .contentType("application/json").content(json.writeValueAsString(Collections.singletonMap("content", content))))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.content").value(content)).andReturn().getResponse().getContentAsString();
        String id = json.readTree(response).at("/data/id").asText();
        mvc.perform(get("/api/admin/comments").session(admin()).param("dramaId", "" + drama))
            .andExpect(jsonPath("$.data.items[0].content").value(content)).andExpect(jsonPath("$.data.items[0].id").value(id));
        mvc.perform(get(path()).with(oidcLogin().idToken(t -> t.subject("comment-test"))))
            .andExpect(jsonPath("$.data.items[0].content").value(content)).andExpect(jsonPath("$.data.items[0].email").doesNotExist());
        review(id, "PENDING", "REJECTED");
        mvc.perform(get(path())).andExpect(jsonPath("$.data.total").value(0));
        mvc.perform(get(path()).with(oidcLogin().idToken(t -> t.subject("comment-test"))))
            .andExpect(jsonPath("$.data.items[0].content").value(content)).andExpect(jsonPath("$.data.items[0].visibility").value("SELF"));
    }

    @Test void deletionCascadesAndMissingCommentsCannotBeReviewed() throws Exception {
        String id = comments.submit(drama, "comment-test", 1, "Cleanup").get("id").toString();
        review(id, "PENDING", "APPROVED");
        mvc.perform(delete("/api/admin/users/comment-test").session(admin()).with(csrf())).andExpect(status().isOk());
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM nova_comment WHERE id=?", Integer.class, id));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM nova_comment_review WHERE comment_id=?", Integer.class, id));
        mvc.perform(put("/api/admin/comments/" + id + "/review").session(admin()).with(csrf()).contentType("application/json").content("{\"expectedStatus\":\"APPROVED\",\"status\":\"HIDDEN\"}")).andExpect(status().isNotFound());
        jdbc.update("INSERT INTO nova_user(subject,display_name,email,status) VALUES ('comment-second','Another','another@example.test','ACTIVE')");
        String other = comments.submit(drama, "comment-second", 1, "Drama cleanup").get("id").toString();
        review(other, "PENDING", "APPROVED");
        catalog.delete(drama);
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM nova_comment WHERE id=?", Integer.class, other));
        assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM nova_comment_review WHERE comment_id=?", Integer.class, other));
    }

    /** 多事务当前读保证排队提交后仍能看到最新评论；该测试自行清理已提交的隔离样本。 */
    @Test
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    void concurrentSubmissionCannotBypassDuplicateAndRateChecks() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(12);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Integer>> outcomes = new ArrayList<>();
            for (int n = 0; n < 12; n++) { final int index = n; outcomes.add(pool.submit(() -> {
                start.await();
                try { comments.submit(drama, "comment-test", 1, "Concurrent " + index); return 200; }
                catch (ResponseStatusException e) { return e.getStatus().value(); }
            })); }
            start.countDown();
            int accepted = 0, limited = 0;
            for (Future<Integer> future : outcomes) { int status = future.get(20, TimeUnit.SECONDS); if (status == 200) accepted++; else if (status == 429) limited++; else fail("Unexpected status " + status); }
            assertEquals(10, accepted); assertEquals(2, limited);
            jdbc.update("DELETE FROM nova_comment WHERE subject='comment-test'");
            CountDownLatch again = new CountDownLatch(1);
            List<Future<String>> duplicates = new ArrayList<>();
            for (int n = 0; n < 12; n++) duplicates.add(pool.submit(() -> { again.await(); return comments.submit(drama, "comment-test", 1, "Concurrent retry").get("id").toString(); }));
            again.countDown(); Set<String> ids = new HashSet<>();
            for (Future<String> future : duplicates) ids.add(future.get(20, TimeUnit.SECONDS));
            assertEquals(1, ids.size());
            assertEquals(1, jdbc.queryForObject("SELECT COUNT(*) FROM nova_comment WHERE subject='comment-test'", Integer.class));
        } finally {
            pool.shutdownNow(); pool.awaitTermination(20, TimeUnit.SECONDS);
            catalog.delete(drama);
            jdbc.update("DELETE FROM nova_user WHERE subject='comment-test'");
        }
    }
}
