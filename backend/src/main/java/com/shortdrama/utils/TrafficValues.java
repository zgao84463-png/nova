package com.shortdrama.utils;

import java.time.*;
import java.util.*;
import javax.servlet.http.*;
import org.springframework.web.context.request.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import com.shortdrama.service.*;
import com.shortdrama.service.TrafficService.*;
import static com.shortdrama.service.TrafficService.*;

/** TrafficService 使用的无状态校验与值转换，不参与 Spring 注入。 */
public final class TrafficValues {
    private TrafficValues() {}
    public static LocalDateTime now() { return LocalDateTime.now(ZoneOffset.UTC); }
    public static String uuid() { return UUID.randomUUID().toString().replace("-",""); }
    public static void bad(String message) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST,message); }
    public static String text(Object v,int max) { String s=Objects.toString(v,"").trim();if(s.length()>max) bad("字段过长");return s; }
    public static String required(Object v,int max) { String s=text(v,max);if(s.isEmpty()) bad("必填字段不能为空");return s; }
    public static long number(Object v) { try{return Long.parseLong(Objects.toString(v,"0"));}catch(Exception e){bad("编号无效");return 0;} }
    public static boolean flag(Object v) { return Boolean.TRUE.equals(v)||"true".equals(v)||"1".equals(Objects.toString(v)); }
    public static String platform(Object v) { String p=text(v,20);if(!Arrays.asList("facebook","tiktok","google").contains(p)) bad("广告平台无效");return p; }
}
