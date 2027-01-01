package com.shortdrama.service.impl;

import com.shortdrama.service.MarketingAnalyticsService;
import com.shortdrama.service.MarketingReportPages;
import com.shortdrama.service.MarketingScope;
import com.shortdrama.service.RevenueAccess;
import com.shortdrama.service.MarketingRollupService;
import com.shortdrama.service.MarketingRollupService.History;
import org.springframework.transaction.annotation.Isolation;
import com.shortdrama.service.Pagination;
import com.shortdrama.utils.*;
import java.math.*;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** 账户和剧集是两个账本。ROI 按订单的投流链接计算，获客批次按客户的首次归属跟踪。 */
@Service
public class MarketingAnalyticsServiceImpl implements MarketingAnalyticsService {
    static final String REAL="o.status='PAID' AND o.mode NOT IN ('mock','stripe_test') AND o.price_minor>0 AND o.paid_at IS NOT NULL";
    private static final String USER_DAY = AdminTime.sqlDay(RegistrationSql.UTC);
    private static final String CAPTURE_DAY = AdminTime.sqlDay(RegistrationSql.CAPTURE_UTC);
    // Re-date existing guest cohorts at read time. Preserve the original attribution and member snapshots.
    private static final String COHORT = "(SELECT mc.subject,mc.operator_id,mc.account_id,mc.drama_id," +
        "CASE WHEN gr.guest_at IS NOT NULL OR u.account_kind='GUEST' THEN " + USER_DAY +
        " ELSE mc.cohort_day END AS cohort_day FROM nova_marketing_cohort mc" +
        " LEFT JOIN nova_user u ON u.subject=mc.subject" + RegistrationSql.JOIN + ") c";
    // Keep the acquisition snapshot for historical analysis. A formal member who did not
    // previously activate as a guest is credited to the signup link on acquisition KPIs.
    private static final String MEMBER_CREDIT="gr.guest_at IS NULL AND u.account_kind IN ('EMAIL','GOOGLE') AND ma.subject IS NULL";
    private static final String CUSTOMERS="(SELECT mc.subject,"+
        "CASE WHEN sl.id IS NULL THEN mc.operator_id ELSE COALESCE(sl.operator_id,0) END operator_id,"+
        "CASE WHEN sl.id IS NULL THEN mc.account_id ELSE TRIM(sl.account) END account_id,"+
        "COALESCE(sl.drama_id,mc.drama_id) drama_id,"+
        "CASE WHEN gr.guest_at IS NOT NULL OR u.account_kind='GUEST' THEN "+USER_DAY+" ELSE mc.cohort_day END cohort_day"+
        " FROM nova_marketing_cohort mc LEFT JOIN nova_user u ON u.subject=mc.subject"+RegistrationSql.JOIN+
        " LEFT JOIN nova_ad_user au ON au.subject=u.subject LEFT JOIN nova_manual_attribution ma ON ma.subject=u.subject"+
        RegistrationSql.touchJoins("u","au")+
        " LEFT JOIN nova_ad_link sl ON sl.id=signup.link_id AND "+MEMBER_CREDIT+
        " WHERE NOT ("+MEMBER_CREDIT+") OR sl.id IS NOT NULL OR (au.subject IS NULL AND fc.subject IS NULL)) c";
    private static final String OPERATOR_NOTE="收入按下单时的投流链接归属，仅计真实主动付款。按 UTC−7 统计。";
    private static final String NOTE="当日充值按订单关联的投流链接及 UTC−7 到账日期统计，排除自动续订。总充 ROI 按注册日期汇总回款，游客按首次进入结账统计。365 天回报按原始订单创建日期跟踪。";
    private static final String REAL_TO_DATE=REAL+" AND o.paid_at<=UTC_TIMESTAMP(3)";
    private static final String ORDER_LINKS=ManualAttributionServiceImpl.ORDER_JOINS;
    private static final String ORDER_OWNER="COALESCE(l.operator_id,0)";
    private static final String ORDER_OWNERSHIP=" JOIN (SELECT o.id,"+ORDER_OWNER+
        " operator_id,l.traffic_id,COALESCE(TRIM(l.account),'') account_id,COALESCE(l.drama_id,0) drama_id"+
        " FROM nova_payment_order o"+ORDER_LINKS+") attribution ON attribution.id=o.id";
    // A cohort snapshot is valid for the precise visit it recorded, never for a different link.
    private static final String BATCH_OWNERSHIP=" JOIN (SELECT o.id,COALESCE(snapshot.operator_id,l.operator_id,0) operator_id,"+
        "COALESCE(snapshot.account_id,TRIM(l.account),'') account_id,COALESCE(snapshot.drama_id,l.drama_id,0) drama_id"+
        " FROM nova_payment_order o"+ORDER_LINKS+
        " LEFT JOIN nova_marketing_cohort snapshot ON snapshot.subject=o.subject AND snapshot.first_visit=a.visit_id"+
        " WHERE a.order_id IS NOT NULL OR ma.subject IS NOT NULL) attribution ON attribution.id=o.id";
    private final JdbcTemplate jdbc;
    private final MarketingReportPages pages;
    private final MarketingRollupService rollups;
    @org.springframework.beans.factory.annotation.Autowired
    public MarketingAnalyticsServiceImpl(JdbcTemplate jdbc,MarketingReportPages pages,MarketingRollupService rollups){
        this.jdbc=jdbc;this.pages=pages;this.rollups=rollups;
    }
    public MarketingAnalyticsServiceImpl(JdbcTemplate jdbc,MarketingReportPages pages){this(jdbc,pages,null);}
    public MarketingAnalyticsServiceImpl(JdbcTemplate jdbc){this(jdbc,new MarketingReportPages());}
    private static ResponseStatusException bad(String message){return new ResponseStatusException(HttpStatus.BAD_REQUEST,message);}
    private static long number(Object o){return o==null?0:((Number)o).longValue();}
    private static String str(Object o){return o==null?"":o.toString().trim();}
    private static Map<String,Object> map(Object... values){Map<String,Object> out=new LinkedHashMap<>();for(int i=0;i<values.length;i+=2)out.put(values[i].toString(),values[i+1]);return out;}
    private static long positive(String s){try{long n=Long.parseLong(s);if(n<=0)throw bad("编号必须为正整数");return n;}catch(NumberFormatException e){throw bad("编号必须为正整数");}}
    private static int dramaId(String s){long n=positive(s);if(n>Integer.MAX_VALUE)throw bad("剧集编号超出范围");return (int)n;}
    private static LocalDate day(String s){try{LocalDate d=LocalDate.parse(s);if(d.isBefore(LocalDate.of(2000,1,1))||d.isAfter(AdminTime.today()))throw bad("日期须在 2000 年至今天之间（UTC−7）");return d;}catch(java.time.format.DateTimeParseException e){throw bad("日期格式应为 YYYY-MM-DD");}}
    private static LocalDate reportDay(String s){try{LocalDate d=LocalDate.parse(s);if(d.isBefore(LocalDate.of(2000,1,1))||d.isAfter(AdminTime.today().withDayOfMonth(AdminTime.today().lengthOfMonth())))throw bad("报表日期不得超过本月月末");return d;}catch(java.time.format.DateTimeParseException e){throw bad("日期格式应为 YYYY-MM-DD");}}
    private static BigDecimal decimal(Object value,String label,BigDecimal max){try{BigDecimal d=new BigDecimal(str(value));if(d.signum()<0||d.compareTo(max)>0)throw bad(label+"超出允许范围");return d;}catch(NumberFormatException e){throw bad(label+"必须为非负数字");}}
    private static long money(Object value,String label){try{return decimal(value,label,new BigDecimal("100000000")).movePointRight(2).longValueExact();}catch(ArithmeticException e){throw bad(label+"最多保留两位小数");}}
    private static String currency(String s){if(!Arrays.asList("USD","EUR","GBP","CAD","AUD","SGD","HKD").contains(s))throw bad("请选择支持的两位小数币种");return s;}

    private static final class Filter {
        final LocalDate from,to;final Long owner;final String dimension,account,currency,exactResource;final Integer drama;final int page,size;
        final boolean acquisition,activeOnly,paidDay;
        final String activePurchase;
        Filter(Map<String,String> q,MarketingScope audience){
            Long scope=audience.operatorId;
            String basis=q.getOrDefault("batchBasis","ORDER");
            if(!Arrays.asList("ORDER","ACQUISITION","PAID").contains(basis))throw bad("无效的回收批次");
            activeOnly=!audience.revenue.allowsRenewals();
            activePurchase=audience.revenue.activePurchase("o");
            paidDay="PAID".equals(basis);
            acquisition=scope==null && "ACQUISITION".equals(basis);
            if(activeOnly)MarketingMetricAccess.check(q);
            to=reportDay(q.getOrDefault("to",AdminTime.today().withDayOfMonth(AdminTime.today().lengthOfMonth()).toString()));from=reportDay(q.getOrDefault("from",AdminTime.today().withDayOfMonth(1).toString()));
            if(to.isBefore(from)||ChronoUnit.DAYS.between(from,to)>365)throw bad("日期范围须为 1–366 天");
            owner=scope!=null?scope:str(q.get("operatorId")).isEmpty()?null:"0".equals(q.get("operatorId"))?0L:positive(q.get("operatorId"));
            dimension=q.getOrDefault("dimension","OPERATOR").toUpperCase(Locale.ROOT);
            if(!Arrays.asList("DRAMA","ACCOUNT","OPERATOR").contains(dimension))throw bad("未知统计维度");
            exactResource="1".equals(q.get("exactResource"))?q.getOrDefault("resourceId",""):null;
            if(exactResource!=null&&exactResource.length()>100)throw bad("资源编号过长");
            account=str(q.get("accountId"));if(account.length()>100)throw bad("广告账户 ID 过长");
            drama=str(q.get("dramaId")).isEmpty()?null:dramaId(q.get("dramaId"));
            if("ACCOUNT".equals(dimension)&&drama!=null)throw bad("账户消耗不按剧集拆分，请切换剧集维度");
            currency=currency(q.getOrDefault("currency","USD"));
            try{page=Math.max(1,Math.min(100000,Integer.parseInt(q.getOrDefault("page","1"))));size=Math.max(1,Math.min(100,Integer.parseInt(q.getOrDefault("size","20"))));}catch(NumberFormatException e){throw bad("分页参数无效");}
        }
        String where(String a,String date,boolean dates,List<Object> args){
            StringBuilder w=new StringBuilder(" WHERE 1=1");
            if(dates){w.append(" AND ").append(a).append('.').append(date).append(" BETWEEN ? AND ?");args.add(from);args.add(to);}
            if(owner!=null){w.append(" AND ").append(a).append(".operator_id=?");args.add(owner);}
            if(!account.isEmpty()){w.append(" AND ").append(a).append(".account_id=?");args.add(account);}
            if(drama!=null){w.append(" AND ").append(a).append(".drama_id=?");args.add(drama);}
            if(exactResource!=null){w.append(" AND ").append(resource(a)).append("=?");args.add(exactResource);}
            return w.toString();
        }
        String resource(String a){return "ACCOUNT".equals(dimension)?a+".account_id":"OPERATOR".equals(dimension)?"CAST("+a+".operator_id AS CHAR)":"CAST("+a+".drama_id AS CHAR)";}
        // 剧集明细保留独立对账。账户消耗不能按剧集分摊。
        boolean dramaView(){return "DRAMA".equals(dimension)||drama!=null;}
        String ledger(){return dramaView()?"DRAMA":"ACCOUNT";}
    }

