package com.shortdrama.service.impl;

import com.shortdrama.utils.AdminTime;
import com.shortdrama.service.*;

import java.time.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** 支付订单的独立只读查询。金额按支付日期聚合，成功率按创建日期的同批订单计算。 */
@Service("adminOrderService")
public class AdminOrderServiceImpl implements AdminOrderService {
    private final JdbcTemplate jdbc;
    public AdminOrderServiceImpl(JdbcTemplate jdbc) { this.jdbc=jdbc; }
    private static final String JOINS=" FROM nova_payment_order o LEFT JOIN nova_user u ON u.subject=o.subject"+RegistrationSql.JOIN+ManualAttributionServiceImpl.ORDER_JOINS;
    private static final String STATUS="CASE WHEN o.status='PENDING' AND o.expires_at<=UTC_TIMESTAMP(3) THEN 'EXPIRED' ELSE o.status END";
    private static final String NON_AUTOMATIC_RENEWAL=SubmittedCardPayment.activePurchase("o");
    private static final String RENEW=RevenueAccess.renewalOrder("o");
    private static final String PURCHASE_TYPE="CASE WHEN "+RENEW+" THEN 'RENEWAL' WHEN o.kind='TIME' OR o.checkout_type='SUBSCRIPTION' THEN 'SUBSCRIPTION' ELSE 'COINS' END";
    private static void bad(String message) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST,message); }
    private static class Filter {
        final Map<String,String> values; final LocalDate from,to,registeredFrom,registeredTo; final ZoneId zone;
        final String currency,mode,status,dateField; final int page,size,offset;
        final RevenueAccess revenue;
        Filter(Map<String,String> input,RevenueAccess revenue) {
            this.revenue=revenue;
            values=new HashMap<>(input);
            for(String value:values.values())if(value==null||value.length()>320)bad("筛选条件过长");
            if(!revenue.allowsRenewals() && Arrays.asList("RENEWAL","AUTOMATIC").contains(get("purchaseType")))
                throw new ResponseStatusException(HttpStatus.FORBIDDEN,"需要管理员登录");
            String tz=get("timezone");if(tz.isEmpty())tz=AdminTime.ZONE;
            if(!Arrays.asList(AdminTime.ZONE,"-07:00","UTC-07:00","Asia/Shanghai","UTC").contains(tz))bad("统计时区无效");
            zone=ZoneId.of(tz);offset=zone.getRules().getOffset(Instant.now()).getTotalSeconds()/60;
            LocalDate today=LocalDate.now(zone);
            from=parse(get("from"),today);to=parse(get("to"),today);
            if(to.isBefore(from)||to.toEpochDay()-from.toEpochDay()>365)bad("查询日期范围为 1–366 天");
            registeredFrom=parse(get("registeredFrom"),null);registeredTo=parse(get("registeredTo"),null);
            if(registeredFrom!=null&&registeredTo!=null&&registeredTo.isBefore(registeredFrom))bad("注册日期范围无效");
            currency=get("currency").isEmpty()?"USD":get("currency").toUpperCase(Locale.ROOT);
            if(!currency.matches("[A-Z]{3}"))bad("请选择单一币种");
            mode=get("mode").isEmpty()?"all":get("mode");check(mode,"all","live","mock");
            status=get("status");check(status,"","PAID","UNPAID","PENDING","EXPIRED","CANCELLED");
            check(get("kind"),"","COINS","TIME");check(get("platform"),"","facebook","google","tiktok","manual","organic");
            dateField=get("dateField").isEmpty()?"created":get("dateField");check(dateField,"created","paid");
            page=integer(get("page"),1);size=integer(get("size"),20);Pagination.validate(page,size);
        }
        String get(String key){return values.getOrDefault(key,"").trim();}
        LocalDateTime utc(LocalDate date){return LocalDateTime.ofInstant(date.atStartOfDay(zone).toInstant(),ZoneOffset.UTC);}
        private static LocalDate parse(String value,LocalDate fallback){if(value.isEmpty())return fallback;try{return LocalDate.parse(value);}catch(DateTimeException e){bad("日期格式无效");return null;}}
        private static int integer(String value,int fallback){try{return value.isEmpty()?fallback:Integer.parseInt(value);}catch(NumberFormatException e){bad("分页参数无效");return fallback;}}
        private static void check(String value,String... allowed){if(!Arrays.asList(allowed).contains(value))bad("筛选选项无效");}
    }
    private static class Query {
        String sql=" WHERE o.currency=?";final List<Object> args=new ArrayList<>();
        Query(String currency){args.add(currency);}
        void add(String sql,Object... values){this.sql+=sql;Collections.addAll(args,values);}
    }
    private Query base(Filter f){
        Query q=new Query(f.currency);
        if(!f.revenue.allowsRenewals())q.add(" AND "+f.revenue.orderCondition("o"));
        if(!f.mode.equals("all"))q.add(f.mode.equals("mock")?" AND o.mode IN ('mock','stripe_test')":" AND o.mode NOT IN ('mock','stripe_test')");
        String[][] exact={{"kind","o.kind"},{"productId","o.product_id"},{"operator","l.operator_name"}};
        for(String[] field:exact)if(!f.get(field[0]).isEmpty())q.add(" AND "+field[1]+"=?",f.get(field[0]));
        String[][] partial={{"orderId","o.id"},{"subject","o.subject"},{"email","u.email"}};
        for(String[] field:partial)if(!f.get(field[0]).isEmpty())q.add(" AND LOCATE(?,"+field[1]+")>0",f.get(field[0]));
        if(!f.get("q").isEmpty())q.add(" AND (LOCATE(?,o.id)>0 OR LOCATE(?,o.subject)>0 OR LOCATE(?,u.email)>0)",f.get("q"),f.get("q"),f.get("q"));
        if(f.get("platform").equals("organic"))q.add(" AND a.order_id IS NULL AND ma.subject IS NULL");
        else if(!f.get("platform").isEmpty())q.add(" AND l.platform=?",f.get("platform"));
        if(f.registeredFrom!=null)q.add(" AND "+RegistrationSql.UTC+">=?",f.utc(f.registeredFrom));
        if(f.registeredTo!=null)q.add(" AND "+RegistrationSql.UTC+"<?",f.utc(f.registeredTo.plusDays(1)));
        return q;
    }
    private void range(Query q,String column,Filter f,LocalDate from,LocalDate to){q.add(" AND "+column+">=? AND "+column+"<?",f.utc(from),f.utc(to.plusDays(1)));}
    private String day(String column,Filter f){return "DATE(DATE_ADD("+column+",INTERVAL "+f.offset+" MINUTE))";}
    private String registrationDay(Filter f){return day(RegistrationSql.UTC,f);}
    private String firstDay(Filter f){return day("o.created_at",f)+"="+registrationDay(f);}
    // These are server-built expressions, with all user values bound as parameters.
    private String joinsFor(String columns,Query q){
        String refs=columns+" "+q.sql;
        boolean registration=refs.contains("gr.guest_at");
        String joins=" FROM nova_payment_order o";
        if(registration||refs.contains("u."))joins+=" LEFT JOIN nova_user u ON u.subject=o.subject";
        if(registration)joins+=RegistrationSql.JOIN;
        if(refs.contains("l.")||refs.contains("a.")||refs.contains("v."))
            joins+=ManualAttributionServiceImpl.ORDER_JOINS;
        return joins;
    }
    private Map<String,Object> aggregate(String select,Query q){return jdbc.queryForMap("SELECT "+select+joinsFor(select,q)+q.sql,q.args.toArray());}
    private String sum(String condition,String value,String alias){return "COALESCE(SUM(CASE WHEN "+condition+" THEN "+value+" ELSE 0 END),0) AS "+alias;}

    @Override
    @Transactional(readOnly=true)
    public Map<String,Object> orders(Map<String,String> input,RevenueAccess revenue){
        Filter f=new Filter(input,revenue);Query q=base(f);String time=f.dateField.equals("paid")?"o.paid_at":"o.created_at";
        range(q,time,f,f.from,f.to);
        if(f.status.equals("UNPAID"))q.add(" AND o.status<>'PAID'");
        else if(!f.status.isEmpty())q.add(" AND ("+STATUS+")=?",f.status);
        String purchaseType=f.get("purchaseType");
        if("ACTIVE".equals(purchaseType)) {
            q.add(" AND "+NON_AUTOMATIC_RENEWAL+" AND "+SubmittedCardPayment.SETTLED);
        } else if("AUTOMATIC".equals(purchaseType)) {
            q.add(" AND "+SubmittedCardPayment.autoRenewal("o"));
        } else if(!purchaseType.isEmpty()) {
            if(!Arrays.asList("SUBSCRIPTION","RENEWAL").contains(purchaseType))bad("订单类型无效");
            q.add(" AND ("+PURCHASE_TYPE+")=?",purchaseType);
        }
        String registrationTiming = f.get("registrationTiming");
        if ("FIRST_DAY".equals(registrationTiming)) {
            q.add(" AND " + firstDay(f));
        } else if ("AFTER_FIRST_DAY".equals(registrationTiming)) {
            q.add(" AND " + day("o.created_at", f) + ">" + registrationDay(f));
        } else if (!registrationTiming.isEmpty()) {
            bad("下单与注册日期筛选无效");
        }
        long total=jdbc.queryForObject("SELECT COUNT(*)"+joinsFor("",q)+q.sql,Long.class,q.args.toArray());
        int page=Pagination.current(f.page,f.size,total);q.args.add(f.size);q.args.add((page-1)*f.size);
        List<Map<String,Object>> items=jdbc.queryForList("SELECT o.id,o.subject,o.title,o.product_id,o.kind,o.price_minor,o.currency,o.coins,o.bonus_coins,o.duration_hours,o.mode,"+STATUS+" AS status,o.provider_ref,o.created_at,o.expires_at,o.paid_at,u.email,u.display_name,"+RegistrationSql.UTC+" AS registered_at,l.name AS link_name,l.operator_name,l.platform,ma.subject IS NOT NULL AS manual_attribution,"+PURCHASE_TYPE+" AS purchase_type"+
            (revenue.allowsRenewals()?","+SubmittedCardPayment.autoRenewal("o")+" AS auto_renewal":"")+
            JOINS+q.sql+" ORDER BY "+time+" DESC,o.id DESC LIMIT ? OFFSET ?",q.args.toArray());
        AdminTime.utcRows(items,"created_at","expires_at","paid_at","registered_at");
        Map<String,Object> result=new LinkedHashMap<>();result.put("items",items);result.put("total",total);result.put("page",page);result.put("size",f.size);return result;
    }
    @Override
    @Transactional(readOnly=true)
    public Map<String,Object> report(Map<String,String> input,RevenueAccess revenue){
        Filter f=new Filter(input,revenue);Map<String,Object> result=new LinkedHashMap<>();
        Query created=base(f);range(created,"o.created_at",f,f.from,f.to);
        Query counted=base(f);range(counted,"o.created_at",f,f.from,f.to);
        counted.add(" AND "+SubmittedCardPayment.statisticalOrder(!revenue.allowsRenewals()));
        Map<String,Object> summary=aggregate("COUNT(*) AS totalOrders,"+sum("o.status='PAID'","1","cohortPaidOrders")+","+sum(firstDay(f),"1","firstDayOrders"),counted);
        created.add(" AND ("+SubmittedCardPayment.submittedOrder(!revenue.allowsRenewals())+")");
        Map<String,Object> initial=aggregate("COUNT(*) AS attempts,"+sum("o.status='PAID'","1","paid"),created);
        summary.put("cardSubmittedOrders",initial.get("attempts"));
        summary.put("cardSubmittedPaidOrders",initial.get("paid"));
        if(revenue.allowsRenewals()) {
            Map<String,Object> renewal=cardRenewalRates(f);
            summary.put("cardRenewalAttempts",renewal.get("attempts"));
            summary.put("cardRenewalPaid",renewal.get("paid"));
        }
        Query paid=base(f);paid.add(" AND o.status='PAID'");range(paid,"o.paid_at",f,f.from,f.to);
        String active=NON_AUTOMATIC_RENEWAL+" AND "+SubmittedCardPayment.SETTLED;
        summary.putAll(aggregate("COUNT(*) AS paidOrders,COUNT(DISTINCT o.subject) AS paidUsers,COALESCE(SUM(o.price_minor),0) AS revenueMinor,"+
            sum(active,"o.price_minor","dailyRechargeRevenueMinor")+","+sum(active,"1","dailyRechargeOrders")+","+
            "COUNT(DISTINCT CASE WHEN "+active+" THEN o.subject END) AS dailyRechargeUsers,"+
            sum("o.mode IN ('mock','stripe_test')","o.price_minor","mockRevenueMinor")+","+sum("o.mode NOT IN ('mock','stripe_test')","o.price_minor","liveRevenueMinor")+","+
            sum("o.kind='COINS' AND "+NON_AUTOMATIC_RENEWAL+" AND "+SubmittedCardPayment.SETTLED,"o.price_minor","coinsRevenueMinor")+","+sum("o.kind='TIME'","o.price_minor","subscriptionRevenueMinor")+","+
            (revenue.allowsRenewals()?sum(RENEW,"1","renewalOrders")+","+sum(RENEW,"o.price_minor","renewalRevenueMinor")+",":"")+
            "COUNT(DISTINCT CASE WHEN "+firstDay(f)+" THEN o.subject END) AS firstDayPaidUsers,"+
            sum(firstDay(f),"1","firstDayPaidOrders")+","+sum(firstDay(f),"o.price_minor","firstDayRevenueMinor"),paid));
        result.put("summary",summary);
        List<Map<String,Object>> trend=jdbc.queryForList("SELECT "+day("o.paid_at",f)+" AS day,COUNT(*) AS paidOrders,SUM(o.price_minor) AS revenueMinor"+joinsFor("",paid)+paid.sql+" GROUP BY "+day("o.paid_at",f)+" ORDER BY day",paid.args.toArray());result.put("trend",trend);
        LocalDate today=LocalDate.now(f.zone);List<Map<String,Object>> comparisons=new ArrayList<>();
        Map<String,Object> registrations = jdbc.queryForMap(
            "SELECT COUNT(registered_at) AS users," +
            sum("registered_at>=? AND registered_at<?","1","today") + "," +
            sum("registered_at>=? AND registered_at<?","1","yesterday") +
            " FROM (SELECT " + RegistrationSql.UTC + " AS registered_at" + RegistrationSql.USERS + ") registrations",
            f.utc(today),f.utc(today.plusDays(1)),f.utc(today.minusDays(1)),f.utc(today));
        for(LocalDate date:Arrays.asList(today,today.minusDays(1))){
            Query q=base(f);q.add(" AND o.status='PAID'");range(q,"o.paid_at",f,date,date);
            Map<String,Object> row=aggregate("COUNT(*) AS paidOrders,COALESCE(SUM(o.price_minor),0) AS revenueMinor",q);row.put("day",date.toString());row.put("newUsers",registrations.get(date.equals(today)?"today":"yesterday"));comparisons.add(row);
        }
        result.put("comparison",comparisons);
        // 累计概览只按币种/模式统计全站，避免把自然流量或历史已删除账户的订单漏掉。
        Map<String,String> siteInput=new HashMap<>();siteInput.put("currency",f.currency);siteInput.put("mode",f.mode);Query all=base(new Filter(siteInput,revenue));all.add(" AND o.status='PAID'");
        Map<String,Object> lifetime=aggregate("COUNT(*) AS paidOrders,COALESCE(SUM(o.price_minor),0) AS revenueMinor",all);
        lifetime.put("users",registrations.get("users"));result.put("lifetime",lifetime);
        result.put("timezone",f.zone.toString());result.put("currency",f.currency);result.put("from",f.from.toString());result.put("to",f.to.toString());result.put("generatedAt",Instant.now().toString());return result;
    }
    private Map<String,Object> cardRenewalRates(Filter filter) {
        String invoices="SELECT MIN(attempted_at) AS first_attempt,MAX(paid_order_id) AS paid_order_id," +
                " MAX(original_order_id) AS original_order_id FROM (" + SubmittedCardPayment.RENEWAL_FACTS +
                ") facts GROUP BY attempt_id";
        String joins=JOINS.replace(" FROM nova_payment_order o",
                " FROM ("+invoices+") cycle JOIN nova_payment_order o ON o.id=COALESCE(cycle.paid_order_id,cycle.original_order_id)");
        Query query=base(filter);
        range(query,"cycle.first_attempt",filter,filter.from,filter.to);
        List<Object> parameters=new ArrayList<>(Arrays.asList(filter.currency,filter.currency));
        parameters.addAll(query.args);
        return jdbc.queryForMap("SELECT COUNT(*) AS attempts,"+sum("cycle.paid_order_id IS NOT NULL","1","paid")
                +joins+query.sql,parameters.toArray());
    }
    @Override
    public Map<String,Object> options(RevenueAccess revenue){
        Map<String,Object> result=new LinkedHashMap<>();result.put("products",jdbc.queryForList("SELECT id,title,kind FROM nova_billing_product ORDER BY sort_order,id"));
        result.put("operators",jdbc.queryForList("SELECT DISTINCT operator_name AS name FROM nova_ad_link WHERE operator_name<>'' ORDER BY operator_name"));
        result.put("currencies",jdbc.queryForList("SELECT DISTINCT currency FROM nova_payment_order o WHERE "+revenue.orderCondition("o")+" UNION SELECT DISTINCT currency FROM nova_billing_product ORDER BY currency"));return result;
    }
}
