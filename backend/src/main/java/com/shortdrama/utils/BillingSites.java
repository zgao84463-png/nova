package com.shortdrama.utils;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import javax.servlet.http.HttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Plan scope comes from a configured request host, never from a public query parameter. */
public final class BillingSites {
    public static final String PRIMARY="novadramasshort.com";
    public static final String GLOWS="glowsshort.com";
    // 仅 GLOWS 可建立新游客结账。两站旧游客的已购权益继续按原身份校验。
    public static boolean guestCheckoutEnabled() { return GLOWS.equals(current()); }
    public static boolean guestEntitlementsEnabled() { String site=current(); return PRIMARY.equals(site) || GLOWS.equals(site); }
    private BillingSites() {}
    private static String canonical(String host) {
        String value=host.toLowerCase(Locale.ROOT);
        return value.startsWith("www.")?value.substring(4):value;
    }
    public static List<String> keys() {
        Set<String> values=new LinkedHashSet<>();values.add(PRIMARY);
        for(String origin:FrontendOrigins.include(Collections.emptyList())) {
            String host=canonical(URI.create(origin).getHost());
            if(host.contains(".")&&!host.equals("127.0.0.1"))values.add(host);
        }
        return new ArrayList<>(values);
    }
    public static String require(String site) {
        if(site==null||!keys().contains(site))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"未配置的网站");
        return site;
    }
    public static String current() {
        if(com.shortdrama.config.SiteWorkspaceContext.enabled())return com.shortdrama.config.SiteWorkspaceContext.current();
        Object attributes=RequestContextHolder.getRequestAttributes();
        if(!(attributes instanceof ServletRequestAttributes))return PRIMARY;
        HttpServletRequest request=((ServletRequestAttributes)attributes).getRequest();
        String host=canonical(request.getServerName());
        if(Arrays.asList("localhost","127.0.0.1","0:0:0:0:0:0:0:1").contains(host))return PRIMARY;
        return require(host);
    }
    public static String productId(String site,String key) {
        require(site);
        if(key==null||!key.matches("[a-z0-9-]{3,40}"))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"套餐编号无效");
        if(PRIMARY.equals(site))return key;
        try {
            byte[] digest=MessageDigest.getInstance("SHA-256").digest((site+"/"+key).getBytes(StandardCharsets.UTF_8));
            StringBuilder value=new StringBuilder("site-");
            for(int i=0;i<16;i++)value.append(String.format("%02x",digest[i]&255));
            return value.toString();
        }catch(java.security.NoSuchAlgorithmException e){throw new IllegalStateException(e);}
    }
}
