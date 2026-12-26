package com.shortdrama.utils;

import java.time.*;
import java.util.*;

/** Fixed UTC-7 reporting calendar. Stored instants and payment schedules remain UTC. */
public final class AdminTime {
    public static final ZoneOffset OFFSET=ZoneOffset.ofHours(-7);
    public static final String ZONE="Etc/GMT+7";
    private AdminTime() {}
    public static LocalDate today(){return LocalDate.now(OFFSET);}
    public static LocalDateTime utcStart(LocalDate day){return day.atStartOfDay().plusHours(7);}
    public static long epochStart(LocalDate day){return day.atStartOfDay(OFFSET).toEpochSecond();}
    public static String sqlDay(String utcColumn){return "DATE(DATE_SUB("+utcColumn+",INTERVAL 7 HOUR))";}
    /** DATETIME columns written as UTC must not inherit the JDBC or host timezone on output. */
    public static Object isoUtc(Object value){
        if(value==null)return null;
        if(value instanceof java.sql.Timestamp)return ((java.sql.Timestamp)value).toLocalDateTime().toInstant(ZoneOffset.UTC).toString();
        if(value instanceof LocalDateTime)return ((LocalDateTime)value).toInstant(ZoneOffset.UTC).toString();
        return value;
    }
    public static List<Map<String,Object>> utcRows(List<Map<String,Object>> rows,String... fields){
        for(Map<String,Object> row:rows)for(String field:fields)if(row.get(field)!=null)row.put(field,isoUtc(row.get(field)));
        return rows;
    }
}
