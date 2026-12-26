package com.shortdrama.config;

import com.shortdrama.service.SystemLogService;
import com.shortdrama.service.impl.DemoAdminServiceImpl;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import java.util.concurrent.*;
import javax.sql.DataSource;
import javax.servlet.http.*;
import org.junit.jupiter.api.*;
import org.springframework.mock.web.*;
import org.springframework.web.context.request.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class DemoAdminRoutingTest {
    DemoAdminProperties properties=new DemoAdminProperties();
    @AfterEach void clear(){DemoDataSourceContext.clear();RequestContextHolder.resetRequestAttributes();SystemLogService.MUTED.remove();}
    @Test void demoRewritesAllPathsIncludingContextAndRoutesWrappedSecurityRequests()throws Exception{
        DemoAdminFilter filter=new DemoAdminFilter(properties);
        MockHttpServletRequest request=new MockHttpServletRequest("GET","/site/api/adminadmin/marketing/roi-summary");
        request.setContextPath("/site");request.setServletPath("/api/adminadmin/marketing/roi-summary");request.setQueryString("from=2026-11-01");
        filter.doFilter(request,new MockHttpServletResponse(),(req,res)->{
            HttpServletRequest rewritten=(HttpServletRequest)req;
            assertEquals("/site/api/admin/marketing/roi-summary",rewritten.getRequestURI());
            assertEquals("/api/admin/marketing/roi-summary",rewritten.getServletPath());assertEquals("/site",rewritten.getContextPath());
            assertEquals("http://localhost/site/api/admin/marketing/roi-summary",rewritten.getRequestURL().toString());assertEquals("from=2026-11-01",rewritten.getQueryString());
            RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(new HttpServletRequestWrapper(rewritten)));
            assertTrue(DemoDataSourceContext.isDemo());assertTrue(SystemLogService.MUTED.get());
        });assertFalse(DemoDataSourceContext.isDemo());assertFalse(SystemLogService.MUTED.get());
    }
    @Test void productionAuthWebhookAndPrefixLookalikesNeverRouteToDemo()throws Exception{
        for(String path:Arrays.asList("/api/admin/marketing/roi-summary","/api/auth/csrf","/api/billing/stripe/webhook","/api/adminadministrator/marketing/roi-summary")){
            MockHttpServletRequest request=new MockHttpServletRequest("GET",path);
            DemoDataSourceContext.enter(request);RequestContextHolder.setRequestAttributes(new ServletRequestAttributes(request));
            new DemoAdminFilter(properties).doFilter(request,new MockHttpServletResponse(),(req,res)->{assertFalse(DemoDataSourceContext.isDemo());assertEquals(path,((HttpServletRequest)req).getRequestURI());});
        }
    }
    @Test void exceptionClearsRoutingAndWorkerNeverInheritsDemo()throws Exception{
        MockHttpServletRequest request=new MockHttpServletRequest("GET","/api/adminadmin/orders");
        ExecutorService worker=Executors.newSingleThreadExecutor();
        try{
            assertThrows(IllegalStateException.class,()->new DemoAdminFilter(properties).doFilter(request,new MockHttpServletResponse(),(req,res)->{
                assertTrue(DemoDataSourceContext.isDemo());
                try{assertFalse(worker.submit(DemoDataSourceContext::isDemo).get());}catch(Exception e){throw new AssertionError(e);}
                throw new IllegalStateException("test");
            }));assertFalse(DemoDataSourceContext.isDemo());
            DemoDataSourceContext.enter(request);RequestContextHolder.resetRequestAttributes();assertFalse(DemoDataSourceContext.isDemo());
        }finally{worker.shutdownNow();}
    }
    @Test void disabledAndSideEffectEndpointsNeverReachController()throws Exception{
        for(String path:Arrays.asList("/api/adminadmin/billing/subscriptions/sub_any/cancel","/api/adminadmin/billing/products","/api/adminadmin/jobs/1/retry","/api/adminadmin/storage/objects")){
            MockHttpServletResponse response=new MockHttpServletResponse();new DemoAdminFilter(properties).doFilter(new MockHttpServletRequest("POST",path),response,(req,res)->fail("must not execute"));assertEquals(403,response.getStatus());
        }
        properties.setEnabled(false);MockHttpServletResponse response=new MockHttpServletResponse();new DemoAdminFilter(properties).doFilter(new MockHttpServletRequest("GET","/api/adminadmin/orders"),response,(req,res)->fail());assertEquals(404,response.getStatus());
    }
    @Test void demoCsrfKeepsProductionRoutingButNeverQueuesAnAccessLog()throws Exception{
        MockHttpServletRequest request=new MockHttpServletRequest("GET","/api/auth/csrf");request.addHeader("X-Nova-Demo-Admin","1");
        new DemoAdminFilter(properties).doFilter(request,new MockHttpServletResponse(),(req,res)->{assertFalse(DemoDataSourceContext.isDemo());assertTrue(SystemLogService.MUTED.get());assertEquals("/api/auth/csrf",((HttpServletRequest)req).getRequestURI());});
        assertFalse(SystemLogService.MUTED.get());
    }
    @Test void routingUsesTwoDistinctPhysicalPools()throws Exception{
        DataSource production=mock(DataSource.class),demo=mock(DataSource.class);DemoRoutingDataSource routing=new DemoRoutingDataSource();Map<Object,Object> targets=new HashMap<>();targets.put("production",production);targets.put("demo",demo);routing.setTargetDataSources(targets);routing.setDefaultTargetDataSource(production);routing.afterPropertiesSet();
        routing.getConnection();verify(production).getConnection();verifyNoInteractions(demo);
        new DemoAdminFilter(properties).doFilter(new MockHttpServletRequest("GET","/api/adminadmin/orders"),new MockHttpServletResponse(),(req,res)->{try{routing.getConnection();}catch(java.sql.SQLException e){throw new AssertionError(e);}});
        verify(demo).getConnection();routing.getConnection();verify(production,times(2)).getConnection();
    }
    @Test void sameSchemaAndInjectionFailBeforeObtainingAnySourceConnection(){
        properties.setSourceSchema("T450");properties.setSchema("t450");DataSource source=mock(DataSource.class);
        DemoAdminServiceImpl service=new DemoAdminServiceImpl(source,properties,new ObjectMapper());
        assertThrows(IllegalArgumentException.class,service::refresh);verifyNoInteractions(source);
        properties.setSchema("demo`; DROP DATABASE t450");assertThrows(IllegalArgumentException.class,service::refresh);verifyNoInteractions(source);
    }
}
