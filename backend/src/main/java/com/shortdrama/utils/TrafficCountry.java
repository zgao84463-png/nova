package com.shortdrama.utils;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import javax.servlet.http.HttpServletRequest;

/** 归因触点的 IP 国家快照，仅用于报表展示，不参与支付、权限或地域限制。 */
public final class TrafficCountry {
    private static final Set<String> CODES = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(Locale.getISOCountries())));
    private TrafficCountry() {}

    public static String normalize(Object value) {
        String code = Objects.toString(value, "").trim().toUpperCase(Locale.ROOT);
        return CODES.contains(code) ? code : null;
    }

    /** 使用容器解析后的访问地址。Tomcat 会消耗已解析的代理头。 */
    public static String fromRequest(HttpServletRequest request) {
        return request == null ? null : fromAddress(request.getRemoteAddr());
    }

    static String fromAddress(String ip) {
        if (ip == null || ip.length() > 45 || !ip.matches("(?:[0-9]{1,3}\\.){3}[0-9]{1,3}|[0-9a-fA-F.:]*:[0-9a-fA-F.:]+")) return null;
        try {
            InetAddress address = ip.indexOf(':') >= 0 ? InetAddress.getByName(ip) : parseV4(ip);
            if (address == null) return null;
            if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                    || address.isSiteLocalAddress() || address.isMulticastAddress()) return null;
            byte[] key = address.getAddress();
            return lookup(key.length == 4 ? Ranges.IPV4 : Ranges.IPV6, key);
        } catch (UnknownHostException ex) {
            return null;
        }
    }

    private static InetAddress parseV4(String ip) throws UnknownHostException {
        byte[] bytes = new byte[4];
        String[] octets = ip.split("\\.");
        for (int i = 0; i < bytes.length; i++) {
            int value = Integer.parseInt(octets[i]);
            if (value > 255) return null;
            bytes[i] = (byte) value;
        }
        return InetAddress.getByAddress(bytes);
    }

    private static String lookup(byte[] table, byte[] ip) {
        int width = ip.length * 2 + 2;
        int low = 0, high = table.length / width - 1;
        while (low <= high) {
            int mid = (low + high) >>> 1;
            int start = mid * width;
            if (compare(ip, table, start) < 0) high = mid - 1;
            else if (compare(ip, table, start + ip.length) > 0) low = mid + 1;
            else return normalize(new String(table, start + ip.length * 2, 2, StandardCharsets.US_ASCII));
        }
        return null;
    }

    private static int compare(byte[] ip, byte[] table, int offset) {
        for (int i = 0; i < ip.length; i++) {
            int difference = (ip[i] & 255) - (table[offset + i] & 255);
            if (difference != 0) return difference;
        }
        return 0;
    }

    private static final class Ranges {
        private static final byte[] IPV4 = load("/geoip/country-v4.bin", 10);
        private static final byte[] IPV6 = load("/geoip/country-v6.bin", 34);

        private static byte[] load(String resource, int width) {
            try (InputStream input = TrafficCountry.class.getResourceAsStream(resource)) {
                if (input == null) throw new IOException("Missing " + resource);
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                byte[] buffer = new byte[64 * 1024];
                for (int read; (read = input.read(buffer)) != -1;) bytes.write(buffer, 0, read);
                if (bytes.size() == 0 || bytes.size() % width != 0) throw new IOException("Invalid " + resource);
                return bytes.toByteArray();
            } catch (IOException ex) {
                org.slf4j.LoggerFactory.getLogger(TrafficCountry.class).warn("Unable to load IP country data", ex);
                return new byte[0];
            }
        }
    }

    public static String displayName(Object value) {
        String code = normalize(value);
        return code == null ? "未知" : new Locale("", code).getDisplayCountry(Locale.SIMPLIFIED_CHINESE);
    }
}
