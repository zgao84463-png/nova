package com.shortdrama;

import com.shortdrama.service.*;
import com.shortdrama.entity.TranscodeJobEntity;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.oidcLogin;

@SpringBootTest(properties={"app.job-recovery-enabled=false","app.google-client-id=","app.google-client-secret=","app.traffic.queue-enabled=false","app.traffic.delivery-enabled=false"})
@AutoConfigureMockMvc
@Transactional
class AdminSearchIntegrationTest {
    @Autowired AdminSearchService search;
    @Autowired com.shortdrama.service.AdminCatalogService catalog;
    @Autowired TrafficService traffic;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;
    String prefix;
    @BeforeEach void setup(){prefix="filter-"+UUID.randomUUID().toString().replace("-","");}
    long count(Map<String,Object> r){return ((Number)r.get("total")).longValue();}
    Map<String,String> filter(){Map<String,String> f=new HashMap<>();f.put("q",prefix);return f;}
    void user(String suffix,String kind,String status,String day){jdbc.update("INSERT INTO nova_user(subject,display_name,email,account_kind,status,created_at) VALUES (?,?,?,?,?,FROM_UNIXTIME(?))",prefix+suffix,prefix+suffix,prefix+suffix+"@example.test",kind,status,LocalDate.parse(day).atStartOfDay(ZoneOffset.ofHours(-7)).toEpochSecond());}
    @Test void userFiltersApplyBeforePaginationAndUseInclusiveUtcMinusSevenDates(){
        user("1","EMAIL","ACTIVE","2025-01-01");user("2","EMAIL","DISABLED","2025-01-02");user("3","GOOGLE","ACTIVE","2025-01-03");
        Map<String,String> f=filter();f.put("accountKind","EMAIL");f.put("from","2025-01-02");f.put("to","2025-01-02");f.put("size","1");f.put("page","99");
        Map<String,Object> r=search.users(f,RevenueAccess.ADMIN);assertEquals(1,count(r));assertEquals(1,r.get("page"));assertTrue(r.toString().contains(prefix+"2"));assertFalse(r.toString().contains("password"));
        f.put("status","ACTIVE");assertEquals(0,count(search.users(f,RevenueAccess.ADMIN)));f.put("q","%_'");f.remove("status");assertEquals(0,count(search.users(f,RevenueAccess.ADMIN)));
    }
    @Test void paidUserFilterIncludesMockSuccessButExcludesPending(){
        user("1","EMAIL","ACTIVE","2025-01-01");user("2","EMAIL","ACTIVE","2025-01-01");
        jdbc.update("INSERT INTO nova_payment_order(id,subject,request_key,product_id,title,kind,price_minor,currency,coins,duration_hours,mode,status,created_at,expires_at) VALUES (?,?,?,'test-filter','测试','COINS',499,'USD',500,0,'mock','PAID',NOW(),NOW())",UUID.randomUUID().toString().replace("-",""),prefix+"1",prefix);
        Map<String,String> f=filter();f.put("paid","yes");assertEquals(1,count(search.users(f,RevenueAccess.ADMIN)));f.put("paid","no");assertEquals(1,count(search.users(f,RevenueAccess.ADMIN)));
    }
    @Test void jobFiltersKeepCountPageAndBoundariesConsistent(){
        int drama=TestCatalogFixture.create(catalog,jdbc,prefix,"Search fixture");
        for(int i=0;i<3;i++)jdbc.update("INSERT INTO nova_transcode_job(drama_id,episode_number,title,original_name,status,source_path,created_by,created_at) VALUES (?,1,?,? ,?,'','filter-test',FROM_UNIXTIME(?))",drama,prefix,prefix+i+".mp4",i==0?"FAILED":"COMPLETED",LocalDate.of(2025,1,1+i).atStartOfDay(ZoneOffset.ofHours(-7)).toEpochSecond());
        Map<String,String> f=filter();f.put("status","COMPLETED");f.put("dramaId",String.valueOf(drama));f.put("from","2025-01-02");f.put("to","2025-01-03");f.put("size","1");f.put("page","99");
        Map<String,Object> r=search.jobs(f);assertEquals(2,count(r));assertEquals(2,r.get("page"));assertEquals(1,((List<?>)r.get("items")).size());
        f.put("to","2025-01-02");assertEquals(1,count(search.jobs(f)));f.put("q","%_");assertEquals(0,count(search.jobs(f)));
    }
    @Test void linkFiltersCombineAndPreserveMetricsAndLegacyApi(){
        jdbc.update("INSERT INTO nova_ad_product(name,enabled) VALUES (?,TRUE)",prefix);long product=jdbc.queryForObject("SELECT id FROM nova_ad_product WHERE name=?",Long.class,prefix);
        for(int i=0;i<3;i++)jdbc.update("INSERT INTO nova_ad_link(traffic_id,name,platform,account,operator_name,product_id,drama_id,enabled,deleted,created_at) VALUES (?,?,'facebook',?,?,?,1,?,FALSE,NOW())","t"+UUID.randomUUID().toString().replace("-",""),prefix,prefix+"account",i==0?"other":prefix,product,i!=0);
        Map<String,String> f=filter();f.put("operator",prefix);f.put("account",prefix+"account");f.put("enabled","yes");f.put("productId",String.valueOf(product));f.put("size","1");f.put("page","99");
        Map<String,Object> r=traffic.linksPage(f);assertEquals(2,count(r));assertEquals(2,r.get("page"));assertTrue(r.toString().contains("landingUrl"));assertTrue(r.toString().contains("visitors"));
        f.put("enabled","no");assertEquals(0,count(traffic.linksPage(f)));assertEquals(3,count(traffic.linksPage("2025-01-01","2025-01-02","facebook",prefix,1,20)));
    }
    @Test void invalidFiltersAndAdminGuard() throws Exception {
        Map<String,String> f=filter();f.put("accountKind","invalid");assertThrows(ResponseStatusException.class,()->search.users(f,RevenueAccess.ADMIN));f.remove("accountKind");f.put("paid","invalid");assertThrows(ResponseStatusException.class,()->search.users(f,RevenueAccess.ADMIN));f.remove("paid");f.put("from","bad");assertThrows(ResponseStatusException.class,()->search.jobs(f));f.remove("from");f.put("size","999999");assertThrows(ResponseStatusException.class,()->search.jobs(f));
        for(String path:Arrays.asList("users","jobs","links")){mvc.perform(get("/api/admin/search/"+path)).andExpect(status().isForbidden());mvc.perform(get("/api/admin/search/"+path).with(oidcLogin())).andExpect(status().isForbidden());}
        MockHttpSession s=new MockHttpSession();s.setAttribute("NOVA_ADMIN_AUTH",true);mvc.perform(get("/api/admin/search/users").session(s).param("accountKind","invalid")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/admin/search/users").session(s).param("q",prefix)).andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(0));
    }

    @Test void liveFilterAndOrderSearchExcludeSandboxMockAndUnpaid() {
        String first=UUID.randomUUID().toString().replace("-","");
        String[] modes={"stripe","mock","stripe_test","stripe"};
        for(int i=0;i<4;i++){
            user(String.valueOf(i),"EMAIL","ACTIVE","2025-01-01");
            jdbc.update("INSERT INTO nova_payment_order(id,subject,request_key,product_id,title,kind,price_minor,currency,coins,duration_hours,mode,status,created_at,expires_at) VALUES (?,?,?,'fixture','测试','COINS',499,'USD',500,0,?,?,NOW(),NOW())",
                i==0?first:UUID.randomUUID().toString().replace("-",""),prefix+i,prefix+i,modes[i],i==3?"PENDING":"PAID");
        }
        Map<String,String> f=filter();f.put("paid","yes");
        Map<String,Object> all=search.users(f,RevenueAccess.ADMIN);assertEquals(3,count(all));
        assertTrue(all.toString().contains("沙盒"));assertTrue(all.toString().contains("模拟"));
        f.put("paid","live");assertEquals(1,count(search.users(f,RevenueAccess.ADMIN)));
        f.clear();f.put("q",first);assertEquals(1,count(search.users(f,RevenueAccess.ADMIN)));
    }
}
