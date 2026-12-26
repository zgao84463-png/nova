package com.shortdrama.service.impl;

import com.shortdrama.config.StripeProperties;
import com.shortdrama.service.*;
import static com.shortdrama.service.RenewalRecoveryAmounts.*;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.DependsOn;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** One invoice-linked, full-balance off-session attempt for an explicitly retryable failure. */
@Service
@DependsOn("renewalRecoverySchemaInitializer")
public class RenewalDirectPaymentServiceImpl implements RenewalDirectPaymentService {
    private final JdbcTemplate jdbc;private final StripeClient api;private final StripeProperties config;private final StripeBillingService stripe;
    @Value("${app.stripe.direct-recovery-start-epoch:0}") private long startEpoch;
    public RenewalDirectPaymentServiceImpl(JdbcTemplate jdbc,StripeClient api,StripeProperties config,StripeBillingService stripe){this.jdbc=jdbc;this.api=api;this.config=config;this.stripe=stripe;}
    private String env(){return config.isTest()?"test":"live";}
    private static LocalDateTime now(){return LocalDateTime.now(ZoneOffset.UTC);}
    private static LocalDateTime time(Object o){return o instanceof LocalDateTime?(LocalDateTime)o:((java.sql.Timestamp)o).toLocalDateTime();}
    private static Map<String,String> form(String... values){Map<String,String> r=new LinkedHashMap<>();for(int i=0;i<values.length;i+=2)r.put(values[i],values[i+1]);return r;}
    private Map<String,Object> get(String path){return api.request("GET",path,Collections.emptyMap(),null);}
    private String key(String iid,String action,Map<String,Object> saved){
        long attempt=saved==null?1:Math.max(1,n(saved,"attempt_no"));
        return attempt<=1?"nova-rd-v1-"+env()+"-"+iid+"-"+action:"nova-rd-v1-"+env()+"-"+iid+"-"+attempt+"-"+action;
    }
    @Override public boolean hasAttempt(String iid){return jdbc.queryForObject("SELECT COUNT(*) FROM nova_renewal_direct_payment WHERE invoice_id=? AND environment=?",Integer.class,iid,env())==1;}
    @Override public boolean readyForInvoiceRecovery(String iid){
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT state,code,decline_code FROM nova_renewal_direct_payment WHERE invoice_id=? AND environment=?",iid,env());
        if(rows.isEmpty())return false;Map<String,Object> row=rows.get(0);
        if(!"DECLINED".equals(s(row,"state")))return false;
        String decline=s(row,"decline_code");if(decline.isEmpty())decline=s(row,"code");
        return RenewalRetryPolicy.retryable(decline);
    }
    private void state(Map<String,Object> task,String directState,String taskState,String reason){
        String iid=s(task,"invoice_id");
        jdbc.update("UPDATE nova_renewal_direct_payment SET state=?,updated_at=? WHERE invoice_id=? AND environment=?",directState,now(),iid,env());
        jdbc.update("UPDATE nova_renewal_recovery SET state=?,reason=?,next_at=?,updated_at=? WHERE invoice_id=? AND environment=?",taskState,StripeFailureReasons.token(reason),now().plusSeconds(60),now(),iid,env());task.put("state",taskState);
    }
    private Map<String,Object> ownedInvoice(Map<String,Object> task){
        Map<String,Object> invoice=get("/v1/invoices/"+s(task,"invoice_id"));environment(invoice,config);
        check(s(task,"invoice_id").equals(id(invoice))&&s(task,"customer_id").equals(id(invoice.get("customer")))&&s(task,"subscription_id").equals(subscription(invoice)),"direct invoice ownership mismatch");return invoice;
    }
    private void openBalance(Map<String,Object> task,Map<String,Object> invoice){
        long amount=n(task,"original_minor");
        check("open".equals(s(invoice,"status"))&&"charge_automatically".equals(s(invoice,"collection_method"))&&"usd".equals(s(invoice,"currency")),"direct invoice not collectible");
        check(amount>0&&n(invoice,"total")==amount&&n(invoice,"amount_due")==amount&&n(invoice,"amount_remaining")==amount&&n(invoice,"amount_paid")==0,"direct invoice balance changed");
        check(n(invoice,"starting_balance")==0&&n(invoice,"ending_balance")==0&&n(invoice,"pre_payment_credit_notes_amount")==0&&n(invoice,"post_payment_credit_notes_amount")==0&&!Boolean.TRUE.equals(invoice.get("paid_out_of_band")),"direct invoice adjustment");
        check(n(task,"step_no")==0,"discounted task cannot switch collection methods");
    }
    private Map<String,Object> originalOrder(Map<String,Object> task){
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT * FROM nova_payment_order WHERE id=? AND mode=? AND status='PAID' AND checkout_type='SUBSCRIPTION'",s(task,"order_id"),config.mode());check(rows.size()==1,"direct paid original order missing");
        Map<String,Object> order=rows.get(0);check(n(task,"original_minor")==n(order,order.get("renewal_price_minor")==null?"price_minor":"renewal_price_minor")&&"USD".equalsIgnoreCase(s(order,"currency")),"direct order amount mismatch");return order;
    }
    private boolean subscriptionCollectible(Map<String,Object> task){
        Map<String,Object> sub=get("/v1/subscriptions/"+s(task,"subscription_id"));environment(sub,config);
        Map<String,Object> metadata=map(sub.get("metadata"));
        check(s(task,"subscription_id").equals(id(sub))&&s(task,"customer_id").equals(id(sub.get("customer")))&&s(task,"order_id").equals(s(metadata,"order_id"))&&config.getOrigin().equals(s(metadata,"origin")),"direct subscription ownership mismatch");
        return !Boolean.TRUE.equals(sub.get("cancel_at_period_end"))&&Arrays.asList("active","past_due").contains(s(sub,"status"))&&s(task,"invoice_id").equals(id(sub.get("latest_invoice")));
    }
    private Map<String,Object> invoiceIntent(Map<String,Object> task,Map<String,Object> invoice){
        Object value=invoice.get("payment_intent");
        if(value==null){
            Map<String,Object> expanded=get("/v1/invoices/"+id(invoice)+"?expand[]=payments.data.payment.payment_intent");environment(expanded,config);
            check(id(invoice).equals(id(expanded))&&s(task,"customer_id").equals(id(expanded.get("customer"))),"direct expanded invoice mismatch");
            Map<String,Object> payments=map(expanded.get("payments"));check(!Boolean.TRUE.equals(payments.get("has_more")),"direct payment list incomplete");
            Object data=payments.get("data");if(data instanceof List)for(Object row:(List<?>)data){Map<String,Object> item=map(row);if("paid".equals(s(item,"status"))||"canceled".equals(s(item,"status")))continue;
                Object candidate=map(item.get("payment")).get("payment_intent");if(candidate!=null){check(value==null,"direct multiple pending payments");value=candidate;}}
        }
        String pid=id(value);check(pid.matches("pi_[A-Za-z0-9]+"),"direct missing source payment");
        Map<String,Object> intent=value instanceof Map?map(value):get("/v1/payment_intents/"+pid);environment(intent,config);
        check(pid.equals(id(intent))&&s(task,"customer_id").equals(id(intent.get("customer"))),"direct source customer mismatch");return intent;
    }
    private Map<String,Object> sourceCharge(Map<String,Object> task,Map<String,Object> intent){
        Object value=intent.get("latest_charge");if(value==null)value=map(intent.get("last_payment_error")).get("charge");
        String cid=id(value);check(cid.matches("ch_[A-Za-z0-9]+"),"direct source charge unavailable");
        Map<String,Object> charge=value instanceof Map?map(value):get("/v1/charges/"+cid);environment(charge,config);
        check(cid.equals(id(charge))&&id(intent).equals(id(charge.get("payment_intent")))&&s(task,"customer_id").equals(id(charge.get("customer")))&&!Boolean.TRUE.equals(charge.get("paid")),"direct charge ownership or state mismatch");return charge;
    }
    private String sourceBlocked(Map<String,Object> task,Map<String,Object> intent){
        check(n(intent,"amount")==n(task,"original_minor")&&"usd".equals(s(intent,"currency")),"direct source amount mismatch");
        String blocked=RenewalRetryPolicy.blockReason(intent,sourceCharge(task,intent));
        if(!blocked.isEmpty())return blocked;
        if(!"requires_payment_method".equals(s(intent,"status")))return "source_payment_not_retryable";
        return RenewalRetryPolicy.directRetryable(RenewalRetryPolicy.decline(intent))?"":"source_decline_not_retryable";
    }
    private boolean linked(Map<String,Object> invoice,String pid){
        if(!invoice.containsKey("payments")){
            Map<String,Object> expanded=get("/v1/invoices/"+id(invoice)+"?expand[]=payments.data.payment.payment_intent");environment(expanded,config);
            check(id(invoice).equals(id(expanded))&&id(invoice.get("customer")).equals(id(expanded.get("customer")))&&subscription(invoice).equals(subscription(expanded)),"direct linked invoice ownership mismatch");
            invoice=expanded;
        }
        Map<String,Object> payments=map(invoice.get("payments"));check(!Boolean.TRUE.equals(payments.get("has_more")),"direct attached payment list incomplete");
        Object data=payments.get("data");if(data instanceof List)for(Object row:(List<?>)data)if(pid.equals(id(map(map(row).get("payment")).get("payment_intent"))))return true;return false;
    }
    private void verifyPayment(Map<String,Object> task,Map<String,Object> saved,Map<String,Object> intent){
        environment(intent,config);Map<String,Object> metadata=map(intent.get("metadata"));
        check(id(intent).matches("pi_[A-Za-z0-9]+")&&(s(saved,"payment_intent_id").isEmpty()||s(saved,"payment_intent_id").equals(id(intent)))&&s(task,"customer_id").equals(id(intent.get("customer"))),"direct payment identity mismatch");
        String method=id(intent.get("payment_method"));if(method.isEmpty())method=id(map(intent.get("last_payment_error")).get("payment_method"));
        check(n(saved,"amount_minor")==n(intent,"amount")&&s(saved,"currency").equals(s(intent,"currency"))&&s(saved,"payment_method_id").equals(method),"direct payment amount or method mismatch");
        check(config.getOrigin().equals(s(metadata,"origin"))&&s(task,"order_id").equals(s(metadata,"order_id"))&&s(task,"invoice_id").equals(s(metadata,"invoice_id"))&&"renewal_direct_v1".equals(s(metadata,"purpose")),"direct payment metadata mismatch");
    }
    @Override public void collect(Map<String,Object> task){
        try(com.shortdrama.service.StripeAccountService.Scope accountScope=config.orderScope(s(task,"order_id"),false)) {
        check(s(task,"invoice_id").matches("in_[A-Za-z0-9]+")&&env().equals(s(task,"environment")),"direct task environment mismatch");
        String iid=s(task,"invoice_id");List<Map<String,Object>> rows=jdbc.queryForList("SELECT * FROM nova_renewal_direct_payment WHERE invoice_id=? AND environment=?",iid,env());
        Map<String,Object> saved=rows.isEmpty()?null:rows.get(0),invoice=ownedInvoice(task),order=originalOrder(task);
        if(saved==null){
            if(startEpoch<=0){state(task,"STOPPED","STOPPED","direct_collection_disabled");return;}
            openBalance(task,invoice);if(!subscriptionCollectible(task)){state(task,"STOPPED","STOPPED","subscription_not_collectible");return;}
            check(("subscription_cycle".equals(s(invoice,"billing_reason"))||"subscription_update".equals(s(invoice,"billing_reason"))&&n(order,"first_renewal_days")>0),"direct initial invoice refused");
            Map<String,Object> source=invoiceIntent(task,invoice);String blocked=sourceBlocked(task,source);if(!blocked.isEmpty()){state(task,"STOPPED","STOPPED",blocked);return;}
            List<Map<String,Object>> failures=jdbc.queryForList("SELECT id,payment_intent_id,code,decline_code,happened_at FROM nova_payment_failure WHERE invoice_id=? AND environment=? AND source='STRIPE' AND stage='RENEWAL' AND event_type='invoice.payment_failed' AND order_id=? AND subscription_id=? ORDER BY happened_at DESC,id DESC LIMIT 1",iid,env(),s(task,"order_id"),s(task,"subscription_id"));
            check(failures.size()==1,"direct verified failure missing");Map<String,Object> failure=failures.get(0);
            boolean historical=jdbc.queryForObject("SELECT COUNT(*) FROM nova_renewal_recovery_history WHERE invoice_id=? AND environment=? AND failure_id=? AND source_payment_intent_id=? AND route='DIRECT'",Integer.class,iid,env(),n(failure,"id"),id(source))==1;
            String recordedDecline=s(failure,"decline_code");if(recordedDecline.isEmpty())recordedDecline=s(failure,"code");
            check(id(source).equals(s(failure,"payment_intent_id"))&&RenewalRetryPolicy.decline(source).equals(recordedDecline)&&(historical||!time(failure.get("happened_at")).isBefore(LocalDateTime.ofInstant(Instant.ofEpochSecond(startEpoch),ZoneOffset.UTC))),"direct verified recent or administrator-selected failure missing");
            String method=id(source.get("payment_method"));if(method.isEmpty())method=id(map(source.get("last_payment_error")).get("payment_method"));check(method.matches("pm_[A-Za-z0-9]+"),"direct saved payment method missing");
            Map<String,Object> pm=get("/v1/payment_methods/"+method);environment(pm,config);check(method.equals(id(pm))&&s(task,"customer_id").equals(id(pm.get("customer")))&&"card".equals(s(pm,"type")),"direct payment method is not customer saved card");
            jdbc.update("INSERT INTO nova_renewal_direct_payment(invoice_id,environment,source_payment_intent_id,payment_method_id,amount_minor,currency,created_at,updated_at) VALUES (?,?,?,?,?,'usd',?,?)",iid,env(),id(source),method,n(task,"original_minor"),now(),now());
            saved=jdbc.queryForMap("SELECT * FROM nova_renewal_direct_payment WHERE invoice_id=? AND environment=?",iid,env());state(task,"PREPARING","DIRECT_PENDING","direct_preparing");
        }
        if(Arrays.asList("DECLINED","ACTION_REQUIRED","STOPPED","REVIEW").contains(s(saved,"state"))){state(task,s(saved,"state"),"STOPPED","direct_attempt_already_finished");return;}
        String pid=s(saved,"payment_intent_id");Map<String,Object> intent=pid.isEmpty()?null:get("/v1/payment_intents/"+pid);
        if(intent!=null){
            verifyPayment(task,saved,intent);String status=s(intent,"status");
            if("succeeded".equals(status)){
                check(n(intent,"amount_received")==n(saved,"amount_minor"),"direct received amount mismatch");
                invoice=ownedInvoice(task);check(linked(invoice,pid),"successful direct payment is not invoice linked");
                if(!"paid".equals(s(invoice,"status"))){state(task,"PROCESSING","DIRECT_PENDING","invoice_settlement_pending");return;}
                stripe.reconcileInvoice(iid);state(task,"PAID","PAID","direct_paid_and_reconciled");return;
            }
            if("processing".equals(status)){state(task,"PROCESSING","DIRECT_PENDING","direct_payment_processing");return;}
            if("requires_action".equals(status)){state(task,"ACTION_REQUIRED","STOPPED","authentication_required");record(task,order,pid,"authentication_required","");return;}
            if(!"requires_confirmation".equals(status)){declined(task,order,pid,s(map(intent.get("last_payment_error")),"code"),RenewalRetryPolicy.decline(intent));return;}
        }
        if("paid".equals(s(invoice,"status"))){stripe.reconcileInvoice(iid);state(task,"STOPPED","PAID","invoice_settled_without_direct_confirmation");return;}
        if(startEpoch<=0||time(saved.get("created_at")).plusHours(23).isBefore(now())){state(task,"REVIEW","REVIEW","direct_confirmation_disabled_or_expired");return;}
        openBalance(task,invoice);if(!subscriptionCollectible(task)){state(task,"STOPPED","STOPPED","subscription_not_collectible");return;}
        Map<String,Object> source=get("/v1/payment_intents/"+s(saved,"source_payment_intent_id"));environment(source,config);
        check(s(saved,"source_payment_intent_id").equals(id(source))&&s(task,"customer_id").equals(id(source.get("customer"))),"direct saved source identity mismatch");
        String blocked=sourceBlocked(task,source);if(!blocked.isEmpty()){state(task,"STOPPED","STOPPED",blocked);return;}
        Map<String,Object> frozen=api.request("POST","/v1/invoices/"+iid,form("auto_advance","false"),key(iid,"freeze",saved));environment(frozen,config);check(iid.equals(id(frozen))&&Boolean.FALSE.equals(frozen.get("auto_advance")),"direct automatic invoice retry not paused");
        if(intent==null){
            intent=api.request("POST","/v1/payment_intents",form("amount",Long.toString(n(saved,"amount_minor")),"currency",s(saved,"currency"),"customer",s(task,"customer_id"),"payment_method",s(saved,"payment_method_id"),"payment_method_types[0]","card","confirm","false","metadata[origin]",config.getOrigin(),"metadata[order_id]",s(task,"order_id"),"metadata[invoice_id]",iid,"metadata[purpose]","renewal_direct_v1"),key(iid,"create",saved));verifyPayment(task,saved,intent);pid=id(intent);
            check("requires_confirmation".equals(s(intent,"status")),"direct payment unexpectedly confirmed");
            jdbc.update("UPDATE nova_renewal_direct_payment SET payment_intent_id=?,state='CREATED',updated_at=? WHERE invoice_id=? AND environment=?",pid,now(),iid,env());saved.put("payment_intent_id",pid);
        }
        // Attach before confirming: a missing permission or unsupported API cannot leave a charged, unlinked payment.
        invoice=ownedInvoice(task);openBalance(task,invoice);
        if(!linked(invoice,pid))invoice=api.request("POST","/v1/invoices/"+iid+"/attach_payment",form("payment_intent",pid,"expand[]","payments"),key(iid,"attach",saved));
        environment(invoice,config);check(iid.equals(id(invoice))&&s(task,"customer_id").equals(id(invoice.get("customer")))&&linked(invoice,pid),"direct attachment not verified");openBalance(task,invoice);
        if(!subscriptionCollectible(task)){state(task,"STOPPED","STOPPED","subscription_not_collectible");return;}
        state(task,"CONFIRMING","DIRECT_PENDING","direct_confirmation_requested");
        try{intent=api.request("POST","/v1/payment_intents/"+pid+"/confirm",form("off_session","true"),key(iid,"confirm",saved));verifyPayment(task,saved,intent);}
        catch(StripeFailureException e){
            if(e.providerStatus==402){declined(task,order,pid,e.code,e.declineCode);return;}throw e;
        }
        // Re-read the durable payment next tick for all results, including a lost success response.
        state(task,"PROCESSING","DIRECT_PENDING","direct_result_pending");
    
        }
    }
    private void declined(Map<String,Object> task,Map<String,Object> order,String pid,String code,String decline){
        code=StripeFailureReasons.token(code);decline=StripeFailureReasons.token(decline);
        String iid=s(task,"invoice_id");
        jdbc.update("UPDATE nova_renewal_direct_payment SET state='DECLINED',code=?,decline_code=?,updated_at=? WHERE invoice_id=? AND environment=?",code,decline,now(),iid,env());
        record(task,order,pid,code,decline);
        // Hand back to the full-price D+1/3/7/14/21 + payday schedule; it applies the 24-hour spacing and all stop rules.
        RenewalRetryPolicy.Decision decision=RenewalRetryPolicy.classify(decline,code,"","","");
        if(decision.retryable()){
            jdbc.update("UPDATE nova_renewal_recovery SET state=?,reason=?,next_at=?,last_attempt_at=?,updated_at=? WHERE invoice_id=? AND environment=?","WAITING",decision.code,now().plusSeconds(RenewalRetryPolicy.TECHNICAL_RETRY_SECONDS),now(),now(),iid,env());
            task.put("state","WAITING");task.put("reason",decision.code);
        }else{
            jdbc.update("UPDATE nova_renewal_recovery SET state=?,reason=?,next_at=?,updated_at=? WHERE invoice_id=? AND environment=?","STOPPED",decline.isEmpty()?code:decline,now().plusSeconds(RenewalRetryPolicy.TECHNICAL_RETRY_SECONDS),now(),iid,env());
            task.put("state","STOPPED");
        }
    }
    private void record(Map<String,Object> task,Map<String,Object> order,String pid,String code,String decline){
        code=StripeFailureReasons.token(code);decline=StripeFailureReasons.token(decline);String[] explanation=StripeFailureReasons.explain(code,decline);
        jdbc.update("INSERT IGNORE INTO nova_payment_failure(dedupe_key,order_id,subject,environment,source,stage,event_type,code,decline_code,error_type,message,reason,advice,payment_intent_id,invoice_id,subscription_id,amount_minor,currency,attempt_count,happened_at,created_at) VALUES (?,?,?,?,'BACKEND','RENEWAL','recovery.direct',?,?,'card_error','Renewal direct collection did not complete',?,?,?,?,?,?,'usd',1,?,?)", "direct:"+env()+":"+s(task,"invoice_id"),order.get("id"),order.get("subject"),env(),code,decline,explanation[0],explanation[1],pid,s(task,"invoice_id"),s(task,"subscription_id"),n(task,"original_minor"),now(),now());
    }
}
