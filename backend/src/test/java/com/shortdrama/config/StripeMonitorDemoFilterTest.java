package com.shortdrama.config;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import static org.junit.jupiter.api.Assertions.*;

class StripeMonitorDemoFilterTest {
    @Test void demoStripeReadsAreRejectedBeforeSessionAndDataSourceRouting() throws Exception {
        DemoAdminProperties config = new DemoAdminProperties();
        config.setEnabled(true);
        DemoAdminFilter filter = new DemoAdminFilter(config);
        for (String path : new String[]{"site", "account", "future"}) {
            MockHttpServletRequest request = new MockHttpServletRequest("GET","/api/adminadmin/stripe-monitor/"+path);
            MockHttpServletResponse response = new MockHttpServletResponse();
            filter.doFilter(request, response, (req,res) -> fail("unexpected downstream access"));
            assertEquals(403,response.getStatus());
            assertTrue(response.getHeader("Cache-Control").contains("no-store"));
            assertNull(request.getSession(false));
        }
    }
}
