package com.shortdrama;

import com.shortdrama.service.AdminCatalogService;
import com.shortdrama.service.CommentService;
import java.util.*;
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

@SpringBootTest(properties={"app.job-recovery-enabled=false","app.google-client-id=","app.google-client-secret=","app.traffic.queue-enabled=false","app.traffic.delivery-enabled=false"})
@AutoConfigureMockMvc
@Transactional
class OfficialTopicIntegrationTest {
    @Autowired JdbcTemplate jdbc;@Autowired MockMvc mvc;@Autowired AdminCatalogService catalog;@Autowired CommentService comments;
    int drama;String id;final String topicSubject="system:nova:ai-discussion",viewer="official-topic-test-viewer";
    @BeforeEach void fixture(){
        drama=TestCatalogFixture.create(catalog,jdbc,"官方话题测试","测试");
        jdbc.update("INSERT INTO nova_user(subject,display_name,email,status,account_kind) VALUES (?,'NOVA · AI Discussion','','DISABLED','GUEST') ON DUPLICATE KEY UPDATE display_name=VALUES(display_name)",topicSubject);
        jdbc.update("INSERT INTO nova_user(subject,display_name,email,status,account_kind) VALUES (?,'Real Reader','reader@example.test','ACTIVE','EMAIL')",viewer);
        id=UUID.randomUUID().toString().replace("-","");
        jdbc.update("INSERT INTO nova_comment(id,drama_id,subject,content,status) VALUES (?,?,?,'[AI-generated discussion] Which choice would you make?','APPROVED')",id,drama,topicSubject);
    }
    String path(){return "/api/dramas/"+drama+"/comments";}
    Map<String,Object> topic(){return ((List<Map<String,Object>>)comments.published(drama,1,100).get("items")).stream().filter(item->id.equals(item.get("id"))).findFirst().get();}
    @Test void topicsHaveStableNamesAndExplicitSourceWithoutLegacyBodyPrefix() throws Exception {
        Map<String,Object> item=topic();String name=item.get("author").toString();
        assertTrue(Arrays.asList("Emma","James","Olivia","Noah","Liam","Ava","Sophia","William","Mia","Benjamin","Charlotte","Lucas","Amelia","Henry","Evelyn","Alexander","Abigail","Daniel","Isabella","Michael","Emily","Ethan","Ella","Jacob").contains(name));
        assertEquals(name,topic().get("author"));assertEquals("OFFICIAL_TOPIC",item.get("source"));
        assertEquals("Which choice would you make?",item.get("content"));assertFalse(item.containsKey("subject"));
        assertTrue(jdbc.queryForObject("SELECT content FROM nova_comment WHERE id=?",String.class,id).startsWith("[AI-generated discussion] "));
        mvc.perform(get(path())).andExpect(status().isOk()).andExpect(jsonPath("$.data.items[0].source").value("OFFICIAL_TOPIC")).andExpect(jsonPath("$.data.items[0].likeCount").value(0));
        MockHttpSession admin=new MockHttpSession();admin.setAttribute("NOVA_ADMIN_AUTH",true);
        mvc.perform(get("/api/admin/comments").session(admin).param("dramaId",String.valueOf(drama))).andExpect(jsonPath("$.data.items[0].author").value(name)).andExpect(jsonPath("$.data.items[0].source").value("OFFICIAL_TOPIC"));
        mvc.perform(put("/api/admin/comments/"+id).session(admin).with(csrf()).contentType("application/json").content("{\"content\":\"changed\"}")).andExpect(status().isNotFound());
    }
    @Test void ordinaryUsersCannotSpoofOfficialProvenance() throws Exception {
        mvc.perform(post(path()).with(oidcLogin().idToken(t->t.subject(viewer))).with(csrf()).contentType("application/json").content("{\"content\":\"[AI-generated discussion] My real words\",\"source\":\"OFFICIAL_TOPIC\",\"subject\":\"system:nova:ai-discussion\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.source").doesNotExist()).andExpect(jsonPath("$.data.content").value("[AI-generated discussion] My real words")).andExpect(jsonPath("$.data.author").value("Real Reader"));
        assertEquals(1L,comments.published(drama,1,100).get("total"));
    }
    @Test void replyReferencesKeepTopicIdentityAndPendingRepliesStayPrivate() throws Exception {
        String reply=comments.submit(drama,viewer,1,"My response",id).get("id").toString();
        Map<String,Object> own=(Map<String,Object>)((List<?>)comments.replies(drama,id,1,20,viewer).get("items")).get(0);
        assertEquals(topic().get("author"),own.get("replyToAuthor"));assertEquals("OFFICIAL_TOPIC",own.get("replyToSource"));
        assertEquals(0L,comments.replies(drama,id,1,20,null).get("total"));
        comments.review(reply,"PENDING","APPROVED","","admin");
        mvc.perform(get(path()+"/"+id+"/replies")).andExpect(jsonPath("$.data.items[0].replyToSource").value("OFFICIAL_TOPIC")).andExpect(jsonPath("$.data.items[0].source").doesNotExist());
    }
}
