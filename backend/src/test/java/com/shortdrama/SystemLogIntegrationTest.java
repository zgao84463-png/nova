package com.shortdrama;
import com.shortdrama.utils.TrafficValues;

import com.shortdrama.service.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 日志与保留策略本地回滚测试：R2 使用模拟接口，不上传真实日志或发送广告事件。 */
@SpringBootTest(properties={"app.serve-frontend=true","app.logs.enabled=false","app.logs.archive-enabled=false","app.logs.root=./target/system-log-tests","app.job-recovery-enabled=false","app.google-client-id=","app.google-client-secret=","app.traffic.queue-enabled=false","app.traffic.delivery-enabled=false"})
@AutoConfigureMockMvc
@Transactional
class SystemLogIntegrationTest {
    @Autowired SystemLogService logs;@Autowired LogMaintenanceService maintenance;@Autowired JdbcTemplate jdbc;@Autowired MockMvc mvc;@Autowired ObjectMapper json;
    @MockBean R2StorageService storage;
    Map<String,Object> row(LocalDate date,String message){Map<String,Object> row=new LinkedHashMap<>();row.put("id",TrafficValues.uuid());row.put("created_at",date.atTime(12,0).toString());row.put("level","ERROR");row.put("category","EXCEPTION");row.put("module","ApiErrors");row.put("trace_id",TrafficValues.uuid());row.put("method","POST");row.put("path","/api/test");row.put("status",500);row.put("duration_ms",12);row.put("actor","ADMIN");row.put("message",message);row.put("exception_class","java.io.IOException");row.put("reason","磁盘空间不足");row.put("stack","IOException\n at com.shortdrama.Test.method(Test.java:1)");return row;}
    @BeforeEach void config(){when(storage.settings()).thenReturn(Collections.singletonMap("enabled",true));}
    @Test void firewallRejectionReturns400WithoutErrorPageOrRelaxingSecurity() throws Exception {
        mvc.perform(request("QZLW", java.net.URI.create("/")))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value(400))
            .andExpect(jsonPath("$.msg").value("Invalid request."))
            .andExpect(jsonPath("$.traceId").isNotEmpty()).andExpect(header().exists("X-Trace-ID"));
        // MockMvc的URL构建器会合并双斜线，设置原始路径才能验证严格防火墙。
        mvc.perform(get("/api/health").with(req->{req.setRequestURI("/api//health");req.setServletPath("/api//health");return req;}))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.msg").value("Invalid request."));
        mvc.perform(get("/api/health")).andExpect(status().isOk());
    }
    @Test void loginPageAndVisitorErrorReportingAreAccessibleButWritesNeedCsrf() throws Exception {
        mvc.perform(get("/admin/logs")).andExpect(status().isOk()).andExpect(forwardedUrl("/index.html"));
        mvc.perform(post("/api/client-errors").contentType("application/json").content("{\"message\":\"local test\"}"))
            .andExpect(status().isForbidden());
        mvc.perform(post("/api/client-errors").with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf())
            .contentType("application/json").content("{\"message\":\"local test\",\"stack\":\"Test at local.js:1\"}"))
            .andExpect(status().isOk());
    }
    @Test void searchPaginationReasonAndAdminIsolation() throws Exception {
        String marker="log-search-"+TrafficValues.uuid();LocalDate today=com.shortdrama.utils.AdminTime.today();
        List<String> ids=new ArrayList<>();
        for(int i=0;i<23;i++){
            Map<String,Object> entry=row(today,marker);
            logs.persist(entry);
            ids.add((String)entry.get("id"));
        }
        ids.sort(Comparator.reverseOrder());
        Map<String,String> query=new HashMap<>();query.put("q",marker);query.put("size","20");query.put("page","2");Map<String,Object> result=logs.search(query);assertEquals(23,((Number)result.get("total")).intValue());assertEquals(3,((List<?>)result.get("items")).size());
        query.put("q","' OR 1=1 --");assertEquals(0,((Number)logs.search(query).get("total")).intValue());
        mvc.perform(get("/api/admin/logs")).andExpect(status().isForbidden());mvc.perform(get("/api/admin/logs/status")).andExpect(status().isForbidden());mvc.perform(get("/api/admin/logs/archives/"+TrafficValues.uuid())).andExpect(status().isForbidden());
        MockHttpSession admin=new MockHttpSession();admin.setAttribute("NOVA_ADMIN_AUTH",true);
        org.springframework.test.web.servlet.ResultActions page=mvc.perform(get("/api/admin/logs").session(admin).param("q",marker).param("page","2"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.data.items[0].reason").value("磁盘空间不足"));
        for(int i=0;i<3;i++)page.andExpect(jsonPath("$.data.items["+i+"].id").value(ids.get(20+i)));
        mvc.perform(get("/api/admin/logs").session(admin).param("size","101")).andExpect(status().isBadRequest()).andExpect(header().exists("X-Trace-ID"));
    }
    @Test void failedArchiveMustNeverDeleteLocalLogs() throws Exception {
        LocalDate today=LocalDate.now(ZoneOffset.UTC);Map<String,Object> old=row(today.minusDays(7),"archive-failure");logs.persist(old);
        doThrow(new IllegalStateException("R2 offline")).when(storage).putLogArchive(anyString(),any(Path.class),anyString());
        assertThrows(IllegalStateException.class,()->maintenance.archiveExpired(today));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_system_log WHERE id=?",Integer.class,old.get("id")));
    }
    @Test void confirmedArchiveDeletesOnlyOldRowsAndEncryptedContentCanBeRead() throws Exception {
        LocalDate today=LocalDate.now(ZoneOffset.UTC);Map<String,Object> old=row(today.minusDays(7),"archive-success"),boundary=row(today.minusDays(6),"keep-seventh-day");logs.persist(old);logs.persist(boundary);
        assertEquals(7,maintenance.status().get("localDays"));
        final List<Map<String,Object>> captured=new ArrayList<>();
        Map<String,byte[]> stored=new HashMap<>();
        doAnswer(i->{Path target=i.getArgument(1);assertFalse(Files.exists(target));Files.write(target,stored.get(i.getArgument(0)));return null;}).when(storage).download(anyString(),any(Path.class));
        doAnswer(invocation->{Path file=invocation.getArgument(1);String sha=invocation.getArgument(2);stored.put(invocation.getArgument(0),Files.readAllBytes(file));captured.addAll(new LogArchiveCodec(logs.root(),json).decode(file,sha));assertFalse(new String(Files.readAllBytes(file),java.nio.charset.StandardCharsets.ISO_8859_1).contains("archive-success"));return null;}).when(storage).putLogArchive(anyString(),any(Path.class),anyString());
        assertTrue(maintenance.archiveExpired(today)>=1);assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM nova_system_log WHERE id=?",Integer.class,old.get("id")));assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_system_log WHERE id=?",Integer.class,boundary.get("id")));assertTrue(captured.stream().anyMatch(r->old.get("id").equals(r.get("id"))));
        assertTrue(jdbc.queryForObject("SELECT COUNT(*) FROM nova_log_archive WHERE log_day=?",Integer.class,today.minusDays(7))>0);
    }

    @Test void corruptReadBackKeepsSourceAndDoesNotCommitArchive() throws Exception {
        LocalDate today=LocalDate.now(ZoneOffset.UTC);
        Map<String,Object> old=row(today.minusDays(7),"bad-readback");
        logs.persist(old);
        long before=jdbc.queryForObject("SELECT COUNT(*) FROM nova_log_archive",Long.class);
        doAnswer(i->{Files.write((Path)i.getArgument(1),new byte[]{0,1,2});return null;}).when(storage).download(anyString(),any(Path.class));
        assertThrows(java.io.IOException.class,()->maintenance.archiveExpired(today));
        assertEquals(1,jdbc.queryForObject("SELECT COUNT(*) FROM nova_system_log WHERE id=?",Integer.class,old.get("id")));
        assertEquals(before,jdbc.queryForObject("SELECT COUNT(*) FROM nova_log_archive",Long.class));
    }
    @Test void replaySpoolInBatchesWithoutDuplicates() throws Exception {
        Path dir=Files.createDirectories(logs.root().resolve("spool"));
        String marker=TrafficValues.uuid();
        for(int i=0;i<55;i++){
            Map<String,Object> log=row(LocalDate.now(ZoneOffset.UTC),marker);
            if(i==1)logs.persist(log);
            Files.write(dir.resolve(log.get("id")+".json"),json.writeValueAsBytes(log));
        }
        logs.recoverSpool();
        assertEquals(55,jdbc.queryForObject("SELECT COUNT(*) FROM nova_system_log WHERE message=?",Integer.class,marker));
    }
}
