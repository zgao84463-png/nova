package com.shortdrama;
import com.shortdrama.service.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
@SpringBootTest(properties={"app.catalog.translation-enabled=false","app.job-recovery-enabled=false","app.google-client-id=","app.google-client-secret=","app.logs.enabled=false","app.logs.archive-enabled=false","app.traffic.queue-enabled=false","app.traffic.delivery-enabled=false"})
@AutoConfigureMockMvc @Transactional
class OperatorPermissionIntegrationTest {
    @Autowired OperatorService operators;@Autowired OperatorPermissionService permissions;@Autowired JdbcTemplate jdbc;@Autowired MockMvc mvc;@Autowired ObjectMapper json;
    @Autowired CatalogService catalog;@Autowired AdminCatalogService catalogFixture;
    @Autowired org.mybatis.spring.SqlSessionTemplate sqlSession;
    @Autowired WatchAnalyticsService watchAnalytics;
    @Autowired org.springframework.transaction.PlatformTransactionManager transactions;
    long id;MockHttpSession owner,admin;
    @BeforeEach void setup(){String name="perm"+UUID.randomUUID().toString().replace("-","");Map<String,Object> v=new HashMap<>();v.put("username",name);v.put("name",name);v.put("password","test-only-password");v.put("enabled",true);v.put("permissions",Collections.singletonList("marketing.view"));operators.save(null,v);id=jdbc.queryForObject("SELECT id FROM nova_ad_operator WHERE username=?",Long.class,name);
        // Simulate a pre-permission account. Only these existing accounts inherit the original menus.
        jdbc.update("DELETE FROM nova_operator_permission WHERE operator_id=?",id);
        owner=new MockHttpSession();assertTrue(operators.login(name,"test-only-password",owner));admin=new MockHttpSession();admin.setAttribute("NOVA_ADMIN_AUTH",true);}
    private Map<String,Object> registration(){
        Map<String,Object> body=new HashMap<>();
        body.put("name","Operator fixture");
        body.put("username","signup"+UUID.randomUUID().toString().replace("-",""));
        body.put("enabled",true);
        body.put("password","fixture-password");
        return body;
    }
    @Test void newAccountRequiresExplicitPermissionsAndNeverInheritsLegacyGrants() throws Exception {
        String endpoint="/api/admin/operators";
        mvc.perform(get(endpoint+"/permission-options").session(owner)).andExpect(status().isForbidden());
        mvc.perform(get(endpoint+"/permission-options").session(admin)).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.length()").value(6)).andExpect(jsonPath("$.data[0].functions[0].key").value("my-traffic.view"));
        Map<String,Object> body=registration();
        mvc.perform(post(endpoint).session(admin).with(csrf()).contentType("application/json").content(json.writeValueAsString(body)))
            .andExpect(status().isBadRequest());
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_operator WHERE username=?",Integer.class,body.get("username")));
        List<String> selection=Arrays.asList("my-traffic.view","marketing.view");
        body.put("permissions",selection);
        mvc.perform(post(endpoint).session(admin).with(csrf()).contentType("application/json").content(json.writeValueAsString(body)))
            .andExpect(status().isOk());
        long created=jdbc.queryForObject("SELECT id FROM nova_ad_operator WHERE username=?",Long.class,body.get("username"));
        assertEquals(new HashSet<>(selection),permissions.granted(created));
        MockHttpSession fresh=new MockHttpSession();
        assertTrue(operators.login((String)body.get("username"),(String)body.get("password"),fresh));
        mvc.perform(get("/api/admin/watch/report").session(fresh)).andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/marketing/spend-entry").session(fresh)).andExpect(status().isForbidden());
        body.remove("permissions");
        body.put("name","New name");
        operators.save(created,body);
        assertEquals(new HashSet<>(selection),permissions.granted(created));
    }
    @Test void disabledNewAccountStoresExplicitEmptySelection() {
        Map<String,Object> body=registration();
        body.put("enabled",false);
        body.put("permissions",Collections.emptyList());
        operators.save(null,body);
        long created=jdbc.queryForObject("SELECT id FROM nova_ad_operator WHERE username=?",Long.class,body.get("username"));
        assertTrue(permissions.granted(created).isEmpty());
        assertFalse(operators.login((String)body.get("username"),(String)body.get("password"),new MockHttpSession()));
        body.remove("enabled");
        body.put("name","Renamed while disabled");
        operators.save(created,body);
        assertFalse(operators.login((String)body.get("username"),(String)body.get("password"),new MockHttpSession()));
        body.put("enabled",true);
        operators.save(created,body);
        assertTrue(permissions.granted(created).isEmpty());
    }
    @Test void rejectedPermissionRollsBackAccountAndPasswordTogether(){
        Map<String,Object> body=registration();
        body.put("permissions",Arrays.asList("traffic.links.manage"));
        org.springframework.transaction.support.TransactionTemplate tx=new org.springframework.transaction.support.TransactionTemplate(transactions);
        tx.setPropagationBehavior(org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        assertThrows(org.springframework.web.server.ResponseStatusException.class,()->tx.execute(ignored->{operators.save(null,body);return null;}));
        assertEquals(0,tx.execute(ignored->jdbc.queryForObject("SELECT COUNT(*) FROM nova_ad_operator WHERE username=?",Integer.class,body.get("username"))).intValue());
    }
    @Test void defaultsPreserveExistingFiveMenus()throws Exception{assertTrue(permissions.granted(id).containsAll(Arrays.asList("my-traffic.view","marketing.view","watch.view","traffic.view","library.preview")));assertFalse(permissions.granted(id).contains("manager-analysis.view"));mvc.perform(get("/api/admin/operator/permissions").session(owner)).andExpect(status().isOk()).andExpect(jsonPath("$.data.menus.length()").value(6));}
    @Test void managerWorkspaceRequiresExplicitGrantAndDoesNotExpandDataPermissions()throws Exception{
        permissions.save(id,Arrays.asList("marketing.view"));assertFalse(permissions.granted(id).contains("manager-analysis.view"));
        permissions.save(id,Arrays.asList("manager-analysis.view","marketing.view"));assertTrue(permissions.granted(id).contains("manager-analysis.view"));
        mvc.perform(get("/api/admin/marketing/report").session(owner)).andExpect(status().isOk());
        for(String path:Arrays.asList("/api/admin/marketing/spend-entry","/api/admin/watch/report","/api/admin/operator/library","/api/admin/operator/analytics/report"))mvc.perform(get(path).session(owner)).andExpect(status().isForbidden());
        mvc.perform(get("/api/admin/marketing/report?metric=totalRoi").session(owner)).andExpect(status().isForbidden());
        permissions.save(id,Arrays.asList("marketing.view"));assertFalse(permissions.granted(id).contains("manager-analysis.view"));assertTrue(permissions.granted(id).contains("marketing.view"));
    }
    @Test void adminOnlyAssignmentAndCsrf()throws Exception{String body=json.writeValueAsString(Arrays.asList("marketing.view"));mvc.perform(put("/api/admin/operators/"+id+"/permissions").session(owner).with(csrf()).contentType("application/json").content(body)).andExpect(status().isForbidden());mvc.perform(put("/api/admin/operators/"+id+"/permissions").session(admin).contentType("application/json").content(body)).andExpect(status().isForbidden());mvc.perform(put("/api/admin/operators/"+id+"/permissions").session(admin).with(csrf()).contentType("application/json").content(body)).andExpect(status().isOk());assertEquals(new HashSet<>(Arrays.asList("marketing.view")),permissions.granted(id));}
    @Test void revokedMenuBlocksExistingSessionAndForgedDirectCalls()throws Exception{permissions.save(id,Collections.emptyList());for(String path:Arrays.asList("/api/admin/operator/library","/api/admin/watch/report","/api/admin/marketing/report","/api/admin/operator/analytics/report","/api/admin/operator/traffic/links"))mvc.perform(get(path).session(owner)).andExpect(status().isForbidden()).andExpect(jsonPath("$.msg").value("您无权使用此功能，请联系管理员分配权限"));assertNotNull(operators.current(owner));mvc.perform(get("/api/admin/operator/permissions").session(owner)).andExpect(status().isOk());}
    @Test void viewingDoesNotGrantWriteOrPreviewOrExport()throws Exception{permissions.save(id,Arrays.asList("marketing.view","traffic.view","library.view","watch.view","my-traffic.view"));for(String path:Arrays.asList("/api/admin/marketing/spend-entry","/api/admin/marketing/roi-summary/export","/api/admin/marketing/returns","/api/admin/watch/sessions","/api/admin/operator/library/1/episodes/1/playback","/api/admin/operator/analytics/details","/api/admin/operator/analytics/groups"))mvc.perform(get(path).session(owner)).andExpect(status().isForbidden());for(String resource:Arrays.asList("links","products","pixels"))mvc.perform(post("/api/admin/operator/traffic/"+resource).session(owner).with(csrf()).contentType("application/json").content("{}")).andExpect(status().isForbidden());mvc.perform(get("/api/admin/operator/watch-catalog").session(owner)).andExpect(status().isOk());}
    @Test void unknownAdminAndOrphanPermissionsAreRejected()throws Exception{for(List<String> invalid:Arrays.asList(Arrays.asList("orders.view"),Arrays.asList("marketing.totalRoi"),Arrays.asList("traffic.links.manage"))){mvc.perform(put("/api/admin/operators/"+id+"/permissions").session(admin).with(csrf()).contentType("application/json").content(json.writeValueAsString(invalid))).andExpect(status().isBadRequest());}assertTrue(permissions.granted(id).contains("library.view"));}
    @Test void adminRemainsUnrestrictedAndFinancialMetricsRemainPrivate()throws Exception{permissions.save(id,Arrays.asList("marketing.view"));mvc.perform(get("/api/admin/marketing/report?sort=totalRoi").session(owner)).andExpect(status().isForbidden()).andExpect(jsonPath("$.msg").value("该指标为管理员后台专属数据，您无查看权限"));mvc.perform(get("/api/admin/operators/"+id+"/permissions").session(admin)).andExpect(status().isOk());mvc.perform(get("/api/admin/operator/watch-catalog").session(owner)).andExpect(status().isForbidden());}
    @Test void grantsTakeEffectWithoutRelogin()throws Exception{permissions.save(id,Arrays.asList("library.view"));mvc.perform(get("/api/admin/operator/library").session(owner)).andExpect(status().isOk());permissions.save(id,Collections.emptyList());mvc.perform(get("/api/admin/operator/library").session(owner)).andExpect(status().isForbidden());permissions.save(id,Arrays.asList("library.view"));mvc.perform(get("/api/admin/operator/library").session(owner)).andExpect(status().isOk());}
    @Test void chineseSearchUsesSavedAliasAndIgnoresStaleTitles(){
        int drama=TestCatalogFixture.create(catalogFixture,jdbc,"translation-"+UUID.randomUUID(),"Unique alias title");String source=jdbc.queryForObject("SELECT title FROM nova_drama WHERE id=?",String.class,drama);String alias="中文片名"+UUID.randomUUID();
        jdbc.update("INSERT INTO nova_catalog_chinese_title(drama_id,source_title,chinese_title,next_attempt,updated_at) VALUES(?,?,?,UTC_TIMESTAMP(3),UTC_TIMESTAMP(3))",drama,source,alias);
        assertTrue(catalog.list(alias,"","latest").stream().anyMatch(d->((Number)d.get("id")).intValue()==drama));
        String subject="alias-"+UUID.randomUUID();jdbc.update("INSERT INTO nova_user(subject,display_name,status,account_kind) VALUES (?,?,'ACTIVE','EMAIL')",subject,subject);
        jdbc.update("INSERT INTO nova_watch_session(id,subject,drama_id,episode_number,sequence_number,last_event,started_at,occurred_at,received_at,updated_at) VALUES (?,?,?,1,1,'START',UTC_TIMESTAMP(3),UTC_TIMESTAMP(3),UTC_TIMESTAMP(3),UTC_TIMESTAMP(3))",UUID.randomUUID().toString().replace("-",""),subject,drama);
        Map<String,String> filter=new HashMap<>();filter.put("q",alias);filter.put("dramaId",String.valueOf(drama));
        assertEquals(1,((Number)((Map<?,?>)watchAnalytics.report(filter).get("summary")).get("sessions")).longValue());
        jdbc.update("UPDATE nova_catalog_chinese_title SET source_title='old title' WHERE drama_id=?",drama);sqlSession.clearCache();assertTrue(catalog.list(alias,"","latest").isEmpty());
        assertEquals(0,((Number)((Map<?,?>)watchAnalytics.report(filter).get("summary")).get("sessions")).longValue());
    }

    @Test void asyncExportsRequireCurrentPermissionAndSession() throws Exception {
        String base="/api/admin/marketing/exports";
        permissions.save(id,Arrays.asList("marketing.view"));
        mvc.perform(get(base).session(owner)).andExpect(status().isForbidden());
        mvc.perform(post(base+"/report").session(owner).with(csrf()).contentType("application/json").content("{}"))
            .andExpect(status().isForbidden());
        mvc.perform(get(base+"/not-a-job/file").session(owner)).andExpect(status().isForbidden());
        mvc.perform(get(base)).andExpect(status().isForbidden());
        MockHttpSession admin=new MockHttpSession();
        admin.setAttribute("NOVA_ADMIN_AUTH",true);
        mvc.perform(post(base+"/report").session(admin).contentType("application/json").content("{}"))
            .andExpect(status().isForbidden());
        for (String kind:Arrays.asList("report","roi-summary")) {
            String queued=mvc.perform(post(base+"/"+kind).session(admin).with(csrf()).contentType("application/json").content("{}"))
                .andExpect(status().isAccepted()).andExpect(jsonPath("$.data.status").value("queued"))
                .andReturn().getResponse().getContentAsString();
            String job=new ObjectMapper().readTree(queued).at("/data/id").asText();
            String url=base+"/"+job+"/file";
            MockHttpSession other=new MockHttpSession();
            other.setAttribute("NOVA_ADMIN_AUTH",true);
            mvc.perform(get(url).session(other)).andExpect(status().isNotFound());
            long until=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(10);
            for (;;) {
                String list=mvc.perform(get(base).session(admin)).andExpect(status().isOk())
                    .andReturn().getResponse().getContentAsString();
                String state=new ObjectMapper().readTree(list).at("/data/0/status").asText();
                if ("ready".equals(state)) break;
                assertNotEquals("failed",state);
                assertTrue(System.nanoTime()<until);
                Thread.sleep(50);
            }
            byte[] result=mvc.perform(get(url).session(admin)).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control","no-store"))
                .andReturn().getResponse().getContentAsByteArray();
            assertTrue(new String(result,java.nio.charset.StandardCharsets.UTF_8).startsWith("\uFEFF"));
            mvc.perform(get(url).session(owner)).andExpect(status().isForbidden());
        }
    }
}
