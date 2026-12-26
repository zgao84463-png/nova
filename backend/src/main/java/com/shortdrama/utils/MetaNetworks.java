package com.shortdrama.utils;

import java.io.IOException;
import java.math.BigInteger;
import java.net.InetAddress;
import java.util.*;

/** Meta（AS32934）网段表：每行一个 CIDR，# 开头为注释。解析失败抛出异常，由调用方保留上一份有效数据。 */
public final class MetaNetworks {
    public static final MetaNetworks EMPTY = new MetaNetworks(new BigInteger[0][], new BigInteger[0][]);
    private final BigInteger[][] ipv4, ipv6;

    private MetaNetworks(BigInteger[][] ipv4, BigInteger[][] ipv6) { this.ipv4 = ipv4; this.ipv6 = ipv6; }

    public static MetaNetworks parse(List<String> lines) throws IOException {
        List<BigInteger[]> v4 = new ArrayList<>(), v6 = new ArrayList<>();
        for (String raw : lines) {
            String line = raw.trim();
            int hash = line.indexOf('#');
            if (hash >= 0) line = line.substring(0, hash).trim();
            if (line.isEmpty()) continue;
            String[] parts = line.split("/", -1);
            if (parts.length != 2) throw new IOException("Invalid Meta CIDR line");
            byte[] address = literal(parts[0]);
            if (address == null) throw new IOException("Invalid Meta network address");
            int bits = address.length * 8, prefix;
            try { prefix = Integer.parseInt(parts[1]); } catch (NumberFormatException e) { throw new IOException("Invalid Meta prefix"); }
            // 一个 AS 不可能合法拥有过大的地址块；防止坏数据把大量真人 IP 判为 Meta。
            if (prefix < (address.length == 4 ? 8 : 16) || prefix > bits) throw new IOException("Unsafe Meta prefix");
            BigInteger value = new BigInteger(1, address), start = value.shiftRight(bits - prefix).shiftLeft(bits - prefix);
            BigInteger end = start.add(BigInteger.ONE.shiftLeft(bits - prefix)).subtract(BigInteger.ONE);
            (address.length == 4 ? v4 : v6).add(new BigInteger[]{start, end});
        }
        if (v4.isEmpty()) throw new IOException("Meta IPv4 networks are required");
        return new MetaNetworks(merge(v4), merge(v6));
    }

    public boolean isEmpty() { return ipv4.length == 0 && ipv6.length == 0; }
    public int ipv4Count() { return ipv4.length; }
    public int ipv6Count() { return ipv6.length; }

    public boolean contains(String remote) {
        byte[] address = literal(remote);
        if (address == null) return false;
        if (address.length == 16 && mappedIpv4(address)) address = Arrays.copyOfRange(address, 12, 16);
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

    private static boolean mappedIpv4(byte[] a) {
        for (int i = 0; i < 10; i++) if (a[i] != 0) return false;
        return (a[10] & 255) == 255 && (a[11] & 255) == 255;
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

    static byte[] literal(String value) {
        if (value == null || value.isEmpty() || value.length() > 45 || !value.matches("[0-9a-fA-F:.]+")) return null;
        try {
            if (value.indexOf(':') < 0) {
                String[] octets = value.split("\\.", -1);
                if (octets.length != 4) return null;
                byte[] bytes = new byte[4];
                for (int i = 0; i < 4; i++) {
                    if (!octets[i].matches("0|[1-9][0-9]{0,2}")) return null;
                    int n = Integer.parseInt(octets[i]); if (n > 255) return null;
                    bytes[i] = (byte) n;
                }
                return bytes;
            }
            byte[] bytes = InetAddress.getByName(value).getAddress(); // 仅十六进制/冒号字面量，不做主机名解析。
            return bytes;
        } catch (Exception e) { return null; }
    }
}
