package com.shortdrama;

import com.shortdrama.service.impl.StudioSessionRepository;
import com.shortdrama.service.impl.StudioSessionRepository.Stored;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.SecureRandom;
import java.time.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;
import javax.sql.DataSource;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.*;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.security.crypto.encrypt.*;
import org.springframework.security.core.context.*;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.test.context.*;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment=SpringBootTest.WebEnvironment.RANDOM_PORT, properties={
    "app.job-recovery-enabled=false","app.google-client-id=","app.google-client-secret=",
    "app.logs.enabled=false","app.logs.archive-enabled=false","app.traffic.queue-enabled=false",
    "app.traffic.delivery-enabled=false","app.admin-username=studio-test","app.admin-password=login-test-only"})
class StudioSessionIntegrationTest {
    private static final Path FILE;
    static {
        try {
            FILE=Files.createTempFile("session-test-", ".key");
            byte[] secret=new byte[48];
            new SecureRandom().nextBytes(secret);
            Files.write(FILE, new String(org.springframework.security.crypto.codec.Hex.encode(secret)).getBytes(StandardCharsets.US_ASCII));
        } catch (Exception e) { throw new IllegalStateException(e); }
    }
    @DynamicPropertySource static void register(DynamicPropertyRegistry p) {
        p.add("app.studio.session-key-location",()->FILE.toUri().toString());
    }
    @AfterAll static void clean() throws Exception { Files.deleteIfExists(FILE); }

    @Autowired TestRestTemplate http;
    @Autowired ObjectMapper json;
    @Autowired @Qualifier("productionDataSource") DataSource primary;
    JdbcTemplate jdbc;
    BytesEncryptor cipher;
    StudioSessionRepository one, two;
    AtomicLong now=new AtomicLong(System.currentTimeMillis());

    StudioSessionRepository store(String origin,int revision) {
        return new StudioSessionRepository(jdbc,new TransactionTemplate(new DataSourceTransactionManager(primary)),
            origin,Duration.ofHours(12),cipher,new byte[]{(byte) revision},now::get);
    }
    @BeforeEach void init() {
        jdbc=new JdbcTemplate(primary);
        cipher=Encryptors.stronger(UUID.randomUUID().toString(),"57e3414265a763fc");
        one=store("first",1); two=store("first",1);
    }
    @Test void sameOriginReloadAndHostIsolation() {
        Stored s=one.createSession();
        s.setAttribute("NOVA_ADMIN_AUTH",true);
        s.setAttribute("NOVA_ADMIN_NAME","private-admin-marker");
        s.setAttribute("NOVA_OPERATOR_ID",123L);
        s.setAttribute("NOVA_FRONTEND_OAUTH",new String[]{"target","challenge","state","until"});
        SecurityContext context=SecurityContextHolder.createEmptyContext();
        context.setAuthentication(new UsernamePasswordAuthenticationToken("viewer",null,Collections.emptyList()));
        s.setAttribute("SPRING_SECURITY_CONTEXT",context);
        one.save(s);
        Stored reloaded=two.findById(s.getId());
        assertEquals(Boolean.TRUE,reloaded.getAttribute("NOVA_ADMIN_AUTH"));
        assertEquals(Long.valueOf(123L),reloaded.getAttribute("NOVA_OPERATOR_ID"));
        assertEquals("state",((String[])reloaded.getAttribute("NOVA_FRONTEND_OAUTH"))[2]);
        assertEquals("viewer",((SecurityContext)reloaded.getAttribute("SPRING_SECURITY_CONTEXT")).getAuthentication().getName());
        assertNull(store("second",1).findById(s.getId()));
        assertNull(store("first",2).findById(s.getId()));
        assertNull(store("first",1).findById("bad"));
        assertEquals(0,jdbc.queryForObject("SELECT COUNT(*) FROM studio_session WHERE LOCATE('private-admin-marker',payload)>0 OR LOCATE(?,payload)>0",Integer.class,s.getId()));
        cipher=Encryptors.stronger(UUID.randomUUID().toString(),"57e3414265a763fc");
        assertNull(store("first",1).findById(s.getId()));
        one.deleteById(s.getId());
    }
    @Test void logoutAndRotationDominateLateResponses() {
        Stored s=one.createSession();
        one.save(s);
        String old=s.getId();
        Stored previous=two.findById(old);
        s.setAttribute("NOVA_ADMIN_AUTH",true);
        String next=s.changeSessionId();
        one.save(s);
        previous.setAttribute("unrelated",1);
        two.save(previous);
        assertNull(one.findById(old));
        Stored slow=two.findById(next);
        Stored logout=one.findById(next);
        logout.removeAttribute("NOVA_ADMIN_AUTH");
        one.save(logout);
        slow.setAttribute("unrelated",2);
        two.save(slow);
        assertNull(one.findById(next).getAttribute("NOVA_ADMIN_AUTH"));
        assertEquals(Integer.valueOf(2),one.findById(next).getAttribute("unrelated"));
        one.deleteById(next);
        slow.setAttribute("unrelated",3);
        two.save(slow);
        assertNull(one.findById(next));
    }
    @Test void expiryAndTouch() {
        Stored s=one.createSession();
        one.save(s);
        now.addAndGet(9*3600000L);
        Stored active=two.findById(s.getId());
        active.setLastAccessedTime(Instant.ofEpochMilli(now.get()));
        two.save(active);
        now.addAndGet(5*3600000L);
        assertNotNull(one.findById(s.getId()));
        now.addAndGet(7*3600000L);
        assertNull(one.findById(s.getId()));
        active.setAttribute("late",true);
        two.save(active);
        assertNull(one.findById(s.getId()));
        one.deleteById(s.getId());
    }

