package com.shortdrama;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shortdrama.config.SharedCatalogContext;
import com.shortdrama.config.SiteWorkspaceContext;
import com.shortdrama.service.*;
import com.shortdrama.service.StaffAccessService.*;
import com.shortdrama.utils.BillingSites;
import java.util.*;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.*;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.web.server.ResponseStatusException;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"app.job-recovery-enabled=false","app.logs.enabled=false","app.logs.archive-enabled=false",
    "app.traffic.delivery-enabled=false","app.traffic.queue-enabled=false","app.google-client-id=","app.google-client-secret="})
@AutoConfigureMockMvc
class StaffAccessIntegrationTest {
    @Autowired StaffAccessService staff;
    @Autowired AdminAccessService access;
    @Autowired OperatorService operators;
    @Autowired ObjectMapper json;
    @Autowired MockMvc mvc;
    @Autowired @Qualifier("productionDataSource") DataSource primary;
    private final String marker="rbac"+UUID.randomUUID().toString().replace("-","");
    private final String password=UUID.randomUUID().toString();
    private final MockHttpSession admin=new MockHttpSession(), employee=new MockHttpSession();
    private final String nova=BillingSites.PRIMARY, glows="glowsshort.com";
    private JdbcTemplate db;
    private StaffForm account;
    private long id;

    @BeforeEach void setup() {
        db=new JdbcTemplate(primary);
        admin.setAttribute("NOVA_ADMIN_AUTH",true);
        admin.setAttribute("NOVA_ADMIN_NAME",marker);
    }

    @AfterEach void clean() {
        db.update("DELETE FROM studio_staff_role WHERE staff_id IN (SELECT id FROM studio_staff WHERE username=?)",marker);
        db.update("DELETE FROM studio_staff WHERE username=?",marker);
        db.update("DELETE FROM studio_role WHERE name LIKE ?",marker+"%");
        db.update("DELETE FROM studio_access_audit WHERE actor=?",marker);
    }

    private RoleForm role(String suffix, String... keys) {
        RoleForm value=new RoleForm();
        value.name=marker+suffix;
        value.permissions=Arrays.asList(keys);
        value.enabled=true;
        value.revision=1L;
        return value;
    }
    private long add(String suffix, String... keys) {
        RoleForm form=role(suffix,keys);
        staff.saveRole(null,form,marker);
        return db.queryForObject("SELECT id FROM studio_role WHERE name=?",Long.class,form.name);
    }
    private void create(Map<String,List<Long>> assignments) {
        account=new StaffForm();
        account.name="权限测试";
        account.username=marker;
        account.password=password;
        account.assignments=assignments;
        account.roleRevisions=new HashMap<>();
        for (List<Long> roles:assignments.values()) for(long role:roles) account.roleRevisions.put(role,1L);
        account.enabled=true;
        account.revision=1L;
        staff.saveStaff(null,account,marker);
        id=db.queryForObject("SELECT id FROM studio_staff WHERE username=?",Long.class,marker);
        account.password="";
        access.login(marker,password,employee);
        assertFalse(access.isAdmin(employee));
        assertNull(operators.current(employee));
    }
    private void create(Long... ids) { create(Collections.singletonMap(nova,Arrays.asList(ids))); }

    @Test void managerOnlyWithCsrfAndNoCredentialsInResponses() throws Exception {
        String payload=json.writeValueAsString(role("a","orders.view"));
        mvc.perform(post("/api/admin/access/roles").session(admin).contentType("application/json").content(payload))
            .andExpect(status().isForbidden());
        mvc.perform(post("/api/admin/access/roles").session(admin).with(csrf()).contentType("application/json").content(payload))
            .andExpect(status().isOk());
        long role=db.queryForObject("SELECT id FROM studio_role WHERE name=?",Long.class,marker+"a");
        create(role);
        MockHttpSession operator=new MockHttpSession();
        operator.setAttribute("NOVA_OPERATOR_ID",1L);
        for(MockHttpSession session:Arrays.asList(employee,operator,new MockHttpSession())) {
            mvc.perform(get("/api/admin/access").session(session)).andExpect(status().isForbidden());
            mvc.perform(post("/api/admin/access/roles").session(session).with(csrf()).contentType("application/json").content(payload))
                .andExpect(status().isForbidden());
        }
        String directory=mvc.perform(get("/api/admin/access").session(admin)).andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();
        assertFalse(directory.contains(password));
        assertFalse(directory.contains("password_hash"));
        assertFalse(directory.contains(db.queryForObject("SELECT password_hash FROM studio_staff WHERE id=?",String.class,id)));
        assertTrue(directory.contains(marker));
        assertEquals(2,db.queryForObject("SELECT COUNT(*) FROM studio_access_audit WHERE actor=?",Integer.class,marker));
    }

