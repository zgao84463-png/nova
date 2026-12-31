package com.shortdrama.service.impl;

import com.shortdrama.utils.AdminTime;
import com.shortdrama.service.*;

import com.shortdrama.config.BillingProperties;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** 投流只读分析：按事实分别聚合，避免多像素回传放大浏览和订单；金额按币种隔离。 */
@Service("trafficAnalyticsService")
public class TrafficAnalyticsServiceImpl implements TrafficAnalyticsService {
    private final JdbcTemplate jdbc;
    private final BillingProperties billing;
    private final MarketingAnalyticsService marketing;
    private final OperatorPermissionService permissions;
    public TrafficAnalyticsServiceImpl(JdbcTemplate jdbc, BillingProperties billing, MarketingAnalyticsService marketing,
                                       OperatorPermissionService permissions) {
        this.jdbc=jdbc;this.billing=billing;this.marketing=marketing;this.permissions=permissions;
    }
    private static void bad(String msg) { throw new ResponseStatusException(HttpStatus.BAD_REQUEST,msg); }
    /** 所有 SQL 值参数化；仅允许预定义维度、排序和明细类型进入 SQL 结构。 */
    
    private static class Query {
        String sql;final List<Object> args=new ArrayList<>();
        Query(String sql){this.sql=sql;}
        void add(String clause,Object value){sql+=clause;args.add(value);}
    }
    private String json(String key) { return "COALESCE(NULLIF(JSON_UNQUOTE(JSON_EXTRACT(v.params,'$."+key+"')),''),'未提供')"; }
    private void range(Query q,String column,Filter f) { q.add(" AND "+column+">=?",AdminTime.utcStart(f.from));q.add(" AND "+column+"<?",AdminTime.utcStart(f.to.plusDays(1))); }
    /** 筛选访问触点；软删除链接仍纳入历史分析。投手/账户来自链接的当前配置。 */
    private void attribution(Query q,Filter f) {
        if(!f.get("operatorId").isEmpty())q.add(" AND l.operator_id=?",f.get("operatorId"));
        String[][] fields={{"platform","l.platform"},{"linkId","l.id"},{"productId","l.product_id"},{"dramaId","l.drama_id"},{"operator","COALESCE(NULLIF(l.operator_name,''),'未设置')"},{"account","COALESCE(NULLIF(l.account,''),'未设置')"}};
        for(String[] item:fields)if(!f.get(item[0]).isEmpty())q.add(" AND "+item[1]+"=?",f.get(item[0]));
        for(String k:Arrays.asList("campaign_id","adset_id","ad_id"))if(!f.get(k).isEmpty())q.add(" AND "+json(k)+"=?",f.get(k));
        if(!f.get("q").isEmpty()) { q.sql+=" AND (l.name LIKE ? OR l.traffic_id LIKE ? OR l.account LIKE ? OR l.operator_name LIKE ?)";for(int i=0;i<4;i++)q.args.add("%"+f.get("q")+"%"); }
    }
    private static boolean activeOnly(Filter f) {
        return "true".equals(f.get("initialPaymentsOnly"));
    }
    private void payment(Query q,String alias,Filter f) { q.add(" AND "+alias+".currency=?",f.currency);q.sql+=" AND "+alias+".mode NOT IN ('mock','stripe_test')";if(activeOnly(f))q.sql+=" AND "+SubmittedCardPayment.activePurchase(alias); }
    private void eventPayments(Query q,String orderId,Filter f) {if(activeOnly(f))q.sql+=" AND NOT EXISTS (SELECT 1 FROM nova_payment_order hidden_payment WHERE hidden_payment.id="+orderId+" AND NOT ("+SubmittedCardPayment.activePurchase("hidden_payment")+"))";}
    /** 合并有界事实行：下单按创建时间、收入按支付时间，行为按发生时间。 */
    private static final String SETTLED=SubmittedCardPayment.SETTLED;
    private static final String CHARGE="CASE WHEN "+SubmittedCardPayment.autoRenewal("o")+" THEN 'RENEWAL' ELSE o.charge_type END";
    private Query facts(Filter f) {
        Query v=new Query("SELECT id AS visit_id,'VISIT' AS metric,'' AS subject,0 AS amount,'' AS mode,'' AS kind,'' AS charge_type,created_at AS happened,NULL AS manual_link FROM nova_ad_visit WHERE 1=1");range(v,"created_at",f);
        Query e=new Query("SELECT visit_id,event_name,subject,0,mode,'','',created_at,NULL FROM nova_ad_event e WHERE 1=1");range(e,"created_at",f);eventPayments(e,"e.order_id",f);
        // Match the registration shown in user search and marketing. A later login cannot take credit.
        Query r=new Query("SELECT IF(ma.subject IS NULL,signup.id,NULL),'MEMBER_REGISTERED',u.subject,0,'','','',"+
            "TIMESTAMPADD(SECOND,UNIX_TIMESTAMP(u.created_at),'1970-01-01 00:00:00'),ma.link_id"+
            RegistrationSql.FORMAL_FROM+RegistrationSql.FORMAL_RANGE);
        r.args.add(AdminTime.epochStart(f.from));
        r.args.add(AdminTime.epochStart(f.to.plusDays(1)));
        Query o=new Query("SELECT a.visit_id,'ORDER',o.subject,0,o.mode,o.kind,"+CHARGE+",o.created_at,NULL FROM nova_ad_order a JOIN nova_payment_order o ON o.id=a.order_id WHERE "+SubmittedCardPayment.STATISTICAL_ORDER);range(o,"o.created_at",f);payment(o,"o",f);
        Query p=new Query("SELECT a.visit_id,'PAID',o.subject,o.price_minor,o.mode,o.kind,"+CHARGE+",o.paid_at,NULL FROM nova_ad_order a JOIN nova_payment_order o ON o.id=a.order_id WHERE "+SETTLED);range(p,"o.paid_at",f);payment(p,"o",f);
        // Manual records contribute real registrations and orders only. No visit, click, or pixel event is generated.
        String manual=" FROM nova_manual_attribution m JOIN nova_payment_order o ON o.subject=m.subject WHERE NOT EXISTS (SELECT 1 FROM nova_ad_order a WHERE a.order_id=o.id) AND ";
        Query mo=new Query("SELECT NULL,'ORDER',o.subject,0,o.mode,o.kind,"+CHARGE+",o.created_at,m.link_id"+manual+SubmittedCardPayment.STATISTICAL_ORDER);
        range(mo,"o.created_at",f);payment(mo,"o",f);
        Query mp=new Query("SELECT NULL,'PAID',o.subject,o.price_minor,o.mode,o.kind,"+CHARGE+",o.paid_at,m.link_id"+manual+SETTLED);
        range(mp,"o.paid_at",f);payment(mp,"o",f);
        Query q=new Query(" FROM ("+v.sql+" UNION ALL "+e.sql+" UNION ALL "+r.sql+" UNION ALL "+o.sql+" UNION ALL "+p.sql+
            " UNION ALL "+mo.sql+" UNION ALL "+mp.sql+") f LEFT JOIN nova_ad_visit v ON v.id=f.visit_id JOIN nova_ad_link l ON l.id=COALESCE(v.link_id,f.manual_link) "+
            "WHERE 1=1");
        for(Query sub:Arrays.asList(v,e,r,o,p,mo,mp))q.args.addAll(sub.args);attribution(q,f);return q;
    }
    private String metrics(Filter f) {
        String business="f.metric='PAID' AND f.mode NOT IN ('mock','stripe_test')";
        // The trend CSV uses the response keys. Omit private columns from the SQL projection.
        String renewalColumns=activeOnly(f)?"":
          "SUM(f.metric='ORDER' AND f.charge_type='RENEWAL') AS submittedRenewalOrders,"+
          "SUM("+business+" AND f.charge_type='RENEWAL') AS paidRenewalOrders,"+
          "COUNT(DISTINCT CASE WHEN "+business+" AND f.charge_type='RENEWAL' THEN f.subject END) AS paidRenewalUsers,";
        return "SUM(f.metric='VISIT') AS visits,COUNT(DISTINCT CASE WHEN f.metric='VISIT' THEN v.visitor_id END) AS visitors,"+
          "SUM(f.metric='ViewContent') AS views,COUNT(DISTINCT CASE WHEN f.metric='ViewContent' THEN v.visitor_id END) AS viewers,"+
          "COUNT(DISTINCT CASE WHEN f.metric='MEMBER_REGISTERED' THEN f.subject END) AS registrations,SUM(f.metric='LoginPopupView') AS loginPopupViews,"+
          "SUM(f.metric='PaywallView') AS paywalls,COUNT(DISTINCT CASE WHEN f.metric='PaywallView' THEN v.visitor_id END) AS paywallUsers,"+
          "SUM(f.metric='ORDER') AS orders,COUNT(DISTINCT CASE WHEN f.metric='ORDER' THEN f.subject END) AS checkoutUsers,"+
          "SUM("+business+") AS paidOrders,COUNT(DISTINCT CASE WHEN "+business+" THEN f.subject END) AS paidUsers,"+
          renewalColumns+
          "SUM(CASE WHEN "+business+" THEN f.amount ELSE 0 END) AS revenueMinor,"+
          "SUM(f.metric='PAID' AND f.mode NOT IN ('mock','stripe_test')) AS realOrders,SUM(CASE WHEN f.metric='PAID' AND f.mode NOT IN ('mock','stripe_test') THEN f.amount ELSE 0 END) AS realRevenueMinor,"+
          "SUM(f.metric='PAID' AND f.mode IN ('mock','stripe_test')) AS mockOrders,SUM(CASE WHEN f.metric='PAID' AND f.mode IN ('mock','stripe_test') THEN f.amount ELSE 0 END) AS mockRevenueMinor,"+
          "SUM("+business+" AND f.kind='COINS') AS coinOrders,SUM("+business+" AND f.kind='TIME') AS timeOrders";
    }
    private static final String PAID_IN_WINDOW = "o.status='PAID' AND o.paid_at>=? AND o.paid_at<?";