    private String cookie(ResponseEntity<String> res,String name) {
        return res.getHeaders().getOrEmpty(HttpHeaders.SET_COOKIE).stream()
            .filter(c->c.startsWith(name+"=")).map(c->c.split(";",2)[0]).findFirst()
            .orElseThrow(()->new AssertionError("Missing cookie "+name));
    }
    @Test void csrfLoginLogoutThroughServletFilters() throws Exception {
        ResponseEntity<String> start=http.getForEntity("/api/auth/csrf",String.class);
        String xsrf=cookie(start,"NOVA_XSRF_TOKEN");
        String csrf=json.readTree(start.getBody()).at("/data/token").asText();
        ResponseEntity<String> before=http.getForEntity("/api/admin/me",String.class);
        String previous=cookie(before,"NOVA_SESSION");
        HttpHeaders headers=new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.add("Cookie",xsrf+"; "+previous);
        String login="{\"username\":\"studio-test\",\"password\":\"login-test-only\"}";
        assertEquals(HttpStatus.FORBIDDEN,http.postForEntity("/api/admin/login",new HttpEntity<>(login,headers),String.class).getStatusCode());
        headers.set("X-XSRF-TOKEN",csrf);
        ResponseEntity<String> ok=http.postForEntity("/api/admin/login",new HttpEntity<>(login,headers),String.class);
        assertEquals(HttpStatus.OK,ok.getStatusCode());
        String session=cookie(ok,"NOVA_SESSION");
        assertNotEquals(previous,session);
        assertTrue(ok.getHeaders().getOrEmpty("Set-Cookie").stream().anyMatch(c->
            c.startsWith(session+";") && c.contains("HttpOnly") && c.contains("SameSite=Lax") && !c.contains("Domain=")));
        assertFalse(admin(previous));
        assertTrue(admin(session));
        headers.set("Cookie",xsrf+"; "+session);
        assertEquals(HttpStatus.OK,http.postForEntity("/api/admin/logout",new HttpEntity<>("{}",headers),String.class).getStatusCode());
        assertFalse(admin(session));
    }
    private boolean admin(String session) throws Exception {
        HttpHeaders headers=new HttpHeaders();
        headers.set("Cookie",session);
        ResponseEntity<String> res=http.exchange("/api/admin/me",HttpMethod.GET,new HttpEntity<>(headers),String.class);
        assertEquals(HttpStatus.OK,res.getStatusCode());
        return json.readTree(res.getBody()).at("/data/admin").asBoolean();
    }
}
