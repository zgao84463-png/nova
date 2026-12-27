package com.shortdrama;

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

@SpringBootTest(properties={"app.job-recovery-enabled=false", "app.google-client-id=", "app.google-client-secret=", "app.traffic.queue-enabled=false", "app.traffic.delivery-enabled=false"})
@AutoConfigureMockMvc
@Transactional
class CommentThreadIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired AdminCatalogService catalog;
    @Autowired CommentService comments;
    int drama;
    @BeforeEach void fixture() {
        drama=TestCatalogFixture.create(catalog,jdbc,"回复测试","测试");
        for(String user:Arrays.asList("thread-a","thread-b"))jdbc.update("INSERT INTO nova_user(subject,display_name,email,status,account_kind) VALUES (?,?,?,'ACTIVE','EMAIL')",user,user,user+"@example.test");
    }
    String path(){return "/api/dramas/"+drama+"/comments";}
    String submit(String user,String body,String target){return comments.submit(drama,user,1,body,target).get("id").toString();}
    String approve(String user,String body,String target){String id=submit(user,body,target);comments.review(id,"PENDING","APPROVED","","test");return id;}
    MockHttpSession admin(){MockHttpSession s=new MockHttpSession();s.setAttribute("NOVA_ADMIN_AUTH",true);s.setAttribute("NOVA_ADMIN_NAME","test");return s;}
    void missing(Runnable action){ResponseStatusException e=assertThrows(ResponseStatusException.class,action::run);assertEquals(404,e.getStatus().value());}

    @Test void replyModerationCountsAndHiddenRootRespectOriginalRules() throws Exception {
        String root=approve("thread-a","Root",null), reply=submit("thread-b","Private reply",root);
        mvc.perform(get(path())).andExpect(jsonPath("$.data.total").value(1)).andExpect(jsonPath("$.data.commentTotal").value(1)).andExpect(jsonPath("$.data.items[0].replyCount").value(0));
        mvc.perform(get(path()+"/"+root+"/replies")).andExpect(header().string("Cache-Control","no-store")).andExpect(jsonPath("$.data.total").value(0));
        mvc.perform(get(path()).with(oidcLogin().idToken(t->t.subject("thread-b")))).andExpect(jsonPath("$.data.commentTotal").value(2)).andExpect(jsonPath("$.data.items[0].replyCount").value(1));
        mvc.perform(get(path()+"/"+root+"/replies").with(oidcLogin().idToken(t->t.subject("thread-b")))).andExpect(jsonPath("$.data.items[0].content").value("Private reply")).andExpect(jsonPath("$.data.items[0].own").value(true)).andExpect(jsonPath("$.data.items[0].status").doesNotExist());
        comments.review(reply,"PENDING","APPROVED","","test");
        assertEquals(2L,comments.published(drama,1,20).get("commentTotal"));
        comments.review(root,"APPROVED","HIDDEN","","test");
        assertEquals(0L,comments.published(drama,1,20).get("commentTotal"));
        assertEquals(0L,comments.visible(drama,1,20,"thread-b").get("commentTotal"));
        missing(()->comments.replies(drama,root,1,20,"thread-b"));
        missing(()->comments.like(drama,reply,"thread-b",true));
        missing(()->comments.submit(drama,"thread-b",1,"Hidden root reply",reply));
        assertEquals(2L,comments.visible(drama,1,20,"thread-a").get("commentTotal"));
    }

    @Test void repliesToRepliesHaveOneRootAndNoHiddenTargetLeak() throws Exception {
        String root=approve("thread-a","Root",null), first=approve("thread-b","First reply",root), second=approve("thread-a","Reply to reply",first);
        assertEquals(root,jdbc.queryForObject("SELECT parent_id FROM nova_comment WHERE id=?",String.class,second));
        assertEquals(first,jdbc.queryForObject("SELECT reply_to_id FROM nova_comment WHERE id=?",String.class,second));
        Map<String,Object> listing=comments.replies(drama,root,1,1,null);
        assertEquals(2L,listing.get("total"));assertEquals(3L,listing.get("commentTotal"));
        assertEquals(2,comments.replies(drama,root,99,1,null).get("page"));
        comments.review(first,"APPROVED","HIDDEN","","test");
        mvc.perform(get(path()+"/"+root+"/replies")).andExpect(jsonPath("$.data.total").value(1)).andExpect(jsonPath("$.data.items[0].id").value(second)).andExpect(jsonPath("$.data.items[0].replyToId").doesNotExist()).andExpect(jsonPath("$.data.items[0].replyToAuthor").doesNotExist());
        mvc.perform(get("/api/admin/comments").session(admin()).param("dramaId",""+drama).param("type","REPLY")).andExpect(jsonPath("$.data.total").value(2));
        mvc.perform(get("/api/admin/comments").session(admin()).param("q",second)).andExpect(jsonPath("$.data.items[0].replyToContent").value("First reply")).andExpect(jsonPath("$.data.items[0].replyToAuthor").value("thread-b"));
        mvc.perform(get("/api/admin/comments").session(admin()).param("dramaId",""+drama).param("type","ROOT")).andExpect(jsonPath("$.data.total").value(1));
        mvc.perform(get("/api/admin/comments").session(admin()).param("type","INVALID")).andExpect(status().isBadRequest());
    }

    @Test void privateAndCrossDramaTargetsCannotBeUsed() throws Exception {
        String root=submit("thread-a","Not public",null);
        missing(()->comments.submit(drama,"thread-b",1,"Guess private",root));
        missing(()->comments.like(drama,root,"thread-b",true));
        missing(()->comments.replies(drama,root,1,20,null));
        String own=submit("thread-a","Author reply",root);
        assertEquals(root,jdbc.queryForObject("SELECT parent_id FROM nova_comment WHERE id=?",String.class,own));
        int other=TestCatalogFixture.create(catalog,jdbc,"另一短剧","测试");
        missing(()->comments.submit(other,"thread-a",1,"Wrong drama",root));
        missing(()->comments.like(other,root,"thread-a",true));
        missing(()->comments.replies(drama,"invalid",1,20,null));
        assertEquals(400,assertThrows(ResponseStatusException.class,()->comments.replies(drama,own,1,20,"thread-a")).getStatus().value());
        assertEquals(400,assertThrows(ResponseStatusException.class,()->comments.replies(drama,root,0,20,"thread-a")).getStatus().value());
    }

    @Test void likesAreIdempotentAndAuthenticationCsrfAndDisabledUsersAreEnforced() throws Exception {
        String root=approve("thread-a","Root",null), reply=approve("thread-b","Reply",root);
        for(String id:Arrays.asList(root,reply)){
            String url=path()+"/"+id+"/like";
            mvc.perform(put(url).with(csrf()).contentType("application/json").content("{\"liked\":true}")).andExpect(status().isUnauthorized());
            mvc.perform(put(url).with(oidcLogin().idToken(t->t.subject("thread-a"))).contentType("application/json").content("{\"liked\":true}")).andExpect(status().isForbidden());
            mvc.perform(put(url).with(oidcLogin().idToken(t->t.subject("thread-a"))).with(csrf()).contentType("application/json").content("{}")).andExpect(status().isBadRequest());
            for(int n=0;n<2;n++)mvc.perform(put(url).with(oidcLogin().idToken(t->t.subject("thread-a"))).with(csrf()).contentType("application/json").content("{\"liked\":true,\"subject\":\"thread-b\"}")).andExpect(status().isOk()).andExpect(jsonPath("$.data.likeCount").value(1));
            assertEquals(2L,comments.like(drama,id,"thread-b",true).get("likeCount"));
            assertEquals(1L,comments.like(drama,id,"thread-a",false).get("likeCount"));
            assertEquals(1L,comments.like(drama,id,"thread-a",false).get("likeCount"));
        }
        mvc.perform(get(path()).with(oidcLogin().idToken(t->t.subject("thread-b")))).andExpect(jsonPath("$.data.items[0].liked").value(true)).andExpect(jsonPath("$.data.items[0].likeCount").value(1));
        mvc.perform(get(path())).andExpect(jsonPath("$.data.items[0].liked").value(false));
        jdbc.update("UPDATE nova_user SET status='DISABLED' WHERE subject='thread-a'");
        mvc.perform(put(path()+"/"+reply+"/like").with(oidcLogin().idToken(t->t.subject("thread-a"))).with(csrf()).contentType("application/json").content("{\"liked\":true}")).andExpect(status().isForbidden());
    }

    @Test void repliesUseSameRateLimitAndDeduplicatePerTarget() {
        String root=approve("thread-a","Root",null), another=approve("thread-a","Another",null);
        String a=submit("thread-b","Same",root);
        assertEquals(a,submit("thread-b","Same",root));
        assertNotEquals(a,submit("thread-b","Same",another));
        for(int i=0;i<8;i++)submit("thread-b","Unique "+i,root);
        assertEquals(429,assertThrows(ResponseStatusException.class,()->submit("thread-b","Root after replies",null)).getStatus().value());
    }

    @Test void userRootAndDramaDeletionLeaveNoReactionsOrOrphans() throws Exception {
        String root=approve("thread-a","Root",null), reply=approve("thread-b","Reply",root), nested=approve("thread-a","Nested",reply);
        comments.like(drama,root,"thread-b",true);comments.like(drama,reply,"thread-a",true);
        mvc.perform(delete("/api/admin/users/thread-b").session(admin()).with(csrf())).andExpect(status().isOk());
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_comment_like WHERE comment_id IN (?,?,?)",Integer.class,root,reply,nested));
        assertNull(jdbc.queryForObject("SELECT reply_to_id FROM nova_comment WHERE id=?",String.class,nested));
        jdbc.update("DELETE FROM nova_comment WHERE id=?",root);
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_comment WHERE drama_id=?",Integer.class,drama));
        String next=approve("thread-a","Next",null);comments.like(drama,next,"thread-a",true);
        catalog.delete(drama);
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_comment_like WHERE comment_id=?",Integer.class,next));
    }

    @Test @Transactional(propagation=Propagation.NOT_SUPPORTED)
    void concurrentLikeRetriesCountOnlyOne() throws Exception {
        ExecutorService pool=Executors.newFixedThreadPool(8);
        try{
            String root=approve("thread-a","Concurrent",null);CountDownLatch start=new CountDownLatch(1);
            List<Future<Map<String,Object>>> jobs=new ArrayList<>();
            for(int i=0;i<8;i++)jobs.add(pool.submit(()->{start.await();return comments.like(drama,root,"thread-b",true);}));
            start.countDown();for(Future<Map<String,Object>> job:jobs)assertEquals(1L,job.get(20,TimeUnit.SECONDS).get("likeCount"));
            assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_comment_like WHERE comment_id=?",Integer.class,root));
        }finally{pool.shutdownNow();pool.awaitTermination(20,TimeUnit.SECONDS);catalog.delete(drama);jdbc.update("DELETE FROM nova_user WHERE subject IN ('thread-a','thread-b')");}
    }

    @Test void approvingReplyBelowHiddenRootIsNotPublic() {
        String root=approve("thread-a","主评",null);
        String reply=submit("thread-b","回复",root);
        comments.review(root,"APPROVED","HIDDEN","","test");
        Map<String,Object> outcome=comments.review(reply,"PENDING","APPROVED","","test");
        assertEquals(false,outcome.get("publiclyVisible"));
        assertEquals("HIDDEN",outcome.get("parentStatus"));
        comments.review(root,"HIDDEN","APPROVED","","test");
        assertEquals(true,comments.review(reply,"APPROVED","APPROVED","","test").get("publiclyVisible"));
    }
}