    @Override public void initializeHistory(){
        // 只建立已注册用户的批次，未进入结账的游客没有注册日期。
        jdbc.update("INSERT IGNORE INTO nova_marketing_cohort(subject,operator_id,account_id,drama_id,cohort_day,first_visit,captured_at) SELECT u.subject,COALESCE(l.operator_id,0),TRIM(l.account),l.drama_id,"+CAPTURE_DAY+",v.id,UTC_TIMESTAMP(3) FROM nova_ad_user a JOIN nova_user u ON u.subject=a.subject JOIN nova_ad_visit v ON v.id=a.first_visit JOIN nova_ad_link l ON l.id=v.link_id WHERE "+CAPTURE_DAY+" IS NOT NULL");
        // 未登录游客的历史订单也有广告触点，取其最早订单触点，不用像素事件当回款来源。
        jdbc.update("INSERT IGNORE INTO nova_marketing_cohort(subject,operator_id,account_id,drama_id,cohort_day,first_visit,captured_at) SELECT u.subject,COALESCE(l.operator_id,0),TRIM(l.account),l.drama_id,"+CAPTURE_DAY+",v.id,UTC_TIMESTAMP(3) FROM nova_user u JOIN nova_payment_order o ON o.subject=u.subject JOIN nova_ad_order a ON a.order_id=o.id JOIN nova_ad_visit v ON v.id=a.visit_id JOIN nova_ad_link l ON l.id=v.link_id WHERE "+CAPTURE_DAY+" IS NOT NULL AND NOT EXISTS (SELECT 1 FROM nova_payment_order p JOIN nova_ad_order pa ON pa.order_id=p.id WHERE p.subject=o.subject AND (p.created_at<o.created_at OR (p.created_at=o.created_at AND p.id<o.id)))");
    }
    @Override public void captureUser(String subject){
        jdbc.update("INSERT IGNORE INTO nova_marketing_cohort(subject,operator_id,account_id,drama_id,cohort_day,first_visit,captured_at) SELECT u.subject,COALESCE(l.operator_id,0),TRIM(l.account),l.drama_id,"+CAPTURE_DAY+",v.id,UTC_TIMESTAMP(3) FROM nova_user u JOIN nova_ad_user a ON a.subject=u.subject JOIN nova_ad_visit v ON v.id=a.first_visit JOIN nova_ad_link l ON l.id=v.link_id WHERE "+CAPTURE_DAY+" IS NOT NULL AND u.subject=?",subject);
    }
    @Override public void captureVisit(String subject,String visitId){
        captureUser(subject);
        jdbc.update("INSERT IGNORE INTO nova_marketing_cohort(subject,operator_id,account_id,drama_id,cohort_day,first_visit,captured_at) SELECT u.subject,COALESCE(l.operator_id,0),TRIM(l.account),l.drama_id,"+CAPTURE_DAY+",v.id,UTC_TIMESTAMP(3) FROM nova_user u JOIN nova_ad_visit v ON v.id=? JOIN nova_ad_link l ON l.id=v.link_id WHERE "+CAPTURE_DAY+" IS NOT NULL AND u.subject=?",visitId,subject);
    }
    @Override @Transactional public void mergeSubject(String source,String target){
        jdbc.update("INSERT IGNORE INTO nova_marketing_cohort(subject,operator_id,account_id,drama_id,cohort_day,first_visit,captured_at) SELECT u.subject,c.operator_id,c.account_id,c.drama_id,"+CAPTURE_DAY+",c.first_visit,c.captured_at FROM nova_marketing_cohort c JOIN nova_user u ON u.subject=? WHERE "+CAPTURE_DAY+" IS NOT NULL AND c.subject=?",target,source);
        jdbc.update("DELETE FROM nova_marketing_cohort WHERE subject=?",source);
    }

    @Override public Map<String,Object> options(Long scope){
        String owner=scope==null?"":" WHERE operator_id="+scope;
        String links=scope==null?"":" WHERE operator_id="+scope;
        List<Map<String,Object>> accounts=jdbc.queryForList("SELECT DISTINCT account_id AS value,account_id AS label FROM (SELECT TRIM(account) account_id FROM nova_ad_link"+links+" UNION SELECT account_id FROM nova_marketing_spend"+owner+" UNION SELECT account_id FROM nova_marketing_cohort"+owner+") a WHERE account_id<>'' ORDER BY account_id");
        String ids="SELECT drama_id FROM nova_ad_link"+links+" UNION SELECT drama_id FROM nova_marketing_spend"+owner+" UNION SELECT drama_id FROM nova_marketing_cohort"+owner;
        List<Map<String,Object>> dramas=jdbc.queryForList("SELECT id AS value,CONCAT(title,' (#',id,')') AS label FROM nova_drama "+(scope==null?"":"WHERE id IN ("+ids+") ")+"ORDER BY id DESC");
        return map("accounts",accounts,"dramas",dramas,"operators",scope==null?jdbc.queryForList("SELECT id AS value,CONCAT(name,' · ',username) AS label,enabled FROM nova_ad_operator ORDER BY id DESC"):Collections.emptyList(),"defaultFrom",defaultFrom(scope),"defaultTo",AdminTime.today().withDayOfMonth(AdminTime.today().lengthOfMonth()).toString(),"currencies",Collections.singletonList("USD"),"today",AdminTime.today().toString(),"timeZone","UTC−7");
    }

    private String defaultFrom(Long scope){
        String first=jdbc.queryForObject("SELECT MIN(spend_day) FROM nova_marketing_spend WHERE currency='USD'"+(scope==null?"":" AND operator_id="+scope),String.class);
        String month=AdminTime.today().withDayOfMonth(1).toString();return first==null||first.compareTo(month)<0?month:first;
    }
    private History history(Filter f,Map<String,String> q) {
        // Explicit opt-in. Filtered resources, exports, demo data and manual refreshes are always live.
        if (rollups==null || !"daily".equals(q.get("history")) || !"OPERATOR".equals(f.dimension)
                || f.exactResource!=null || f.drama!=null || !f.account.isEmpty()) return null;
        return rollups.history(f.from,f.to,f.currency,f.owner,!f.activeOnly);
    }
    // Month, period and trend must not infer a zero spend from a missing ledger.
    static String recordedSpend(String owner,String date,String currency) {
        return "EXISTS(SELECT 1 FROM nova_marketing_spend ledger WHERE ledger.operator_id="+owner+
            " AND ledger.spend_day="+date+" AND ledger.currency="+currency+" AND ledger.dimension='ACCOUNT')";
    }

    private Map<String,Object> overview(Filter f, History history){
        LocalDate today=AdminTime.today(),first=today.withDayOfMonth(1);
        // Overview spans the selected owner and currency, independent of detail filters.
        List<Object> spendArgs=new ArrayList<>(Arrays.asList(first,today,today,f.currency));
        if(f.owner!=null)spendArgs.add(f.owner);
        Map<String,Object> spend=jdbc.queryForMap("SELECT COALESCE(SUM(amount_minor),0) totalSpendMinor,"+
            "COALESCE(SUM(CASE WHEN spend_day BETWEEN ? AND ? THEN amount_minor ELSE 0 END),0) monthSpendMinor,"+
            "COALESCE(SUM(CASE WHEN spend_day=? THEN amount_minor ELSE 0 END),0) pendingSpendMinor "+
            "FROM nova_marketing_spend WHERE dimension='ACCOUNT' AND currency=?"+(f.owner==null?"":" AND operator_id=?"),spendArgs.toArray());
        // A payer can span several dates. Keep the two amounts and both distinct counts
        // on the same visible set of paid orders, not a sum of daily customer counts.
        boolean cached=history!=null && history.cutoff.equals(today);
        String active=f.activePurchase;
        List<Object> args=new ArrayList<>();
        String checkedSql="0";
        if (!cached) {
            checkedSql="COALESCE(SUM(CASE WHEN r.in_month AND r.paid_at<? AND "+
                recordedSpend("r.operator_id",AdminTime.sqlDay("r.paid_at"),"r.currency")+" THEN r.active_minor ELSE 0 END),0)";
            args.add(AdminTime.utcStart(today));
        }
        args.add(AdminTime.utcStart(first));args.add(AdminTime.utcStart(first.plusMonths(1)));
        // With a published history the checked ROI is complete through yesterday. The
        // default all-owner view can then count orders without joining attribution tables.
        boolean attribution=f.owner!=null || !cached;
        String activeAmount="o.price_minor";
        if (!f.activeOnly) {
            activeAmount="CASE WHEN "+(cached?"o.paid_at>=? AND ":"")+active+" THEN o.price_minor ELSE 0 END";
            if(cached)args.add(AdminTime.utcStart(today));
        }
        args.add(f.currency);
        if(f.owner!=null)args.add(f.owner);
        String receipts="SELECT o.subject,o.price_minor,o.paid_at,o.currency,"+
            (attribution?ORDER_OWNER:"0")+" operator_id,(o.paid_at>=? AND o.paid_at<?) in_month,"+
            activeAmount+" active_minor FROM nova_payment_order o"+(attribution?ORDER_LINKS:"")+
            " WHERE "+REAL_TO_DATE+" AND o.currency=?"+(f.owner==null?"":" AND "+ORDER_OWNER+"=?")+
            (f.activeOnly?" AND "+active:"");
        Map<String,Object> paid=jdbc.queryForMap("SELECT COUNT(*) totalPaidOrders,COUNT(DISTINCT r.subject) totalPaidUsers,"+
            "COUNT(CASE WHEN r.in_month THEN 1 END) monthPaidOrders,COUNT(DISTINCT CASE WHEN r.in_month THEN r.subject END) monthPaidUsers,"+
            "COALESCE(SUM(r.price_minor),0) totalMinor,COALESCE(SUM(CASE WHEN r.in_month THEN r.price_minor ELSE 0 END),0) monthMinor,"+
            "COALESCE(SUM(r.active_minor),0) activeMinor,COALESCE(SUM(CASE WHEN r.in_month THEN r.active_minor ELSE 0 END),0) monthActiveMinor,"+
            checkedSql+" checkedMinor FROM ("+receipts+") r",args.toArray());
        long checked=cached?history.monthChecked:number(paid.get("checkedMinor"));
        long monthSpend=number(spend.get("monthSpendMinor"));
        // Keep old active-only fields for existing clients. A restricted report never
        // includes automated payments, even when requested with an admin's filters.
        boolean addHistory=cached && !f.activeOnly;
        long totalActive=number(paid.get("activeMinor"))+(addHistory?history.allActive:0);
        long monthActive=number(paid.get("monthActiveMinor"))+(addHistory?history.monthActive:0);
        Map<String,Object> result=map("totalSpendMinor",number(spend.get("totalSpendMinor")),"monthSpendMinor",monthSpend,
            "totalRecoveryMinor",totalActive,"monthRecoveryMinor",monthActive,
            "totalPaidUsers",number(paid.get("totalPaidUsers")),"totalPaidOrders",number(paid.get("totalPaidOrders")),
            "monthPaidUsers",number(paid.get("monthPaidUsers")),"monthPaidOrders",number(paid.get("monthPaidOrders")),
            "monthFirstRevenueMinor",monthActive,"monthCheckedRevenueMinor",checked,
            "monthCheckedSpendMinor",monthSpend-number(spend.get("pendingSpendMinor")),
            "monthRoi",ratio(checked,monthSpend-number(spend.get("pendingSpendMinor"))));
        if (!f.activeOnly) {
            result.put("totalRechargeMinor",number(paid.get("totalMinor")));
            result.put("monthRechargeMinor",number(paid.get("monthMinor")));
        }
        return result;
    }
    @Override @Transactional public Map<String,Object> saveSpend(Map<String,Object> v,MarketingScope scope){
        Map<String,Object> saved=recordSpend(v,scope.operatorId);
        Map<String,String> q=new HashMap<>();
        q.put("from",str(saved.get("day")));
        q.put("to",str(saved.get("day")));
        for(String key:Arrays.asList("dimension","currency","operatorId"))q.put(key,str(saved.get(key)));
        return map("message","填写成功，已更新当日看板","saved",saved,"report",report(q,scope));
    }

