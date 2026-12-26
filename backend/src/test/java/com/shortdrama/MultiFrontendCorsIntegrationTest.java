package com.shortdrama;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
@SpringBootTest(properties={"app.google-client-id=","app.google-client-secret=","app.job-recovery-enabled=false"})
@AutoConfigureMockMvc @DirtiesContext
class MultiFrontendCorsIntegrationTest {
 static {System.setProperty("APP_FRONTEND_ORIGINS","https://glowsshort.com,https://novadramasshort.com");}
 @Autowired MockMvc mvc;
 @AfterAll static void clear(){System.clearProperty("APP_FRONTEND_ORIGINS");}
 @Test void securityActuallyUsesConfiguredFrontendOrigins()throws Exception{
  mvc.perform(get("/api/auth/csrf").header("Origin","https://glowsshort.com")).andExpect(status().isOk()).andExpect(header().string("Access-Control-Allow-Origin","https://glowsshort.com")).andExpect(header().string("Access-Control-Allow-Credentials","true"));
  mvc.perform(options("/api/auth/frontend-login").header("Origin","https://glowsshort.com").header("Access-Control-Request-Method","POST").header("Access-Control-Request-Headers","Content-Type,X-XSRF-TOKEN")).andExpect(status().isOk()).andExpect(header().string("Access-Control-Allow-Origin","https://glowsshort.com"));
  mvc.perform(get("/api/auth/csrf").header("Origin","https://evil.test")).andExpect(status().isForbidden()).andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
 }
}
