package com.shortdrama;

import com.shortdrama.config.MetaCrawlerFilter;
import com.shortdrama.utils.MetaBotTraffic;
import com.shortdrama.utils.MetaBotTraffic.Kind;
import com.shortdrama.utils.MetaNetworks;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.*;
import static org.junit.jupiter.api.Assertions.*;

/** UA + 来源 IP 分类：真人内置浏览器、真 Meta 爬虫、假冒爬虫、meta-externalagent、普通浏览器。 */
class MetaBotTrafficTest {
    static final String FB_HIT = "facebookexternalhit/1.1 (+http://www.facebook.com/externalhit_uatext.php)";
    static final String FB_HIT_ALT = "facebookexternalhit/1.1;line/2.1";
    static final String FB_CATALOG = "facebookcatalog/1.0";
    static final String FB_FETCHER = "meta-externalfetcher/1.1 (+https://developers.facebook.com/docs/sharing/webmasters/crawler)";
    static final String FB_AGENT = "meta-externalagent/1.1 (+https://developers.facebook.com/docs/sharing/webmasters/crawler)";
    static final String CHROME = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36";
    static final String CHROME_ANDROID = "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";
    static final String SAFARI_IOS = "Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.1 Mobile/15E148 Safari/604.1";
    static final List<String> IN_APP = Arrays.asList(
        "Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148 [FBAN/FBIOS;FBAV/489.0.0.53.105;FBBV/672345678;FBDV/iPhone16,2;FBMD/iPhone;FBSN/iOS;FBSV/18.1;FBSS/3;FBID/phone;FBLC/en_US;FBOP/5;FBRV/0]",
        "Mozilla/5.0 (Linux; Android 14; SM-S918B Build/UP1A.231005.007; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/131.0.6778.39 Mobile Safari/537.36 [FB_IAB/FB4A;FBAV/489.0.0.66.81;]",
        "Mozilla/5.0 (Linux; Android 14; Pixel 8 Build/AP2A.240905.003; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/131.0.6778.39 Mobile Safari/537.36 Instagram 356.0.0.41.101 Android (34/14; 420dpi; 1080x2400; Google/google; Pixel 8; shiba; shiba; en_US; 657012345)",
        "Mozilla/5.0 (iPhone; CPU iPhone OS 18_1 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148 Instagram 356.0.0.28.90 (iPhone16,2; iOS 18_1; en_US; en; scale=3.00; 1290x2796; 654321987)",
        "Mozilla/5.0 (iPhone; CPU iPhone OS 17_6 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Mobile/15E148 [FBAN/MessengerLiteForiOS;FBAV/480.0.0.40.109;FBBV/650000000;FBDV/iPhone14,5]");

    static MetaNetworks bundled;
    @TempDir Path dir;

    @BeforeAll static void load() throws IOException {
        try (InputStream in = MetaBotTrafficTest.class.getClassLoader().getResourceAsStream("meta-crawler-networks.txt")) {
            assertNotNull(in, "Bundled Meta network list missing");
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();byte[] b=new byte[4096];for(int n;(n=in.read(b))>0;)out.write(b,0,n);
            bundled = MetaNetworks.parse(Arrays.asList(new String(out.toByteArray(), StandardCharsets.US_ASCII).split("\r?\n")));
        }
    }

    @Test void inAppBrowsersAreAlwaysHumanEvenFromMetaNetworks() {
        for (String ua : IN_APP) for (String ip : Arrays.asList("8.8.8.8", "69.171.230.5", "2a03:2880:f000::1", "203.0.113.9")) {
            Kind k = MetaBotTraffic.classify(ua, ip, bundled);
            assertEquals(Kind.IN_APP_BROWSER, k, ua);
            assertFalse(MetaBotTraffic.blocked(k)); assertFalse(MetaBotTraffic.excludedFromMeasurement(k));
        }
        // 内置浏览器标识优先于任何爬虫关键字，宁可放过也不误伤真人。
        assertEquals(Kind.IN_APP_BROWSER, MetaBotTraffic.classify(FB_HIT + " [FBAN/FBIOS;FBAV/1]", "8.8.8.8", bundled));
        assertFalse(MetaBotTraffic.crawlerUserAgent(IN_APP.get(0)));
    }