    private Map<String,Object> chargeRates(Filter f) {
        LocalDateTime start=AdminTime.utcStart(f.from),end=AdminTime.utcStart(f.to.plusDays(1));
        boolean scoped=activeOnly(f);
        Query initial=new Query(
            "SELECT COUNT(*) AS firstChargeAttempts,COUNT(CASE WHEN "+PAID_IN_WINDOW+
            " THEN 1 END) AS firstChargePaid FROM nova_payment_order o "+
            "WHERE o.mode='stripe' AND o.currency=? AND ("+SubmittedCardPayment.CHECKOUT_ORDER+") "+
            "AND ((o.created_at>=? AND o.created_at<?) OR ("+PAID_IN_WINDOW+"))");
        Collections.addAll(initial.args,start,end,f.currency,start,end,start,end);
        if(scoped){
            initial.sql+=" AND EXISTS (SELECT 1 FROM nova_payment_order scoped_order"+
                ManualAttributionServiceImpl.ORDER_JOINS.replace("=o.","=scoped_order.")+" WHERE scoped_order.id=o.id AND l.id IS NOT NULL";
            attribution(initial,f);
            initial.sql+=")";
        }
        Map<String,Object> first=jdbc.queryForMap(initial.sql,initial.args.toArray());
        if(!scoped){
            first.putAll(renewalRates(f,start,end));
            first.put("paybackForecast",paybackForecast(f,start,end));
        }
        return first;
    }

