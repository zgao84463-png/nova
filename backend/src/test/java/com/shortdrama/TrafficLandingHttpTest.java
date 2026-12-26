package com.shortdrama;

import com.shortdrama.service.TrafficService;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import static org.junit.jupiter.api.Assertions.*;

/** 使用真实 Tomcat 验证投流地址及旧版花括号链接，避免 MockMvc 绕过 HTTP 请求解析。 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "app.serve-frontend=true", "spring.web.resources.static-locations=file:../frontend/dist/",
    "app.job-recovery-enabled=false", "app.google-client-id=", "app.google-client-secret=",
    "app.traffic.queue-enabled=false", "app.traffic.delivery-enabled=false"})
class TrafficLandingHttpTest {
    @LocalServerPort int port;
    @Autowired TrafficService traffic;

    @Test void landingAddressCanBeOpenedAndAdvertisingMacrosRemainSeparate() throws Exception {
        Map<String,Object> link = new HashMap<>();
        link.put("traffic_id", "t-test"); link.put("drama_id", 25); link.put("episode", 1);
        for (String platform : Arrays.asList("facebook", "google")) {
            link.put("platform", platform);
            String address = traffic.landing(link);
            assertFalse(address.contains("{"));
            assertTrue(new URI(address).getRawQuery().contains("traffic_id=t-test&drama=25&episode=1"));
            assertFalse(traffic.macros(platform).isEmpty());
        }
        assertTrue(traffic.macros("facebook").contains("campaign_id={{campaign.id}}"));
    }

    @Test void legacyLinkWithRawBracesReachesTheFrontend() throws Exception {
        try (Socket socket = new Socket("127.0.0.1", port)) {
            socket.setSoTimeout(10000);
            String request = "GET /?traffic_id=t-test&drama=25&episode=1&campaign_id={{campaign.id}}&ad_name={{ad.name}} HTTP/1.1\r\n"
                + "Host: localhost:" + port + "\r\nConnection: close\r\n\r\n";
            socket.getOutputStream().write(request.getBytes(StandardCharsets.US_ASCII));
            BufferedReader reader = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
            assertEquals("HTTP/1.1 200 ", reader.readLine());
            StringBuilder response = new StringBuilder();
            String line; while ((line = reader.readLine()) != null) response.append(line);
            assertTrue(response.toString().contains("<div id=\"app\">"));
        }
    }
}