    @Override @Transactional public Map<String,Object> recordSpend(Map<String,Object> v,Long scope){
        long owner=scope==null?positive(str(v.get("operatorId"))):scope;
        if(jdbc.queryForList("SELECT id FROM nova_ad_operator WHERE id=? FOR UPDATE",owner).isEmpty())throw bad("投手不存在");
        String dimension=str(v.get("dimension")).toUpperCase(Locale.ROOT),account=str(v.get("accountId")),resource;Integer drama=null;
        if(account.length()>100||account.contains("\n")||account.contains("\r"))throw bad("广告账户 ID 无效");
        if("ACCOUNT".equals(dimension)){if(account.isEmpty())throw bad("请填写广告账户 ID");resource=account;}
        else if("DRAMA".equals(dimension)){
            drama=dramaId(str(v.get("dramaId")));resource=drama.toString();
            if(jdbc.queryForObject("SELECT COUNT(*) FROM nova_drama WHERE id=?",Integer.class,drama)==0)throw bad("剧集不存在");
            if(scope!=null&&jdbc.queryForObject("SELECT (EXISTS(SELECT 1 FROM nova_ad_link WHERE operator_id=? AND drama_id=?) OR EXISTS(SELECT 1 FROM nova_marketing_cohort WHERE operator_id=? AND drama_id=?) OR EXISTS(SELECT 1 FROM nova_marketing_spend WHERE operator_id=? AND drama_id=?))",Integer.class,owner,drama,owner,drama,owner,drama)==0)throw new ResponseStatusException(HttpStatus.FORBIDDEN,"只能录入自己负责的剧集");
            if(!account.isEmpty()&&jdbc.queryForObject("SELECT (EXISTS(SELECT 1 FROM nova_ad_link WHERE operator_id=? AND account=?) OR EXISTS(SELECT 1 FROM nova_marketing_spend WHERE operator_id=? AND account_id=?) OR EXISTS(SELECT 1 FROM nova_marketing_cohort WHERE operator_id=? AND account_id=?))",Integer.class,owner,account,owner,account,owner,account)==0)throw bad("请先录入本人广告账户或关联自己的投流账户");
        }else throw bad("请选择账户或剧集账本");
        LocalDate date=day(str(v.getOrDefault("day",AdminTime.today().toString())));String cur=currency(str(v.getOrDefault("currency","USD")));
        long amount=money(v.get("amount"),"消耗");
        if("ACCOUNT".equals(dimension)&&jdbc.queryForObject("SELECT COUNT(*) FROM nova_marketing_account_total WHERE operator_id=? AND account_id=? AND currency=?",Integer.class,owner,account,cur)>0)throw bad("该账户已使用累计消耗，请通过批量录入修改累计值");
        jdbc.update("INSERT INTO nova_marketing_spend(operator_id,spend_day,dimension,resource_id,account_id,drama_id,currency,amount_minor,updated_at) VALUES (?,?,?,?,?,?,?,?,UTC_TIMESTAMP(3)) ON DUPLICATE KEY UPDATE account_id=VALUES(account_id),amount_minor=VALUES(amount_minor),updated_at=VALUES(updated_at)",owner,date,dimension,resource,account,drama,cur,amount);
        return map("operatorId",owner,"day",date.toString(),"dimension",dimension,"resourceId",resource,
            "amountMinor",amount,"currency",cur);
    }

    private String key(Object owner,Object date,Object resource){return owner+"|"+date+"|"+resource;}
    private Map<String,Object> row(Map<String,Map<String,Object>> rows,Object owner,Object date,Object resource){
        String key=key(owner,date,resource);
        return rows.computeIfAbsent(key,k->map("operatorId",number(owner),"day",date.toString(),"resourceId",str(resource),"spendMinor",0L,"customers",0L,"firstRevenueMinor",0L,"sameDayRevenueMinor",0L,"return365Minor",0L));
    }
    /** Group actual incoming payments by payment day, retaining attribution for scoped reports. */
    private List<Map<String,Object>> dailyRecharges(Filter f,History history) {
        if(history!=null && f.to.isBefore(history.cutoff)) return history.activeByDay;
        LocalDate liveFrom=history==null?f.from:history.liveFrom(f.from);
        List<Object> args=new ArrayList<>(Arrays.asList(f.currency,AdminTime.utcStart(liveFrom),AdminTime.utcStart(f.to.plusDays(1))));
        String date=AdminTime.sqlDay("o.paid_at");
        String where=f.where("attribution","cohort_day",false,args);
        List<Map<String,Object>> live=jdbc.queryForList("SELECT attribution.operator_id,"+date+" day,"+f.resource("attribution")+" resource,SUM(o.price_minor) revenueMinor"+
                " FROM nova_payment_order o"+ORDER_OWNERSHIP+" WHERE "+REAL+
                " AND "+f.activePurchase+" AND o.currency=? AND o.paid_at>=? AND o.paid_at<?"+
                " AND o.paid_at<=UTC_TIMESTAMP(3)"+where.replace(" WHERE 1=1","")+" GROUP BY attribution.operator_id,day,resource",args.toArray());
        if(history!=null)live.addAll(history.activeByDay);
        return live;
    }
    private List<Map<String,Object>> lifetimeRecharges(Filter f){
        List<Object> args=new ArrayList<>();
        String where=f.where("attribution","cohort_day",false,args);
        return jdbc.queryForList("SELECT attribution.operator_id,"+USER_DAY+" day,"+f.resource("attribution")+
            " resource,SUM(o.price_minor) revenueMinor FROM nova_payment_order o JOIN nova_user u ON u.subject=o.subject"+RegistrationSql.JOIN+
            ORDER_OWNERSHIP+where+" AND "+REAL+" AND o.currency=? AND "+USER_DAY+" BETWEEN ? AND ?"+
            " GROUP BY attribution.operator_id,day,resource",
            append(args,f.currency,f.from,f.to));
    }
    private String orderBatches(Filter filter, LocalDate from, LocalDate to, List<Object> args) {
        // The acquisition view is explicitly historical. Sales credit belongs to each original order.
        String owner=filter.acquisition?"c":"attribution";
        String scope=filter.where(owner,"cohort_day",false,args);
        args.add(filter.currency);
        args.add(AdminTime.utcStart(from));
        args.add(AdminTime.utcStart(to.plusDays(1)));
        // Only the original, recorded visit can date an acquisition. A manual assignment has no visit.
        String receiptInfo=filter.paidDay?"o.created_at order_created_at,attribution.traffic_id,":"";
        String start=filter.acquisition?"v.created_at":filter.paidDay?"o.paid_at":"o.created_at";
        String visit=filter.acquisition
            ?" JOIN nova_marketing_cohort c ON c.subject=o.subject JOIN nova_ad_visit v ON v.id=c.first_visit AND o.created_at>=v.created_at"
            :filter.paidDay?ORDER_OWNERSHIP:BATCH_OWNERSHIP;
        return "WITH order_batches AS (SELECT o.id,o.subject,o.mode,o.currency,o.title,o.price_minor,o.paid_at,"+
            receiptInfo+" o.charge_type,"+owner+".operator_id,"+owner+".account_id,"+owner+".drama_id,"+AdminTime.sqlDay(start)+" batch_day"+
            " FROM nova_payment_order o"+visit+scope+
            " AND "+REAL_TO_DATE+" AND o.currency=? AND "+start+">=? AND "+start+"<?"+
            " AND "+filter.activePurchase+")";
    }

    private String orderBatchReceipts(Filter filter, LocalDate from, LocalDate to, List<Object> args) {
        if(filter.activeOnly || filter.paidDay)return orderBatches(filter,from,to,args)+
            ", batch_receipts AS (SELECT b.*,b.paid_at first_paid_at FROM order_batches b)";
        return orderBatches(filter,from,to,args)+
            ", batch_receipts AS ("+
            " SELECT b.id,b.subject,b.title,b.price_minor,b.currency,b.paid_at,b.charge_type,"+
            " b.operator_id,b.account_id,b.drama_id,b.batch_day,b.paid_at first_paid_at FROM order_batches b"+
            " UNION ALL SELECT o.id,o.subject,o.title,o.price_minor,o.currency,o.paid_at,'RENEWAL',"+
            " b.operator_id,b.account_id,b.drama_id,b.batch_day,b.paid_at FROM order_batches b"+
            " JOIN nova_stripe_subscription s ON s.order_id=b.id AND s.subject=b.subject AND s.environment='live'"+
            " JOIN nova_stripe_invoice i ON i.subscription_id=s.id"+
            " JOIN nova_payment_order o ON o.id=i.order_id AND o.subject=b.subject AND o.mode=b.mode AND o.currency=b.currency"+
            " WHERE "+REAL_TO_DATE+" AND o.id<>b.id AND (o.charge_type='RENEWAL' OR i.billing_reason IN ('subscription_cycle','subscription_update')))";
    }

    private static final String BATCH_PAID_RANGE=" WHERE r.paid_at>=DATE_ADD(r.batch_day,INTERVAL 7 HOUR)"+
        " AND r.paid_at<DATE_ADD(DATE_ADD(r.batch_day,INTERVAL 365 DAY),INTERVAL 7 HOUR)";
    private static final String WITHIN_BATCH_WINDOW=" FROM batch_receipts r"+BATCH_PAID_RANGE;
    private static final String ORIGINAL_BATCH_PAYMENTS=" FROM order_batches r"+BATCH_PAID_RANGE;

