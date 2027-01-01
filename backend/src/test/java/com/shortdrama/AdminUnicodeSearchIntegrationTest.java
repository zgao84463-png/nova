package com.shortdrama;

import com.shortdrama.service.AdminSearchService;
import com.shortdrama.service.RevenueAccess;
import com.shortdrama.service.AdminUserService;
import java.util.*;
import org.junit.jupiter.api.Test;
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

/** 真实 MySQL 的 ASCII 身份列与 UTF-8 搜索回归；所有用户数据由事务回滚。 */
@SpringBootTest(properties={"app.job-recovery-enabled=false","app.google-client-id=","app.google-client-secret=","app.logs.enabled=false","app.logs.archive-enabled=false","app.traffic.queue-enabled=false","app.traffic.delivery-enabled=false"})
@AutoConfigureMockMvc
@Transactional
class AdminUnicodeSearchIntegrationTest {
    @Autowired AdminSearchService search;
    @Autowired AdminUserService legacy;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;
    long count(Map<String,Object> data){return ((Number)data.get("total")).longValue();}
    Map<String,String> query(String q){Map<String,String> values=new HashMap<>();values.put("q",q);return values;}
    void user(String subject,String name,String kind){jdbc.update("INSERT INTO nova_user(subject,display_name,email,status,account_kind) VALUES (?,?,?,'ACTIVE',?)",subject,name,"unicode@example.test",kind);}

    @Test void chineseAndEmojiWorkInBothRoutesWithPaginationAndAccountKind() throws Exception {
        String suffix=UUID.randomUUID().toString().replace("-","");String name="星河😀"+suffix;
        user("unicode-"+suffix+"1",name,"EMAIL");user("unicode-"+suffix+"2",name,"GOOGLE");
        assertEquals("ascii_bin",jdbc.queryForObject("SELECT collation_name FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='nova_user' AND column_name='subject'",String.class));
        Map<String,String> values=query(name);values.put("page","99");values.put("size","1");
        Map<String,Object> result=search.users(values,RevenueAccess.ADMIN);assertEquals(2,count(result));assertEquals(2,result.get("page"));assertEquals(1,((List<?>)result.get("items")).size());
        values.put("accountKind","EMAIL");assertEquals(1,count(search.users(values,RevenueAccess.ADMIN)));
        assertEquals(2,count(legacy.list(name,"ACTIVE",1,20)));
        MockHttpSession admin=new MockHttpSession();admin.setAttribute("NOVA_ADMIN_AUTH",true);
        for(String route:Arrays.asList("/api/admin/users","/api/admin/search/users")){
            mvc.perform(get(route).session(admin).param("q",name)).andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(2));
            mvc.perform(get(route).session(admin).param("q","未找到🪐"+suffix)).andExpect(status().isOk()).andExpect(jsonPath("$.data.total").value(0));
            mvc.perform(get(route).param("q",name)).andExpect(status().isForbidden());
        }
    }

    @Test void subjectSearchRetainsCaseSensitivityAndParameterizedFilters(){
        String prefix="unicode-"+UUID.randomUUID().toString().replace("-","");
        user(prefix+"CaseAlpha","测试昵称","EMAIL");user(prefix+"casealpha","测试昵称","GOOGLE");
        assertEquals(1,count(legacy.list(prefix+"CaseAlpha","",1,20)));
        assertEquals(1,count(search.users(query(prefix+"CaseAlpha"),RevenueAccess.ADMIN)));
        for(String value:Arrays.asList("' OR 1=1 --","不存在😀"+prefix)){
            assertEquals(0,count(legacy.list(value,"",1,20)));assertEquals(0,count(search.users(query(value),RevenueAccess.ADMIN)));
        }
        assertEquals(0,count(search.users(query("%_!"+prefix),RevenueAccess.ADMIN)));
    }
}
