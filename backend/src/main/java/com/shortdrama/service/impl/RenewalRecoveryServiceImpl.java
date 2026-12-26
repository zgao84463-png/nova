package com.shortdrama.service.impl;

import com.shortdrama.service.*;
import com.shortdrama.config.*;
import static com.shortdrama.service.RenewalRecoveryAmounts.*;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.nio.charset.StandardCharsets;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.context.annotation.DependsOn;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;

/** Durable per-invoice recovery; subscription prices and schedules are never changed. */
@Service
@DependsOn("renewalRecoverySchemaInitializer")
public class RenewalRecoveryServiceImpl implements RenewalRecoveryService {
    private final JdbcTemplate jdbc;private final StripeClient api;private final StripeProperties config;
    private final BillingProperties billing;private final StripeBillingService stripe;private final boolean workerEnabled;
    private final RenewalDirectPaymentService direct;
    @Value("${app.stripe.direct-recovery-start-epoch:0}") private long directStartEpoch;
    /** UTC clock; replaced only by tests to walk the 21-day schedule. */
    private Clock clock=Clock.systemUTC();
    public RenewalRecoveryServiceImpl(JdbcTemplate jdbc,StripeClient api,StripeProperties config,BillingProperties billing,StripeBillingService stripe,RenewalDirectPaymentService direct,
            @Value("${app.stripe.recovery-worker-enabled:true}") boolean workerEnabled){this.jdbc=jdbc;this.api=api;this.config=config;this.billing=billing;this.stripe=stripe;this.direct=direct;this.workerEnabled=workerEnabled;}
    private String env(){return config.isTest()?"test":"live";}
    private static final String STOP_SQL;
    static{List<String> codes=new ArrayList<>(RenewalRetryPolicy.stopTokens());codes.add("insufficient_funds");StringBuilder b=new StringBuilder();
        for(String c:codes){check(c.matches("[a-z_]+"),"invalid stop code");if(b.length()>0)b.append(',');b.append('\'').append(c).append('\'');}STOP_SQL=b.toString();}
    private LocalDateTime now(){return LocalDateTime.now(clock);}
    private static LocalDateTime timeOrNull(Object o){return o==null?null:time(o);}
    private static LocalDateTime time(Object o){return o instanceof LocalDateTime?(LocalDateTime)o:((Timestamp)o).toLocalDateTime();}
    private Map<String,Object> get(String path){return api.request("GET",path,Collections.emptyMap(),null);}
    private static Map<String,String> form(String... a){Map<String,String> f=new LinkedHashMap<>();for(int i=0;i<a.length;i+=2)f.put(a[i],a[i+1]);return f;}
    private boolean enabled(){return config.configured()&&config.mode().equals(billing.getMode())&&jdbc.queryForObject("SELECT COUNT(*) FROM nova_renewal_recovery_policy WHERE environment=? AND enabled=TRUE",Integer.class,env())==1;}
    @Override @Scheduled(cron="0 0 4 * * *",zone="Asia/Shanghai") public void tick(){
        if(!workerEnabled||!enabled())return;
        // Signed, server-enriched failure events only. Browser reports and historical scans never enqueue.
        // D0 is Stripe's own renewal attempt. The daily pass pauses automatic retries for eligible invoices;
        // the first charge waits for D+1 (24 hours after the first failure).
        jdbc.update("INSERT IGNORE INTO nova_renewal_recovery(invoice_id,environment,order_id,subscription_id,customer_id,original_minor,next_at,created_at,updated_at,schedule_version,anchor_at,last_decline,same_decline_count) SELECT f.invoice_id,f.environment,o.id,c.subscription_id,c.customer_id,COALESCE(o.renewal_price_minor,o.price_minor),?,?,?,?,MIN(f.happened_at),'insufficient_funds',1 FROM nova_payment_failure f JOIN nova_renewal_recovery_policy p ON p.environment=f.environment AND p.enabled=TRUE JOIN nova_payment_order o ON o.id=f.order_id JOIN nova_stripe_checkout c ON c.order_id=o.id AND c.environment=f.environment LEFT JOIN nova_renewal_recovery r ON r.invoice_id=f.invoice_id WHERE r.invoice_id IS NULL AND f.source='STRIPE' AND f.stage='RENEWAL' AND f.event_type='invoice.payment_failed' AND f.decline_code='insufficient_funds' AND f.happened_at>=p.start_at AND f.environment=? AND f.subscription_id=c.subscription_id AND o.mode=? AND o.status='PAID' AND o.checkout_type='SUBSCRIPTION' AND LOWER(o.currency)='usd' AND f.invoice_id REGEXP '^in_[A-Za-z0-9]+$' GROUP BY f.invoice_id,f.environment,o.id,c.subscription_id,c.customer_id,COALESCE(o.renewal_price_minor,o.price_minor) LIMIT 100",now(),now(),now(),RenewalRetryPolicy.SCHEDULE_VERSION,env(),config.mode());
        if(directStartEpoch>0)jdbc.update("INSERT IGNORE INTO nova_renewal_recovery(invoice_id,environment,order_id,subscription_id,customer_id,original_minor,next_at,created_at,updated_at,schedule_version,anchor_at,last_decline,same_decline_count) SELECT f.invoice_id,f.environment,o.id,c.subscription_id,c.customer_id,COALESCE(o.renewal_price_minor,o.price_minor),?,?,?,?,MIN(f.happened_at),MIN(COALESCE(NULLIF(f.decline_code,''),f.code)),1 FROM nova_payment_failure f JOIN nova_renewal_recovery_policy p ON p.environment=f.environment AND p.enabled=TRUE JOIN nova_payment_order o ON o.id=f.order_id JOIN nova_stripe_checkout c ON c.order_id=o.id AND c.environment=f.environment LEFT JOIN nova_renewal_recovery r ON r.invoice_id=f.invoice_id WHERE r.invoice_id IS NULL AND f.source='STRIPE' AND f.stage='RENEWAL' AND f.event_type='invoice.payment_failed' AND COALESCE(NULLIF(f.decline_code,''),f.code) NOT IN ("+STOP_SQL+") AND f.happened_at>=p.start_at AND f.happened_at>=? AND f.environment=? AND f.subscription_id=c.subscription_id AND o.mode=? AND o.status='PAID' AND o.checkout_type='SUBSCRIPTION' AND LOWER(o.currency)='usd' AND f.invoice_id REGEXP '^in_[A-Za-z0-9]+$' GROUP BY f.invoice_id,f.environment,o.id,c.subscription_id,c.customer_id,COALESCE(o.renewal_price_minor,o.price_minor) LIMIT 100",now(),now(),now(),RenewalRetryPolicy.SCHEDULE_VERSION,LocalDateTime.ofInstant(Instant.ofEpochSecond(directStartEpoch),ZoneOffset.UTC),env(),config.mode());
        // One finite snapshot per site. A failed invoice cannot monopolize the next batch.
        int deferred=0;
        List<String> due=jdbc.queryForList("SELECT invoice_id FROM nova_renewal_recovery WHERE environment=? AND state IN ('WAITING','CREDIT_PENDING','PAY_PENDING','DIRECT_PENDING','RECONCILE') AND next_at<=? ORDER BY next_at,invoice_id",String.class,env(),now());
        for(String iid:due){
            if(Thread.currentThread().isInterrupted())break;
            try{process(iid);}catch(RuntimeException e){deferred++;}
        }
        org.slf4j.Logger log=org.slf4j.LoggerFactory.getLogger(getClass());
        if(deferred>0)log.warn("Daily renewal recovery site={} due={} deferred={}",SiteWorkspaceContext.current(),due.size(),deferred);
        else log.info("Daily renewal recovery site={} due={} deferred=0",SiteWorkspaceContext.current(),due.size());
    }
    @Override public void process(String iid){
        if(iid==null||!iid.matches("in_[A-Za-z0-9]+")||!enabled())return;
        String mutex="nova-rr-"+UUID.nameUUIDFromBytes((env()+iid).getBytes(StandardCharsets.UTF_8));
        // A connection-scoped database lock covers every checkpoint and network call across instances.
        // No transaction spans Stripe: crash recovery reuses the persisted step's idempotency keys.
        try(Connection c=jdbc.getDataSource().getConnection();PreparedStatement lock=c.prepareStatement("SELECT GET_LOCK(?,0)")){
            lock.setString(1,mutex);try(ResultSet rs=lock.executeQuery()){if(!rs.next()||rs.getInt(1)!=1)return;}
            try{
                List<Map<String,Object>> rows=jdbc.queryForList("SELECT * FROM nova_renewal_recovery WHERE invoice_id=? AND environment=? AND state IN ('WAITING','CREDIT_PENDING','PAY_PENDING','DIRECT_PENDING','RECONCILE') AND next_at<=?",iid,env(),now());
                if(rows.isEmpty())return;Map<String,Object> task=rows.get(0);
                try{run(task);}catch(StripeFailureException e){
                    // Unknown result keeps this exact step. A timeout must never cause another discount/charge.
                    String state=s(task,"state");if(e.providerStatus==401||e.providerStatus==403)finish(task,"REVIEW","permission_missing");
                    else if(e.providerStatus==0||e.providerStatus==409||e.providerStatus==429||e.providerStatus>=500)defer(task,state,"provider_result_pending");
                    else finish(task,"REVIEW",e.code);
                }catch(org.springframework.web.server.ResponseStatusException e){finish(task,"REVIEW","verification_failed");}
            }finally{try(PreparedStatement unlock=c.prepareStatement("SELECT RELEASE_LOCK(?)")){unlock.setString(1,mutex);unlock.executeQuery().close();}}
        }catch(SQLException e){throw new IllegalStateException("Recovery lock unavailable",e);}
    }
    private void run(Map<String,Object> task){
        try(com.shortdrama.service.StripeAccountService.Scope accountScope=config.orderScope(s(task,"order_id"),false)) {
        String iid=s(task,"invoice_id");Map<String,Object> invoice=get("/v1/invoices/"+iid);environment(invoice,config);
        check(iid.equals(id(invoice))&&s(task,"customer_id").equals(id(invoice.get("customer")))&&s(task,"subscription_id").equals(subscription(invoice)),"invoice ownership mismatch");
        // A standalone payment started by an earlier release is finished exactly once. No new standalone payment is created.
        if(directInFlight(iid)){direct.collect(task);return;}
        if(settled(task,invoice))return;
        if(!"open".equals(s(invoice,"status"))){finish(task,"STOPPED","invoice_not_open");return;}
        String state=s(task,"state");if("DIRECT_PENDING".equals(state))state="WAITING";
        int step=(int)n(task,"step_no");
        Map<String,Object> attempt=step==0?Collections.emptyMap():jdbc.queryForMap("SELECT * FROM nova_renewal_recovery_attempt WHERE invoice_id=? AND step_no=?",iid,step);
        boolean resuming=!"WAITING".equals(state);
        // Crash recovery re-sends a step with its original idempotency key, which Stripe keeps for 24 hours only.
        if(resuming&&!attempt.isEmpty()&&time(attempt.get("created_at")).plusHours(23).isBefore(now())){finish(task,"REVIEW","idempotency_window_expiring");return;}
        Map<String,Object> sub=get("/v1/subscriptions/"+s(task,"subscription_id"));environment(sub,config);
        Map<String,Object> metadata=map(sub.get("metadata"));
        check(s(task,"order_id").equals(s(metadata,"order_id"))&&config.getOrigin().equals(s(metadata,"origin"))&&s(task,"customer_id").equals(id(sub.get("customer"))),"subscription ownership mismatch");
        if(Boolean.TRUE.equals(sub.get("cancel_at_period_end"))||!Arrays.asList("active","past_due").contains(s(sub,"status"))){finish(task,"STOPPED","subscription_not_collectible");return;}
        if(!iid.equals(id(sub.get("latest_invoice")))){finish(task,"STOPPED","newer_billing_period_exists");return;}
        if(disputed(task)){finish(task,"STOPPED","customer_dispute");return;}
        List<Map<String,Object>> orders=jdbc.queryForList("SELECT * FROM nova_payment_order WHERE id=? AND mode=? AND status='PAID' AND checkout_type='SUBSCRIPTION'",s(task,"order_id"),config.mode());
        check(orders.size()==1,"paid original order missing");Map<String,Object> order=orders.get(0);long original=n(task,"original_minor");
        check(original==(order.get("renewal_price_minor")==null?n(order,"price_minor"):n(order,"renewal_price_minor"))&&"USD".equalsIgnoreCase(s(order,"currency"))&&original>0,"order amount changed");
        check(("subscription_cycle".equals(s(invoice,"billing_reason"))||"subscription_update".equals(s(invoice,"billing_reason"))&&n(order,"first_renewal_days")>0)&&"charge_automatically".equals(s(invoice,"collection_method")),"not an automatic renewal");
        check(n(invoice,"total")==original&&n(invoice,"amount_paid")==0&&n(invoice,"starting_balance")==0&&n(invoice,"post_payment_credit_notes_amount")==0&&!Boolean.TRUE.equals(invoice.get("paid_out_of_band")),"unsupported invoice adjustment");
        Map<String,Object> lines=map(invoice.get("lines"));Object data=lines.get("data");
        check(data instanceof List&&((List<?>)data).size()==1&&!Boolean.TRUE.equals(lines.get("has_more")),"unexpected renewal lines");Map<String,Object> line=map(((List<?>)data).get(0));
        long periodEndEpoch=n(map(line.get("period")),"end");
        check(n(line,"amount")==original&&n(line,"quantity")==1&&!Boolean.TRUE.equals(line.get("proration"))&&!Boolean.TRUE.equals(map(map(line.get("parent")).get("subscription_item_details")).get("proration"))&&periodEndEpoch>0,"invalid renewal line");
        // Never collect across into the next billing period.
        LocalDateTime periodEnd=LocalDateTime.ofEpochSecond(periodEndEpoch,0,ZoneOffset.UTC);
        if(!now().isBefore(periodEnd)){finish(task,"STOPPED","billing_period_ended");return;}
        Map<String,Object> price=map(line.get("price"));if(price.isEmpty()){String pid=id(map(map(line.get("pricing")).get("price_details")).get("price"));check(pid.matches("price_[A-Za-z0-9]+"),"missing renewal price");price=get("/v1/prices/"+pid);}
        check(n(price,"unit_amount")==original&&"usd".equals(s(price,"currency"))&&s(order,"billing_interval").equals(s(map(price.get("recurring")),"interval")),"renewal price mismatch");
        schedule(task);LocalDateTime anchor=time(task.get("anchor_at"));
        // Finish a pre-payment credit an earlier release already sent (same request key). No new credit is ever created.
        if(resuming&&"CREDIT_PENDING".equals(s(attempt,"state"))){applyCredit(task,attempt);invoice=get("/v1/invoices/"+iid);if(settled(task,invoice))return;}
        long credits=verifiedOpenCredits(task,invoice);
        if("WAITING".equals(state)){
            // Stripe's own automatic retries would break the one-attempt-per-day rule; this service owns the schedule.
            if(!Boolean.FALSE.equals(invoice.get("auto_advance")))freeze(task);invoice.put("auto_advance",false);
            Current current=current(invoice);RenewalRetryPolicy.Decision decision=current.decision;
            if(decision.category==RenewalRetryPolicy.Category.PROCESSING){defer(task,"WAITING","payment_processing");return;}
            if(!decision.retryable()){finish(task,"STOPPED",decision.code);return;}
            LocalDateTime last=lastAttempt(task,anchor),notBefore=decision.issuerWaitHours()>0?last.plusHours(decision.issuerWaitHours()):null;
            RenewalRetryPolicy.Slot slot=RenewalRetryPolicy.next(anchor,(int)n(task,"retry_day"),last,notBefore,periodEnd);
            LocalDateTime manual=timeOrNull(task.get("manual_at"));
            if(manual!=null)slot=RenewalRetryPolicy.manual(anchor,manual,last,notBefore,periodEnd,slot);
            if(slot==null){finish(task,"STOPPED","retry_window_exhausted");return;}
            if(now().isBefore(slot.at)){waitFor(task,slot.reason(),slot.at);return;}
            String method=current.paymentMethod,previous=s(task,"payment_method_id");
            boolean newCard=!method.isEmpty()&&!previous.isEmpty()&&!method.equals(previous);
            step++;int day=Math.max(slot.day,RenewalRetryPolicy.dayIndex(anchor,now()));
            jdbc.update("INSERT IGNORE INTO nova_renewal_recovery_attempt(invoice_id,step_no,target_minor,state,created_at,updated_at) VALUES (?,?,?,'PAY_PENDING',?,?)",iid,step,original-credits,now(),now());
            jdbc.update("UPDATE nova_renewal_recovery SET step_no=?,state='PAY_PENDING',reason=?,retry_day=?,retry_count=retry_count+1,last_attempt_at=?,manual_at=NULL,payment_method_id=?"+
                (newCard?",last_decline='',same_decline_count=0,last_category='',category_count=0":"")+",next_at=?,updated_at=? WHERE invoice_id=?",
                step,slot.reason(),day,now(),method.isEmpty()?previous:method,now().plusSeconds(RenewalRetryPolicy.TECHNICAL_RETRY_SECONDS),now(),iid);
            task.putAll(jdbc.queryForMap("SELECT * FROM nova_renewal_recovery WHERE invoice_id=?",iid));
            attempt=jdbc.queryForMap("SELECT * FROM nova_renewal_recovery_attempt WHERE invoice_id=? AND step_no=?",iid,step);
        }else{
            // Re-check before re-sending the same step. No charge for authentication/hard declines.
            Current current=current(invoice);RenewalRetryPolicy.Decision decision=current.decision;
            if(decision.category==RenewalRetryPolicy.Category.PROCESSING){defer(task,"PAY_PENDING","payment_processing");return;}
            // Stripe can reset the invoice PaymentIntent after an earlier release's credit; only that verified step may proceed.
            boolean resetByCredit=decision.category==RenewalRetryPolicy.Category.RESET&&"PAY_PENDING".equals(state)&&step>0&&credits>0;
            if(!decision.retryable()&&!resetByCredit){finish(task,"STOPPED",decision.code);return;}
        }
        check(!attempt.isEmpty()&&n(attempt,"target_minor")==original-credits,"attempt amount mismatch");
        check(Boolean.FALSE.equals(invoice.get("auto_advance")),"automatic collection unexpectedly enabled");
        jdbc.update("UPDATE nova_renewal_recovery_attempt SET state='PAY_PENDING',updated_at=? WHERE invoice_id=? AND step_no=?",now(),iid,step);task.put("state","PAY_PENDING");defer(task,"PAY_PENDING","payment_requested");
        Map<String,Object> paid;
        // Full remaining balance at the original price. Both forgive and paid_out_of_band default to false.
        try{paid=api.request("POST","/v1/invoices/"+iid+"/pay",form("off_session","true"),key(task,"pay",step));}
        catch(StripeFailureException e){
            if(e.providerStatus==402){declined(task,order,attempt,anchor,periodEnd,e.code,e.declineCode);return;}
            throw e;
        }
        environment(paid,config);check(iid.equals(id(paid)),"payment invoice mismatch");
        if("paid".equals(s(paid,"status"))){defer(task,"RECONCILE","payment_received");stripe.reconcileInvoice(iid);jdbc.update("UPDATE nova_renewal_recovery_attempt SET state='PAID',updated_at=? WHERE invoice_id=? AND step_no=?",now(),iid,step);finish(task,"PAID","paid_and_reconciled");}
        else defer(task,"PAY_PENDING","payment_result_pending");
        }
    }
    /** A definite decline closes the step; counters decide whether the schedule continues. */
    private void declined(Map<String,Object> task,Map<String,Object> order,Map<String,Object> attempt,LocalDateTime anchor,LocalDateTime periodEnd,String rawCode,String rawDecline){
        String iid=s(task,"invoice_id");int step=(int)n(attempt,"step_no");
        String code=StripeFailureReasons.token(rawCode),decline=StripeFailureReasons.token(rawDecline);
        jdbc.update("UPDATE nova_renewal_recovery_attempt SET state='DECLINED',code=?,decline_code=?,updated_at=? WHERE invoice_id=? AND step_no=?",code,decline,now(),iid,step);
        RenewalRetryPolicy.Decision d=RenewalRetryPolicy.classify(decline,code,"","","");
        int same=d.code.equals(s(task,"last_decline"))?(int)n(task,"same_decline_count")+1:1;
        int category=d.category.name().equals(s(task,"last_category"))?(int)n(task,"category_count")+1:1;
        String stop=RenewalRetryPolicy.retryLimitReason(d,same,category);
        RenewalRetryPolicy.Slot next=stop.isEmpty()?RenewalRetryPolicy.next(anchor,(int)n(task,"retry_day"),now(),null,periodEnd):null;
        if(stop.isEmpty()&&next==null)stop="retry_window_exhausted";
        jdbc.update("UPDATE nova_renewal_recovery SET last_decline=?,same_decline_count=?,last_category=?,category_count=?,updated_at=? WHERE invoice_id=?",d.code,same,d.category.name(),category,now(),iid);
        record(task,order,code,decline,n(attempt,"target_minor"),step,next==null?null:next.at);
        if(next!=null)waitFor(task,d.code,next.at);else finish(task,"STOPPED",stop);
    }
    /** Older rows get the same schedule: D0 is the first verified Stripe renewal failure for the invoice. */
    private void schedule(Map<String,Object> task){
        if(RenewalRetryPolicy.SCHEDULE_VERSION.equals(s(task,"schedule_version"))&&task.get("anchor_at")!=null)return;
        String iid=s(task,"invoice_id");
        LocalDateTime first=jdbc.queryForObject("SELECT MIN(happened_at) FROM nova_payment_failure WHERE invoice_id=? AND environment=? AND source='STRIPE' AND stage='RENEWAL' AND event_type='invoice.payment_failed'",LocalDateTime.class,iid,env());
        LocalDateTime anchor=task.get("anchor_at")!=null?time(task.get("anchor_at")):(first!=null?first:time(task.get("created_at")));
        List<String> declines=jdbc.queryForList("SELECT COALESCE(NULLIF(decline_code,''),code) FROM nova_payment_failure WHERE invoice_id=? AND environment=? AND stage='RENEWAL' AND source IN ('STRIPE','BACKEND') ORDER BY happened_at DESC,id DESC LIMIT 1",String.class,iid,env());
        String decline=s(task,"last_decline");if(decline.isEmpty()&&!declines.isEmpty())decline=RenewalRetryPolicy.classify(StripeFailureReasons.token(declines.get(0))).code;
        int previous=(int)n(task,"step_no")+jdbc.queryForObject("SELECT COUNT(*) FROM nova_renewal_direct_payment WHERE invoice_id=? AND environment=?",Integer.class,iid,env());
        int day=RenewalRetryPolicy.dayIndex(anchor,lastAttempt(task,anchor));
        jdbc.update("UPDATE nova_renewal_recovery SET schedule_version=?,anchor_at=?,retry_day=GREATEST(retry_day,?),retry_count=GREATEST(retry_count,?),last_decline=?,same_decline_count=GREATEST(same_decline_count,1),updated_at=? WHERE invoice_id=?",
            RenewalRetryPolicy.SCHEDULE_VERSION,anchor,day,previous,decline,now(),iid);
        task.putAll(jdbc.queryForMap("SELECT * FROM nova_renewal_recovery WHERE invoice_id=?",iid));
    }
    /** Latest attempt by anyone (Stripe's own retries, this service, earlier releases); spacing is always 24 hours from it. */
    private LocalDateTime lastAttempt(Map<String,Object> task,LocalDateTime anchor){
        LocalDateTime last=anchor;
        LocalDateTime failed=jdbc.queryForObject("SELECT MAX(happened_at) FROM nova_payment_failure WHERE invoice_id=? AND environment=? AND stage='RENEWAL' AND source IN ('STRIPE','BACKEND')",LocalDateTime.class,s(task,"invoice_id"),env());
        if(failed!=null&&failed.isAfter(last))last=failed;
        LocalDateTime own=timeOrNull(task.get("last_attempt_at"));if(own!=null&&own.isAfter(last))last=own;
        return last;
    }
    private boolean directInFlight(String iid){
        return jdbc.queryForObject("SELECT COUNT(*) FROM nova_renewal_direct_payment WHERE invoice_id=? AND environment=? AND state IN ('PREPARING','CREATED','CONFIRMING','PROCESSING')",Integer.class,iid,env())==1;
    }
    /** Any disputed charge for this customer stops all further collection. */
    private boolean disputed(Map<String,Object> task){
        String customer=s(task,"customer_id");check(customer.matches("cus_[A-Za-z0-9]+"),"invalid customer");
        Object rows=map(get("/v1/charges?customer="+customer+"&limit=100")).get("data");
        if(rows instanceof List)for(Object row:(List<?>)rows)if(Boolean.TRUE.equals(map(row).get("disputed")))return true;
        return false;
    }
    private void freeze(Map<String,Object> task){
        String iid=s(task,"invoice_id");
        Map<String,Object> frozen=api.request("POST","/v1/invoices/"+iid,form("auto_advance","false"),key(task,"freeze",0));environment(frozen,config);check(iid.equals(id(frozen))&&!Boolean.TRUE.equals(frozen.get("auto_advance")),"automatic retry not paused");
    }
    private boolean settled(Map<String,Object> task,Map<String,Object> invoice){
        if(!"paid".equals(s(invoice,"status")))return false;
        environment(invoice,config);String iid=s(task,"invoice_id");check(iid.equals(id(invoice)),"settlement invoice mismatch");
        if(n(invoice,"pre_payment_credit_notes_amount")>0&&n(task,"step_no")>0){
            Map<String,Object> pending=jdbc.queryForMap("SELECT * FROM nova_renewal_recovery_attempt WHERE invoice_id=? AND step_no=?",iid,n(task,"step_no"));
            if(s(pending,"credit_note_id").isEmpty())applyCredit(task,pending);
        }
        stripe.reconcileInvoice(iid);jdbc.update("UPDATE nova_renewal_recovery_attempt SET state='PAID',updated_at=? WHERE invoice_id=? AND step_no=?",now(),iid,n(task,"step_no"));finish(task,"PAID","paid_and_reconciled");return true;
    }
    private long verifiedOpenCredits(Map<String,Object> task,Map<String,Object> invoice){
        environment(invoice,config);long total=0;int count=0;
        for(Map<String,Object> row:jdbc.queryForList("SELECT * FROM nova_renewal_recovery_attempt WHERE invoice_id=? AND credit_note_id<>'' ORDER BY step_no",s(task,"invoice_id"))){
            check(n(row,"step_no")==++count,"invalid recovery ledger");credit(get("/v1/credit_notes/"+s(row,"credit_note_id")),task,count,config);total+=500;
        }
        check("open".equals(s(invoice,"status"))&&n(invoice,"total")==n(task,"original_minor")&&n(invoice,"pre_payment_credit_notes_amount")==total&&n(invoice,"post_payment_credit_notes_amount")==0&&n(invoice,"amount_due")==n(task,"original_minor")-total&&n(invoice,"amount_remaining")==n(invoice,"amount_due")&&n(invoice,"amount_paid")==0,"open invoice amount mismatch");return total;
    }
    private void applyCredit(Map<String,Object> task,Map<String,Object> attempt){
        String iid=s(task,"invoice_id");int step=(int)n(attempt,"step_no");
        Map<String,Object> frozen=api.request("POST","/v1/invoices/"+iid,form("auto_advance","false"),key(task,"freeze",0));environment(frozen,config);check(iid.equals(id(frozen))&&!Boolean.TRUE.equals(frozen.get("auto_advance")),"automatic retry not paused");
        Map<String,String> f=form("invoice",iid,"amount","500","reason","order_change","metadata[origin]",config.getOrigin(),"metadata[purpose]","renewal_recovery_v1","metadata[invoice_id]",iid,"metadata[step]",Integer.toString(step));
        // No post-payment allocation is authorized. Stripe rejects a post-payment credit without
        // explicit refund/credit/out-of-band allocations; passing zero is itself an invalid parameter.
        Map<String,Object> note=api.request("POST","/v1/credit_notes",f,key(task,"credit",step));credit(note,task,step,config);check(id(note).matches("cn_[A-Za-z0-9]+"),"invalid credit id");
        jdbc.update("UPDATE nova_renewal_recovery_attempt SET credit_note_id=?,state='PAY_PENDING',updated_at=? WHERE invoice_id=? AND step_no=?",id(note),now(),iid,step);
        jdbc.update("UPDATE nova_renewal_recovery SET state='PAY_PENDING',updated_at=? WHERE invoice_id=?",now(),iid);task.put("state","PAY_PENDING");
    }
    private static final class Current {
        final RenewalRetryPolicy.Decision decision;final String paymentMethod;
        Current(RenewalRetryPolicy.Decision decision,String paymentMethod){this.decision=decision;this.paymentMethod=paymentMethod;}
    }
    /** Latest invoice PaymentIntent result, including the charge's raw issuer code and Mastercard advice code. */
    private Current current(Map<String,Object> invoice){
        Object value=invoice.get("payment_intent");
        if(value==null){Map<String,Object> expanded=get("/v1/invoices/"+id(invoice)+"?expand[]=payments.data.payment.payment_intent");environment(expanded,config);check(id(invoice).equals(id(expanded))&&id(invoice.get("customer")).equals(id(expanded.get("customer"))),"expanded invoice mismatch");
            Object data=map(expanded.get("payments")).get("data");if(data instanceof List)for(Object row:(List<?>)data)if(!"paid".equals(s(map(row),"status"))){Object pi=map(map(row).get("payment")).get("payment_intent");if(pi!=null){check(value==null,"multiple pending payments");value=pi;}}}
        if(value==null)return new Current(RenewalRetryPolicy.of(RenewalRetryPolicy.Category.MISSING,"missing_payment_intent"),"");
        Map<String,Object> intent=value instanceof Map?map(value):get("/v1/payment_intents/"+id(value));environment(intent,config);
        check(id(invoice.get("customer")).equals(id(intent.get("customer"))),"payment intent customer mismatch");
        Object chargeValue=intent.get("latest_charge");
        if(chargeValue==null)chargeValue=map(intent.get("last_payment_error")).get("charge");
        Map<String,Object> charge=chargeValue instanceof Map?map(chargeValue):Collections.emptyMap();
        if(chargeValue instanceof String&&!id(chargeValue).isEmpty())charge=get("/v1/charges/"+id(chargeValue));
        if(!charge.isEmpty()){environment(charge,config);check(id(intent).equals(id(charge.get("payment_intent")))&&id(invoice.get("customer")).equals(id(charge.get("customer"))),"charge ownership mismatch");}
        Map<String,Object> error=map(intent.get("last_payment_error"));
        String method=id(intent.get("payment_method"));if(method.isEmpty())method=id(error.get("payment_method"));if(!method.matches("pm_[A-Za-z0-9]+"))method="";
        RenewalRetryPolicy.Decision decision=RenewalRetryPolicy.evaluate(intent,charge);
        RenewalRetryPolicy.Category c=decision.category;
        if(c==RenewalRetryPolicy.Category.HARD||c==RenewalRetryPolicy.Category.CANCELED||c==RenewalRetryPolicy.Category.AUTHENTICATION)return new Current(decision,method);
        if(Arrays.asList("processing","succeeded").contains(s(intent,"status")))return new Current(RenewalRetryPolicy.of(RenewalRetryPolicy.Category.PROCESSING,"processing"),method);
        if(!"requires_payment_method".equals(s(intent,"status")))return new Current(RenewalRetryPolicy.of(RenewalRetryPolicy.Category.AUTHENTICATION,"authentication_or_other_action_required"),method);
        if(error.isEmpty())return new Current(n(intent,"amount")==n(invoice,"amount_due")?RenewalRetryPolicy.of(RenewalRetryPolicy.Category.RESET,"payment_details_reset"):RenewalRetryPolicy.of(RenewalRetryPolicy.Category.MISSING,"payment_error_missing"),method);
        return new Current(decision,method);
    }
    private String key(Map<String,Object> task,String operation,int step){return "nova-rr-v1-"+env()+"-"+s(task,"invoice_id")+"-"+step+"-"+operation;}
    private void defer(Map<String,Object> task,String state,String reason){defer(task,state,reason,Duration.ofSeconds(RenewalRetryPolicy.TECHNICAL_RETRY_SECONDS));}
    private void defer(Map<String,Object> task,String state,String reason,Duration delay){jdbc.update("UPDATE nova_renewal_recovery SET state=?,reason=?,next_at=?,updated_at=? WHERE invoice_id=?",state,reason,now().plus(delay),now(),s(task,"invoice_id"));task.put("state",state);}
    private void waitFor(Map<String,Object> task,String reason,LocalDateTime at){jdbc.update("UPDATE nova_renewal_recovery SET state='WAITING',reason=?,next_at=?,updated_at=? WHERE invoice_id=?",StripeFailureReasons.token(reason),at,now(),s(task,"invoice_id"));task.put("state","WAITING");task.put("next_at",at);}
    private void finish(Map<String,Object> task,String state,String reason){jdbc.update("UPDATE nova_renewal_recovery SET state=?,reason=?,updated_at=? WHERE invoice_id=?",state,StripeFailureReasons.token(reason),now(),s(task,"invoice_id"));task.put("state",state);}
    private void record(Map<String,Object> task,Map<String,Object> order,String code,String decline,long amount,int step,LocalDateTime next){
        String[] explanation=StripeFailureReasons.explain(code,decline);
        jdbc.update("INSERT IGNORE INTO nova_payment_failure(dedupe_key,order_id,subject,environment,source,stage,event_type,code,decline_code,error_type,message,reason,advice,invoice_id,subscription_id,amount_minor,currency,attempt_count,next_retry_at,happened_at,created_at) VALUES (?,?,?,?, 'BACKEND','RENEWAL','recovery.attempt',?,?,'card_error','Renewal recovery payment declined',?,?,?,?,?,'usd',?,?,?,?)",
            "recovery:"+s(task,"invoice_id")+":"+step,order.get("id"),order.get("subject"),env(),code,decline,explanation[0],explanation[1],s(task,"invoice_id"),s(task,"subscription_id"),amount,step,next,now(),now());
    }
}