    @Test void realMetaCrawlersFromMetaNetworksAreServedButNotMeasured() {
        String[][] cases = {{FB_HIT, "69.171.230.5"}, {FB_HIT_ALT, "31.13.115.1"}, {FB_HIT, "173.252.87.20"}, {FB_CATALOG, "173.252.83.1"},
            {FB_FETCHER, "57.141.0.10"}, {FB_HIT, "2a03:2880:f000::1"}, {FB_HIT, "::ffff:66.220.149.25"}, {"facebookexternalhit/1.1", "157.240.1.1"}};
        for (String[] c : cases) {
            Kind k = MetaBotTraffic.classify(c[0], c[1], bundled);
            assertEquals(Kind.CRAWLER_VERIFIED, k, c[0] + " " + c[1]);
            assertFalse(MetaBotTraffic.blocked(k)); assertTrue(MetaBotTraffic.excludedFromMeasurement(k));
        }
    }

    @Test void spoofedCrawlersOutsideMetaNetworksAreBlocked() {
        for (String ua : Arrays.asList(FB_HIT, FB_HIT_ALT, FB_CATALOG, FB_FETCHER, "Mozilla/5.0 (compatible; FacebookBot/1.0)", "FACEBOOKEXTERNALHIT/1.1"))
            for (String ip : Arrays.asList("8.8.8.8", "1.2.3.4", "2001:db8::1", "157.241.0.1", "127.0.0.1", "", "not-an-ip")) {
                Kind k = MetaBotTraffic.classify(ua, ip, bundled);
                assertEquals(Kind.CRAWLER_FAKE, k, ua + " " + ip); assertTrue(MetaBotTraffic.blocked(k));
            }
    }

    @Test void metaExternalAgentIsBlockedEvenFromMetaNetworks() {
        for (String ip : Arrays.asList("57.141.0.5", "69.171.230.5", "8.8.8.8")) {
            Kind k = MetaBotTraffic.classify(FB_AGENT, ip, bundled);
            assertEquals(Kind.AI_AGENT, k); assertTrue(MetaBotTraffic.blocked(k));
        }
        assertTrue(MetaBotTraffic.crawlerUserAgent(FB_AGENT));
    }

    @Test void ordinaryBrowsersAreUntouchedAnywhere() {
        for (String ua : Arrays.asList(CHROME, CHROME_ANDROID, SAFARI_IOS, "", null, "curl/8.5.0", "Stripe/1.0 (+https://stripe.com/docs/webhooks)", "Googlebot/2.1"))
            for (String ip : Arrays.asList("8.8.8.8", "69.171.230.5", "2a03:2880::1", "127.0.0.1")) {
                Kind k = MetaBotTraffic.classify(ua, ip, bundled);
                assertEquals(Kind.NORMAL, k, ua); assertFalse(MetaBotTraffic.blocked(k)); assertFalse(MetaBotTraffic.excludedFromMeasurement(k));
            }
        assertFalse(MetaBotTraffic.crawlerUserAgent(CHROME));
    }

    @Test void missingNetworkListNeverBlocksButStillExcludesCrawlers() {
        for (MetaNetworks none : Arrays.asList(null, MetaNetworks.EMPTY)) {
            Kind k = MetaBotTraffic.classify(FB_HIT, "8.8.8.8", none);
            assertEquals(Kind.CRAWLER_UNVERIFIED, k); assertFalse(MetaBotTraffic.blocked(k)); assertTrue(MetaBotTraffic.excludedFromMeasurement(k));
            assertEquals(Kind.AI_AGENT, MetaBotTraffic.classify(FB_AGENT, "8.8.8.8", none));
        }
    }