    /** 续费失败通常没有本地续费订单。用 Stripe 账单合并失败事件和最终成功。 */
    private Map<String,Object> renewalRates(Filter filter,LocalDateTime start,LocalDateTime end) {
        // 对账只标记命中上方成交筛选的订单。不能先筛掉其他订单，否则会改变全站分母和首次尝试日。
        Query selected=new Query("SELECT o.id FROM nova_payment_order o"+ManualAttributionServiceImpl.ORDER_JOINS+
            " WHERE l.id IS NOT NULL AND "+SETTLED+" AND o.mode='stripe' AND o.currency=?");
        selected.args.add(filter.currency);
        range(selected,"o.paid_at",filter);
        attribution(selected,filter);
        Collections.addAll(selected.args,filter.currency,end,filter.currency,end,start,start,start,start);
        List<Map<String,Object>> rows=jdbc.queryForList(
            "WITH selected_orders AS ("+selected.sql+"), failed AS ("+
            " SELECT f.invoice_id,MIN(COALESCE(NULLIF(f.subscription_id,''),NULLIF(c.subscription_id,''))) AS subscription_id,"+
            " CASE WHEN COUNT(DISTINCT CASE WHEN original.charge_type='INITIAL' AND original.mode='stripe' THEN original.id END)=1"+
            " THEN MIN(CASE WHEN original.charge_type='INITIAL' AND original.mode='stripe' THEN original.id END) END AS original_id,"+
            " MIN(f.happened_at) AS attempted_at"+
            " FROM nova_payment_failure f LEFT JOIN nova_payment_order original ON original.id=f.order_id"+
            " LEFT JOIN nova_stripe_checkout c ON c.order_id=original.id AND c.environment='live'"+
            " WHERE f.environment='live' AND f.source='STRIPE' AND f.stage='RENEWAL'"+
            " AND f.invoice_id REGEXP '^in_[A-Za-z0-9]+$'"+
            " AND COALESCE(NULLIF(f.currency,''),original.currency)=? AND f.happened_at<?"+
            " AND COALESCE(f.amount_minor,original.renewal_price_minor,original.price_minor)>0"+
            " AND ((f.event_type='invoice.payment_failed' AND (f.attempt_count>0 OR f.error_type='card_error'"+
            "   OR f.decline_code<>'' OR f.code='card_declined' OR f.payment_intent_id REGEXP '^pi_[A-Za-z0-9]+$'))"+
            " OR (f.event_type='invoice.payment_action_required' AND f.payment_intent_id REGEXP '^pi_[A-Za-z0-9]+$'))"+
            " GROUP BY f.invoice_id"+
            " HAVING COUNT(DISTINCT COALESCE(NULLIF(f.subscription_id,''),NULLIF(c.subscription_id,'')))<=1"+
            "), paid AS ("+
            " SELECT COALESCE(NULLIF(i.id,''),CASE WHEN o.request_key REGEXP '^in_[A-Za-z0-9]+$' THEN o.request_key END,"+
            "   CONCAT('order:',o.id)) AS invoice_id,"+
            " COALESCE(NULLIF(i.subscription_id,''),NULLIF(c.subscription_id,'')) AS subscription_id,"+
            " o.id AS order_id,o.paid_at"+
            " FROM nova_payment_order o LEFT JOIN nova_stripe_invoice i ON i.order_id=o.id"+
            " LEFT JOIN nova_stripe_checkout c ON c.order_id=o.id AND c.environment='live'"+
            " WHERE "+SubmittedCardPayment.autoRenewal("o")+" AND o.mode='stripe' AND o.price_minor>0 AND o.currency=?"+
            " AND o.status='PAID' AND o.paid_at<?"+
            "), attempts AS ("+
            " SELECT p.order_id,p.invoice_id,COALESCE(p.subscription_id,f.subscription_id) AS subscription_id,"+
            " f.original_id,"+
            " LEAST(p.paid_at,COALESCE(f.attempted_at,p.paid_at)) AS attempted_at,p.paid_at"+
            " FROM paid p LEFT JOIN failed f ON f.invoice_id=p.invoice_id"+
            " UNION ALL SELECT NULL,f.invoice_id,f.subscription_id,f.original_id,f.attempted_at,NULL AS paid_at"+
            " FROM failed f WHERE NOT EXISTS (SELECT 1 FROM paid p WHERE p.invoice_id=f.invoice_id)"+
            "), invoices AS ("+
            " SELECT invoice_id,CASE WHEN COUNT(DISTINCT subscription_id)=1 THEN MIN(subscription_id) END AS subscription_id,"+
            " MIN(original_id) AS original_id,"+
            " MIN(attempted_at) AS attempted_at,MIN(paid_at) AS paid_at"+
            ", MAX(s.id IS NOT NULL) AS in_scope"+
            " FROM attempts a LEFT JOIN selected_orders s ON s.id=a.order_id GROUP BY invoice_id"+
            "), original_links AS ("+
            " SELECT id AS subscription_id,order_id FROM nova_stripe_subscription WHERE environment='live'"+
            " UNION ALL SELECT c.subscription_id,c.order_id FROM nova_stripe_checkout c"+
            " JOIN nova_payment_order o ON o.id=c.order_id AND "+SubmittedCardPayment.activePurchase("o")+" AND o.mode='stripe' "+
            " WHERE c.environment='live' AND NULLIF(c.subscription_id,'') IS NOT NULL"+
            " UNION ALL SELECT i.subscription_id,i.order_id FROM nova_stripe_invoice i"+
            " JOIN nova_payment_order o ON o.id=i.order_id AND "+SubmittedCardPayment.activePurchase("o")+" AND o.mode='stripe' "+
            "), origins AS ("+
            " SELECT subscription_id,MIN(order_id) AS original_id,COUNT(DISTINCT order_id) AS matches"+
            " FROM original_links GROUP BY subscription_id"+
            "), per_order AS ("+
            " SELECT CASE WHEN l.matches IS NULL THEN i.original_id WHEN l.matches=1"+
            " AND (i.original_id IS NULL OR i.original_id=l.original_id) THEN l.original_id END AS parent_id,"+
            " (i.attempted_at<?) AS carry_in,SUM(i.in_scope) AS selectedPaid,"+
            " COUNT(*) AS attempts,COUNT(CASE WHEN i.paid_at>=? THEN 1 END) AS successes"+
            " FROM invoices i LEFT JOIN origins l ON l.subscription_id=i.subscription_id"+
            " WHERE i.attempted_at>=? OR i.paid_at>=? GROUP BY carry_in,parent_id"+
            ") SELECT carry_in,successes,SUM(attempts) AS attempts,SUM(successes) AS paid,"+
            " SUM(selectedPaid) AS selectedPaid,COUNT(parent_id) AS originalOrders,"+
            " SUM(CASE WHEN parent_id IS NULL THEN successes ELSE 0 END) AS unlinkedPaid,"+
            " SUM(CASE WHEN parent_id IS NULL THEN attempts ELSE 0 END) AS unlinked"+
            " FROM per_order GROUP BY carry_in,successes",
            selected.args.toArray()
        );
        Map<Integer,Long> ordersBySuccesses=new HashMap<>();
        int lastCycle=7;
        long attempts=0,paid=0,unlinked=0,unlinkedPaid=0;
        long priorPaid=0,selectedPrior=0,selectedCurrent=0;
        for(Map<String,Object> row:rows) {
            // 往期发起、本期到账的账单仅参与成交对账，不进入本期发起的成功率和次数分布。
            if(number(row,"carry_in")>0) {
                priorPaid+=number(row,"paid");
                selectedPrior+=number(row,"selectedPaid");
                continue;
            }
            selectedCurrent+=number(row,"selectedPaid");
            unlinkedPaid+=number(row,"unlinkedPaid");
            attempts+=number(row,"attempts");
            paid+=number(row,"paid");
            unlinked+=number(row,"unlinked");
            long originalOrders=number(row,"originalOrders");
            if(originalOrders>0) {
                int successes=((Number)row.get("successes")).intValue();
                ordersBySuccesses.put(successes,originalOrders);
                lastCycle=Math.max(lastCycle,successes);
            }
        }
        List<Map<String,Object>> result=new ArrayList<>(lastCycle);
        long qualifyingOrders=0;
        for(int cycle=lastCycle;cycle>=1;cycle--) {
            qualifyingOrders+=ordersBySuccesses.getOrDefault(cycle,0L);
            result.add(renewalCount(cycle,attempts,qualifyingOrders));
        }
        Collections.reverse(result);
        Map<String,Object> summary=new LinkedHashMap<>();
        summary.put("renewalSuccess",result);
        summary.put("renewalOrders",renewalCount(0,attempts,paid));
        summary.put("unclassifiedRenewalOrders",unlinked);
        Map<String,Long> breakdown=new LinkedHashMap<>();
        breakdown.put("priorPaid",priorPaid);
        breakdown.put("selectedPrior",selectedPrior);
        breakdown.put("selectedCurrent",selectedCurrent);
        breakdown.put("unlinkedPaid",unlinkedPaid);
        breakdown.put("repeatPaid",paid-unlinkedPaid-qualifyingOrders);
        summary.put("renewalBreakdown",breakdown);
        return summary;
    }

