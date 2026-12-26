package com.shortdrama.utils;

import java.net.URI;
import java.util.*;
import javax.servlet.http.HttpServletRequest;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** Explicit frontend origins; never use an arbitrary Origin or forwarded header as a return URL. */
public final class FrontendOrigins {
    private FrontendOrigins() {}
    public static String setting(String name) {
        String value=System.getProperty(name);
        return value==null?Objects.toString(System.getenv(name),""):value;
    }
    public static String normalize(String value) {
        try {
            URI u=URI.create(value.trim());String scheme=u.getScheme(),host=u.getHost();int port=u.getPort();
            if(host==null||!("https".equals(scheme)||"http".equals(scheme))||u.getUserInfo()!=null||u.getQuery()!=null||u.getFragment()!=null||!(u.getPath().isEmpty()||"/".equals(u.getPath()))||port==0||port>65535)return "";
            return scheme+"://"+host.toLowerCase(Locale.ROOT)+(port<0||port==("https".equals(scheme)?443:80)?"":":"+port);
        }catch(RuntimeException e){return "";}
    }
    public static List<String> include(List<String> defaults) {
        Set<String> result=new LinkedHashSet<>();
        for(String item:defaults){String origin=normalize(item);if(!origin.isEmpty())result.add(origin);}
        for(String item:setting("APP_FRONTEND_ORIGINS").split(",")){String origin=normalize(item);if(!origin.isEmpty())result.add(origin);}
        return new ArrayList<>(result);
    }
    public static boolean allowed(String value,String fallback) {
        String origin=normalize(value);
        return !origin.isEmpty()&&include(Collections.singletonList(fallback)).contains(origin);
    }
    public static String[] includeArray(String[] defaults){return include(Arrays.asList(defaults)).toArray(new String[0]);}
    public static String requested(HttpServletRequest request) {
        int port=request.getServerPort();String scheme=request.getScheme();
        return normalize(scheme+"://"+request.getServerName()+(port==("https".equals(scheme)?443:80)?"":":"+port));
    }
    public static String current(String fallback) {
        Object attributes=RequestContextHolder.getRequestAttributes();
        if(attributes instanceof ServletRequestAttributes){String origin=requested(((ServletRequestAttributes)attributes).getRequest());if(allowed(origin,fallback))return origin;}
        return fallback.replaceAll("/$","");
    }
    public static boolean includeHost(boolean known,String host) {
        if(known)return true;
        for(String origin:include(Collections.emptyList()))if(URI.create(origin).getHost().equalsIgnoreCase(host))return true;
        return false;
    }
}
