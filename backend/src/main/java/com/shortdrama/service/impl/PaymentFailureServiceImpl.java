package com.shortdrama.service.impl;

import com.shortdrama.service.*;
import com.shortdrama.config.StripeProperties;
import com.shortdrama.utils.AdminTime;
import java.time.*;
import java.util.*;
import javax.servlet.http.HttpServletRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.context.annotation.DependsOn;
import org.springframework.transaction.annotation.*;
import org.springframework.web.context.request.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Append-only diagnostics. No raw provider objects, card data or credentials are persisted. */
@Service
@DependsOn("paymentFailureSchemaInitializer")
public class PaymentFailureServiceImpl implements PaymentFailureService {
    private final JdbcTemplate jdbc;private final StripeProperties config;private final StripeClient api;
    public PaymentFailureServiceImpl(JdbcTemplate jdbc,StripeProperties config,StripeClient api){this.jdbc=jdbc;this.config=config;this.api=api;}
    private String env(){return config.isTest()?"test":"live";}
    @SuppressWarnings("unchecked") private static Map<String,Object> map(Object o){return o instanceof Map?(Map<String,Object>)o:Collections.emptyMap();}
    private static String s(Map<String,Object> m,String key){return m.get(key)==null?"":m.get(key).toString();}
    private static String id(Object o){return StripeFailureReasons.token(o instanceof Map?map(o).get("id"):o);}
    private static Long number(Object o){return o instanceof Number?((Number)o).longValue():null;}
    private static LocalDateTime now(){return LocalDateTime.now(ZoneOffset.UTC);}
    private static LocalDateTime date(Object o){Long n=number(o);return n==null||n<=0?null:LocalDateTime.ofInstant(Instant.ofEpochSecond(n),ZoneOffset.UTC);}
    private static Object invoiceIntent(Map<String,Object> invoice){
        Object intent=invoice.get("payment_intent");if(intent!=null)return intent;
        Object data=map(invoice.get("payments")).get("data");
        if(data instanceof List)for(Object item:(List<?>)data){Object candidate=map(map(item).get("payment")).get("payment_intent");if(candidate!=null&&!"paid".equals(s(map(item),"status")))return candidate;}
        return null;
    }
    private Map<String,Object> order(String oid){
        if(oid==null||!oid.matches("[a-f0-9]{32}"))return Collections.emptyMap();
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT id,subject,price_minor,currency,charge_type FROM nova_payment_order WHERE id=? AND mode=?",oid,config.mode());
        return rows.isEmpty()?Collections.emptyMap():rows.get(0);
    }
    private String requestOrder(){
        RequestAttributes a=RequestContextHolder.getRequestAttributes();if(!(a instanceof ServletRequestAttributes))return "";
        String path=((ServletRequestAttributes)a).getRequest().getRequestURI();
        return path.matches("/api/billing/orders/[a-f0-9]{32}/(checkout|pay|mock-pay|cancel)")?path.split("/")[4]:"";
    }
    private void append(Map<String,Object> order,String dedupe,String source,String stage,String type,Map<String,Object> error,String request,String pi,String invoice,String sub,Long amount,String currency,Integer attempts,LocalDateTime retry,LocalDateTime happened){
        String code=StripeFailureReasons.token(error.get("code")),decline=StripeFailureReasons.token(error.get("decline_code"));
        String[] analysis=StripeFailureReasons.explain(code,decline);
        jdbc.update("INSERT IGNORE INTO nova_payment_failure(dedupe_key,order_id,subject,environment,source,stage,event_type,code,decline_code,error_type,message,reason,advice,request_id,payment_intent_id,invoice_id,subscription_id,amount_minor,currency,attempt_count,next_retry_at,happened_at,created_at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
            dedupe,order.get("id"),order.get("subject"),env(),source,stage,StripeFailureReasons.token(type),code,decline,StripeFailureReasons.token(error.get("type")),StripeFailureReasons.message(error.get("message")),analysis[0],analysis[1],StripeFailureReasons.token(request),pi,invoice,sub,amount,currency,attempts,retry,happened==null?now():happened,now());
    }
    @Override @Transactional public void webhook(Map<String,Object> event){
        String type=s(event,"type");
        if(!Arrays.asList("payment_intent.payment_failed","invoice.payment_failed","invoice.payment_action_required","invoice.finalization_failed","checkout.session.async_payment_failed","checkout.session.expired","payment_intent.canceled","charge.failed").contains(type))return;
        if(!Boolean.valueOf(!config.isTest()).equals(event.get("livemode")))throw new ResponseStatusException(HttpStatus.CONFLICT,"Stripe environment mismatch.");
        String eid=id(event);if(!eid.matches("evt_[A-Za-z0-9]+"))throw new ResponseStatusException(HttpStatus.CONFLICT,"Invalid Stripe event.");
        Map<String,Object> object=map(map(event.get("data")).get("object"));
        Map<String,Object> metadata=map(object.get("metadata"));
        String oid=s(metadata,"order_id"),pi="",invoice="",sub="",stage="INITIAL";
        Map<String,Object> error=map(object.get("last_payment_error"));
        if(type.startsWith("invoice.")){
            invoice=id(object);sub=id(object.get("subscription"));
            Map<String,Object> details=map(map(object.get("parent")).get("subscription_details"));
            if(sub.isEmpty())sub=id(details.get("subscription"));
            if(oid.isEmpty())oid=s(map(details.get("metadata")),"order_id");
            if(oid.isEmpty())oid=s(map(map(object.get("subscription_details")).get("metadata")),"order_id");
            if(!"subscription_create".equals(s(object,"billing_reason")))stage="RENEWAL";
            if(error.isEmpty())error=map(object.get("last_finalization_error"));
            Object intent=invoiceIntent(object);
            if(intent==null&&error.isEmpty()&&invoice.matches("in_[A-Za-z0-9]+")){
                try{Map<String,Object> expanded=api.request("GET","/v1/invoices/"+invoice+"?expand[]=payments.data.payment.payment_intent",Collections.emptyMap(),null);
                    if(Boolean.valueOf(!config.isTest()).equals(expanded.get("livemode"))&&id(object.get("customer")).equals(id(expanded.get("customer"))))intent=invoiceIntent(expanded);
                }catch(RuntimeException ignored){/* Missing permissions must not discard the original failure event. */}
            }
            pi=id(intent);
            if(error.isEmpty()&&!pi.isEmpty()){
                try{Map<String,Object> payment=intent instanceof Map?map(intent):api.request("GET","/v1/payment_intents/"+pi,Collections.emptyMap(),null);
                    if(Boolean.valueOf(!config.isTest()).equals(payment.get("livemode"))&&id(object.get("customer")).equals(id(payment.get("customer"))))error=map(payment.get("last_payment_error"));
                }catch(RuntimeException ignored){/* Preserve the verified invoice event even if enrichment is unavailable. */}
            }
        }else if(type.startsWith("payment_intent.")){pi=id(object);invoice=id(object.get("invoice"));}
        else if(type.startsWith("checkout.session.")){
            List<String> rows=jdbc.queryForList("SELECT order_id FROM nova_stripe_checkout WHERE session_id=? AND environment=?",String.class,id(object),env());
            if(rows.isEmpty())return;oid=rows.get(0);sub=id(object.get("subscription"));pi=id(object.get("payment_intent"));
        }else{pi=id(object.get("payment_intent"));invoice=id(object.get("invoice"));error=new LinkedHashMap<>();error.put("code",object.get("failure_code"));error.put("message",object.get("failure_message"));}
        if(oid.isEmpty()&&!sub.isEmpty()){
            List<String> rows=jdbc.queryForList("SELECT order_id FROM nova_stripe_checkout WHERE subscription_id=? AND environment=?",String.class,sub,env());
            if(!rows.isEmpty())oid=rows.get(0);
        }
        if(oid.isEmpty()&&!invoice.isEmpty()){
            List<String> rows=jdbc.queryForList("SELECT order_id FROM nova_stripe_invoice WHERE id=?",String.class,invoice);
            if(!rows.isEmpty())oid=rows.get(0);
        }
        Map<String,Object> order=order(oid);
        if(order.isEmpty())return; // Shared Stripe account: never ingest another site's payments.
        List<String> customers=jdbc.queryForList("SELECT customer_id FROM nova_stripe_checkout WHERE order_id=? AND environment=?",String.class,oid,env());
        if(customers.isEmpty()||!customers.get(0).equals(id(object.get("customer"))))throw new ResponseStatusException(HttpStatus.CONFLICT,"Failure event checkout association mismatch.");
        error=new LinkedHashMap<>(error);
        if(s(error,"code").isEmpty())error.put("code",type.equals("checkout.session.expired")?"checkout_expired":type.equals("payment_intent.canceled")?"payment_canceled":type.equals("invoice.payment_action_required")?"authentication_required":type.equals("invoice.finalization_failed")?"invoice_finalization_failed":type.equals("invoice.payment_failed")?"invoice_payment_failed":"unknown");
        if(type.equals("payment_intent.canceled"))error.put("message",s(object,"cancellation_reason"));
        if(type.equals("checkout.session.expired"))stage="SESSION_EXPIRED";
        if(type.equals("payment_intent.canceled"))stage="PAYMENT_CANCELED";
        Long amount=number(object.get(type.startsWith("invoice.")?"amount_due":"amount"));
        if(amount==null)amount=number(object.get("amount_total"));
        String currency=StripeFailureReasons.token(object.get("currency"));
        Long attempts=number(object.get("attempt_count"));
        append(order,"stripe:"+eid,"STRIPE",stage,type,error,id(event.get("request")),pi,invoice,sub,amount,currency,attempts==null?null:attempts.intValue(),date(object.get("next_payment_attempt")),date(event.get("created")));
    }
    @Override @Transactional(propagation=Propagation.REQUIRES_NEW) public void apiFailure(String method,String path,Map<String,String> values,StripeFailureException e){
        String oid=requestOrder();if(oid.isEmpty()&&values!=null)oid=values.getOrDefault("metadata[order_id]",values.getOrDefault("subscription_data[metadata][order_id]",""));
        Map<String,Object> order=order(oid),error=new LinkedHashMap<>();
        error.put("code",e.code);error.put("decline_code",e.declineCode);error.put("type",e.errorType);error.put("message",e.providerMessage);
        String request=e.requestId;
        append(order,"api:"+(request.isEmpty()?UUID.randomUUID():request),"BACKEND","STRIPE_API",method,error,request,path.startsWith("/v1/payment_intents/")?id(path.substring(20)):"","","",number(order.get("price_minor")),s(order,"currency"),null,null,now());
    }
    @Override @Transactional(propagation=Propagation.REQUIRES_NEW) public void requestFailure(Throwable error){
        if(error instanceof StripeFailureException)return;
        String oid=requestOrder();if(oid.isEmpty())return;
        Map<String,Object> order=order(oid);if(order.isEmpty())return;
        Map<String,Object> detail=new LinkedHashMap<>();detail.put("code","checkout_request_failed");detail.put("type",error.getClass().getSimpleName());
        detail.put("message",error instanceof ResponseStatusException?((ResponseStatusException)error).getReason():"Unexpected checkout processing error; inspect server trace.");
        append(order,"request:"+UUID.randomUUID(),"BACKEND","CHECKOUT_REQUEST","",detail,"","","","",number(order.get("price_minor")),s(order,"currency"),null,null,now());
    }
    @Override @Transactional public void clientFailure(String subject,String oid,ClientReport r){
        Map<String,Object> order=order(oid);
        if(order.isEmpty()||!subject.equals(order.get("subject")))throw new ResponseStatusException(HttpStatus.NOT_FOUND,"Order not found.");
        if(r==null||r.attemptId==null||!r.attemptId.matches("[A-Za-z0-9-]{16,64}")||!Arrays.asList("FORM_LOAD","FORM_TIMEOUT","WALLET_LOAD","CONFIRM","VERIFY").contains(r.stage))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid payment diagnostic.");
        if(jdbc.queryForObject("SELECT COUNT(*) FROM nova_payment_failure WHERE subject=? AND source='BROWSER' AND created_at>?",Integer.class,subject,now().minusMinutes(1))>=60)throw new ResponseStatusException(HttpStatus.TOO_MANY_REQUESTS,"Too many payment diagnostics.");
        Map<String,Object> error=new LinkedHashMap<>();error.put("code",r.code);error.put("decline_code",r.declineCode);error.put("type",r.type);error.put("message",r.message);
        append(order,"browser:"+oid+":"+r.attemptId,"BROWSER",r.stage,"client.reported",error,"","","","",number(order.get("price_minor")),s(order,"currency"),null,null,now());
    }
    @Override @Transactional(readOnly=true) public Map<String,Object> search(Map<String,String> f){
        int page, size;LocalDate from,to;
        try{page=Integer.parseInt(f.getOrDefault("page","1"));size=Integer.parseInt(f.getOrDefault("size","20"));from=LocalDate.parse(f.getOrDefault("from",LocalDate.now(ZoneOffset.ofHours(-7)).toString()));to=LocalDate.parse(f.getOrDefault("to",from.toString()));}catch(Exception e){throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid failure query.");}
        if(page<1||page>100000||size<1||size>100||to.isBefore(from)||from.plusDays(366).isBefore(to))throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid failure query.");
        StringBuilder where=new StringBuilder(" WHERE f.happened_at>=? AND f.happened_at<?");List<Object> args=new ArrayList<>();
        args.add(from.atStartOfDay().plusHours(7));args.add(to.plusDays(1).atStartOfDay().plusHours(7));
        for(String key:Arrays.asList("order_id","source","code","environment")){String value=f.getOrDefault(key,"");if(value.length()>100)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid failure filter.");if(!value.isEmpty()){where.append(" AND f.").append(key).append("=?");args.add(value);}}
        long total=jdbc.queryForObject("SELECT COUNT(*) FROM nova_payment_failure f"+where,Long.class,args.toArray());
        page=Math.min(page,Math.max(1,(int)((total+size-1)/size)));args.add(size);args.add((page-1)*size);
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT f.*,o.title,u.email FROM nova_payment_failure f LEFT JOIN nova_payment_order o ON o.id=f.order_id LEFT JOIN nova_user u ON u.subject=f.subject"+where+" ORDER BY f.happened_at DESC,f.id DESC LIMIT ? OFFSET ?",args.toArray());
        for(Map<String,Object> row:rows){row.remove("dedupe_key");String code=StripeFailureReasons.token(row.get("code")),decline=StripeFailureReasons.token(row.get("decline_code"));
            row.put("reason_label",PaymentFailureCodes.label(code,decline));row.put("code_label",PaymentFailureCodes.label(code));row.put("decline_label",PaymentFailureCodes.label(decline));row.put("error_type_label",PaymentFailureCodes.type(StripeFailureReasons.token(row.get("error_type"))));
            if("BROWSER".equals(row.get("source"))){
                row.put("reason_label",PaymentFailureCodes.browserReason(code,decline,Objects.toString(row.get("message"),"")));
                if("paymentFailed".equalsIgnoreCase(code))row.put("code_label","支付失败（"+code+"）");
            }
            for(String key:Arrays.asList("happened_at","created_at","next_retry_at")){Object v=row.get(key);if(v!=null){LocalDateTime d=v instanceof LocalDateTime?(LocalDateTime)v:((java.sql.Timestamp)v).toLocalDateTime();row.put(key,d.toInstant(ZoneOffset.UTC).toString());}}}
        Map<String,Object> result=new LinkedHashMap<>();result.put("items",rows);result.put("total",total);result.put("page",page);result.put("size",size);return result;
    }
}