    private static long number(Map<String,Object> row,String key) {
        Number value=(Number)row.get(key);
        return value==null?0:value.longValue();
    }

    private static Map<String,Object> renewalCount(int cycle,long attempts,long paid) {
        Map<String,Object> row=new LinkedHashMap<>();
        row.put("cycle",cycle);
        row.put("attempts",attempts);
        row.put("paid",paid);
        return row;
    }

    private static final String ATTRIBUTED_INITIAL_PAYMENTS=
        " FROM nova_payment_order o WHERE "+SubmittedCardPayment.activePurchase("o")+" AND o.status='PAID'"+
        " AND o.price_minor>0 AND o.currency=? AND o.paid_at>=?"+
        " AND o.mode NOT IN ('mock','stripe_test')"+
        " AND (EXISTS (SELECT 1 FROM nova_ad_order a WHERE a.order_id=o.id) OR EXISTS (SELECT 1 FROM nova_manual_attribution m WHERE m.subject=o.subject))";
    private static final String STRIPE_FIRST_ORDER=
        "o.mode='stripe' AND EXISTS (SELECT 1 FROM nova_stripe_subscription s WHERE s.order_id=o.id AND s.environment='live')";
    private static final int MIN_FORECAST_ORDERS=20;
    private static final int MAX_FORECAST_DAYS=90;
    private static final int EXTRAPOLATION_WINDOW_DAYS=30;

