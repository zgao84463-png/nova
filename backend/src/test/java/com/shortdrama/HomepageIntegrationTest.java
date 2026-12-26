package com.shortdrama;

import static org.hamcrest.Matchers.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import com.shortdrama.service.*;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import org.springframework.web.server.ResponseStatusException;

/** 首页配置与真实数据库分页测试；所有作品和配置变更由事务回滚，不调用外部像素。 */
@SpringBootTest(properties={"app.job-recovery-enabled=false","app.google-client-id=","app.google-client-secret=","app.traffic.queue-enabled=false"})
@AutoConfigureMockMvc
@Transactional
class HomepageIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired HomepageService homepage;
    @Autowired CatalogService catalog;
    @Autowired BillingService billing;
    @Test void pricingUsesTheSamePublicationGuardAsFullMetadata() {
        ResponseStatusException missing=assertThrows(ResponseStatusException.class,()->catalog.get(Integer.MAX_VALUE));
        ResponseStatusException pricing=assertThrows(ResponseStatusException.class,()->billing.pricing(Integer.MAX_VALUE));
        assertEquals(missing.getStatus(),pricing.getStatus());
        assertEquals(missing.getReason(),pricing.getReason());
        assertEquals(3,billing.pricing(first).get("freeEpisodes"));
        assertEquals(350,billing.pricing(first).get("coinPrice"));
    }
    @Autowired AdminCatalogService admin;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;
    int first,second;String genre;
    @BeforeEach void fixture() {
        genre="h-"+UUID.randomUUID();first=TestCatalogFixture.create(admin,jdbc,"First",genre);second=TestCatalogFixture.create(admin,jdbc,"Second",genre);
        jdbc.update("UPDATE nova_drama SET views=100 WHERE id IN (?,?)",first,second);
    }
    @Test void realPaginationAndValidation() throws Exception {
        mvc.perform(get("/api/dramas/page").param("genre",genre).param("size","1")).andExpect(status().isOk())
            .andExpect(jsonPath("$.data.total").value(2)).andExpect(jsonPath("$.data.pages").value(2))
            .andExpect(jsonPath("$.data.items",hasSize(1))).andExpect(jsonPath("$.data.items[0].id").value(first))
            .andExpect(jsonPath("$.data.items[0].episodes").value(2)).andExpect(jsonPath("$.data.items[0].videoUrl").doesNotExist());
        mvc.perform(get("/api/dramas/page").param("genre",genre).param("size","1").param("page","99"))
            .andExpect(jsonPath("$.data.page").value(2)).andExpect(jsonPath("$.data.items[0].id").value(second));
        mvc.perform(get("/api/dramas/page").param("genre",genre).param("sort","latest").param("size","1"))
            .andExpect(jsonPath("$.data.items[0].id").value(second));
        mvc.perform(get("/api/dramas/page").param("genre","absent-"+genre)).andExpect(jsonPath("$.data.total").value(0)).andExpect(jsonPath("$.data.items",empty()));
        mvc.perform(get("/api/dramas/page").param("size","1000")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/dramas/page").param("page","0")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/dramas/genres")).andExpect(jsonPath("$.data",hasItem(genre)));
    }
    private HomepageService.Config config() {
        HomepageService.Config c=new HomepageService.Config();c.hero.dramaIds=Arrays.asList(second,first);
        HomepageService.Section s=new HomepageService.Section();s.id="test";s.title="Featured stories";s.mode="manual";s.limit=1;s.dramaIds=Arrays.asList(second,first);s.genre=genre;c.sections.add(s);return c;
    }
    @Test void configurationPersistsAndRespectsOrderLimitAndDisabledSections() throws Exception {
        MockHttpSession session=new MockHttpSession();session.setAttribute("NOVA_ADMIN_AUTH",true);
        mvc.perform(put("/api/admin/home").session(session).with(csrf()).contentType("application/json").content(json.writeValueAsString(config())))
            .andExpect(status().isOk());
        mvc.perform(get("/api/admin/home").session(session)).andExpect(jsonPath("$.data.hero.dramaIds[0]").value(second));
        mvc.perform(get("/api/home")).andExpect(status().isOk()).andExpect(jsonPath("$.data.hero.items[0].id").value(second))
            .andExpect(jsonPath("$.data.sections[0].items",hasSize(1))).andExpect(jsonPath("$.data.sections[0].items[0].id").value(second));
        HomepageService.Config c=homepage.config();c.sections.get(0).enabled=false;c.hero.enabled=false;homepage.save(c);
        mvc.perform(get("/api/home")).andExpect(jsonPath("$.data.sections",empty())).andExpect(jsonPath("$.data.hero.items",empty()));
    }
    @Test void adminAndCsrfAreRequiredAndBadConfigCannotReplaceExistingConfig() throws Exception {
        mvc.perform(get("/api/admin/home")).andExpect(status().isForbidden());
        mvc.perform(put("/api/admin/home").with(csrf()).contentType("application/json").content(json.writeValueAsString(config()))).andExpect(status().isForbidden());
        MockHttpSession session=new MockHttpSession();session.setAttribute("NOVA_ADMIN_AUTH",true);
        mvc.perform(put("/api/admin/home").session(session).contentType("application/json").content(json.writeValueAsString(config()))).andExpect(status().isForbidden());
        String before=json.writeValueAsString(homepage.config());HomepageService.Config c=config();c.sections.get(0).limit=100;
        HomepageService.Config invalidLimit=c;assertThrows(ResponseStatusException.class,()->homepage.save(invalidLimit));assertEquals(before,json.writeValueAsString(homepage.config()));
        c=config();c.hero.dramaIds=Arrays.asList(first,first);HomepageService.Config duplicates=c;assertThrows(ResponseStatusException.class,()->homepage.save(duplicates));
        c=config();c.hero.dramaIds=Arrays.asList(Integer.MAX_VALUE);HomepageService.Config missing=c;assertThrows(ResponseStatusException.class,()->homepage.save(missing));
    }
    @Test void sixFeaturedStoriesKeepTheirOrderAndSevenAreRejected() throws Exception {
        List<Integer> ids=new ArrayList<>(Arrays.asList(second,first));
        for(int i=0;i<5;i++) ids.add(TestCatalogFixture.create(admin,jdbc,"Featured "+i,genre));
        HomepageService.Config c=config();c.hero.dramaIds=new ArrayList<>(ids.subList(0,6));homepage.save(c);
        mvc.perform(get("/api/home")).andExpect(jsonPath("$.data.hero.items",hasSize(6)))
            .andExpect(jsonPath("$.data.hero.items[0].id").value(second))
            .andExpect(jsonPath("$.data.hero.items[5].id").value(ids.get(5)));
        String before=json.writeValueAsString(homepage.config());c.hero.dramaIds=ids;
        assertThrows(ResponseStatusException.class,()->homepage.save(c));
        assertEquals(before,json.writeValueAsString(homepage.config()));
        c.hero.dramaIds=new ArrayList<>();homepage.save(c);
        mvc.perform(get("/api/home")).andExpect(jsonPath("$.data.hero.items",hasSize(6)));
    }
    @Test void automaticSectionAndDeletedRecommendationsAreHandled() {
        HomepageService.Config c=config();c.sections.get(0).mode="latest";homepage.save(c);
        assertEquals(second,((Map<?,?>)((List<?>)((Map<?,?>)((List<?>)homepage.home().get("sections")).get(0)).get("items")).get(0)).get("id"));
        c=config();homepage.save(c);admin.delete(second);
        assertEquals(first,((Map<?,?>)((List<?>)((Map<?,?>)homepage.home().get("hero")).get("items")).get(0)).get("id"));
    }
    @Test void exitRecommendationsFollowHomepageOrUseIndependentOrderAndCanBeDisabled() throws Exception {
        HomepageService.Config c=config();homepage.save(c);
        mvc.perform(get("/api/home")).andExpect(jsonPath("$.data.exitRecommendations.enabled").value(true))
            .andExpect(jsonPath("$.data.exitRecommendations.items[0].id").value(second));
        c.exitRecommendations.dramaIds=Arrays.asList(first,second);homepage.save(c);
        mvc.perform(get("/api/home")).andExpect(jsonPath("$.data.exitRecommendations.items[0].id").value(first))
            .andExpect(jsonPath("$.data.hero.items[0].id").value(second));
        c.exitRecommendations.enabled=false;homepage.save(c);
        mvc.perform(get("/api/home")).andExpect(jsonPath("$.data.exitRecommendations.items",empty()));
        c.exitRecommendations.enabled=true;homepage.save(c);admin.delete(first);
        mvc.perform(get("/api/home")).andExpect(jsonPath("$.data.exitRecommendations.items[0].id").value(second));
    }
    @Test void legacyHomepageConfigGetsDefaultAndInvalidExitIdsAreRejectedAtomically() throws Exception {
        HomepageService.Config legacy=json.readValue("{\"hero\":{\"enabled\":true,\"dramaIds\":["+first+"]},\"sections\":[]}",HomepageService.Config.class);
        assertTrue(legacy.exitRecommendations.enabled);homepage.save(legacy);
        mvc.perform(get("/api/home")).andExpect(jsonPath("$.data.exitRecommendations.items[0].id").value(first));
        String before=json.writeValueAsString(homepage.config());legacy.exitRecommendations.dramaIds=Arrays.asList(first,first);
        assertThrows(ResponseStatusException.class,()->homepage.save(legacy));assertEquals(before,json.writeValueAsString(homepage.config()));
        legacy.exitRecommendations.dramaIds=Arrays.asList(Integer.MAX_VALUE);
        assertThrows(ResponseStatusException.class,()->homepage.save(legacy));
        legacy.exitRecommendations.dramaIds=Arrays.asList(first,second,first,second,first,second,first);
        assertThrows(ResponseStatusException.class,()->homepage.save(legacy));
    }
}
