package com.shortdrama;

import com.shortdrama.config.SiteWorkspaceContext;
import com.shortdrama.config.TrafficCountrySchemaInitializer;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TrafficCountrySchemaTest {
    @Test void migratesEachSiteOnceAndRestoresTheCallingScope() {
        String sites=System.getProperty("APP_SITE_DATABASES"),origins=System.getProperty("APP_FRONTEND_ORIGINS");
        try {
            System.setProperty("APP_FRONTEND_ORIGINS","https://glowsshort.com");
            System.setProperty("APP_SITE_DATABASES","{\"glowsshort.com\":\"test_country_glows\"}");
            JdbcTemplate jdbc=mock(JdbcTemplate.class);Set<String> upgraded=new HashSet<>();
            when(jdbc.queryForObject(anyString(),eq(Integer.class))).thenAnswer(call->upgraded.contains(SiteWorkspaceContext.current())?1:0);
            doAnswer(call->{upgraded.add(SiteWorkspaceContext.current());return null;}).when(jdbc).execute(anyString());
            try(SiteWorkspaceContext.Scope scope=SiteWorkspaceContext.use("glowsshort.com")){
                new TrafficCountrySchemaInitializer(jdbc).run();new TrafficCountrySchemaInitializer(jdbc).run();
                assertEquals("glowsshort.com",SiteWorkspaceContext.current());
            }
            assertEquals(new HashSet<>(Arrays.asList("novadramasshort.com","glowsshort.com")),upgraded);
            verify(jdbc,times(2)).execute(anyString());
        } finally {
            if(sites==null)System.clearProperty("APP_SITE_DATABASES");else System.setProperty("APP_SITE_DATABASES",sites);
            if(origins==null)System.clearProperty("APP_FRONTEND_ORIGINS");else System.setProperty("APP_FRONTEND_ORIGINS",origins);
        }
    }
}