    @Test void effectivePermissionsAreUnionAndRefreshOnExistingSession() throws Exception {
        long reports=add("reports","orders.view"), audience=add("people","users.view");
        create(reports,audience);
        mvc.perform(get("/api/admin/me").session(employee)).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.admin").value(false)).andExpect(jsonPath("$.data.role").value("STAFF"));
        mvc.perform(get("/api/admin/orders/options").session(employee)).andExpect(status().isOk());
        mvc.perform(get("/api/admin/search/users").session(employee)).andExpect(status().isOk());
        RoleForm role=role("reports","quality.view");
        staff.saveRole(reports,role,marker);
        mvc.perform(get("/api/admin/orders/options").session(employee)).andExpect(status().isForbidden());
        access.requireAny(employee,"quality.view");
        role.revision=2L;
        role.enabled=false;
        staff.saveRole(reports,role,marker);
        assertThrows(ResponseStatusException.class,()->access.requireAny(employee,"quality.view"));
        access.requireAny(employee,"users.view");
        assertThrows(ResponseStatusException.class,()->staff.deleteRole(reports,3,marker));
        assertThrows(ResponseStatusException.class,()->staff.saveStaff(id,account,marker));
        assertThrows(ResponseStatusException.class,()->staff.saveRole(reports,role,marker));
    }

    @Test void readOnlyCannotWriteOrUsePrivilegedAndUnassignedEndpoints() throws Exception {
        create(add("read","users.view","marketing.view","watch.view","traffic.view","library.view","home.view"));
        for(String path:Arrays.asList("orders/options","billing/sites","operators","operator/permissions","jobs",
                "dramas","operator/library/1/episodes/1/playback","images","watch/sessions","traffic/options",
                "traffic/analytics/details","traffic/analytics/groups","users/test/activity-page","marketing/exports",
                "marketing/spend-entry","marketing/returns","marketing/payments","marketing/heatmap","marketing/export")) {
            mvc.perform(get("/api/admin/"+path).session(employee)).andExpect(status().isForbidden());
        }
        for(String path:Arrays.asList("dramas?compact=true","traffic/analytics/options","marketing/options","home","overview"))
            mvc.perform(get("/api/admin/"+path).session(employee)).andExpect(status().isOk());
        for(String path:Arrays.asList("users/test","comments/1/review","marketing/settings","dramas/1","home"))
            mvc.perform(put("/api/admin/"+path).session(employee).with(csrf()).contentType("application/json")
                .content("{\"status\":\"DISABLED\"}")).andExpect(status().isForbidden());
        mvc.perform(post("/api/admin/marketing/exports/report").session(employee).with(csrf()).contentType("application/json").content("{}"))
            .andExpect(status().isForbidden());
        mvc.perform(delete("/api/admin/users/test").session(employee).with(csrf())).andExpect(status().isForbidden());
    }

    @Test void reportSelectorsDoNotGrantLibraryAccess() throws Exception {
        create(add("watch","watch.view"));
        mvc.perform(get("/api/admin/drama-options").session(employee)).andExpect(status().isOk())
            .andExpect(jsonPath("$.data[0].image").doesNotExist());
        mvc.perform(get("/api/admin/dramas?compact=true").session(employee)).andExpect(status().isForbidden());
    }

