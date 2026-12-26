package com.shortdrama.config;

import com.shortdrama.service.BotTrafficService;
import com.shortdrama.utils.MetaBotTraffic;
import com.shortdrama.utils.MetaNetworks;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import javax.servlet.*;
import javax.servlet.http.*;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Meta 机器人流量入口：meta-externalagent 与假冒 Meta 爬虫返回 403；真 Meta 爬虫放行但打上不统计标记；
 * FB/Instagram 内置浏览器与普通浏览器不受影响。网段表默认取 JAR 内置快照，
 * 若服务器存在 APP_META_CRAWLER_NETWORK_FILE（默认 /opt/shortdrama/meta-crawler/meta-crawler-networks.txt）则优先使用，
 * 60 秒内按修改时间重新载入，无效更新保留上一份有效数据。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 14)
public class MetaCrawlerFilter extends OncePerRequestFilter {
    public static final String DEFAULT_FILE = "/opt/shortdrama/meta-crawler/meta-crawler-networks.txt";
    static final String BUNDLED = "meta-crawler-networks.txt";
    private final Path networkFile;
    private volatile MetaNetworks networks = MetaNetworks.EMPTY;
    private volatile long checkedAt, modifiedAt = Long.MIN_VALUE;
    private final ObjectProvider<BotTrafficService> recorder;

    /** 仅判定、不记录（单元测试用）。 */
    public MetaCrawlerFilter(String file) { this(file, null); }

    @Autowired
    public MetaCrawlerFilter(@Value("${APP_META_CRAWLER_NETWORK_FILE:" + DEFAULT_FILE + "}") String file, ObjectProvider<BotTrafficService> recorder) {
        this.recorder = recorder;
        networkFile = file == null || file.trim().isEmpty() ? null : Paths.get(file.trim());
        try (InputStream in = MetaCrawlerFilter.class.getClassLoader().getResourceAsStream(BUNDLED)) {
            if (in != null) networks = MetaNetworks.parse(Arrays.asList(new String(readAll(in), StandardCharsets.US_ASCII).split("\r?\n")));
        } catch (IOException e) {
            logger.warn("Bundled Meta network list is invalid; Meta crawlers are not blocked until a valid list loads.");
        }
        refresh(true);
    }

    @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String ua = request.getHeader("User-Agent");
        MetaBotTraffic.Kind kind = MetaBotTraffic.classify(ua, request.getRemoteAddr(), currentNetworks(ua));
        request.setAttribute(MetaBotTraffic.ATTRIBUTE, kind);
        if (MetaBotTraffic.blocked(kind)) {
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            response.setHeader("Cache-Control", "private, no-store");
            response.setHeader("X-Nova-Access-Policy", "meta-bot");
            response.setContentType("text/plain;charset=UTF-8");
            record(kind, request, HttpServletResponse.SC_FORBIDDEN);
            response.getWriter().write("Forbidden");
            return;
        }
        if (!MetaBotTraffic.excludedFromMeasurement(kind)) { chain.doFilter(request, response); return; }
        try { chain.doFilter(request, response); }
        finally { record(kind, request, response.getStatus()); }
    }

    /** 记录只入内存队列；任何异常都吞掉，绝不影响响应。 */
    private void record(MetaBotTraffic.Kind kind, HttpServletRequest request, int status) {
        if (recorder == null) return;
        try {
            BotTrafficService service = recorder.getIfAvailable();
            if (service != null) service.record(kind, request, status);
        } catch (RuntimeException e) {
            // ignore: logging must never change the response
        }
    }

    /** 只有自称 Meta 爬虫时才需要网段表，普通请求不触碰文件系统。 */
    private MetaNetworks currentNetworks(String ua) {
        if (ua != null && !ua.isEmpty()) refresh(false);
        return networks;
    }

    public MetaNetworks networks() { return networks; }

    private void refresh(boolean force) {
        if (networkFile == null) return;
        long now = System.currentTimeMillis();
        if (!force && now - checkedAt < 60000) return;
        synchronized (this) {
            if (!force && now - checkedAt < 60000) return;
            checkedAt = now;
            try {
                if (!Files.isRegularFile(networkFile)) return;
                long modified = Files.getLastModifiedTime(networkFile).toMillis();
                if (modified == modifiedAt) return;
                networks = MetaNetworks.parse(Files.readAllLines(networkFile, StandardCharsets.US_ASCII));
                modifiedAt = modified;
            } catch (IOException | RuntimeException e) {
                logger.warn("Meta network refresh failed; retaining the previous validated list.");
            }
        }
    }

    private static byte[] readAll(InputStream in) throws IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
        return out.toByteArray();
    }
}
