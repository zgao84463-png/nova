package com.shortdrama.utils;

import java.time.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import com.shortdrama.service.*;
import com.shortdrama.service.AdminSearchService.*;
import static com.shortdrama.service.AdminSearchService.*;

/** AdminSearchService 使用的无状态校验与值转换，不参与 Spring 注入。 */
public final class AdminSearchFilters {
    private AdminSearchFilters() {}
    public static String text(Map<String,String> values,String key){return AdminCatalogValidation.text(values.getOrDefault(key,""),255,"筛选条件",false);}
    public static String choice(Map<String,String> values,String key,String... allowed){String s=text(values,key);if(!s.isEmpty()&&!Arrays.asList(allowed).contains(s))bad("筛选值无效："+key);return s;}
    public static int integer(Map<String,String> values,String key,int fallback){try{String s=text(values,key);return s.isEmpty()?fallback:Integer.parseInt(s);}catch(NumberFormatException e){bad("数字筛选无效："+key);return 0;}}
    public static String pattern(String s){return "%"+s.replace("!","!!").replace("%","!%").replace("_","!_")+"%";}
    public static LocalDate date(Map<String,String> values,String key){String s=text(values,key);try{return s.isEmpty()?null:LocalDate.parse(s);}catch(DateTimeException e){bad("日期无效："+key);return null;}}
    public static void bad(String message){throw new ResponseStatusException(HttpStatus.BAD_REQUEST,message);}
    public static Map<String,Object> result(Object rows,long total,int page,int size,String sizeKey){Map<String,Object> out=new LinkedHashMap<>();out.put("items",rows);out.put("total",total);out.put("page",page);out.put(sizeKey,size);return out;}
}
