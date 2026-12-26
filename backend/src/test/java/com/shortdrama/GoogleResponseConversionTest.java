package com.shortdrama;

import com.shortdrama.config.GoogleOAuthConfig;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;
import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

/** 回归验证 Google 公钥与用户资料使用同一 HTTP 客户端时的 JSON 响应转换。 */
class GoogleResponseConversionTest {
    /** Nimbus 按字符串读取公钥 JSON，用户资料服务仍需将 JSON 读取为 Map。 */
    @Test void readsJwkAsStringAndUserInfoAsMap() {
        RestTemplate rest = new GoogleOAuthConfig().googleRestTemplate("");
        MockRestServiceServer server = MockRestServiceServer.bindTo(rest).build();
        String keys = "{\"keys\":[{\"kty\":\"RSA\",\"kid\":\"test-key\"}]}";
        server.expect(requestTo("https://www.googleapis.com/oauth2/v3/certs"))
            .andRespond(withSuccess(keys, MediaType.APPLICATION_JSON));
        server.expect(requestTo("https://openidconnect.googleapis.com/v1/userinfo"))
            .andRespond(withSuccess("{\"sub\":\"test-user\",\"name\":\"Test\"}", MediaType.APPLICATION_JSON));
        assertEquals(keys, rest.getForObject("https://www.googleapis.com/oauth2/v3/certs", String.class));
        Map<?, ?> user = rest.getForObject("https://openidconnect.googleapis.com/v1/userinfo", Map.class);
        assertEquals("test-user", user.get("sub"));
        server.verify();
    }
}
