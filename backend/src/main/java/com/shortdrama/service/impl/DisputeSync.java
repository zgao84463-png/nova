package com.shortdrama.service.impl;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.shortdrama.config.*;
import com.shortdrama.service.*;
import com.shortdrama.utils.BillingSites;
import com.shortdrama.utils.TrafficValues;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Read-only Stripe import. Local evidence is joined by provider references, never email/price guesses. */
@Component
public class DisputeSync {
    private final JdbcTemplate jdbc;
    private final StripeAccountService accounts;
    private final StripeClient client;
    private final StripeProperties settings;
    private final ObjectMapper json;
    private final TransactionTemplate transaction;
    private final boolean enabled;
    private final AtomicBoolean running=new AtomicBoolean();
    private final ExecutorService worker=Executors.newSingleThreadExecutor(task->{Thread t=new Thread(task,"dispute-sync");t.setDaemon(true);return t;});
    private volatile long lastStarted;
    private volatile String error="";
    public DisputeSync(JdbcTemplate jdbc,StripeAccountService accounts,StripeClient client,StripeProperties settings,ObjectMapper json,
                       PlatformTransactionManager tx,@Value("${app.disputes.sync-enabled:false}") boolean enabled){
        this.jdbc=jdbc;this.accounts=accounts;this.client=client;this.settings=settings;this.json=json;
        this.transaction=new TransactionTemplate(tx);this.enabled=enabled;
    }
    static long now(){return Instant.now().getEpochSecond();}
    static String str(Object x){return Objects.toString(x,"");}
    static long number(Object x){return x instanceof Number?((Number)x).longValue():0;}
    @SuppressWarnings("unchecked") static Map<String,Object> map(Object x){return x instanceof Map?(Map<String,Object>)x:Collections.emptyMap();}
    static List<?> list(Object x){return x instanceof List?(List<?>)x:Collections.emptyList();}
    private static String id(Object x){String s=str(x instanceof Map?map(x).get("id"):x);return s.matches("[A-Za-z0-9_]{1,128}")?s:"";}
    private static String code(Object x){String v=str(x);return v.matches("[A-Za-z0-9_.-]{1,48}")?v:"";}
    private static Long timestamp(Object x){return number(x)>0?number(x):null;}
    private static void require(boolean ok){if(!ok)throw new IllegalStateException("Incomplete dispute response");}
    @Scheduled(initialDelay=30000,fixedDelay=3600000)
    public void scheduled(){if(SiteWorkspaceContext.primary())start();}
    public synchronized boolean start(){
        if(!enabled||settings.isTest()||DemoDataSourceContext.isDemo()||now()-lastStarted<60||!running.compareAndSet(false,true))return false;
        lastStarted=now();error="";
        worker.execute(()->{
            try(SiteWorkspaceContext.Scope site=SiteWorkspaceContext.use(BillingSites.PRIMARY)){refresh();}
            catch(Exception ex){error="sync_failed";org.slf4j.LoggerFactory.getLogger(getClass()).warn("Dispute import stopped: {}",ex.getClass().getSimpleName());}
            finally{running.set(false);}
        });
        return true;
    }
    public boolean connected(){return enabled&&!settings.isTest();}
    public boolean running(){return running.get();}
    public String error(){return settings.isTest()?"test_mode":!enabled?"disabled":error;}
    @PreDestroy public void shutdown(){worker.shutdownNow();}
    void refresh(){
        List<String> profiles=jdbc.queryForList("SELECT id FROM nova_stripe_account_profile WHERE environment='live' ORDER BY active DESC,id",String.class);
        if(profiles.isEmpty()){if(settings.baseConfigured())profiles.add("base");else {error="no_account";return;}}
        for(String profile:profiles){
            if(Thread.currentThread().isInterrupted())return;
            jdbc.update("INSERT INTO nova_dispute_sync(profile_id,last_attempt,problem) VALUES(?,?,'incomplete') ON DUPLICATE KEY UPDATE last_attempt=VALUES(last_attempt),problem='incomplete'",profile,now());
            try(StripeAccountService.Scope ignored=accounts.disputeAccount(profile)){
                int count=readAll(profile);
                jdbc.update("UPDATE nova_dispute_sync SET last_success=?,records_seen=?,problem='' WHERE profile_id=?",now(),count,profile);
            }catch(Exception ex){
                String issue=ex instanceof StripeFailureException?"stripe_http_"+((StripeFailureException)ex).providerStatus:"sync_failed";
                jdbc.update("UPDATE nova_dispute_sync SET problem=? WHERE profile_id=?",issue,profile);
                org.slf4j.LoggerFactory.getLogger(getClass()).warn("Dispute profile import failed: {} / {}",issue,ex.getClass().getSimpleName());
            }
        }
    }
    private int readAll(String profile) throws Exception {
        Set<String> cursors=new HashSet<>();int total=0;String after="";boolean expand=true;
        while(!Thread.currentThread().isInterrupted()){
            String cursor=after.isEmpty()?"":"&starting_after="+after;
            Map<String,Object> page;
            try{page=client.request("GET","/v1/disputes?limit=100"+(expand?"&expand%5B%5D=data.charge":"")+cursor,null,null);}
            catch(StripeFailureException ex){
                if(!expand||(ex.providerStatus!=400&&ex.providerStatus!=403))throw ex;
                expand=false;continue;
            }
            require(page.get("data") instanceof List && page.get("has_more") instanceof Boolean);
            List<?> rows=list(page.get("data"));
            for(Object obj:rows){
                if(Thread.currentThread().isInterrupted())throw new InterruptedException();
                Map<String,Object> d=map(obj);after=id(d.get("id"));require(!after.isEmpty());
                if(!Boolean.TRUE.equals(d.get("livemode")))continue;
                save(profile,d);total++;
            }
            if(!Boolean.TRUE.equals(page.get("has_more")))return total;
            require(!rows.isEmpty()&&cursors.add(after));
        }
        throw new InterruptedException();
    }
    private String invoice(String pi){
        if(!pi.matches("pi_[a-zA-Z0-9_]+"))return "";
        try{
            Map<String,Object> page=client.request("GET","/v1/invoice_payments?payment%5Btype%5D=payment_intent&payment%5Bpayment_intent%5D="+pi+"&limit=2",null,null);
            List<?> data=list(page.get("data"));
            if(data.size()==1&&!Boolean.TRUE.equals(page.get("has_more"))){
                Map<String,Object> row=map(data.get(0));
                if(pi.equals(id(map(row.get("payment")).get("payment_intent"))))return id(row.get("invoice"));
            }
        }catch(StripeFailureException unavailable){ /* Keep the dispute even without invoice read access. */ }
        return "";
    }
    private String[] locate(String profile,String pi,String charge,String invoice){
        if(pi.isEmpty()&&charge.isEmpty()&&invoice.isEmpty())return null;
        String[] answer=null;
        for(String site:SiteWorkspaceContext.sites())try(SiteWorkspaceContext.Scope scope=SiteWorkspaceContext.use(site)){
            List<String> orders=jdbc.queryForList("SELECT o.id FROM nova_payment_order o LEFT JOIN nova_stripe_order_account a ON a.order_id=o.id "+
                "WHERE o.mode='stripe' AND o.provider_ref<>'' AND o.provider_ref IN (?,?,?) AND (a.profile_id IS NULL OR a.profile_id=?) LIMIT 2",String.class,pi,charge,invoice,profile);
            if(orders.size()>1||(!orders.isEmpty()&&answer!=null))return null;
            if(orders.size()==1)answer=new String[]{site,orders.get(0)};
        }
        return answer;
    }
    private void save(String profile,Map<String,Object> d) throws Exception {
        String dispute=id(d.get("id")),status=code(d.get("status")),currency=code(d.get("currency"));
        require(!status.isEmpty()&&!currency.isEmpty()&&number(d.get("created"))>0);
        Map<String,Object> charge=map(d.get("charge")),card=map(map(d.get("payment_method_details")).get("card"));
        Map<String,Object> paidCard=map(map(charge.get("payment_method_details")).get("card"));
        Map<String,Object> evidence=map(d.get("evidence_details"));
        String pi=id(d.get("payment_intent")),ch=id(d.get("charge")),invoice=id(charge.get("invoice"));
        if(pi.isEmpty())pi=id(charge.get("payment_intent"));
        List<Map<String,Object>> old=jdbc.queryForList("SELECT case_key,invoice_id,facts FROM nova_dispute_case WHERE dispute_id=?",dispute);
        if(invoice.isEmpty()&&!old.isEmpty())invoice=str(old.get(0).get("invoice_id"));
        String[] order=locate(profile,pi,ch,invoice);
        if(order==null&&invoice.isEmpty()&&!pi.isEmpty()){
            invoice=invoice(pi);
            if(!invoice.isEmpty())order=locate(profile,pi,ch,invoice);
        }
        Map<String,Object> facts=new LinkedHashMap<>();
        Map<String,Object> proof=map(d.get("evidence"));
        List<String> attached=new ArrayList<>();
        for(String field:Arrays.asList("receipt","product_description","service_date","service_documentation","access_activity_log",
            "cancellation_policy","cancellation_policy_disclosure","cancellation_rebuttal","customer_communication","refund_policy",
            "refund_policy_disclosure","refund_refusal_explanation","duplicate_charge_documentation","duplicate_charge_explanation",
            "duplicate_charge_id","uncategorized_file","uncategorized_text")){
            if(!str(proof.get(field)).trim().isEmpty())attached.add(field);
        }
        facts.put("documents",attached);
        List<Map<String,Object>> movements=new ArrayList<>();
        for(Object item:list(d.get("balance_transactions"))){
            Map<String,Object> transaction=map(item);
            if(number(transaction.get("amount"))==0||timestamp(transaction.get("created"))==null)continue;
            Map<String,Object> action=new HashMap<>();
            action.put("at",timestamp(transaction.get("created")));
            action.put("kind",number(transaction.get("amount"))<0?"withdrawn":"reinstated");
            movements.add(action);
        }
        facts.put("movements",movements);
        facts.put("network",code(card.get("network")));
        facts.put("networkReason",code(card.get("network_reason_code")));
        facts.put("submitted",number(evidence.get("submission_count")));
        facts.put("hasEvidence",Boolean.TRUE.equals(evidence.get("has_evidence")));
        facts.put("pastDue",Boolean.TRUE.equals(evidence.get("past_due")));
        facts.put("paymentAt",timestamp(charge.get("created")));
        facts.put("originalAmount",charge.get("amount") instanceof Number?number(charge.get("amount")):null);
        facts.put("refunded",charge.get("amount_refunded") instanceof Number?number(charge.get("amount_refunded")):null);
        facts.put("originalCurrency",code(charge.get("currency")));
        facts.put("threeDS",code(map(paidCard.get("three_d_secure")).get("result")));
        if(charge.isEmpty()&&!old.isEmpty()){
            Map<String,Object> prior=map(json.readValue(str(old.get(0).get("facts")),Map.class));
            for(String field:Arrays.asList("paymentAt","originalAmount","refunded","originalCurrency","threeDS"))facts.put(field,prior.get(field));
        }
        String brand=code(card.get("brand"));if(brand.isEmpty())brand=code(paidCard.get("brand"));
        String key=old.isEmpty()?TrafficValues.uuid():str(old.get(0).get("case_key"));
        Object[] values={key,dispute,profile,order==null?"":order[0],order==null?"":order[1],ch,pi,invoice,status,code(d.get("reason")),brand,
            code(card.get("case_type")),number(d.get("created")),timestamp(evidence.get("due_by")),number(d.get("amount")),currency,json.writeValueAsString(facts),now()};
        transaction.execute(tx->{
            jdbc.update("INSERT INTO nova_dispute_case(case_key,dispute_id,profile_id,site,order_id,charge_id,payment_intent,invoice_id,status,reason,brand,case_type,created,due,amount,currency,facts,seen) "+
                "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE profile_id=VALUES(profile_id),site=VALUES(site),order_id=VALUES(order_id),charge_id=VALUES(charge_id),"+
                "payment_intent=VALUES(payment_intent),invoice_id=VALUES(invoice_id),status=VALUES(status),reason=VALUES(reason),brand=VALUES(brand),case_type=VALUES(case_type),"+
                "due=VALUES(due),amount=VALUES(amount),currency=VALUES(currency),facts=VALUES(facts),seen=VALUES(seen)",values);
            List<Map<String,Object>> last=jdbc.queryForList("SELECT status,submissions FROM nova_dispute_history WHERE case_key=? ORDER BY id DESC LIMIT 1",key);
            long count=number(facts.get("submitted"));
            if(last.isEmpty()||!status.equals(last.get(0).get("status"))||count!=number(last.get(0).get("submissions")))
                jdbc.update("INSERT INTO nova_dispute_history(case_key,status,submissions,observed) VALUES(?,?,?,?)",key,status,count,now());
            return null;
        });
    }
}
