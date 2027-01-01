package com.shortdrama.service;

import com.shortdrama.utils.AdminTime;
import java.time.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** TrafficAnalyticsService 业务契约。实现位于 service.impl，调用方依赖接口。 */
public interface TrafficAnalyticsService {
    Map<String, Object> report(Filter filter);
    Map<String, Object> groups(Filter filter);
    Map<String, Object> details(Filter filter);
    Map<String, Object> options(RevenueAccess revenue);

    default Map<String, Object> report(Map<String,String> values) { return report(new Filter(values)); }
    default Map<String, Object> groups(Map<String,String> values) { return groups(new Filter(values)); }
    default Map<String, Object> details(Map<String,String> values) { return details(new Filter(values)); }

    public static class Filter {
        public final Map<String,String> values;
        public final LocalDate from,to;
        public final int page,size;
        public final String currency,mode;
        public final boolean initialPaymentsOnly, operatorView;
        public Filter(Map<String,String> values) {
            this(values,RevenueAccess.ADMIN);
        }
        public Filter(Map<String,String> values, RevenueAccess revenue) {
            this(values,revenue,revenue.allowsRenewals() && "true".equals(values.getOrDefault("initialPaymentsOnly","").trim()));
        }
        public static Filter forOperator(Map<String,String> values, long owner) {
            Map<String,String> scoped=new HashMap<>(values);
            scoped.put("operatorId",String.valueOf(owner));
            return new Filter(scoped,RevenueAccess.ACTIVE_ONLY,true);
        }
        private Filter(Map<String,String> values, RevenueAccess revenue, boolean operatorView) {
            this.values=values;
            this.operatorView=operatorView;
            initialPaymentsOnly=operatorView || !revenue.allowsRenewals();
            LocalDate today=AdminTime.today();
            LocalDate start=null,end=null;
            try { start=LocalDate.parse(values.getOrDefault("from",today.minusDays(29).toString()));end=LocalDate.parse(values.getOrDefault("to",today.toString())); }
            catch(Exception e) { bad("日期格式无效"); }
            from=start;to=end;
            if(to.isBefore(from)||to.toEpochDay()-from.toEpochDay()>365)bad("日期范围最多 366 天");
            page=integer(values.getOrDefault("page","1"),1,100000);size=integer(values.getOrDefault("size","20"),1,100);
            currency=values.getOrDefault("currency","USD").toUpperCase(Locale.ROOT);mode=values.getOrDefault("mode","all");
            if(!currency.matches("[A-Z]{3}"))bad("请指定单一币种");
            if(!Arrays.asList("all","live","mock").contains(mode))bad("订单模式无效");
            if(!get("platform").isEmpty()&&!Arrays.asList("facebook","tiktok","google","manual").contains(get("platform")))bad("平台无效");
            for(String key:Arrays.asList("linkId","productId","dramaId","operatorId"))if(!get(key).isEmpty()&&!get(key).matches("[0-9]{1,18}"))bad("筛选编号无效");
            for(String value:values.values())if(value.length()>250)bad("筛选条件过长");
        }
        public String get(String key) { return values.getOrDefault(key,"").trim(); }
        private static int integer(String s,int min,int max) { try {int n=Integer.parseInt(s);if(n>=min&&n<=max)return n;}catch(Exception ignored){}bad("分页参数无效");return min; }
        private static void bad(String message){throw new ResponseStatusException(HttpStatus.BAD_REQUEST,message);}
    }
}