    /** 用可完整观测的历史首单估计每笔首单在第 N 天带来的续费回款。 */
    private Map<String,Object> paybackForecast(Filter filter,LocalDateTime start,LocalDateTime end) {
        LocalDateTime now=LocalDateTime.now(ZoneOffset.UTC);
        LocalDateTime cutoff=end.isBefore(now)?end:now;
        Map<String,Object> current=jdbc.queryForMap(
            "WITH spend_days AS (SELECT spend_day,SUM(amount_minor) AS amount"+
            " FROM nova_marketing_spend WHERE dimension='ACCOUNT' AND currency=? AND spend_day BETWEEN ? AND ?"+
            " GROUP BY spend_day HAVING SUM(amount_minor)>0)"+
            " SELECT (SELECT COALESCE(SUM(amount),0) FROM spend_days) AS spendMinor,"+
            " (SELECT COUNT(*) FROM spend_days) AS spendDays,"+
            " COALESCE(SUM(o.price_minor),0) AS initialRevenueMinor,"+
            " COUNT(CASE WHEN "+STRIPE_FIRST_ORDER+" THEN 1 END) AS subscriptionOrders"+
            ATTRIBUTED_INITIAL_PAYMENTS+" AND o.paid_at<? AND "+AdminTime.sqlDay("o.paid_at")+" IN (SELECT spend_day FROM spend_days)",
            filter.currency,filter.from,filter.to,filter.currency,start,cutoff
        );
        Map<String,Object> result=new LinkedHashMap<>(current);
        long spend=number(current,"spendMinor"),initialRevenue=number(current,"initialRevenueMinor");
        long targetOrders=number(current,"subscriptionOrders");
        result.put("initialRoi",spend>0?roi(BigDecimal.valueOf(initialRevenue),spend):null);
        if(spend==0) {
            result.put("status","NO_SPEND");
            return result;
        }
        if(initialRevenue>=spend) {
            result.put("days",0);
            result.put("status","INITIAL_PAYBACK");
            return result;
        }
        if(targetOrders==0) {
            result.put("status","NO_SUBSCRIPTION_ORDERS");
            return result;
        }

        LocalDateTime historyStart=cutoff.minusDays(180);
        String initialOrders=ATTRIBUTED_INITIAL_PAYMENTS+" AND "+STRIPE_FIRST_ORDER;
        List<LocalDateTime> oldest=jdbc.query("SELECT o.paid_at"+initialOrders+" AND o.paid_at<?"+
            " ORDER BY o.paid_at,o.id LIMIT "+MIN_FORECAST_ORDERS,
            (row,index)->row.getObject("paid_at",LocalDateTime.class),filter.currency,historyStart,cutoff);
        int horizon=oldest.size()<MIN_FORECAST_ORDERS?0:(int)Math.min(MAX_FORECAST_DAYS,
            ChronoUnit.DAYS.between(oldest.get(oldest.size()-1),cutoff));
        if(horizon==0) {
            result.put("status","INSUFFICIENT_HISTORY");
            return result;
        }

        LocalDateTime matureThrough=cutoff.minusDays(horizon);
        long samples=jdbc.queryForObject("SELECT COUNT(*)"+initialOrders+" AND o.paid_at<=?",
            Long.class,filter.currency,historyStart,matureThrough);
        List<Map<String,Object>> renewals=jdbc.queryForList(
            "WITH cohort AS (SELECT o.id,o.paid_at"+initialOrders+" AND o.paid_at<=?"+
            "), payments AS ("+
            " SELECT (TIMESTAMPDIFF(MICROSECOND,c.paid_at,r.paid_at)+86399999999) DIV 86400000000 AS ageDays,"+
            " r.price_minor FROM cohort c JOIN nova_stripe_subscription s ON s.order_id=c.id AND s.environment='live'"+
            " JOIN nova_stripe_invoice i ON i.subscription_id=s.id"+
            " JOIN nova_payment_order r ON r.id=i.order_id"+
            " WHERE "+SubmittedCardPayment.autoRenewal("r")+" AND r.mode='stripe' AND r.status='PAID'"+
            " AND r.currency=? AND r.price_minor>0 AND r.paid_at>=c.paid_at"+
            " AND r.paid_at<=TIMESTAMPADD(DAY,?,c.paid_at) AND r.paid_at<=?"+
            ") SELECT ageDays,COUNT(*) AS paid,SUM(price_minor) AS revenueMinor"+
            " FROM payments GROUP BY ageDays ORDER BY ageDays",
            filter.currency,historyStart,matureThrough,filter.currency,horizon,cutoff
        );
        result.put("sampleOrders",samples);
        result.put("horizonDays",horizon);
        List<Map<String,Object>> curve=new ArrayList<>();
        long cumulativeRevenue=0,cumulativeOrders=0;
        long recentRevenue=0,recentOrders=0;
        int recentDays=Math.min(EXTRAPOLATION_WINDOW_DAYS,horizon);
        Integer paybackDays=null;
        BigDecimal initial=BigDecimal.valueOf(initialRevenue);
        BigDecimal projectedRevenue=initial;
        BigDecimal sampleSize=BigDecimal.valueOf(samples);
        BigDecimal targetSize=BigDecimal.valueOf(targetOrders);
        BigDecimal gap=BigDecimal.valueOf(spend-initialRevenue).multiply(sampleSize);
        int lastDay=-1;
        for(Map<String,Object> renewal:renewals) {
            long orders=number(renewal,"paid");
            long revenue=number(renewal,"revenueMinor");
            cumulativeOrders+=orders;
            cumulativeRevenue+=revenue;
            int day=(int)number(renewal,"ageDays");
            if(day>horizon-recentDays) {
                recentOrders+=orders;
                recentRevenue+=revenue;
            }
            BigDecimal scaledRenewals=BigDecimal.valueOf(cumulativeRevenue).multiply(targetSize);
            projectedRevenue=initial.add(scaledRenewals.divide(sampleSize,6,RoundingMode.HALF_UP));
            curve.add(paybackPoint(day,projectedRevenue,BigDecimal.valueOf(cumulativeOrders),sampleSize,spend,false));
            lastDay=day;
            if(paybackDays==null&&scaledRenewals.compareTo(gap)>=0) {
                paybackDays=day;
            }
        }
        if(lastDay<horizon) {
            curve.add(paybackPoint(horizon,projectedRevenue,BigDecimal.valueOf(cumulativeOrders),sampleSize,spend,false));
        }
        result.put("curve",curve);
        result.put("projectedRoi",roi(projectedRevenue,spend));
        result.put("projectedRevenueMinor",projectedRevenue.setScale(0,RoundingMode.HALF_UP));
        result.put("days",paybackDays);
        if(paybackDays!=null) {
            result.put("status","ESTIMATED");
            return result;
        }
        result.put("extrapolationWindowDays",recentDays);
        if(recentRevenue==0) {
            result.put("status","NO_RECENT_RENEWAL");
            return result;
        }

        // 样本末段的日均回款延续到回本。以原始金额向上取整，避免显示用的舍入提前跨过 100%。
        BigDecimal window=BigDecimal.valueOf(recentDays);
        BigDecimal recentScaledRevenue=BigDecimal.valueOf(recentRevenue).multiply(targetSize);
        BigDecimal remaining=gap.subtract(BigDecimal.valueOf(cumulativeRevenue).multiply(targetSize));
        BigDecimal extraDays=remaining.multiply(window).divide(recentScaledRevenue,0,RoundingMode.CEILING);
        BigDecimal days=BigDecimal.valueOf(horizon).add(extraDays);
        BigDecimal dailyRevenue=recentScaledRevenue.divide(window.multiply(sampleSize),6,RoundingMode.HALF_UP);
        BigDecimal extraRevenue=recentScaledRevenue.multiply(extraDays).divide(window.multiply(sampleSize),6,RoundingMode.HALF_UP);
        BigDecimal extraOrders=BigDecimal.valueOf(recentOrders).multiply(extraDays).divide(window,6,RoundingMode.HALF_UP);
        curve.add(paybackPoint(days,projectedRevenue.add(extraRevenue),
            BigDecimal.valueOf(cumulativeOrders).add(extraOrders),sampleSize,spend,true));
        result.put("days",days);
        result.put("extrapolatedDailyRevenueMinor",dailyRevenue);
        result.put("status","EXTRAPOLATED");
        return result;
    }

    private static Map<String,Object> paybackPoint(Number day,BigDecimal revenue,BigDecimal paidOrders,
                                                   BigDecimal samples,long spend,boolean extrapolated) {
        Map<String,Object> point=new LinkedHashMap<>();
        point.put("days",day);
        point.put("roi",roi(revenue,spend));
        point.put("paidOrdersPerInitialOrder",paidOrders.divide(samples,4,RoundingMode.HALF_UP));
        point.put("extrapolated",extrapolated);
        return point;
    }

    private static BigDecimal roi(BigDecimal revenue,long spend) {
        return revenue.divide(BigDecimal.valueOf(spend),4,RoundingMode.HALF_UP);
    }