    private List<Map<String,Object>> rows(Filter f,boolean admin,Map<String,Object> rules,History history){
        Map<String,Map<String,Object>> rows=new LinkedHashMap<>();List<Object> args=new ArrayList<>();
        String where=f.where("s","spend_day",false,args)+" AND s.spend_day BETWEEN ? AND ? AND s.dimension=? AND s.currency=?";
        args.add(f.from.minusDays(1));args.add(f.to);args.add(f.ledger());args.add(f.currency);
        List<Map<String,Object>> spends=jdbc.queryForList("SELECT s.operator_id,s.spend_day,"+f.resource("s")+" resource,MAX(s.account_id) account_id,MAX(s.updated_at) spendUpdatedAt,SUM(s.amount_minor) spend FROM nova_marketing_spend s"+where+" GROUP BY s.operator_id,s.spend_day,resource",args.toArray());
        Map<String,Long> previous=new HashMap<>();
        for(Map<String,Object> r:spends){String date=str(r.get("spend_day"));previous.put(key(r.get("operator_id"),date,r.get("resource")),number(r.get("spend")));if(!LocalDate.parse(date).isBefore(f.from)){Map<String,Object> item=row(rows,r.get("operator_id"),date,r.get("resource"));item.put("spendMinor",number(r.get("spend")));item.put("spendRecorded",true);item.put("spendUpdatedAt",r.get("spendUpdatedAt"));item.put("accountId",str(r.get("account_id")));}}
        args.clear();args.add(f.currency);where=f.where("c","cohort_day",true,args);
        String paidDay=AdminTime.sqlDay("o.paid_at");
        String sensitive=admin?",COUNT(DISTINCT CASE WHEN EXISTS(SELECT 1 FROM nova_stripe_subscription sub WHERE sub.subject=c.subject AND sub.environment='live' AND sub.status IN ('active','trialing') AND sub.cancel_at_period_end=FALSE AND (sub.status='trialing' OR sub.period_end>UTC_TIMESTAMP(3))) AND EXISTS(SELECT 1 FROM nova_payment_order paid WHERE paid.subject=c.subject AND paid.status='PAID' AND paid.mode NOT IN ('mock','stripe_test') AND paid.price_minor>0) THEN c.subject END) retainedCustomers":"";
        String sameDaySales=admin?"":" AND o.paid_at<=UTC_TIMESTAMP(3) AND "+f.activePurchase+
            " AND EXISTS (SELECT 1 FROM nova_payment_order sale"+ORDER_LINKS.replace("=o.","=sale.")+
            " WHERE sale.id=o.id AND l.operator_id=c.operator_id AND l.drama_id=c.drama_id AND TRIM(l.account)=c.account_id)";
        List<Map<String,Object>> facts=jdbc.queryForList("SELECT c.operator_id,c.cohort_day,"+f.resource("c")+" resource,COUNT(DISTINCT c.subject) customers,COALESCE(SUM(CASE WHEN "+paidDay+"=c.cohort_day THEN o.price_minor ELSE 0 END),0) sameDayRevenueMinor"+sensitive+" FROM "+CUSTOMERS+" LEFT JOIN nova_payment_order o ON o.subject=c.subject AND "+REAL+sameDaySales+" AND o.currency=?"+where+" GROUP BY c.operator_id,c.cohort_day,resource",args.toArray());
        for(Map<String,Object> fact:facts){Map<String,Object> r=row(rows,fact.get("operator_id"),fact.get("cohort_day"),fact.get("resource"));for(String field:Arrays.asList("customers","sameDayRevenueMinor","retainedCustomers"))if(fact.containsKey(field))r.put(field,number(fact.get(field)));}
        args.clear();
        String receipts=orderBatchReceipts(f,f.from,f.to,args);
        for(Map<String,Object> fact:jdbc.queryForList(receipts+
            " SELECT r.operator_id,r.batch_day,"+f.resource("r")+" resource,SUM(r.price_minor) amount"+
            WITHIN_BATCH_WINDOW+" GROUP BY r.operator_id,r.batch_day,resource",args.toArray())){
            row(rows,fact.get("operator_id"),fact.get("batch_day"),fact.get("resource")).put("return365Minor",number(fact.get("amount")));
        }
        for(Map<String,Object> fact:dailyRecharges(f,history))row(rows,fact.get("operator_id"),fact.get("day"),fact.get("resource")).put("firstRevenueMinor",number(fact.get("revenueMinor")));
        if(admin)for(Map<String,Object> fact:lifetimeRecharges(f))
            row(rows,fact.get("operator_id"),fact.get("day"),fact.get("resource")).put("lifetimeRevenueMinor",number(fact.get("revenueMinor")));
        if(rows.size()>10000)throw bad("报表超过 10000 个批次，请缩小日期或筛选范围");
        Map<Long,String> names=new HashMap<>();for(Map<String,Object> n:jdbc.queryForList("SELECT id,name FROM nova_ad_operator"))names.put(number(n.get("id")),str(n.get("name")));
        Map<String,String> titles=new HashMap<>();if("DRAMA".equals(f.dimension))for(Map<String,Object> n:jdbc.queryForList("SELECT id,title FROM nova_drama"))titles.put(str(n.get("id")),str(n.get("title")));
        args.clear();where=f.where("s","spend_day",false,args)+" AND s.spend_day<=? AND s.dimension=? AND s.currency=?";args.add(f.to);args.add(f.ledger());args.add(f.currency);
        Map<String,Long> cumulative=new HashMap<>();for(Map<String,Object> r:jdbc.queryForList("SELECT s.operator_id,"+f.resource("s")+" resource,SUM(s.amount_minor) amount FROM nova_marketing_spend s"+where+" GROUP BY s.operator_id,resource",args.toArray()))cumulative.put(key(r.get("operator_id"),"",r.get("resource")),number(r.get("amount")));
        for(Map<String,Object> r:rows.values()){
            String name=names.getOrDefault(number(r.get("operatorId")),"未分配"),id=str(r.get("resourceId"));r.put("operatorName",name);r.put("label","DRAMA".equals(f.dimension)?titles.getOrDefault(id,"已删除剧集 #"+id):"OPERATOR".equals(f.dimension)?name:id.isEmpty()?"未标记账户":id);
            r.put("cumulativeSpendMinor",cumulative.getOrDefault(key(r.get("operatorId"),"",id),0L));
            long old=previous.getOrDefault(key(r.get("operatorId"),LocalDate.parse(str(r.get("day"))).minusDays(1),id),0L);r.put("previousSpendMinor",old);
            r.put("spendChange",old==0?null:BigDecimal.valueOf(number(r.get("spendMinor"))-old).divide(BigDecimal.valueOf(old),4,RoundingMode.HALF_UP));
            r.putIfAbsent("spendRecorded",false);
            String state=spendState(r,AdminTime.today().toString());
            r.put("future","FUTURE".equals(state));
            r.put("spendState",state);
            if(!Boolean.TRUE.equals(r.get("spendRecorded")))r.put("spendChange",null);
            decorate(r,rules,admin,f.dramaView());
        }
        List<Map<String,Object>> result=new ArrayList<>(rows.values());AdminTime.utcRows(result,"spendUpdatedAt");return result;
    }
    private Object ratio(long numerator,long spend){return spend==0?null:BigDecimal.valueOf(numerator).divide(BigDecimal.valueOf(spend),4,RoundingMode.HALF_UP);}
    private static String spendState(Map<String,Object> row,String today) {
        int delta=str(row.get("day")).compareTo(today);
        if(delta>0)return "FUTURE";
        if(delta==0)return "TODAY";
        if(Boolean.TRUE.equals(row.get("spendRecorded")))return number(row.get("spendMinor"))==0?"ZERO":"CHECKED";
        return number(row.get("customers"))>0||number(row.get("firstRevenueMinor"))>0?"MISSING":"NO_ACTIVITY";
    }

    // Match receipts to an ended, recorded spend batch BEFORE reducing by
    // date or resource, so another operator's spend cannot cover a missing one.
    private static final class RoiBasis {
        long spend,revenue,lifetime,todayRevenue,missingRevenue;
        int missing,checked;
        final Set<String> days=new HashSet<>();
        final String today=AdminTime.today().toString();
        void add(Map<String,Object> row) {
            long active=number(row.get("firstRevenueMinor"));
            switch(spendState(row,today)) {
                case "CHECKED": case "ZERO":
                    checked++;
                    days.add(str(row.get("day")));
                    spend+=number(row.get("spendMinor"));
                    revenue+=active;
                    lifetime+=number(row.get("lifetimeRevenueMinor"));
                    break;
                case "MISSING": missing++;missingRevenue+=active;break;
                case "TODAY": todayRevenue+=active;break;
                default: break;
            }
        }
        void put(Map<String,Object> row,boolean admin) {
            row.put("checkedDays",days.size());
            row.put("checkedBatches",checked);
            row.put("checkedSpendMinor",spend);
            row.put("checkedRevenueMinor",revenue);
            row.put("todayRevenueMinor",todayRevenue);
            row.put("missingRevenueMinor",missingRevenue);
            row.put("missingSpendBatches",missing);
            if(admin)row.put("checkedLifetimeMinor",lifetime);
        }
    }

    /** 先按投手、剧、到账日匹配，再汇总到剧。整页只查一次，不随链接行数重复计算。 */
    @Override @Transactional(readOnly=true)
    public Map<Integer,Map<String,Object>> dramaRoi(Set<Integer> dramaIds, LocalDate from, LocalDate to, String currency, Long scope, RevenueAccess revenue) {
        Map<Integer,Map<String,Object>> result=new HashMap<>();
        if(dramaIds.isEmpty())return result;
        LocalDate today=AdminTime.today();
        LocalDate end=to.isBefore(today)?to.plusDays(1):today;
        String ids=" IN ("+String.join(",",Collections.nCopies(dramaIds.size(),"?"))+")";
        Map<Integer,RoiBasis> totals=new HashMap<>();
        if(from.isBefore(end)) {
            List<Object> args=new ArrayList<>(Arrays.asList(currency,from,end));
            args.addAll(dramaIds);
            if(scope!=null)args.add(scope);
            Collections.addAll(args,currency,AdminTime.utcStart(from),AdminTime.utcStart(end));
            args.addAll(dramaIds);
            if(scope!=null)args.add(scope);
            String sql="SELECT drama_id,operator_id,day,SUM(cost) spendMinor,SUM(receipts) firstRevenueMinor FROM ("+
                "SELECT drama_id,operator_id,spend_day AS day,amount_minor cost,0 receipts FROM nova_marketing_spend"+
                " WHERE dimension='DRAMA' AND currency=? AND spend_day>=? AND spend_day<? AND drama_id"+ids+
                (scope==null?"":" AND operator_id=?")+
                " UNION ALL SELECT l.drama_id,"+ORDER_OWNER+","+AdminTime.sqlDay("o.paid_at")+",NULL,o.price_minor"+
                " FROM nova_payment_order o"+ORDER_LINKS+" WHERE "+REAL_TO_DATE+" AND "+revenue.activePurchase("o")+
                " AND o.currency=? AND o.paid_at>=? AND o.paid_at<? AND l.drama_id"+ids+
                (scope==null?"":" AND l.operator_id=?")+
                ") batches GROUP BY drama_id,operator_id,day";
            for(Map<String,Object> batch:jdbc.queryForList(sql,args.toArray())) {
                batch.put("spendRecorded",batch.get("spendMinor")!=null);
                totals.computeIfAbsent(((Number)batch.get("drama_id")).intValue(),k->new RoiBasis()).add(batch);
            }
        }
        for(Integer id:dramaIds) {
            RoiBasis basis=totals.get(id);
            if(basis==null)basis=new RoiBasis();
            String state=!from.isBefore(today)?"TODAY":basis.checked==0?"MISSING":basis.spend==0?"ZERO":
                basis.missing>0?"PARTIAL":"CHECKED";
            result.put(id,map("dramaRoi",ratio(basis.revenue,basis.spend),"dramaRoiState",state,
                "dramaSpendMinor",basis.checked==0?null:basis.spend,"dramaRevenueMinor",basis.checked==0?null:basis.revenue));
        }
        return result;
    }

