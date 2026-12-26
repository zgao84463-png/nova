package com.shortdrama.service.impl;

import com.shortdrama.config.*;
import com.shortdrama.service.*;
import com.shortdrama.utils.AdminTime;
import static com.shortdrama.service.RenewalRecoveryAmounts.*;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.DependsOn;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Backfill only local, Stripe-verified renewal failures. All provider writes stay in the existing worker. */
@Service
@DependsOn("renewalRecoverySchemaInitializer")
public class RenewalRecoveryHistoryServiceImpl implements RenewalRecoveryHistoryService {
    private final JdbcTemplate jdbc;
    private final StripeProperties config;
    private final BillingProperties billing;
    private final boolean workerEnabled;
    @Value("${app.stripe.direct-recovery-start-epoch:0}") private long directStartEpoch;
    public RenewalRecoveryHistoryServiceImpl(JdbcTemplate jdbc,StripeProperties config,BillingProperties billing,
            @Value("${app.stripe.recovery-worker-enabled:true}") boolean workerEnabled){
        this.jdbc=jdbc;this.config=config;this.billing=billing;this.workerEnabled=workerEnabled;
    }
    private String env(){return config.isTest()?"test":"live";}
    private static LocalDateTime now(){return LocalDateTime.now(ZoneOffset.UTC);}
    private void environment(String value){
        if(!env().equals(value))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"请选择当前支付环境，不能跨环境补扣");
    }
    private boolean enabled(){
        return workerEnabled&&config.configured()&&config.mode().equals(billing.getMode())&&
            jdbc.queryForObject("SELECT COUNT(*) FROM nova_renewal_recovery_policy WHERE environment=? AND enabled=TRUE",Integer.class,env())==1;
    }
    // Select the latest verified failure over ALL time, then apply the requested reporting dates.
    // An older retryable event must not hide a later hard decline for the same invoice.
    private static final String FROM=" FROM nova_payment_failure f JOIN nova_payment_order o ON o.id=f.order_id"+
        " JOIN nova_stripe_checkout c ON c.order_id=o.id AND c.environment=f.environment AND c.subscription_id=f.subscription_id"+
        " LEFT JOIN nova_user u ON u.subject=o.subject"+
        " LEFT JOIN nova_renewal_recovery r ON r.invoice_id=f.invoice_id"+
        " LEFT JOIN nova_renewal_direct_payment d ON d.invoice_id=f.invoice_id"+
        " LEFT JOIN nova_renewal_recovery_history h ON h.invoice_id=f.invoice_id AND h.environment=f.environment";
    private static final String VERIFIED=" f.environment=? AND o.mode=? AND o.status='PAID' AND o.checkout_type='SUBSCRIPTION'"+
        " AND f.source='STRIPE' AND f.stage='RENEWAL' AND f.event_type='invoice.payment_failed'"+
        " AND f.invoice_id REGEXP '^in_[A-Za-z0-9]+$' AND c.customer_id REGEXP '^cus_[A-Za-z0-9]+$'"+
        " AND NOT EXISTS (SELECT 1 FROM nova_payment_failure newer WHERE newer.environment=f.environment"+
        " AND newer.invoice_id=f.invoice_id AND newer.source='STRIPE' AND newer.stage='RENEWAL'"+
        " AND newer.event_type='invoice.payment_failed' AND (newer.happened_at>f.happened_at OR (newer.happened_at=f.happened_at AND newer.id>f.id)))";
    private static final String SELECT="SELECT f.id AS failure_id,f.invoice_id,f.order_id,f.subscription_id,f.payment_intent_id,f.code,f.decline_code,f.reason AS failure_reason,f.happened_at,"+
        "o.title,u.email,o.currency,COALESCE(o.renewal_price_minor,o.price_minor) AS original_minor,c.customer_id,"+
        "r.state AS recovery_state,r.reason AS recovery_reason,d.state AS direct_state,h.created_at AS enqueued_at,h.administrator,"+
        "(SELECT MIN(first.happened_at) FROM nova_payment_failure first WHERE first.environment=f.environment AND first.invoice_id=f.invoice_id"+
        " AND first.source='STRIPE' AND first.stage='RENEWAL' AND first.event_type='invoice.payment_failed') AS first_failed_at";
    private static boolean listed(String value,String... items){for(String item:items)if(item.equals(value))return true;return false;}
    private boolean succeeded(Map<String,Object> row){return listed(s(row,"recovery_state"),"PAID")||listed(s(row,"direct_state"),"PAID");}
    private boolean inFlight(Map<String,Object> row){
        return listed(s(row,"recovery_state"),"WAITING","CREDIT_PENDING","PAY_PENDING","DIRECT_PENDING","RECONCILE")||
            listed(s(row,"direct_state"),"PREPARING","CREATED","CONFIRMING","PROCESSING");
    }
    private boolean blockedFromManualRetry(Map<String,Object> row){
        String reason=s(row,"recovery_reason");
        if(listed(s(row,"recovery_state"),"STOPPED","REVIEW")&&(RenewalRetryPolicy.FINAL_REASONS.contains(reason)||RenewalRetryPolicy.hardStop(reason)))return true;
        return listed(s(row,"direct_state"),"ACTION_REQUIRED")||listed(reason,
            "subscription_not_collectible","newer_billing_period_exists","invoice_not_open",
            "authentication_required","authentication_not_handled","payment_intent_authentication_failure",
            "invoice_payment_intent_requires_action","revocation_of_authorization","revocation_of_all_authorizations",
            "stop_payment_order","authentication_or_other_action_required");
    }
    private String existingSkipReason(Map<String,Object> row){
        if(succeeded(row))return "已经补扣成功，不重复补扣";
        if(inFlight(row))return "正在处理中，不重复加入";
        return "已有处理记录，不重置也不重复补扣";
    }
    private static LocalDateTime utc(Object o){return o instanceof LocalDateTime?(LocalDateTime)o:o instanceof java.sql.Timestamp?((java.sql.Timestamp)o).toLocalDateTime():null;}
    private RenewalRetryPolicy.Decision decision(Map<String,Object> row){
        return RenewalRetryPolicy.classify(StripeFailureReasons.token(row.get("decline_code")),StripeFailureReasons.token(row.get("code")),"","","");
    }
    /** Same rules as the worker: full original price, inside the 21-day window, never for hard/authentication/cancelled declines. */
    private String route(Map<String,Object> row){
        if(succeeded(row)||inFlight(row)||blockedFromManualRetry(row))return "EXISTING";
        if(!"USD".equalsIgnoreCase(s(row,"currency"))||n(row,"original_minor")<=0)return "STOP";
        RenewalRetryPolicy.Decision decision=decision(row);
        if(!decision.retryable())return "STOP";
        LocalDateTime first=utc(row.get("first_failed_at"));
        if(first==null||!now().isBefore(RenewalRetryPolicy.windowEnd(first)))return "WINDOW";
        if(decision.category!=RenewalRetryPolicy.Category.INSUFFICIENT&&directStartEpoch<=0)return "STOP";
        return "INVOICE";
    }
    private Map<String,Object> present(Map<String,Object> row,boolean active){
        String route=route(row);row.put("route",route);row.put("eligible",active&&"INVOICE".equals(route));
        for(String field:Arrays.asList("happened_at","enqueued_at","first_failed_at"))row.put(field,AdminTime.isoUtc(row.get(field)));
        row.put("failure_reason_label",PaymentFailureCodes.label(StripeFailureReasons.token(row.get("code")),StripeFailureReasons.token(row.get("decline_code"))));
        row.put("recovery_reason_label",PaymentFailureCodes.label(StripeFailureReasons.token(row.get("recovery_reason"))));
        row.remove("customer_id");return row;
    }
    private List<Object> queryArgs(Map<String,String> filters){
        environment(filters.getOrDefault("environment",env()));
        LocalDate from,to;
        try{from=LocalDate.parse(filters.getOrDefault("from",AdminTime.today().minusDays(29).toString()));to=LocalDate.parse(filters.getOrDefault("to",AdminTime.today().toString()));
        }catch(Exception e){throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"历史续订查询条件无效");}
        if(to.isBefore(from)||from.plusDays(365).isBefore(to))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"最多查询366天");
        return new ArrayList<>(Arrays.asList(env(),config.mode(),AdminTime.utcStart(from),AdminTime.utcStart(to.plusDays(1))));
    }
    @Override @Transactional(readOnly=true) public Map<String,Object> selection(Map<String,String> filters){
        List<Object> args=queryArgs(filters);
        List<Long> ids=jdbc.queryForList("SELECT f.id"+FROM+" WHERE "+VERIFIED+" AND f.happened_at>=? AND f.happened_at<? ORDER BY f.id LIMIT 5001",Long.class,args.toArray());
        if(ids.size()>5000)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"当前查询超过5000笔，请缩小日期范围后全选");
        Map<String,Object> result=new LinkedHashMap<>();result.put("failureIds",ids);result.put("total",ids.size());result.put("environment",env());return result;
    }
    @Override @Transactional(readOnly=true) public Map<String,Object> search(Map<String,String> filters){
        List<Object> args=queryArgs(filters);int page,size;
        try{page=Integer.parseInt(filters.getOrDefault("page","1"));size=Integer.parseInt(filters.getOrDefault("size","20"));}
        catch(Exception e){throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"历史续订查询条件无效");}
        if(page<1||page>100000||size<1||size>50)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"每页最多50笔");
        String where=" WHERE "+VERIFIED+" AND f.happened_at>=? AND f.happened_at<?";
        long total=jdbc.queryForObject("SELECT COUNT(*)"+FROM+where,Long.class,args.toArray());
        page=Math.min(page,Math.max(1,(int)((total+size-1)/size)));args.add(size);args.add((page-1)*size);
        List<Map<String,Object>> rows=jdbc.queryForList(SELECT+FROM+where+" ORDER BY f.happened_at DESC,f.id DESC LIMIT ? OFFSET ?",args.toArray());
        boolean active=enabled();for(Map<String,Object> row:rows)present(row,active);
        Map<String,Object> result=new LinkedHashMap<>();result.put("items",rows);result.put("total",total);result.put("page",page);result.put("size",size);result.put("environment",env());result.put("enabled",active);return result;
    }
    @Override @Transactional public Map<String,Object> enqueue(String environment,List<Long> failureIds,String administrator){
        environment(environment);
        if(failureIds==null||failureIds.isEmpty()||failureIds.size()>50||failureIds.stream().anyMatch(id->id==null||id<=0))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"每批请选择1至50笔记录");
        if(administrator==null||administrator.trim().isEmpty()||administrator.length()>100)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"管理员身份无效");
        if(!enabled())throw new ResponseStatusException(HttpStatus.CONFLICT,"当前支付环境的补扣任务未启用");
        String batch=UUID.randomUUID().toString().replace("-","");List<Map<String,Object>> results=new ArrayList<>();int queued=0;
        // Stable lock order avoids two overlapping administrator batches deadlocking.
        for(Long failureId:new TreeSet<>(failureIds)){
            List<Map<String,Object>> found=jdbc.queryForList(SELECT+FROM+" WHERE "+VERIFIED+" AND f.id=? FOR UPDATE",env(),config.mode(),failureId);
            Map<String,Object> result=new LinkedHashMap<>();result.put("failure_id",failureId);results.add(result);
            if(found.size()!=1){result.put("result","SKIPPED");result.put("reason","记录已变化或不是本站已验证续订失败");continue;}
            Map<String,Object> row=found.get(0);String route=route(row);result.put("invoice_id",row.get("invoice_id"));result.put("route",route);
            if(!"INVOICE".equals(route)){result.put("result","SKIPPED");result.put("reason","EXISTING".equals(route)?existingSkipReason(row):"WINDOW".equals(route)?"已超过首次失败后21天的重试窗口，不再补扣":"不符合当前重试规则："+PaymentFailureCodes.label(decision(row).code));continue;}
            LocalDateTime at=now();
            // One full-price attempt as soon as 24 hours have passed since the last attempt; the schedule then continues.
            int inserted=jdbc.update("INSERT IGNORE INTO nova_renewal_recovery(invoice_id,environment,order_id,subscription_id,customer_id,original_minor,next_at,created_at,updated_at,schedule_version,anchor_at,last_decline,same_decline_count,manual_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,1,?)",
                row.get("invoice_id"),env(),row.get("order_id"),row.get("subscription_id"),row.get("customer_id"),row.get("original_minor"),at.plusSeconds(60),at,at,
                RenewalRetryPolicy.SCHEDULE_VERSION,utc(row.get("first_failed_at")),decision(row).code,at);
            if(inserted!=1){
                int reset=jdbc.update("UPDATE nova_renewal_recovery SET state='WAITING',reason='',next_at=?,created_at=?,updated_at=?,manual_at=? WHERE invoice_id=? AND environment=? AND state IN ('STOPPED','REVIEW')",
                    at.plusSeconds(60),at,at,at,row.get("invoice_id"),env());
                if(reset!=1){result.put("result","SKIPPED");result.put("reason",existingSkipReason(row));continue;}
            }
            int recorded=jdbc.update("INSERT IGNORE INTO nova_renewal_recovery_history(invoice_id,environment,failure_id,source_payment_intent_id,route,batch_id,administrator,created_at) VALUES (?,?,?,?,?,?,?,?)",
                row.get("invoice_id"),env(),failureId,row.get("payment_intent_id"),route,batch,administrator,at);
            if(recorded!=1)jdbc.update("UPDATE nova_renewal_recovery_history SET failure_id=?,source_payment_intent_id=?,route=?,batch_id=?,administrator=?,created_at=? WHERE invoice_id=? AND environment=?",
                failureId,row.get("payment_intent_id"),route,batch,administrator,at,row.get("invoice_id"),env());
            result.put("result","QUEUED");queued++;
        }
        Map<String,Object> result=new LinkedHashMap<>();result.put("batch_id",batch);result.put("queued",queued);result.put("skipped",results.size()-queued);result.put("items",results);return result;
    }
}
