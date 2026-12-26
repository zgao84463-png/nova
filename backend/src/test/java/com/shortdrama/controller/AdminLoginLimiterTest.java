package com.shortdrama.controller;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.junit.jupiter.api.Assertions.*;
class AdminLoginLimiterTest {
 @Test void limitsAndRecovers(){
    AdminLoginLimiter l=new AdminLoginLimiter();
    long t=System.nanoTime();
    for(int i=0;i<10;i++){
        assertTrue(l.acquire("a",t)); l.release("a",false);t+=400_000_000L;
    }
    assertFalse(l.acquire("a",t));
    assertTrue(l.acquire("b",t));l.release("b",true);
    assertTrue(l.acquire("a",t+3_000_000_000L));
 }
 @Test void capsSimultaneousChecksAndRotatingSources(){
    AdminLoginLimiter l=new AdminLoginLimiter();long t=System.nanoTime();
    assertTrue(l.acquire("a",t));assertTrue(l.acquire("b",t));assertFalse(l.acquire("c",t));
    l.release("a",false);l.release("b",false);
    for(int i=0;i<4;i++){assertTrue(l.acquire(""+i,t));l.release(""+i,false);}
    assertFalse(l.acquire("new",t));
    assertTrue(l.acquire("new",t+400_000_000L));
 }
 @Test void proxyHeaderOnlyFromLoopback(){
    MockHttpServletRequest r=new MockHttpServletRequest();r.addHeader("X-Real-IP","192.0.2.3");
    r.setRemoteAddr("192.0.2.4");assertEquals("192.0.2.4",AdminLoginLimiter.source(r));
    r.setRemoteAddr("127.0.0.1");assertEquals("192.0.2.3",AdminLoginLimiter.source(r));
 }
}
