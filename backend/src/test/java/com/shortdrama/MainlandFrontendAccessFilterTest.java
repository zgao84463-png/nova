package com.shortdrama;

import com.shortdrama.config.MainlandFrontendAccessFilter;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.*;
import static org.junit.jupiter.api.Assertions.*;

class MainlandFrontendAccessFilterTest {
    @TempDir Path dir;
    MainlandFrontendAccessFilter filter;
    @BeforeEach void setup() throws Exception {
        Path file=dir.resolve("cn.txt");
        Files.write(file,Arrays.asList("223.5.5.0/24","223.5.5.128/25","2400:3200::/32"),StandardCharsets.US_ASCII);
        filter=new MainlandFrontendAccessFilter(file.toString());
    }
    MockHttpServletResponse request(String host,String path,String ip,String... parameters) throws Exception {
        MockHttpServletRequest req=new MockHttpServletRequest("GET",path);
        req.setServerName(host);req.setRemoteAddr(ip);
        for(int i=0;i<parameters.length;i+=2)req.setParameter(parameters[i],parameters[i+1]);
        MockHttpServletResponse res=new MockHttpServletResponse();
        filter.doFilter(req,res,(r,s)->s.getWriter().write("passed"));return res;
    }
    @Test void mainlandViewingEntrypointsAreForbidden() throws Exception {
        for(String p:Arrays.asList("/","/index.html","/discover","/ranking","/favorites")){
            MockHttpServletResponse r=request("novadramasshort.com",p,"223.5.5.5");assertEquals(403,r.getStatus(),p);
            assertEquals("private, no-store",r.getHeader("Cache-Control"));
        }
    }
    @Test void ipv6AndMappedIpv4AlsoBlocked() throws Exception {
        assertEquals(403,request("www.novadramasshort.com","/","2400:3200::1").getStatus());
        assertEquals(403,request("novadramasshort.com","/","::ffff:223.5.5.5").getStatus());
    }
    @Test void overseasAndRangeEdgesRemainAvailable() throws Exception {
        for(String ip:Arrays.asList("8.8.8.8","223.5.4.255","223.5.6.0","2400:3201::1","127.0.0.1","::1"))
            assertEquals("passed",request("novadramasshort.com","/",ip).getContentAsString(),ip);
    }
    @Test void adminApisPaymentMediaAndLegalRemainAvailable() throws Exception {
        for(String p:Arrays.asList("/admin","/admin/my-traffic","/api/admin/login","/api/admin/marketing/report","/api/auth/csrf","/assets/app.js","/api/media/1","/api/home","/api/billing/orders","/api/billing/stripe/webhook","/oauth2/authorization/google","/login/oauth2/code/google","/terms","/privacy","/.well-known/acme-challenge/token"))
            assertEquals("passed",request("novadramasshort.com",p,"223.5.5.5").getContentAsString(),p);
    }
    @Test void queryStringsCannotBypassFrontendRestriction() throws Exception {
        assertEquals(403,request("novadramasshort.com","/","223.5.5.5","payment_order","order","payment_action","return").getStatus());
        assertEquals(403,request("novadramasshort.com","/","223.5.5.5","login","success").getStatus());
    }
    @Test void otherSitesUnaffected() throws Exception {
        for(String host:Arrays.asList("sexy.novadramasshort.com","cdn.novadramasshort.com","augustshort.com"))
            assertEquals("passed",request(host,"/","223.5.5.5").getContentAsString());
    }
    @Test void forwardedHeadersCannotSpoofCountryOrIdentity() throws Exception {
        MockHttpServletRequest req=new MockHttpServletRequest("GET","/");req.setServerName("novadramasshort.com");
        req.setRemoteAddr("8.8.8.8");req.addHeader("CF-Connecting-IP","223.5.5.5");req.addHeader("X-Forwarded-For","223.5.5.5");req.addHeader("CF-IPCountry","CN");
        MockHttpServletResponse res=new MockHttpServletResponse();filter.doFilter(req,res,(r,s)->s.getWriter().write("passed"));assertEquals("passed",res.getContentAsString());
        req=new MockHttpServletRequest("GET","/");req.setServerName("novadramasshort.com");req.setRemoteAddr("223.5.5.5");req.addHeader("CF-IPCountry","US");
        res=new MockHttpServletResponse();filter.doFilter(req,res,(r,s)->s.getWriter().write("passed"));assertEquals(403,res.getStatus());
    }
    @Test void invalidOrAbsentDatabaseCannotSilentlyEnableBadRules() throws Exception {
        Path file=dir.resolve("invalid.txt");Files.write(file,Arrays.asList("0.0.0.0/0","::/0"),StandardCharsets.US_ASCII);
        assertThrows(java.io.IOException.class,()->new MainlandFrontendAccessFilter(file.toString()));
        assertThrows(java.io.IOException.class,()->new MainlandFrontendAccessFilter(dir.resolve("missing").toString()));
        filter=new MainlandFrontendAccessFilter("");assertEquals("passed",request("novadramasshort.com","/","223.5.5.5").getContentAsString());
    }
}