    @Test void differentUserActionsAreNotInterchangeable() throws Exception {
        create(add("support","users.view","users.rename"));
        mvc.perform(put("/api/admin/users/test").session(employee).with(csrf()).contentType("application/json")
            .content("{\"displayName\":\"test\",\"status\":\"DISABLED\"}")).andExpect(status().isForbidden());
    }

    @Test void passwordRotationLockoutDisableAndLogoutInvalidateSessions() {
        create(add("role","orders.view"));
        for(int n=0;n<5;n++) assertFalse(staff.login(marker,"wrong",new MockHttpSession()));
        assertFalse(staff.login(marker,password,new MockHttpSession()));
        account.password=UUID.randomUUID().toString();
        staff.saveStaff(id,account,marker);
        assertNull(staff.current(employee));
        assertFalse(staff.login(marker,password,employee));
        access.login(marker,account.password,employee);
        access.logout(employee);
        assertNull(staff.current(employee));
        access.login(marker,account.password,employee);
        account.revision=2L;
        account.password="";
        account.enabled=false;
        staff.saveStaff(id,account,marker);
        assertNull(staff.current(employee));
        assertThrows(ResponseStatusException.class,()->staff.saveStaff(id,account,marker));
    }

    @Test void unknownOrOrphanPermissionsAndInvalidAssignmentsRejected() {
        for(String key:Arrays.asList("admin","*","access.view","users.status","library.delete","traffic.export"))
            assertThrows(ResponseStatusException.class,()->staff.saveRole(null,role("invalid",key),marker));
        long role=add("role","users.view");
        create(role);
        account.assignments=Collections.singletonMap("other.invalid",Arrays.asList(role));
        assertThrows(ResponseStatusException.class,()->staff.saveStaff(id,account,marker));
        account.assignments=Collections.singletonMap(nova,Arrays.asList(-1L));
        assertThrows(ResponseStatusException.class,()->staff.saveStaff(id,account,marker));
        access.requireAny(employee,"users.view");
        Map<String,Object> operator=new HashMap<>();
        operator.put("username",marker);
        operator.put("password",password);
        operator.put("name",marker);
        operator.put("permissions",Collections.emptyList());
        assertThrows(ResponseStatusException.class,()->operators.save(null,operator));
        long unused=add("unused","quality.view");
        staff.deleteRole(unused,1,marker);
        assertEquals(0,db.queryForObject("SELECT COUNT(*) FROM studio_role_permission WHERE role_id=?",Integer.class,unused));
    }

    @Test @EnabledIfEnvironmentVariable(named="APP_SITE_DATABASES",matches=".+")
    void permissionsFollowSelectedDatabaseEvenWhenHeaderChanges() throws Exception {
        Map<String,List<Long>> map=new LinkedHashMap<>();
        long orders=add("money","orders.view","library.view","library.edit","comments.view");
        long audience=add("people","users.view");
        map.put(nova,Arrays.asList(orders));
        map.put(glows,Arrays.asList(audience));
        create(map);
        for(String site:SiteWorkspaceContext.sites()) {
            mvc.perform(get("/api/admin/orders/options").header("X-Nova-Site",site).session(employee))
                .andExpect(site.equals(nova)?status().isOk():status().isForbidden());
            mvc.perform(get("/api/admin/search/users").header("X-Nova-Site",site).session(employee))
                .andExpect(site.equals(glows)?status().isOk():status().isForbidden());
        }
        if(SharedCatalogContext.enabled()) {
            assertThrows(ResponseStatusException.class,()->access.requireAny(employee,"library.edit"));
            assertThrows(ResponseStatusException.class,()->access.requireAny(employee,"comments.view"));
            map.put(glows,Arrays.asList(audience,orders));
            staff.saveStaff(id,account,marker);
            access.login(marker,password,employee);
            access.requireAny(employee,"library.edit");
            access.requireAny(employee,"comments.view");
            account.revision=2L;
        }
        map.remove(nova);
        staff.saveStaff(id,account,marker);
        access.login(marker,password,employee);
        mvc.perform(get("/api/admin/sites").session(employee)).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.current").value(glows)).andExpect(jsonPath("$.data.items.length()").value(1));
    }
}
