package com.shortdrama.service.impl;

import com.shortdrama.service.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MarketingExportServiceTest {
    private static MarketingScope audience(Long owner) {
        return owner==null ? MarketingScope.ADMIN : MarketingScope.operator(owner);
    }
    final MarketingAnalyticsService reports=mock(MarketingAnalyticsService.class);
    final OperatorPermissionService permissions=mock(OperatorPermissionService.class);
    final AtomicLong now=new AtomicLong(System.currentTimeMillis());
    final MarketingExportServiceImpl service=new MarketingExportServiceImpl(reports,permissions,now::get);
    @AfterEach void stop(){service.shutdown();}
    private String submit(String session,Long owner,String kind,Map<String,String> params) {
        Map<String,Object> job=service.submit(session,audience(owner),kind,params);
        assertEquals("queued",job.get("status"));
        return job.get("id").toString();
    }
    private Map<String,Object> waitUntilDone(String session,Long owner) throws Exception {
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
        while(System.nanoTime()<end) {
            Map<String,Object> job=service.list(session,audience(owner)).get(0);
            if (job.containsKey("expiresAt")) return job;
            Thread.sleep(15);
        }
        throw new AssertionError("Timed out waiting for report");
    }
    @Test void runsOffRequestThreadAndRejectsDuplicatesAndExpiredDownloads() throws Exception {
        CountDownLatch started=new CountDownLatch(1), release=new CountDownLatch(1);
        Map<String,String> q=new LinkedHashMap<>();
        q.put("columns","day,firstRoi");
        q.put("snapshot","unused");
        q.put("history","daily");
        when(reports.export(anyMap(),eq(MarketingScope.operator(2L)))).thenAnswer(invocation->{
            started.countDown();
            release.await(5,TimeUnit.SECONDS);
            return "\uFEFF日期,回报率\r\n";
        });
        String id=submit("a",2L,"report",q);
        assertTrue(started.await(2,TimeUnit.SECONDS));
        q.clear();
        assertEquals("running",service.list("a",MarketingScope.operator(2L)).get(0).get("status"));
        assertEquals(HttpStatus.TOO_MANY_REQUESTS,assertThrows(ResponseStatusException.class,
            ()->submit("a",2L,"report",q)).getStatus());
        assertThrows(ResponseStatusException.class,()->service.download("a",MarketingScope.operator(2L),id));
        release.countDown();
        assertEquals("ready",waitUntilDone("a",2L).get("status"));
        verify(reports).export(Collections.singletonMap("columns","day,firstRoi"),MarketingScope.operator(2L));
        verify(permissions).require(2L,"marketing.export");
        assertTrue(service.list("a",MarketingScope.ADMIN).isEmpty());
        assertTrue(service.list("b",MarketingScope.operator(2L)).isEmpty());
        assertThrows(ResponseStatusException.class,()->service.download("b",MarketingScope.operator(2L),id));
        assertThrows(ResponseStatusException.class,()->service.download("a",MarketingScope.operator(3L),id));
        assertArrayEquals("\uFEFF日期,回报率\r\n".getBytes(StandardCharsets.UTF_8),service.download("a",MarketingScope.operator(2L),id));
        now.addAndGet(MarketingExportServiceImpl.TTL);
        assertTrue(service.list("a",MarketingScope.operator(2L)).isEmpty());
        assertThrows(ResponseStatusException.class,()->service.download("a",MarketingScope.operator(2L),id));
    }
    @Test void sameSessionCannotCarryAdministratorExportsIntoStaffAccounts() throws Exception {
        when(reports.export(anyMap(),eq(MarketingScope.ADMIN))).thenReturn("totalRoi");
        String id=submit("same",null,"report",Collections.emptyMap());
        assertEquals("ready",waitUntilDone("same",null).get("status"));
        MarketingScope staff=MarketingScope.staff(7);
        assertTrue(service.list("same",staff).isEmpty());
        assertThrows(ResponseStatusException.class,()->service.download("same",staff,id));
        when(reports.export(anyMap(),eq(staff))).thenReturn("firstRoi");
        String activeId=service.submit("same",staff,"report",Collections.emptyMap()).get("id").toString();
        long end=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime()<end && !service.list("same",staff).get(0).containsKey("expiresAt")) Thread.sleep(15);
        assertEquals("firstRoi",new String(service.download("same",MarketingScope.staff(7),activeId),StandardCharsets.UTF_8));
        assertThrows(ResponseStatusException.class,()->service.download("same",MarketingScope.staff(9),activeId));
    }
    @Test void deniesRestrictedColumnsAndChecksRightsAgainInWorker() throws Exception {
        assertThrows(ResponseStatusException.class,()->submit("a",2L,"report",Collections.singletonMap("columns","totalRoi")));
        doThrow(new ResponseStatusException(HttpStatus.FORBIDDEN)).when(permissions).require(2L,"marketing.export");
        submit("a",2L,"roi-summary",Collections.emptyMap());
        assertEquals("failed",waitUntilDone("a",2L).get("status"));
        verifyNoInteractions(reports);
    }
    @Test void failuresDoNotLeakInternalMessages() throws Exception {
        when(reports.exportRoiSummary(anyMap(),eq(MarketingScope.ADMIN))).thenThrow(new IllegalArgumentException("private-internal"));
        String id=submit("b",null,"roi-summary",Collections.emptyMap());
        Map<String,Object> result=waitUntilDone("b",null);
        assertEquals("failed",result.get("status"));
        assertFalse(result.toString().contains("private-internal"));
        assertThrows(ResponseStatusException.class,()->service.download("b",MarketingScope.ADMIN,id));
    }
    @Test void capsCsvSizeAndBacklog() throws Exception {
        CountDownLatch block=new CountDownLatch(1);
        when(reports.export(anyMap(),eq(MarketingScope.ADMIN))).thenAnswer(i->{block.await(5,TimeUnit.SECONDS);return "csv";});
        for (int i=0;i<9;i++) submit("batch"+i,null,"report",Collections.emptyMap());
        assertEquals(HttpStatus.TOO_MANY_REQUESTS,assertThrows(ResponseStatusException.class,
            ()->submit("next",null,"report",Collections.emptyMap())).getStatus());
        block.countDown();
        waitUntilDone("batch8",null);
        when(reports.exportRoiSummary(anyMap(),eq(MarketingScope.ADMIN))).thenReturn(new String(new char[4*1024*1024+1]));
        submit("b",null,"roi-summary",Collections.emptyMap());
        assertEquals("failed",waitUntilDone("b",null).get("status"));
    }
}
