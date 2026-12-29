package com.shortdrama.utils;

import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public final class MarketingMetricAccess {
    public static final String DENIED="该指标为管理员后台专属数据，您无查看权限";
    private MarketingMetricAccess() {}
    /** 只检查指标选择，不把账户 ID/日期等用户输入误判为指标。 */
    public static void check(Map<String,String> query) {
        for(Map.Entry<String,String> item:query.entrySet()) {
            String key=normalized(item.getKey()), value=normalized(item.getValue());
            if(sensitive(key)||((key.contains("metric")||key.contains("field")||key.contains("sort")||key.contains("indicator")||key.equals("type")||key.equals("columns"))&&sensitive(value)))
                throw new ResponseStatusException(HttpStatus.FORBIDDEN,DENIED);
        }
    }
    private static String normalized(String s){return s==null?"":s.toLowerCase(Locale.ROOT).replaceAll("[_\\-\\s]","");}
    private static boolean sensitive(String s){
        return s.contains("lifetimerevenueminor")||s.contains("checkedlifetimeminor")||s.contains("paybackforecast")
            ||s.contains("totalrechargeminor")||s.contains("monthrechargeminor")||s.contains("总充值")||s.contains("totalroi")||s.contains("lifetimeroi")||s.contains("ltvroi")||s.contains("retainedcustomer")||s.contains("retentioncustomer")||s.contains("持续扣款")||s.contains("总充roi")||s.contains("renewal")||s.contains("续订")||s.contains("续费");
    }
}
