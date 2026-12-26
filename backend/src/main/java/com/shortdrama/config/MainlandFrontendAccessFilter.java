package com.shortdrama.config;

import java.io.IOException;
import java.math.BigInteger;
import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import javax.servlet.*;
import javax.servlet.http.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** 服务器前台入口地域限制。仅使用容器校验可信代理后提供的 remoteAddr，不信任请求自报的地域或转发头。 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 15)
public class MainlandFrontendAccessFilter extends OncePerRequestFilter {
    private static final Set<String> HOSTS = new HashSet<>(Arrays.asList("novadramasshort.com", "www.novadramasshort.com"));
    private static final Set<String> PAGES = new HashSet<>(Arrays.asList("/", "/index.html", "/discover", "/ranking", "/favorites"));
    private final Path networkFile;
    private volatile BigInteger[][] ipv4 = new BigInteger[0][], ipv6 = new BigInteger[0][];
    private volatile long checkedAt, modifiedAt;

    public MainlandFrontendAccessFilter(@Value("${APP_FRONTEND_CN_NETWORK_FILE:}") String file) throws IOException {
        networkFile = file.trim().isEmpty() ? null : Paths.get(file);
        if (networkFile != null) load();
    }

    @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (networkFile != null && com.shortdrama.utils.FrontendOrigins.includeHost(HOSTS.contains(request.getServerName().toLowerCase(Locale.ROOT)), request.getServerName())
                && PAGES.contains(request.getRequestURI())) {
            refresh();
            if (blocked(request.getRemoteAddr())) {
                response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                response.setHeader("Cache-Control", "private, no-store");
                response.setHeader("X-Nova-Access-Policy", "mainland-storefront");
                response.setContentType("text/plain;charset=UTF-8");
                response.getWriter().write("This service is not available in your region.");
                return;
            }
        }
        chain.doFilter(request, response);
    }

    private void refresh() {
        long now = System.currentTimeMillis();
        if (now - checkedAt < 60000) return;
        synchronized (this) {
            if (now - checkedAt < 60000) return;
            checkedAt = now;
            try { if (Files.getLastModifiedTime(networkFile).toMillis() != modifiedAt) load(); }
            catch (IOException | IllegalArgumentException e) {
                // Retain the last validated set if a scheduled download fails or is invalid.
                logger.warn("Country network refresh failed; retaining the previous validated list.");
            }
        }
    }

    private synchronized void load() throws IOException {
        List<BigInteger[]> v4 = new ArrayList<>(), v6 = new ArrayList<>();
        for (String raw : Files.readAllLines(networkFile, StandardCharsets.US_ASCII)) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            String[] parts = line.split("/", -1);
            if (parts.length != 2) throw new IOException("Invalid country CIDR data");
            byte[] address = literal(parts[0]);
            if (address == null) throw new IOException("Invalid country network address");
            int bits = address.length * 8, prefix;
            try { prefix = Integer.parseInt(parts[1]); } catch (NumberFormatException e) { throw new IOException("Invalid country prefix"); }
            // A country cannot legitimately own the entire address space.
            if (prefix < 1 || prefix > bits) throw new IOException("Unsafe country prefix");
            BigInteger value = new BigInteger(1, address), start = value.shiftRight(bits - prefix).shiftLeft(bits - prefix);
            BigInteger end = start.add(BigInteger.ONE.shiftLeft(bits - prefix)).subtract(BigInteger.ONE);
            (address.length == 4 ? v4 : v6).add(new BigInteger[]{start, end});
        }
        if (v4.isEmpty() || v6.isEmpty()) throw new IOException("Both country address families are required");
        BigInteger[][] next4 = merge(v4), next6 = merge(v6);
        ipv4 = next4; ipv6 = next6;
        modifiedAt = Files.getLastModifiedTime(networkFile).toMillis(); checkedAt = System.currentTimeMillis();
    }

    private static BigInteger[][] merge(List<BigInteger[]> rows) {
        rows.sort((a, b) -> a[0].compareTo(b[0]));
        List<BigInteger[]> merged = new ArrayList<>();
        for (BigInteger[] row : rows) {
            if (merged.isEmpty() || merged.get(merged.size() - 1)[1].add(BigInteger.ONE).compareTo(row[0]) < 0) merged.add(row);
            else {
                BigInteger[] last = merged.get(merged.size() - 1);
                if (row[1].compareTo(last[1]) > 0) last[1] = row[1];
            }
        }
        return merged.toArray(new BigInteger[merged.size()][]);
    }

    private boolean blocked(String remote) {
        byte[] address = literal(remote);
        if (address == null) return false;
        BigInteger value = new BigInteger(1, address);
        BigInteger[][] rows = address.length == 4 ? ipv4 : ipv6;
        int lo = 0, hi = rows.length - 1;
        while (lo <= hi) {
            int mid = (lo + hi) >>> 1;
            if (value.compareTo(rows[mid][0]) < 0) hi = mid - 1;
            else if (value.compareTo(rows[mid][1]) > 0) lo = mid + 1;
            else return true;
        }
        return false;
    }

    private static byte[] literal(String value) {
        if (value == null || !value.matches("[0-9a-fA-F:.]+")) return null;
        try {
            if (value.indexOf(':') < 0) {
                String[] octets = value.split("\\.", -1);
                if (octets.length != 4) return null;
                byte[] bytes = new byte[4];
                for (int i = 0; i < 4; i++) {
                    if (!octets[i].matches("0|[1-9][0-9]{0,2}")) return null;
                    int n = Integer.parseInt(octets[i]); if (n > 255) return null;
                    bytes[i] = (byte)n;
                }
                return bytes;
            }
            return InetAddress.getByName(value).getAddress(); // Hex/colon literals only; never performs hostname resolution.
        } catch (Exception e) { return null; }
    }
}