    private void decorate(Map<String,Object> r,Map<String,Object> rules,boolean admin,boolean dramaView){
        if(dramaView){
            r.put("firstRoi",null);
            if(admin)r.put("totalRoi",null);
            r.put("health","NOT_APPLICABLE");
            r.put("alerts",Collections.emptyList());
            return;
        }
        String state=str(r.get("spendState"));
        boolean pending=!state.isEmpty() && !"CHECKED".equals(state) && !"ZERO".equals(state);
        long spend=number(r.getOrDefault("checkedSpendMinor",r.get("spendMinor")));
        Object roi=pending?null:ratio(number(r.getOrDefault("checkedRevenueMinor",r.get("firstRevenueMinor"))),spend);
        r.put("firstRoi",roi);
        if(admin){
            r.putIfAbsent("lifetimeRevenueMinor",0L);
            r.putIfAbsent("retainedCustomers",0L);
            r.put("totalRoi",pending?null:ratio(number(r.getOrDefault("checkedLifetimeMinor",r.get("lifetimeRevenueMinor"))),spend));
        }
        BigDecimal threshold=new BigDecimal(str(rules.get("profitRoi"))),band=new BigDecimal(str(rules.get("watchBand")));
        r.put("health",roi==null?"NO_SPEND":((BigDecimal)roi).compareTo(threshold)>0?"PROFIT":((BigDecimal)roi).compareTo(threshold.subtract(band))>=0?"WATCH":"LOSS");
        if(pending)r.put("health",state);
        if(number(r.get("missingSpendBatches"))>0)r.put("health","MISSING");
        if(roi==null && number(r.get("checkedBatches"))>0 && number(r.get("missingSpendBatches"))==0)r.put("health","ZERO");
        if("ZERO".equals(state))r.put("health","ZERO");
        if(roi==null && number(r.get("checkedBatches"))==0 && number(r.get("missingSpendBatches"))==0 && number(r.get("todayRevenueMinor"))>0)r.put("health","TODAY");
        List<String> alerts=new ArrayList<>();
        if(spend==0&&number(r.get("return365Minor"))>=number(rules.get("zeroRevenueMinor"))){
            if("ZERO".equals(r.get("health")))alerts.add("零消耗但有大额回款");
            if("MISSING".equals(r.get("health")))alerts.add("消耗未录但有大额回款");
        }
        if(spend>=number(rules.get("highSpendMinor"))&&roi!=null&&((BigDecimal)roi).compareTo(new BigDecimal(str(rules.get("lowRoi"))))<0)alerts.add("高消耗、当日充值 ROI 异常偏低");r.put("alerts",alerts);
    }
    private Map<String,Object> sum(List<Map<String,Object>> rows,boolean admin){Map<String,Object> result=map("spendMinor",0L,"customers",0L,"firstRevenueMinor",0L,"sameDayRevenueMinor",0L,"return365Minor",0L);if(admin){result.put("lifetimeRevenueMinor",0L);result.put("retainedCustomers",0L);}for(Map<String,Object> r:rows)for(String field:new ArrayList<>(result.keySet()))result.put(field,number(result.get(field))+number(r.get(field)));return result;}

    // Daily rollups contain amounts only. Count distinct payers over the entire
    // selected payment interval, including repeats across pages, dates and accounts.
    private void addPeriodReceipts(Map<String,Object> summary,Filter f,History history) {
        long historical=history==null?0:history.period;
        if(!f.activeOnly && history!=null && f.to.isBefore(history.cutoff)){
            summary.put("periodRevenueMinor",historical);
            return;
        }
        LocalDate liveFrom=history==null?f.from:history.liveFrom(f.from);
        List<Object> args=new ArrayList<>();
        String amount="o.price_minor";
        if(f.activeOnly && liveFrom.isAfter(f.from)){
            // Keep the existing cutover for revenue without excluding earlier payers.
            amount="CASE WHEN o.paid_at>=? THEN o.price_minor ELSE 0 END";
            args.add(AdminTime.utcStart(liveFrom));
        }
        String where=f.where("attribution","cohort_day",false,args);
        args.add(f.currency);
        args.add(AdminTime.utcStart(f.activeOnly?f.from:liveFrom));
        args.add(AdminTime.utcStart(f.to.plusDays(1)));
        Map<String,Object> paid=jdbc.queryForMap("SELECT COALESCE(SUM("+amount+"),0) recentMinor"+
            (f.activeOnly?",COUNT(DISTINCT o.subject) paidUsers,COUNT(*) paidOrders":"")+
            " FROM nova_payment_order o"+ORDER_OWNERSHIP+where+" AND "+
            (f.activeOnly?REAL_TO_DATE+" AND "+f.activePurchase:REAL)+
            " AND o.currency=? AND o.paid_at>=? AND o.paid_at<?",args.toArray());
        summary.put("periodRevenueMinor",historical+number(paid.get("recentMinor")));
        if(f.activeOnly){
            summary.put("periodPaidUsers",number(paid.get("paidUsers")));
            summary.put("periodPaidOrders",number(paid.get("paidOrders")));
        }
    }