    private Map<String,Object> aggregate(Query q,Filter f) { Map<String,Object> row=jdbc.queryForMap("SELECT "+metrics(f)+q.sql,q.args.toArray());row.replaceAll((k,v)->v==null?0:v);return row; }
    @Override
    @Transactional(readOnly=true)
    public Map<String,Object> report(Map<String,String> values) {
        Filter f=new Filter(values);Query q=facts(f);Map<String,Object> result=new LinkedHashMap<>();
        Map<String,Object> summary=aggregate(q,f);
        summary.putAll(chargeRates(f));
        result.put("summary",summary);
        result.put("trend",jdbc.queryForList("SELECT DATE_FORMAT(DATE_SUB(f.happened,INTERVAL 7 HOUR),'%Y-%m-%d') AS day,"+metrics(f)+q.sql+" GROUP BY day ORDER BY day",q.args.toArray()));
        Query d=detailBase(f,"deliveries");
        result.put("delivery",jdbc.queryForList("SELECT d.status,COUNT(*) AS total"+d.sql+" GROUP BY d.status",d.args.toArray()));
        result.put("currency",f.currency);result.put("mockIncluded",billing.isMockConversionsEnabled());result.put("timezone",AdminTime.ZONE);return result;
    }
    /** 按白名单维度分组并在数据库分页；分组 UV 不应再次相加作为全局 UV。 */
    @Override
    public Map<String,Object> groups(Map<String,String> values) {
        Filter f=new Filter(values);String dimension=f.get("dimension"),key,label;
        switch(dimension) {
            case "platform":key="l.platform";label=key;break;
            case "operator":key="COALESCE(NULLIF(l.operator_name,''),'未设置')";label=key;break;
            case "account":key="COALESCE(NULLIF(l.account,''),'未设置')";label=key;break;
            case "drama":key="CAST(l.drama_id AS CHAR)";label="CONCAT('短剧 #',l.drama_id)";break;
            case "campaign":case "adset":case "ad":key=json(dimension+"_id");label=json(dimension+"_name");break;
            case "link":case "":key="CAST(l.id AS CHAR)";label="l.name";break;
            default:bad("分析维度无效");return null;
        }
        String sort=f.get("sort");if(sort.isEmpty())sort="visits";
        if(!Arrays.asList("visits","visitors","views","registrations","paywalls","orders","paidOrders","paidUsers","revenueMinor","realRevenueMinor","firstChargePaid").contains(sort))bad("排序字段无效");
        boolean link=dimension.isEmpty()||"link".equals(dimension);
        String extra=link?"MAX(l.drama_id) dramaId,CAST("+AdminTime.sqlDay("MAX(l.created_at)")+" AS CHAR) linkCreatedDay,":"";
        Query q=facts(f);String grouped="SELECT "+key+" AS dimensionId,MAX("+label+") AS label,"+extra+metrics(f)+q.sql+" GROUP BY "+key;
        // Count dimensions in the same grouped pass. Only an out-of-range page needs a second lookup.
        List<Object> params=new ArrayList<>(q.args);
        params.add(f.size);params.add((f.page-1)*f.size);
        String order=" ORDER BY "+sort+" DESC,dimensionId ASC";
        List<Map<String,Object>> groupedRows=jdbc.queryForList("SELECT g.*,COUNT(*) OVER() AS group_total FROM ("+grouped+") g"+order+" LIMIT ? OFFSET ?",params.toArray());
        Map<String,Object> result=new LinkedHashMap<>();
        if(groupedRows.isEmpty() && f.page>1){
            long total=jdbc.queryForObject("SELECT COUNT(*) FROM (SELECT "+key+q.sql+" GROUP BY "+key+") dims",Long.class,q.args.toArray());
            result=page(grouped+order,q.args,total,f);
        }else{
            long total=groupedRows.isEmpty()?0L:((Number)groupedRows.get(0).get("group_total")).longValue();
            for(Map<String,Object> row:groupedRows)row.remove("group_total");
            result.put("items",groupedRows);result.put("total",total);result.put("page",f.page);result.put("size",f.size);
        }
        @SuppressWarnings("unchecked") List<Map<String,Object>> items=(List<Map<String,Object>>)result.get("items");
        if(!items.isEmpty()) {
            if(link||"drama".equals(dimension))addDramaMetrics(items,f,link);
            Query deliveries=detailBase(f,"deliveries");
            deliveries.sql+=" AND "+key+" IN ("+String.join(",",Collections.nCopies(items.size(),"?"))+")";
            for(Map<String,Object> item:items)deliveries.args.add(item.get("dimensionId"));
            Map<String,Map<String,Object>> counts=new HashMap<>();
            for(Map<String,Object> item:jdbc.queryForList("SELECT "+key+" AS dimensionId,SUM(d.status='SENT') AS sent,SUM(d.status IN ('FAILED','RETRY')) AS failed"+deliveries.sql+" GROUP BY "+key,deliveries.args.toArray()))counts.put(item.get("dimensionId").toString(),item);
            for(Map<String,Object> item:items){Map<String,Object> count=counts.get(item.get("dimensionId").toString());item.put("sent",count==null?0:count.get("sent"));item.put("failed",count==null?0:count.get("failed"));}
        }
        return result;
    }
    private void addDramaMetrics(List<Map<String,Object>> items,Filter f,boolean link) {
        Long owner=f.get("operatorId").isEmpty()?null:Long.valueOf(f.get("operatorId"));
        Set<Integer> ids=new HashSet<>();
        for(Map<String,Object> item:items) {
            if(link) {
                Object created=item.get("linkCreatedDay");
                if(created!=null) {
                    long age=ChronoUnit.DAYS.between(LocalDate.parse(created.toString()),f.to);
                    if(age>=0&&age<3)item.put("newDramaDays",age);
                }
            } else item.put("dramaId",Integer.valueOf(item.get("dimensionId").toString()));
            if(item.get("dramaId")!=null)ids.add(((Number)item.get("dramaId")).intValue());
        }
        if(owner!=null && activeOnly(f) && !permissions.granted(owner).contains("marketing.view"))return;
        Map<Integer,Map<String,Object>> metrics=marketing.dramaRoi(ids,f.from,f.to,f.currency,owner);
        for(Map<String,Object> item:items)if(item.get("dramaId")!=null)
            item.putAll(metrics.get(((Number)item.get("dramaId")).intValue()));
    }
    private Map<String,Object> page(String sql,List<Object> args,long total,Filter f) {
        int last=(int)Math.max(1,(total+f.size-1)/f.size),current=Math.min(f.page,last);List<Object> params=new ArrayList<>(args);params.add(f.size);params.add((current-1)*f.size);
        Map<String,Object> out=new LinkedHashMap<>();out.put("items",jdbc.queryForList(sql+" LIMIT ? OFFSET ?",params.toArray()));out.put("total",total);out.put("page",current);out.put("size",f.size);return out;
    }
    private Query detailBase(Filter f,String type) {
        Query q;String time;
        switch(type) {
            case "visits":q=new Query(" FROM nova_ad_visit v JOIN nova_ad_link l ON l.id=v.link_id WHERE 1=1");time="v.created_at";break;
            case "orders":
                boolean paid="paid".equals(f.get("dateField"));
                q=new Query(" FROM nova_payment_order o"+ManualAttributionServiceImpl.ORDER_JOINS+
                    " LEFT JOIN nova_user u ON u.subject=o.subject WHERE l.id IS NOT NULL AND "+
                    (paid?SETTLED:SubmittedCardPayment.STATISTICAL_ORDER));
                time=paid?"o.paid_at":"o.created_at";
                payment(q,"o",f);break;
            case "events":case "deliveries":q=new Query(" FROM nova_ad_event e JOIN nova_ad_visit v ON v.id=e.visit_id JOIN nova_ad_link l ON l.id=v.link_id"+("deliveries".equals(type)?" JOIN nova_ad_delivery d ON d.event_id=e.id LEFT JOIN nova_ad_pixel p ON p.id=d.pixel_id":"")+" WHERE 1=1");time="e.created_at";break;
            default:bad("明细类型无效");return null;
        }
        range(q,time,f);if("events".equals(type)||"deliveries".equals(type))eventPayments(q,"e.order_id",f);attribution(q,f);return q;
    }
    /** 明细只返回管理所需字段，不暴露像素密钥、访客 IP、UA 或广告点击令牌。 */
    // A declined attempt may be retried. Only use verified evidence from this environment.
    // Reuse the same classification for the page, count, drilldown, and export.
    private static final String ACTION_CODES="('requires_action','authentication_required','mobile_device_authentication_required',"+
        "'invoice_payment_intent_requires_action','payment_intent_action_required','authentication_or_other_action_required')";
    // Failed subscription collections can be linked to the original checkout. Other
    // notifications for the same invoice/intent may carry an INITIAL stage.
    private static final String EXCLUDE_RENEWAL_EVENTS=
        " AND NOT EXISTS (SELECT 1 FROM nova_payment_failure renewal"+
        " WHERE renewal.order_id=a.order_id AND renewal.environment=a.environment AND renewal.stage='RENEWAL'"+
        " AND ((a.invoice_id<>'' AND renewal.invoice_id=a.invoice_id)"+
        " OR (a.payment_intent_id<>'' AND renewal.payment_intent_id=a.payment_intent_id)))"+
        " AND NOT EXISTS (SELECT 1 FROM nova_stripe_invoice cycle"+
        " WHERE cycle.id=CAST(a.invoice_id AS BINARY) AND cycle.billing_reason IN ('subscription_cycle','subscription_update'))";
    private static final String ACTIVE_FAILURE=" AND a.stage<>'RENEWAL'"+EXCLUDE_RENEWAL_EVENTS;
    private static String orderResult(Filter f) {
        return "CASE WHEN o.status='PAID' THEN 'SUCCESS' "+
        "WHEN o.status IN ('CANCELLED','CANCELED','FAILED') THEN 'FAILED' "+
        "WHEN o.status='EXPIRED' OR (o.status='PENDING' AND o.expires_at<=UTC_TIMESTAMP(3)) THEN 'EXPIRED' "+
        "WHEN o.status='REQUIRES_ACTION' OR (o.status='PENDING' AND (SELECT CASE "+
        "WHEN a.event_type IN ('invoice.payment_action_required','payment_intent.requires_action') OR a.code IN "+ACTION_CODES+
        " OR a.decline_code IN "+ACTION_CODES+" THEN 1 ELSE 0 END FROM nova_payment_failure a "+
        "WHERE a.order_id=o.id AND a.source IN ('STRIPE','BACKEND')"+
        (activeOnly(f)?ACTIVE_FAILURE:" AND a.stage<>'RENEWAL'")+" "+
        "AND a.environment=CASE WHEN o.mode='stripe_test' THEN 'test' ELSE 'live' END "+
        "ORDER BY a.happened_at DESC,a.id DESC LIMIT 1)=1) THEN 'REQUIRES_ACTION' ELSE 'PENDING' END";
    }
    private static final class FailureSummary {
        final Set<String> verified=new LinkedHashSet<>(),client=new LinkedHashSet<>();
        Map<String,Object> first;
        int records;
        boolean expired;
        void add(Map<String,Object> f){
            records++;
            String code=StripeFailureReasons.token(f.get("code"));
            String decline=StripeFailureReasons.token(f.get("decline_code"));
            if("BROWSER".equals(f.get("source"))){
                client.add(PaymentFailureCodes.browserReason(code,decline,Objects.toString(f.get("message"),"")));
                return;
            }
            if("checkout_expired".equals(code)){expired=true;return;}
            if(first==null)first=f;
            String label=PaymentFailureCodes.label(code,decline);
            if(label.isEmpty())label=PaymentFailureCodes.type(StripeFailureReasons.token(f.get("error_type")));
            if(label.isEmpty())label=StripeFailureReasons.message(f.get("message"));
            if(!label.isEmpty())verified.add(label);
        }
        void write(Map<String,Object> row){
            for(String label:verified)client.remove(label.split("（",2)[0]);
            if(first!=null){
                row.put("failure_code",first.get("code"));
                row.put("failure_decline_code",first.get("decline_code"));
                row.put("failure_type",first.get("error_type"));
            }else if(expired)row.put("failure_code","checkout_expired");
            List<String> parts=new ArrayList<>(verified);
            if(!client.isEmpty())parts.add("浏览器上报（未核验）："+String.join("、",client));
            if(expired)parts.add(PaymentFailureCodes.label("checkout_expired"));
            String combined=String.join("；",parts);
            row.put("failure_reason_label",combined);
            row.put("failure_reason",combined);
            row.put("failure_records",records);
            row.put("failure_verified",String.join("；",verified));
            row.put("failure_browser",String.join("、",client));
            row.put("failure_expired",expired);
        }
    }

