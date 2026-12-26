package com.shortdrama;

import com.shortdrama.service.*;
import com.shortdrama.controller.ApiErrors;
import com.shortdrama.config.RequestLogFilter;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.test.web.servlet.*;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** 凭证脱敏、归档完整性、错误响应及请求追踪的独立验证。 */
class LogSafetyTest {
    @TempDir Path directory;
    @Test void secretsTokensEmailsAndSignedUrlsAreRedacted(){
        String value=LogSanitizer.clean("password=bad-pass access_token=short-secret Authorization: Bearer bearer-secret person@example.com https://example.test/path?access_token=URL-secret",2000);
        for(String secret:Arrays.asList("bad-pass","short-secret","bearer-secret","person@example.com","URL-secret"))assertFalse(value.contains(secret),secret);
        assertTrue(value.contains("[REDACTED]"));
    }
    @Test void archiveRejectsCorruptionAndUsesStableProtectedKey() throws Exception {
        LogArchiveCodec codec=new LogArchiveCodec(directory,new ObjectMapper());Map<String,Object> row=new LinkedHashMap<>();row.put("message","原始错误");Path file=codec.encode(Collections.singletonList(row));String sha=LogArchiveCodec.sha256(file);
        assertEquals("原始错误",codec.decode(file,sha).get(0).get("message"));byte[] bytes=Files.readAllBytes(file);bytes[bytes.length-1]^=1;Files.write(file,bytes);
        assertThrows(Exception.class,()->codec.decode(file,sha));assertThrows(Exception.class,()->codec.decode(file,LogArchiveCodec.sha256(file)));
    }
    @RestController static class FailingController {@GetMapping("/api/fail-test") public String fail(){throw new IllegalStateException("database internal password=hidden");}}
    @Test void unexpectedExceptionIsLoggedButNotLeakedAndTraceIsAvailable() throws Exception {
        SystemLogService logs=mock(SystemLogService.class);MockMvc mvc=MockMvcBuilders.standaloneSetup(new FailingController()).setControllerAdvice(new ApiErrors(logs)).addFilters(new RequestLogFilter(logs)).build();
        MvcResult result=mvc.perform(get("/api/fail-test")).andExpect(status().isInternalServerError()).andExpect(header().exists("X-Trace-ID")).andExpect(jsonPath("$.traceId").exists()).andReturn();
        assertFalse(result.getResponse().getContentAsString().contains("hidden"));verify(logs).record(eq("ERROR"),eq("EXCEPTION"),eq("ApiErrors"),anyString(),any(IllegalStateException.class),eq(500),eq(0L));
        assertNull(org.slf4j.MDC.get("traceId"));
    }
}