    // A grouped query does not guarantee row order. Use the same stable order
    // in the report and the CSV even when two dates have identical amounts.
    private void sortReport(List<Map<String,Object>> rows,Map<String,String> q,boolean admin){
        String sort=q.getOrDefault("sort","day");Comparator<Map<String,Object>> comparator;
        if("firstRoi".equals(sort))comparator=Comparator.comparingDouble(r->r.get("firstRoi")==null?-1:((Number)r.get("firstRoi")).doubleValue());
        else if("spend".equals(sort))comparator=Comparator.comparingLong(r->number(r.get("spendMinor")));
        else if("totalRoi".equals(sort)&&admin)comparator=Comparator.comparingDouble(r->r.get("totalRoi")==null?-1:((Number)r.get("totalRoi")).doubleValue());
        else if("day".equals(sort))comparator=Comparator.comparing(r->str(r.get("day")));else throw bad("排序字段无效");
        rows.sort(comparator.reversed().thenComparing(r->str(r.get("operatorId"))).thenComparing(r->str(r.get("resourceId")))
            .thenComparing(r->str(r.get("day")),Comparator.reverseOrder()));
    }
    @Override @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ) public Map<String,Object> report(Map<String,String> q,MarketingScope scope){
        return page(q,scope,null);
    }
    @Override @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ) public Map<String,Object> page(Map<String,String> q,MarketingScope scope,String session){
        Filter f=new Filter(q,scope);
        List<Object> key=session==null?null:MarketingReportPages.key(session,scope,q);
        long revision=pages.generation();
        Map<String,Object> existing=pages.find(q.get("snapshot"),key,f.page,f.size);
        if(existing!=null){
            // The dashboard already holds this snapshot's full daily series. Avoid sending it again.
            if ("1".equals(q.get("hasDaily"))) existing.remove("roiDaily");
            return existing;
        }
        boolean admin=!f.activeOnly;
        Map<String,Object> rules=settings();
        History history=history(f,q);
        List<Map<String,Object>> rows=rows(f,admin,rules,history);
        Map<String,Object> summary=sum(rows,admin);
        RoiBasis basis=new RoiBasis();
        Map<String,RoiBasis> dateBasis=new HashMap<>();
        if(!f.dramaView()){
            for(Map<String,Object> r:rows){
                basis.add(r);
                dateBasis.computeIfAbsent(str(r.get("day")),day->new RoiBasis()).add(r);
            }
            basis.put(summary,admin);
        }
        decorate(summary,rules,admin,f.dramaView());
        addPeriodReceipts(summary,f,history);
        List<Object> args=new ArrayList<>();
        String w=f.where("s","spend_day",false,args);args.add(f.to);args.add(f.ledger());args.add(f.currency);
        summary.put("cumulativeSpendMinor",jdbc.queryForObject("SELECT COALESCE(SUM(s.amount_minor),0) FROM nova_marketing_spend s"+w+" AND s.spend_day<=? AND s.dimension=? AND s.currency=?",Long.class,args.toArray()));
        Map<String,Map<String,Object>> days=new TreeMap<>();for(LocalDate d=f.from;!d.isAfter(f.to);d=d.plusDays(1))days.put(d.toString(),map("day",d.toString(),"spendRecorded",false,"spendMinor",0L,"firstRevenueMinor",0L));
        for(Map<String,Object> r:rows){
            Map<String,Object> d=days.get(str(r.get("day")));
            if(Boolean.TRUE.equals(r.get("spendRecorded")))d.put("spendRecorded",true);
            d.put("spendMinor",number(d.get("spendMinor"))+number(r.get("spendMinor")));
            d.put("firstRevenueMinor",number(d.get("firstRevenueMinor"))+number(r.get("firstRevenueMinor")));
        }
        for(Map<String,Object> d:days.values()){
            RoiBasis checked=dateBasis.get(str(d.get("day")));
            d.put("firstRoi",checked==null?null:ratio(checked.revenue,checked.spend));
        }
        sortReport(rows,q,admin);
        Map<String,Object> freshness=freshness(rows);
        Map<String,Object> metadata=map("generatedAt",Instant.now().toString(),"freshness",freshness,"comparison",comparison(rows,f.dramaView(),rules),"overview",overview(f,history),"summary",summary,"trend",days.values(),"dimension",f.dimension,"currency",f.currency,"from",f.from.toString(),"to",f.to.toString(),"note",f.activeOnly?OPERATOR_NOTE:NOTE,"ledgerNote","ROI 仅使用广告账户消耗。剧集消耗仅供对账，不计算分剧 ROI。累计消耗截至所选结束日。"+(admin?"总充值和本月总充值按到账日期统计，含自动续订。本月 ROI 仅计已核对的主动充值。":"仅统计按实际到账日期归属的主动充值。")+"各币种分别统计。","timeZone","UTC−7");
        if(history!=null)metadata.put("historyAsOf",history.built.toString());
        if ("1".equals(q.get("dashboard"))) {
            metadata.put("thresholds",rules);
            if (!f.dramaView()){
                List<Map<String,Object>> dates=dailyRoiRows(rows);
                metadata.put("roiDaily",roiView(f,history,dates,1,Math.max(1,dates.size())));
            }
        }
        return pages.remember(revision,key,rows,metadata,f.page,f.size);
    }

    @Override @Transactional(readOnly=true) public Map<String,Object> returns(Map<String,String> q,MarketingScope scope){
        Filter f=new Filter(q,scope);if(!f.from.equals(f.to))throw bad("请选择一个投放批次日期查看 365 天回报");
        List<Object> args=new ArrayList<>();String receipts=orderBatchReceipts(f,f.from,f.to,args);
        List<Map<String,Object>> facts=jdbc.queryForList(receipts+" SELECT "+AdminTime.sqlDay("r.paid_at")+
            " day,SUM(r.price_minor) amount"+WITHIN_BATCH_WINDOW+" GROUP BY day",args.toArray());
        Map<String,Long> income=new HashMap<>();for(Map<String,Object> r:facts)income.put(str(r.get("day")),number(r.get("amount")));
        List<Map<String,Object>> items=new ArrayList<>();long total=0;for(int i=0;i<365;i++){LocalDate d=f.from.plusDays(i);long amount=income.getOrDefault(d.toString(),0L);total+=amount;items.add(map("day",d.toString(),"dayIndex",i,"revenueMinor",amount,"cumulativeMinor",total,"future",d.isAfter(AdminTime.today())));}
        Map<String,Object> result=map("items",items,"return365Minor",total,"cohortDay",f.from.toString(),"currency",f.currency,"timeZone","UTC−7","note",f.activeOnly?OPERATOR_NOTE:NOTE);
        if(!f.activeOnly){args.clear();String w=f.where("c","cohort_day",true,args);result.put("retainedCustomers",jdbc.queryForObject("SELECT COUNT(*) FROM "+CUSTOMERS+w+" AND EXISTS(SELECT 1 FROM nova_stripe_subscription sub WHERE sub.subject=c.subject AND sub.environment='live' AND sub.status IN ('active','trialing') AND sub.cancel_at_period_end=FALSE AND (sub.status='trialing' OR sub.period_end>UTC_TIMESTAMP(3))) AND EXISTS(SELECT 1 FROM nova_payment_order o WHERE o.subject=c.subject AND "+REAL+")",Long.class,args.toArray()));}
        return result;
    }
    private Object[] append(List<Object> list,Object... values){list.addAll(Arrays.asList(values));return list.toArray();}

    private static final int[] ROI_DAYS={0};
    private static final String OPERATOR_ROI_NOTE="ROI 仅计算已结束且已录入消耗的批次，按所选维度匹配。仅统计按 UTC−7 到账的真实主动充值。已确认零消耗保留到账，单笔不计算比率。";
    private static final String ROI_NOTE="ROI 仅计算已结束且已录入消耗的批次，按投手和所选维度匹配。主动充值按 UTC−7 到账日统计，排除自动续订、模拟及沙盒订单。已确认零消耗保留到账，单笔不计算比率。";
    private Map<String,Object> roiDate(Map<String,Map<String,Object>> dates,String date){
        Map<String,Object> r=dates.get(date);if(r==null){r=map("day",date,"spendMinor",0L,"spendRecorded",false,"customers",0L);for(int n:ROI_DAYS)r.put("revenue"+n,0L);dates.put(date,r);}return r;
    }
    // Standalone export and summary reuse the dashboard reduction without
    // querying lifetime/365-day receipts. Keep each spend owner until matched.
    private List<Map<String,Object>> roiDates(Filter f,History history){
        Map<String,Map<String,Object>> batches=new LinkedHashMap<>();
        List<Object> args=new ArrayList<>();
        boolean singleDrama=f.drama!=null || ("DRAMA".equals(f.dimension) && f.exactResource!=null);
        String where=f.where("s","spend_day",true,args)+" AND s.dimension='ACCOUNT' AND s.currency=?";
        args.add(f.currency);
        String resource=f.dramaView()?"CAST(s.operator_id AS CHAR)":f.resource("s");
        if(!singleDrama)for(Map<String,Object> r:jdbc.queryForList("SELECT s.operator_id,s.spend_day,"+resource+
                " resource,SUM(s.amount_minor) spend FROM nova_marketing_spend s"+where+
                " GROUP BY s.operator_id,s.spend_day,resource",args.toArray())){
            Map<String,Object> b=row(batches,r.get("operator_id"),r.get("spend_day"),r.get("resource"));
            b.put("spendMinor",number(r.get("spend")));
            b.put("spendRecorded",true);
        }
        args.clear();
        where=f.where("c","cohort_day",true,args);
        resource=f.dramaView()?"CAST(c.operator_id AS CHAR)":f.resource("c");
        for(Map<String,Object> r:jdbc.queryForList("SELECT c.operator_id,c.cohort_day,"+resource+
                " resource,COUNT(*) customers FROM "+CUSTOMERS+where+" GROUP BY c.operator_id,c.cohort_day,resource",args.toArray())){
            row(batches,r.get("operator_id"),r.get("cohort_day"),r.get("resource")).put("customers",number(r.get("customers")));
        }
        for(Map<String,Object> r:dailyRecharges(f,history)){
            Map<String,Object> b=row(batches,r.get("operator_id"),r.get("day"),r.get(f.dramaView()?"operator_id":"resource"));
            b.put("firstRevenueMinor",number(b.get("firstRevenueMinor"))+number(r.get("revenueMinor")));
        }
        return dailyRoiRows(batches.values());
    }

    private List<Map<String,Object>> dailyRoiRows(Collection<Map<String,Object>> batches){
        Map<String,Map<String,Object>> dates=new TreeMap<>(Collections.reverseOrder());
        Map<String,RoiBasis> bases=new HashMap<>();
        for(Map<String,Object> batch:batches) {
            boolean recorded=Boolean.TRUE.equals(batch.get("spendRecorded"));
            long customers=number(batch.get("customers")),active=number(batch.get("firstRevenueMinor"));
            if(!recorded && customers==0 && active==0)continue;
            String date=str(batch.get("day"));
            Map<String,Object> row=roiDate(dates,date);
            bases.computeIfAbsent(date,k->new RoiBasis()).add(batch);
            if(recorded){
                row.put("spendRecorded",true);
                row.put("spendMinor",number(row.get("spendMinor"))+number(batch.get("spendMinor")));
            }
            row.put("customers",number(row.get("customers"))+customers);
            row.put("revenue0",number(row.get("revenue0"))+active);
        }
        dates.forEach((date,row)->{
            RoiBasis basis=bases.get(date);
            boolean ended=date.compareTo(basis.today)<0;
            String state=!ended?"TODAY":basis.missing>0?(basis.checked>0?"PARTIAL":"MISSING"):basis.spend==0?"ZERO":"CHECKED";
            row.put("spendState",state);
            row.put("windows",Collections.singletonList(map("dayIndex",0,"revenueMinor",number(row.remove("revenue0")),
                "checkedRevenueMinor",basis.revenue,"spendMinor",basis.spend,"roi",ratio(basis.revenue,basis.spend),"mature",ended)));
        });
        return new ArrayList<>(dates.values());
    }
    @SuppressWarnings("unchecked") private List<Map<String,Object>> roiWindows(Map<String,Object> row){return (List<Map<String,Object>>)row.get("windows");}
    private Map<String,Object> roiTotals(List<Map<String,Object>> rows){
        long spend=0,customers=0,checkedSpend=0,checkedRevenue=0,endedRevenue=0,todayRevenue=0;
        int checked=0,missing=0,today=0;
        for(Map<String,Object> r:rows){
            spend+=number(r.get("spendMinor"));
            customers+=number(r.get("customers"));
            Map<String,Object> w=roiWindows(r).get(0);
            if(!Boolean.TRUE.equals(w.get("mature"))){
                todayRevenue+=number(w.get("revenueMinor"));
                today++;
                continue;
            }
            endedRevenue+=number(w.get("revenueMinor"));
            if("MISSING".equals(r.get("spendState"))||"PARTIAL".equals(r.get("spendState")))missing++;
            if(!Boolean.TRUE.equals(r.get("spendRecorded")))continue;
            checked++;
            checkedSpend+=number(w.get("spendMinor"));
            checkedRevenue+=number(w.get("checkedRevenueMinor"));
        }
        Map<String,Object> total=map("dayIndex",0,"spendMinor",checkedSpend,"revenueMinor",endedRevenue,
            "checkedRevenueMinor",checkedRevenue,"todayRevenueMinor",todayRevenue,"missingRevenueMinor",endedRevenue-checkedRevenue,
            "roi",ratio(checkedRevenue,checkedSpend),"matureBatches",checked,"pendingBatches",today,"missingDays",missing);
        return map("spendMinor",spend,"customers",customers,"windows",Collections.singletonList(total));
    }
    @Override @Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ) public Map<String,Object> roiSummary(Map<String,String> q,MarketingScope scope){
        Filter f=new Filter(q,scope);
        History history=history(f,q);
        return roiView(f,history,roiDates(f,history),f.page,f.size);
    }
    private Map<String,Object> roiView(Filter f,History history,List<Map<String,Object>> rows,int page,int size){
        int start=Math.min(rows.size(),(page-1)*size),end=Math.min(rows.size(),start+size);
        Map<String,Object> result=map("items",rows.subList(start,end),"summary",roiTotals(rows),"total",rows.size(),"page",page,"pageSize",size,"days",ROI_DAYS,"currency",f.currency,"from",f.from.toString(),"to",f.to.toString(),"timeZone","UTC−7","note",f.activeOnly?OPERATOR_ROI_NOTE:ROI_NOTE);
        if(history!=null)result.put("historyAsOf",history.built.toString());
        return result;
    }
    @Override @Transactional(readOnly=true) public String exportRoiSummary(Map<String,String> q,MarketingScope scope){
        Filter f=new Filter(q,scope);List<Map<String,Object>> rows=roiDates(f,null);StringBuilder csv=new StringBuilder("\uFEFF");
        List<String> headers=new ArrayList<>(Arrays.asList("日期 UTC−7","消耗","新增客户"));for(int n:ROI_DAYS){String label=n==0?"ROI":"ROI"+n;headers.addAll(Arrays.asList(label+" 回报率",label+" 全部到账",label+" 统计状态",label+" 计算消耗",label+" 已核对到账"));}line(csv,headers);
        for(Map<String,Object> r:rows)roiCsvLine(csv,r,false);Map<String,Object> total=roiTotals(rows);total.put("day","合计（ROI 只计已核对批次）");roiCsvLine(csv,total,true);
        line(csv,Arrays.asList("币种",f.currency,"金额单位：元（对应币种）","时区 UTC−7"));line(csv,Collections.singletonList(f.activeOnly?OPERATOR_ROI_NOTE:ROI_NOTE));return csv.toString();
    }
    private String major(Object value){return BigDecimal.valueOf(number(value),2).toPlainString();}
    private void roiCsvLine(StringBuilder csv,Map<String,Object> r,boolean summary){
        String amount=Boolean.FALSE.equals(r.get("spendRecorded"))?"—":major(r.get("spendMinor"));
        List<String> cells=new ArrayList<>(Arrays.asList(str(r.get("day")),amount,str(r.get("customers"))));
        for(Map<String,Object> w:roiWindows(r)){
            Object ratio=w.get("roi");
            String state;
            if(summary)state="已核对 "+w.get("matureBatches")+" 天 / 有缺项 "+w.get("missingDays")+" 天 / 统计中 "+w.get("pendingBatches")+" 天";
            else switch(str(r.get("spendState"))){
                case "MISSING": state="历史未录";break;
                case "PARTIAL": state="部分未录";break;
                case "ZERO": state="已确认零消耗";break;
                case "TODAY": state="统计中";break;
                default: state="已核对";
            }
            long receipts=number(w.get("revenueMinor"))+number(w.get("todayRevenueMinor"));
            cells.addAll(Arrays.asList(ratio==null?"—":((BigDecimal)ratio).movePointRight(2).setScale(2,RoundingMode.HALF_UP)+"%",
                major(receipts),state,major(w.get("spendMinor")),major(w.get("checkedRevenueMinor"))));
        }
        line(csv,cells);
    }
    @Override @Transactional(readOnly=true) public Map<String,Object> payments(Map<String,String> q,MarketingScope scope){
        Filter f=new Filter(q,scope);List<Object> args=new ArrayList<>();String receipts=orderBatchReceipts(f,f.from,f.to,args);
        String where = WITHIN_BATCH_WINDOW;
        boolean receiptWindow = q.containsKey("dayFrom") || q.containsKey("dayTo");
        String receiptType = q.getOrDefault("receiptType","");
        boolean legacyRenewalOnly = receiptWindow && !f.paidDay && receiptType.isEmpty();
        if (f.activeOnly && (legacyRenewalOnly || !Arrays.asList("","ALL","INITIAL").contains(receiptType)))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,MarketingMetricAccess.DENIED);
        long total;
        Map<String,Object> summary = null;
        if (receiptWindow) {
            int from = receiptDay(q.get("dayFrom")), to = receiptDay(q.get("dayTo"));
            if (!f.from.equals(f.to) || from > to) throw bad("请选择单个订单创建日及有效的回款区间");
            // Legacy clients request renewals only. Updated heatmap cells include both kinds of receipts.
            if (!f.activeOnly && !f.paidDay && !"ALL".equals(receiptType)) where += " AND r.charge_type='RENEWAL'";
            where += " AND r.paid_at>=? AND r.paid_at<?";
            args.add(AdminTime.utcStart(f.from.plusDays(from)));
            args.add(AdminTime.utcStart(f.from.plusDays(to + 1)));
            summary = jdbc.queryForMap(receipts+" SELECT COUNT(*) AS orders,COUNT(DISTINCT r.subject) AS customers,"+
                "COALESCE(SUM(r.price_minor),0) AS revenueMinor"+
                (f.activeOnly?"":",COALESCE(SUM(CASE WHEN r.charge_type='RENEWAL' THEN r.price_minor ELSE 0 END),0) AS renewalMinor")+
                where,args.toArray());
            summary.put("initialMinor",number(summary.get("revenueMinor"))-number(summary.get("renewalMinor")));
            total = number(summary.get("orders"));
        } else {
            total = jdbc.queryForObject(receipts+" SELECT COUNT(*)"+where,Long.class,args.toArray());
        }
        int page = receiptWindow ? Math.min(f.page, (int)Math.max(1,(total + f.size - 1)/f.size)) : f.page;
        String details = receiptWindow ?
            ",r.first_paid_at,(SELECT NULLIF(TRIM(u.email),'') FROM nova_user u WHERE u.subject=r.subject) AS email" : "";
        if(f.paidDay)details+=",r.order_created_at,r.traffic_id,(SELECT op.name FROM nova_ad_operator op WHERE op.id=r.operator_id) operator_name";
        List<Map<String,Object>> items=jdbc.queryForList(receipts+
            " SELECT r.id,r.subject,r.title,r.price_minor,r.currency,r.paid_at,r.charge_type,r.operator_id,"+
            (receiptWindow?"":"r.account_id,")+"r.drama_id,r.batch_day cohort_day"+details+
            where+" ORDER BY r.paid_at DESC,r.id LIMIT ? OFFSET ?",append(args,f.size,(page-1)*f.size));
        for(Map<String,Object> r:items)r.put("cohort_day",str(r.get("cohort_day")));
        AdminTime.utcRows(items,"paid_at","first_paid_at","order_created_at");
        Map<String,Object> result = map("items",items,"total",total,"page",page,"pageSize",f.size,
            "note",f.paidDay?"按 UTC−7 付款日统计主动付款，含复购。":"所选批次 365 天内的成功付款，按到账时间降序。日期按 UTC−7 展示。");
        if (receiptWindow) result.put("summary",summary);
        return result;
    }

    @Override @Transactional(readOnly=true) public Map<String,Object> paymentCustomers(Map<String,String> q,MarketingScope scope){
        Filter f=new Filter(q,scope);
        if(!f.from.equals(f.to))throw bad("请选择单个订单创建日");
        List<Object> args=new ArrayList<>();
        String batches=orderBatches(f,f.from,f.to,args);
        Map<String,Object> counts=jdbc.queryForMap(batches+" SELECT COUNT(DISTINCT r.subject) customers,COUNT(*) orders"+
            ORIGINAL_BATCH_PAYMENTS,args.toArray());
        long total=number(counts.get("customers"));
        int page=Pagination.current(f.page,f.size,total);
        List<Map<String,Object>> items=jdbc.queryForList(batches+
            " SELECT p.subject,u.display_name,NULLIF(TRIM(u.email),'') email,p.orders,p.revenueMinor FROM ("+
            " SELECT r.subject,COUNT(*) orders,SUM(r.price_minor) revenueMinor,MAX(r.paid_at) last_paid_at"+
            ORIGINAL_BATCH_PAYMENTS+" GROUP BY r.subject ORDER BY last_paid_at DESC,r.subject LIMIT ? OFFSET ?"+
            ") p LEFT JOIN nova_user u ON u.subject=p.subject ORDER BY p.last_paid_at DESC,p.subject",
            append(args,f.size,(page-1)*f.size));
        return map("items",items,"total",total,"paidOrders",number(counts.get("orders")),"page",page,"pageSize",f.size);
    }

    private static int receiptDay(String value) {
        if (value == null || !value.matches("[0-9]{1,3}")) throw bad("回款区间须为 D0 至 D364 的整天");
        int day = Integer.parseInt(value);
        if (day > 364) throw bad("回款区间须为 D0 至 D364 的整天");
        return day;
    }
    @Override public Map<String,Object> settings(){return jdbc.queryForMap("SELECT profit_roi profitRoi,watch_band watchBand,zero_revenue_minor zeroRevenueMinor,high_spend_minor highSpendMinor,low_roi lowRoi FROM nova_marketing_settings WHERE id=1");}
    @Override public void saveSettings(Map<String,Object> v){
        BigDecimal max=new BigDecimal("100000"),profit=decimal(v.get("profitRoi"),"盈利阈值",max),band=decimal(v.get("watchBand"),"观望区间",max),low=decimal(v.get("lowRoi"),"低 ROI 阈值",max);
        if(band.compareTo(profit)>0)throw bad("观望区间不能大于盈利阈值");
        jdbc.update("UPDATE nova_marketing_settings SET profit_roi=?,watch_band=?,low_roi=?,zero_revenue_minor=?,high_spend_minor=? WHERE id=1",profit.setScale(4,RoundingMode.HALF_UP),band.setScale(4,RoundingMode.HALF_UP),low.setScale(4,RoundingMode.HALF_UP),money(v.get("zeroRevenue"),"零消耗回款预警金额"),money(v.get("highSpend"),"高消耗预警金额"));
    }
    @Override @Transactional(readOnly=true) public String export(Map<String,String> q,MarketingScope scope){
        Filter f=new Filter(q,scope);List<Map<String,Object>> rows=rows(f,!f.activeOnly,settings(),null);List<String> fields=new ArrayList<>(Arrays.asList("day","operatorName","resourceId","label","spendMinor","cumulativeSpendMinor","customers","firstRevenueMinor","firstRoi","sameDayRevenueMinor","return365Minor","health"));if(!f.activeOnly)fields.addAll(Arrays.asList("lifetimeRevenueMinor","totalRoi","retainedCustomers"));
        sortReport(rows,q,!f.activeOnly);
        fields.addAll(Arrays.asList("previousSpendMinor","spendChange","spendUpdatedAt","spendRecorded"));
        if(!str(q.get("columns")).isEmpty()){List<String> selected=new ArrayList<>();for(String field:q.get("columns").split(",")){if(!fields.contains(field))throw bad("导出列无效或无权查看");if(!selected.contains(field))selected.add(field);}fields=selected;}
        StringBuilder csv=new StringBuilder("\uFEFF");line(csv,fields);for(Map<String,Object> r:rows){List<String> cells=new ArrayList<>();for(String field:fields)cells.add("spendMinor".equals(field)&&!Boolean.TRUE.equals(r.get("spendRecorded"))?"":str(r.get(field)));line(csv,cells);}line(csv,Arrays.asList("币种",f.currency,"金额单位：最小货币单位（分）","时区 UTC−7"));line(csv,Collections.singletonList(f.activeOnly?OPERATOR_NOTE:NOTE));
        line(csv,Collections.singletonList("ROI 仅使用已结束且已录消耗的账户批次，剧集消耗仅供对账。"+
            (f.activeOnly?"仅按实际支付日汇总主动充值。":"充值按实际支付日汇总并排除自动续订。")));
        return csv.toString();
    }

    private Map<String,Object> freshness(List<Map<String,Object>> rows){
        int missing=0;String last="";
        for(Map<String,Object> r:rows){if("MISSING".equals(r.get("spendState")))missing++;String at=str(r.get("spendUpdatedAt"));if(at.compareTo(last)>0)last=at;}
        return map("missingSpendBatches",missing,"lastSpendUpdatedAt",last.isEmpty()?null:last,"basis","仅提示已结束且有客户或主动充值的未录批次");
    }
    private List<Map<String,Object>> comparison(List<Map<String,Object>> rows,boolean dramaView,Map<String,Object> rules){
        Map<String,Map<String,Object>> resources=new LinkedHashMap<>();
        Map<String,RoiBasis> bases=new HashMap<>();
        for(Map<String,Object> r:rows){
            String id=key(r.get("operatorId"),"",r.get("resourceId"));
            Map<String,Object> item=resources.computeIfAbsent(id,k->map("operatorId",r.get("operatorId"),"resourceId",r.get("resourceId"),
                "operatorName",r.get("operatorName"),"label",r.get("label")));
            for(String field:Arrays.asList("spendMinor","firstRevenueMinor","return365Minor"))
                item.put(field,number(item.get(field))+number(r.get(field)));
            bases.computeIfAbsent(id,k->new RoiBasis()).add(r);
        }
        resources.forEach((id,r)->{
            if(!dramaView)bases.get(id).put(r,false);
            decorate(r,rules,false,dramaView);
        });
        return new ArrayList<>(resources.values());
    }
    /** Count formal registrations separately from guest checkout activations. */
    private void addRegistrations(Filter f,Map<String,Map<String,Object>> dates) {
        List<Object> args=new ArrayList<>(Arrays.asList(AdminTime.epochStart(f.from),AdminTime.epochStart(f.to.plusDays(1))));
        String filter=f.where("signups","day",false,args);
        String member="SELECT "+AdminTime.sqlDay("TIMESTAMPADD(SECOND,UNIX_TIMESTAMP(u.created_at),'1970-01-01 00:00:00')")+
            " day,COALESCE(l.operator_id,0) operator_id,TRIM(l.account) account_id,l.drama_id"+
            RegistrationSql.FORMAL_LINKS;
        for(Map<String,Object> row:jdbc.queryForList("SELECT signups.day,COUNT(*) registrations FROM ("+member+
                ") signups"+filter+" GROUP BY signups.day",args.toArray()))
            roiDate(dates,str(row.get("day"))).put("registrations",number(row.get("registrations")));
    }
    @Override @Transactional(readOnly=true) public Map<String,Object> heatmap(Map<String,String> q,MarketingScope scope){
        Filter f=new Filter(q,scope);
        Map<String,Map<String,Object>> dates=new TreeMap<>(Collections.reverseOrder());
        boolean byDrama=f.drama!=null || ("DRAMA".equals(f.dimension) && f.exactResource!=null);
        if(!byDrama){
            List<Object> spendArgs=new ArrayList<>();
            String where=f.where("s","spend_day",true,spendArgs)+" AND s.dimension='ACCOUNT' AND s.currency=?";
            spendArgs.add(f.currency);
            for(Map<String,Object> spend:jdbc.queryForList("SELECT s.spend_day,SUM(s.amount_minor) amount FROM nova_marketing_spend s"+
                    where+" GROUP BY s.spend_day",spendArgs.toArray())){
                Map<String,Object> date=roiDate(dates,str(spend.get("spend_day")));
                date.put("spendMinor",number(spend.get("amount")));
                date.put("spendRecorded",true);
            }
        }
        if(f.paidDay)addRegistrations(f,dates);
        else {
            List<Object> customerArgs=new ArrayList<>();
            String customerDay=f.acquisition?AdminTime.sqlDay("v.created_at"):"c.cohort_day";
            String source=f.acquisition?"nova_marketing_cohort c JOIN nova_ad_visit v ON v.id=c.first_visit":CUSTOMERS;
            String customerFilter=f.where("c","cohort_day",false,customerArgs);
            if(f.acquisition){
                customerFilter+=" AND v.created_at>=? AND v.created_at<?";
                customerArgs.add(AdminTime.utcStart(f.from));
                customerArgs.add(AdminTime.utcStart(f.to.plusDays(1)));
            }else{
                customerFilter+=" AND c.cohort_day BETWEEN ? AND ?";
                customerArgs.add(f.from);customerArgs.add(f.to);
            }
            for(Map<String,Object> fact:jdbc.queryForList("SELECT "+customerDay+" batch_day,COUNT(*) customers FROM "+source+
                    customerFilter+" GROUP BY batch_day",customerArgs.toArray()))
                roiDate(dates,str(fact.get("batch_day"))).put("customers",number(fact.get("customers")));
        }
        List<Object> batchArgs=new ArrayList<>();String batches=orderBatches(f,f.from,f.to,batchArgs);
        for(Object date:jdbc.queryForList(batches+" SELECT DISTINCT batch_day FROM order_batches",java.sql.Date.class,batchArgs.toArray()))
            roiDate(dates,str(date));
        List<Map<String,Object>> all=new ArrayList<>(dates.values());int limit=Math.min(f.size,20),start=Math.min(all.size(),(f.page-1)*limit),end=Math.min(all.size(),start+limit);List<Map<String,Object>> selected=all.subList(start,end);
        int[][] bounds=f.paidDay?new int[][]{{0,0}}:new int[][]{{0,0},{1,3},{4,7},{8,14},{15,21},{22,30},{31,60},{61,90},{91,180},{181,364}};
        List<Map<String,Object>> windows=new ArrayList<>();for(int[] b:bounds)windows.add(map("from",b[0],"to",b[1],"label",b[0]==b[1]?"D"+b[0]:"D"+b[0]+"–"+b[1]));
        Map<String,Map<Integer,Long>> amounts=new HashMap<>();
        Map<String,Map<String,Object>> originalPayments=new HashMap<>();
        if(!selected.isEmpty()){
            LocalDate from=LocalDate.parse(str(selected.get(selected.size()-1).get("day")));
            LocalDate to=LocalDate.parse(str(selected.get(0).get("day")));
            List<Object> args=new ArrayList<>();String receipts=orderBatchReceipts(f,from,to,args);
            String paidDay=AdminTime.sqlDay("r.paid_at");
            // 收款和消耗分别按批次日汇总。每笔回款无需匹配某个广告账户的消耗记录。
            for(Map<String,Object> r:jdbc.queryForList(receipts+" SELECT r.batch_day,DATEDIFF("+paidDay+",r.batch_day) age,"+
                "SUM(r.price_minor) amount FROM batch_receipts r"+BATCH_PAID_RANGE+" GROUP BY r.batch_day,age",args.toArray())){
                String day=str(r.get("batch_day"));
                amounts.computeIfAbsent(day,key->new HashMap<>()).put((int)number(r.get("age")),number(r.get("amount")));
            }
            if(scope.operatorId==null){
                args.clear();
                String original=orderBatches(f,from,to,args);
                for(Map<String,Object> r:jdbc.queryForList(original+
                    " SELECT r.batch_day,COUNT(DISTINCT r.subject) customers,COUNT(*) orders"+
                    ORIGINAL_BATCH_PAYMENTS+" GROUP BY r.batch_day",args.toArray())){
                    originalPayments.put(str(r.get("batch_day")),r);
                }
            }
        }
        List<Map<String,Object>> result=new ArrayList<>();LocalDate today=AdminTime.today();
        for(Map<String,Object> r:selected){String d=str(r.get("day"));LocalDate date=LocalDate.parse(d);List<Map<String,Object>> cells=new ArrayList<>();Map<Integer,Long> daily=amounts.getOrDefault(d,Collections.emptyMap());
            for(int[] b:bounds){boolean future=date.plusDays(b[0]).isAfter(today);long amount=0;for(int i=b[0];i<=b[1];i++)amount+=daily.getOrDefault(i,0L);cells.add(map("from",b[0],"to",b[1],"revenueMinor",future?null:amount,"future",future,"mature",date.plusDays(b[1]).isBefore(today)));}
            Map<String,Object> item=map("day",d,"spendMinor",r.get("spendMinor"),"spendRecorded",r.get("spendRecorded"),"customers",r.get("customers"),"cells",cells);
            if(f.paidDay)item.put("registrations",number(r.get("registrations")));
            long spend=number(r.get("spendMinor")),cumulative=0;
            if(spend>0)for(int age=0;age<365 && !date.plusDays(age).isAfter(today);age++){
                cumulative+=daily.getOrDefault(age,0L);
                if(cumulative>=spend){item.put("paybackDay",age);break;}
            }
            if(scope.operatorId==null){
                Map<String,Object> counts=originalPayments.getOrDefault(d,Collections.emptyMap());
                item.put("paidCustomers",number(counts.get("customers")));
                item.put("paidOrders",number(counts.get("orders")));
            }
            result.add(item);
        }
        return map("items",result,"windows",windows,"total",all.size(),"page",f.page,"pageSize",Math.min(f.size,20),"generatedAt",Instant.now().toString(),"currency",f.currency,"byDrama",byDrama,"note",f.paidDay?"每日按 UTC−7 到账时间统计。请在同一站点、投手、剧集和币种下核对。":"按 UTC−7 自然日统计 D0 至 D364 的已入账金额。统计中的区间会随到账更新。");
    }
    @Override @Transactional(readOnly=true) public Map<String,Object> renewalInsights(Map<String,String> q){
        Filter f=new Filter(q,MarketingScope.ADMIN);
        List<Object> args=new ArrayList<>();
        if(f.paidDay)throw bad("订阅分析请选择订单创建日或首次获客日");
        String base,prefix="",within="";
        if(q.containsKey("batchBasis")){
            prefix=orderBatches(f,f.from,f.to,args);
            base=" FROM nova_stripe_subscription s JOIN order_batches r ON r.id=s.order_id AND r.subject=s.subject"+
                BATCH_PAID_RANGE+" AND s.environment='live'";
            within=" AND o.subject=linked.subject AND o.mode=linked.mode AND o.paid_at>=DATE_ADD(linked.batch_day,INTERVAL 7 HOUR)"+
                " AND o.paid_at<DATE_ADD(DATE_ADD(linked.batch_day,INTERVAL 365 DAY),INTERVAL 7 HOUR)";
        }else{
            // Older admin bundles use registration cohorts without an explicit date basis.
            args.add(f.currency);
            String w=f.where("c","cohort_day",true,args);
            base=" FROM nova_stripe_subscription s JOIN "+COHORT+" ON c.subject=s.subject"+
                " JOIN nova_payment_order initial ON initial.id=s.order_id AND initial.status='PAID'"+
                " AND initial.mode NOT IN ('mock','stripe_test') AND initial.price_minor>0"+
                " AND initial.paid_at IS NOT NULL AND initial.currency=?"+w+" AND s.environment='live'";
        }
        List<Map<String,Object>> statuses=jdbc.queryForList(prefix+" SELECT s.status,s.cancel_at_period_end cancelAtPeriodEnd,COUNT(*) subscriptions,COUNT(DISTINCT s.subject) customers"+base+" GROUP BY s.status,s.cancel_at_period_end",args.toArray());
        Map<String,Object> totals=jdbc.queryForMap(prefix+" SELECT COUNT(*) subscriptions,COUNT(DISTINCT s.subject) customers,COUNT(DISTINCT CASE WHEN s.status IN ('active','trialing') AND s.cancel_at_period_end=FALSE AND (s.status='trialing' OR s.period_end>UTC_TIMESTAMP(3)) THEN s.subject END) retainedCustomers"+base,args.toArray());
        String ids="SELECT s.id,s.order_id"+(prefix.isEmpty()?"":",r.subject,r.mode,r.batch_day")+base;
        List<Map<String,Object>> facts=jdbc.queryForList(prefix+" SELECT linked.id subscriptionId,o.id orderId,o.price_minor amount,o.paid_at paidAt,IF(o.id=linked.order_id,'INITIAL','RENEWAL') chargeType FROM ("+ids+") linked JOIN nova_payment_order o ON (o.id=linked.order_id OR EXISTS(SELECT 1 FROM nova_stripe_invoice i WHERE i.subscription_id=linked.id AND i.order_id=o.id)) WHERE "+REAL+" AND o.paid_at<=UTC_TIMESTAMP(3) AND o.currency=?"+within+" ORDER BY linked.id,chargeType,o.paid_at,o.id",appendRenewalArgs(args,f.currency));
        Map<Integer,Map<String,Object>> rounds=new TreeMap<>();Map<String,Integer> indices=new HashMap<>();long paid=0;
        for(Map<String,Object> fact:facts){String id=str(fact.get("subscriptionId"));boolean renewal="RENEWAL".equals(str(fact.get("chargeType")));int n=renewal?indices.getOrDefault(id,0)+1:0;indices.put(id,n);Map<String,Object> r=rounds.get(n);if(r==null){r=map("round",n,"subscriptions",0L,"revenueMinor",0L);rounds.put(n,r);}r.put("subscriptions",number(r.get("subscriptions"))+1);r.put("revenueMinor",number(r.get("revenueMinor"))+number(fact.get("amount")));paid+=number(fact.get("amount"));}
        totals.put("revenueMinor",paid);
        return map("summary",totals,"statuses",statuses,"rounds",rounds.values(),"generatedAt",Instant.now().toString(),"currency",f.currency,"note",(prefix.isEmpty()?"按注册批次统计。":"按所选批次统计 D0–D364 的订阅回款，单次购买仅计入热力表。")+"首订为第 0 轮，续订按每份订阅的实际成功扣款顺序计轮，非自然日留存。客户去重，订阅不合并；轮次金额不等于首日 ROI。仅计有明确订阅关联的真实成功付款；失败/未关联付款不混入，未扣退款。");
    }
    private Object[] appendRenewalArgs(List<Object> args,String cur){List<Object> result=new ArrayList<>(args);result.add(cur);return result.toArray();}

    private void line(StringBuilder csv,List<String> values){for(int i=0;i<values.size();i++){if(i>0)csv.append(',');String cell=values.get(i);if(cell.matches("(?s)^[=+@\\-\\t\\r].*"))cell="'"+cell;csv.append('"').append(cell.replace("\"","\"\"")).append('"');}csv.append("\r\n");}
}