    @Test void bundledListCoversKnownMetaRangesOnly() throws Exception {
        assertTrue(bundled.ipv4Count() >= 10 && bundled.ipv6Count() >= 2);
        for (String ip : Arrays.asList("31.13.64.1", "157.240.229.35", "69.171.224.1", "173.252.64.1", "2a03:2880:f12f::1", "2401:db00::1")) assertTrue(bundled.contains(ip), ip);
        for (String ip : Arrays.asList("8.8.8.8", "1.1.1.1", "104.16.0.1", "223.5.5.5", "2606:4700::1", "::1")) assertFalse(bundled.contains(ip), ip);
        assertThrows(IOException.class, () -> MetaNetworks.parse(Arrays.asList("0.0.0.0/1")));
        assertThrows(IOException.class, () -> MetaNetworks.parse(Arrays.asList("10.0.0.0/4")));
        assertThrows(IOException.class, () -> MetaNetworks.parse(Arrays.asList("example.com/24")));
        assertThrows(IOException.class, () -> MetaNetworks.parse(Arrays.asList("# only comments", "2a03:2880::/32")));
    }

    MockHttpServletResponse run(MetaCrawlerFilter filter, String ua, String ip, String... headers) throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest("GET", "/");
        req.setServerName("novadramasshort.com"); req.setRemoteAddr(ip); if (ua != null) req.addHeader("User-Agent", ua);
        for (int i = 0; i < headers.length; i += 2) req.addHeader(headers[i], headers[i + 1]);
        MockHttpServletResponse res = new MockHttpServletResponse();
        filter.doFilter(req, res, (r, s) -> s.getWriter().write("passed:" + r.getAttribute(MetaBotTraffic.ATTRIBUTE)));
        return res;
    }

    @Test void filterBlocksOnlyAgentsAndSpoofsAndCannotBeFooledByForwardedHeaders() throws Exception {
        MetaCrawlerFilter filter = new MetaCrawlerFilter(dir.resolve("absent.txt").toString());
        MockHttpServletResponse r = run(filter, FB_HIT, "8.8.8.8");
        assertEquals(403, r.getStatus()); assertEquals("private, no-store", r.getHeader("Cache-Control")); assertEquals("meta-bot", r.getHeader("X-Nova-Access-Policy"));
        assertEquals(403, run(filter, FB_AGENT, "57.141.0.5").getStatus());
        assertEquals("passed:CRAWLER_VERIFIED", run(filter, FB_HIT, "69.171.230.5").getContentAsString());
        assertEquals("passed:IN_APP_BROWSER", run(filter, IN_APP.get(0), "8.8.8.8").getContentAsString());
        assertEquals("passed:NORMAL", run(filter, CHROME, "8.8.8.8").getContentAsString());
        assertEquals("passed:NORMAL", run(filter, null, "8.8.8.8").getContentAsString());
        // 只信任容器 remoteAddr（生产 Tomcat 已按可信 Cloudflare 代理转换），请求自报的头不能把假爬虫变真。
        assertEquals(403, run(filter, FB_HIT, "8.8.8.8", "CF-Connecting-IP", "69.171.230.5", "X-Forwarded-For", "69.171.230.5", "X-Real-IP", "69.171.230.5").getStatus());
    }

    @Test void serverFileOverridesBundledListAndBadUpdatesAreIgnored() throws Exception {
        Path file = dir.resolve("meta.txt");
        Files.write(file, Arrays.asList("# test", "198.51.100.0/24", "2001:db8:1::/48"), StandardCharsets.US_ASCII);
        MetaCrawlerFilter filter = new MetaCrawlerFilter(file.toString());
        assertEquals("passed:CRAWLER_VERIFIED", run(filter, FB_HIT, "198.51.100.7").getContentAsString());
        assertEquals(403, run(filter, FB_HIT, "69.171.230.5").getStatus());
        Files.write(file, Arrays.asList("garbage"), StandardCharsets.US_ASCII);
        MetaCrawlerFilter again = new MetaCrawlerFilter(file.toString());
        // 服务器文件无效时退回 JAR 内置快照。
        assertEquals("passed:CRAWLER_VERIFIED", run(again, FB_HIT, "69.171.230.5").getContentAsString());
    }

    @Test void requestWithoutFilterFallsBackToUserAgent() {
        MockHttpServletRequest req = new MockHttpServletRequest(); req.addHeader("User-Agent", FB_HIT);
        assertTrue(MetaBotTraffic.excluded(req));
        req = new MockHttpServletRequest(); req.addHeader("User-Agent", IN_APP.get(1)); assertFalse(MetaBotTraffic.excluded(req));
        assertFalse(MetaBotTraffic.excluded(null));
    }
}
