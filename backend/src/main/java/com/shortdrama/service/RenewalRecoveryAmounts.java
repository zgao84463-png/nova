package com.shortdrama.service;

import com.shortdrama.config.StripeProperties;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Only locally authorized, provider-verified pre-payment credits relax normal invoice checks. */
public final class RenewalRecoveryAmounts {
    private RenewalRecoveryAmounts(){}
    @SuppressWarnings("unchecked") public static Map<String,Object> map(Object o){return o instanceof Map?(Map<String,Object>)o:Collections.emptyMap();}
    public static String s(Map<String,Object> m,String k){return m.get(k)==null?"":m.get(k).toString();}
    public static long n(Map<String,Object> m,String k){return m.get(k) instanceof Number?((Number)m.get(k)).longValue():0;}
    public static String id(Object o){return o instanceof Map?s(map(o),"id"):o==null?"":o.toString();}
    public static String subscription(Map<String,Object> i){String sid=id(i.get("subscription"));return sid.isEmpty()?id(map(map(i.get("parent")).get("subscription_details")).get("subscription")):sid;}
    public static void check(boolean ok,String reason){if(!ok)throw new ResponseStatusException(HttpStatus.CONFLICT,"Renewal recovery verification: "+reason);}
    public static void environment(Map<String,Object> value,StripeProperties config){check(Boolean.valueOf(!config.isTest()).equals(value.get("livemode")),"environment mismatch");}
    public static void credit(Map<String,Object> note,Map<String,Object> task,int step,StripeProperties config){
        environment(note,config);
        check(id(note.get("invoice")).equals(s(task,"invoice_id"))&&id(note.get("customer")).equals(s(task,"customer_id"))&&"usd".equals(s(note,"currency")),"credit ownership mismatch");
        check("issued".equals(s(note,"status"))&&"pre_payment".equals(s(note,"type"))&&n(note,"amount")==500&&n(note,"total")==500&&n(note,"pre_payment_amount")==500&&n(note,"post_payment_amount")==0,"invalid pre-payment credit");
        check(note.get("customer_balance_transaction")==null&&note.get("refund")==null&&(!(note.get("refunds") instanceof List)||((List<?>)note.get("refunds")).isEmpty())&&n(note,"out_of_band_amount")==0,"credit affects another balance");
        Map<String,Object> metadata=map(note.get("metadata"));
        check(config.getOrigin().equals(s(metadata,"origin"))&&"renewal_recovery_v1".equals(s(metadata,"purpose"))&&s(task,"invoice_id").equals(s(metadata,"invoice_id"))&&Integer.toString(step).equals(s(metadata,"step")),"unrecognized credit");
    }
    public static long verifiedCredit(JdbcTemplate jdbc,StripeClient api,StripeProperties config,Map<String,Object> invoice,Map<String,Object> order){
        long amount=n(invoice,"pre_payment_credit_notes_amount");
        if(amount==0){check(n(invoice,"post_payment_credit_notes_amount")==0,"unexpected post-payment credit");return 0;}
        check(!"subscription_create".equals(s(invoice,"billing_reason"))&&"usd".equals(s(invoice,"currency"))&&amount>0&&amount%500==0,"unexpected credited invoice");
        List<Map<String,Object>> tasks=jdbc.queryForList("SELECT * FROM nova_renewal_recovery WHERE invoice_id=? AND environment=?",s(invoice,"id"),config.isTest()?"test":"live");
        check(tasks.size()==1,"credit is not locally authorized");Map<String,Object> task=tasks.get(0);
        long original=order.get("renewal_price_minor")==null?n(order,"price_minor"):n(order,"renewal_price_minor");
        check(s(task,"order_id").equals(s(order,"id"))&&s(task,"subscription_id").equals(subscription(invoice))&&s(task,"customer_id").equals(id(invoice.get("customer")))&&n(task,"original_minor")==original&&n(invoice,"total")==original&&amount<original,"credited plan mismatch");
        List<Map<String,Object>> steps=jdbc.queryForList("SELECT * FROM nova_renewal_recovery_attempt WHERE invoice_id=? AND credit_note_id<>'' ORDER BY step_no",s(invoice,"id"));
        check(steps.size()==amount/500,"credit ledger not committed yet");
        int step=0;for(Map<String,Object> row:steps){
            check(n(row,"step_no")==++step&&n(row,"target_minor")==original-step*500L,"invalid credit sequence");
            Map<String,Object> note=api.request("GET","/v1/credit_notes/"+s(row,"credit_note_id"),Collections.emptyMap(),null);credit(note,task,step,config);
        }
        check(n(invoice,"starting_balance")==0&&n(invoice,"ending_balance")==0&&n(invoice,"amount_remaining")==0&&n(invoice,"amount_paid")==original-amount&&n(invoice,"amount_due")==original-amount,"credited payment mismatch");
        return amount;
    }
}