    @Override
    public Map<String,Object> details(Map<String,String> values) {
        Filter f=new Filter(values);String type=f.get("type");if(type.isEmpty())type="events";Query q=detailBase(f,type);
        String columns,order;
        if("visits".equals(type)) {columns="v.id,v.visitor_id,v.created_at,v.source_url";order="v.created_at DESC,v.id DESC";}
        else if("orders".equals(type)) {columns="o.id,o.subject,ma.subject IS NOT NULL AS manual_attribution,u.email,o.title,o.kind,o.status,"+orderResult(f)+" AS result,o.mode,o.price_minor,o.currency,o.created_at,o.paid_at,"+
                "NULL AS failure_reason,NULL AS failure_code,NULL AS failure_decline_code,NULL AS failure_type,NULL AS failure_source,NULL AS failure_stage,NULL AS failure_happened_at";order="paid".equals(f.get("dateField"))?"o.paid_at DESC,o.id DESC":"o.created_at DESC,o.id DESC";
            if(!f.get("status").isEmpty()){
                String result=f.get("status");
                if(!Arrays.asList("SUCCESS","FAILED","PENDING","PAID","CANCELLED","EXPIRED","REQUIRES_ACTION").contains(result))bad("订单状态无效");
                if("PAID".equals(result)||"SUCCESS".equals(result))q.sql+=" AND o.status='PAID'";
                else if("CANCELLED".equals(result))q.add(" AND o.status=?",result);
                else q.add(" AND ("+orderResult(f)+")=?",result);
            }
        } else {columns="e.id,e.event_name,e.subject,e.order_id,e.mode,e.content_id,e.value_minor,e.currency,e.created_at";order="e.created_at DESC,e.id DESC";
            if(!f.get("event").isEmpty()){if(!Arrays.asList("PageView","ViewContent","PaywallView","CompleteRegistration","InitiateCheckout","Purchase","Subscribe").contains(f.get("event")))bad("事件名称无效");q.add(" AND e.event_name=?",f.get("event"));}
            if("deliveries".equals(type)){columns+=",d.id AS deliveryId,d.status,d.attempts,d.message,d.updated_at,p.name AS pixel_name,p.pixel_code";order="e.created_at DESC,d.id DESC";
                if(!f.get("status").isEmpty()){if(!Arrays.asList("PENDING","SENDING","READY","RETRY","FAILED","SKIPPED","SENT").contains(f.get("status")))bad("回传状态无效");q.add(" AND d.status=?",f.get("status"));}}
        }
        if(!f.get("id").isEmpty()) {String expression="orders".equals(type)?"o.id":"visits".equals(type)?"v.visitor_id":"e.id";q.add(" AND "+expression+" LIKE ?","%"+f.get("id")+"%");}
        columns+=",l.id AS linkId,l.name AS link_name,l.traffic_id,l.platform,l.operator_name,l.account,l.drama_id,l.deleted,"+json("campaign_id")+" AS campaignId,"+json("campaign_name")+" AS campaignName,"+json("adset_id")+" AS adsetId,"+json("adset_name")+" AS adsetName,"+json("ad_id")+" AS adId,"+json("ad_name")+" AS adName";
        columns+=",v.country_code";
        long total=jdbc.queryForObject("SELECT COUNT(*)"+q.sql,Long.class,q.args.toArray());
        Map<String,Object> result=page("SELECT "+columns+q.sql+" ORDER BY "+order,q.args,total,f);
        for(Map<String,Object> row:(List<Map<String,Object>>)result.get("items"))row.put("country",com.shortdrama.utils.TrafficCountry.displayName(row.get("country_code")));
        List<Map<String,Object>> detailRows=(List<Map<String,Object>>)result.get("items");
        if("orders".equals(type)&&!detailRows.isEmpty()){
            List<Object> orderIds=new ArrayList<>();
            for(Map<String,Object> row:detailRows)orderIds.add(row.get("id"));
            String marks=String.join(",",Collections.nCopies(orderIds.size(),"?"));
            // Batch only this authorized page. Keep untrusted reports separate from verified reasons.
            // A paid subscription's subsequent collection attempts do not belong to its initial checkout.
            String checkout=activeOnly(f)?" JOIN nova_payment_order purchase ON purchase.id=a.order_id"+
                " AND (purchase.kind<>'TIME' OR purchase.paid_at IS NULL OR a.happened_at<=purchase.paid_at)":"";
            Map<String,FailureSummary> summaries=new HashMap<>();
            for(Map<String,Object> failure:jdbc.queryForList(
                    "SELECT a.order_id,a.source,a.code,a.decline_code,a.error_type,a.message FROM nova_payment_failure a"+checkout+
                    " WHERE a.order_id IN ("+marks+") AND a.source IN ('BACKEND','STRIPE','BROWSER')"+
                    (activeOnly(f)?ACTIVE_FAILURE:"")+" ORDER BY a.happened_at ASC,a.id ASC",
                    orderIds.toArray())){
                summaries.computeIfAbsent(String.valueOf(failure.get("order_id")),k->new FailureSummary()).add(failure);
            }
            for(Map<String,Object> row:detailRows)
                summaries.getOrDefault(String.valueOf(row.get("id")),new FailureSummary()).write(row);
        }
        AdminTime.utcRows(detailRows,"created_at","paid_at","updated_at","failure_happened_at");return result;
    }
    /** 选项保留历史链接，便于查询已暂停/软删除投放。 */
    @Override
    public Map<String,Object> options() {
        Map<String,Object> out=new LinkedHashMap<>();
        out.put("links",jdbc.queryForList("SELECT id,name,traffic_id,operator_name,platform,account,deleted FROM nova_ad_link ORDER BY id DESC"));
        out.put("operators",jdbc.queryForList("SELECT DISTINCT COALESCE(NULLIF(operator_name,''),'未设置') AS name FROM nova_ad_link ORDER BY name"));
        out.put("accounts",jdbc.queryForList("SELECT DISTINCT COALESCE(NULLIF(account,''),'未设置') AS name FROM nova_ad_link ORDER BY name"));
        out.put("currencies",jdbc.queryForList("SELECT DISTINCT currency FROM nova_payment_order ORDER BY currency"));return out;
    }
}
