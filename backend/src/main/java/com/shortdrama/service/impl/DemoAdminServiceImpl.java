package com.shortdrama.service.impl;

import com.shortdrama.config.*;
import com.shortdrama.service.DemoAdminService;
import com.shortdrama.utils.AdminTime;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.CommandLineRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.stereotype.Service;

/** All writes, including DDL, use qualified demo names. Source connections only SELECT. */
@Service @Order(100)
public class DemoAdminServiceImpl implements DemoAdminService,CommandLineRunner {
    public static final java.util.concurrent.locks.ReentrantReadWriteLock LOCK=new java.util.concurrent.locks.ReentrantReadWriteLock(true);
    private final DataSource source;
    private final DemoAdminProperties settings;
    private final ObjectMapper json;
    private static final Set<String> EMPTY=new HashSet<>(Arrays.asList("nova_system_log","nova_log_archive","nova_stripe_event","nova_auth_rate","nova_email_account","nova_guest_identity"));
    private static final String REAL="o.status='PAID' AND o.mode NOT IN ('mock','stripe_test') AND o.price_minor>0 AND o.paid_at IS NOT NULL";
    public DemoAdminServiceImpl(@Qualifier("productionDataSource") DataSource source,DemoAdminProperties settings,ObjectMapper json){this.source=source;this.settings=settings;this.json=json;}
    private String table(String name){settings.validate();return DemoAdminProperties.identifier(settings.getSchema())+"."+DemoAdminProperties.identifier(name);}
    private static long n(Object v){return v==null?0:((Number)v).longValue();}
    private static String s(Object v){return Objects.toString(v,"");}
    private static Map<String,Object> m(Object... v){Map<String,Object> result=new LinkedHashMap<>();for(int i=0;i<v.length;i+=2)result.put(v[i].toString(),v[i+1]);return result;}
    @Override public void run(String... args){if(settings.isEnabled()&&(settings.isRefreshOnStartup()||(settings.isInitializeOnStartup()&&!Boolean.TRUE.equals(status().get("ready")))))refresh();}
    @Override public Map<String,Object> status(){
        settings.validate();JdbcTemplate jdbc=new JdbcTemplate(source);
        int exists=jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.tables WHERE table_schema=? AND table_name='nova_demo_state'",Integer.class,settings.getSchema());
        if(exists==0)return m("ready",false,"schema",settings.getSchema());
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT completed_at,report FROM "+table("nova_demo_state")+" WHERE id=1");
        if(rows.isEmpty())return m("ready",false,"schema",settings.getSchema());
        try{return m("ready",true,"schema",settings.getSchema(),"completedAt",rows.get(0).get("completed_at"),"report",json.readValue(s(rows.get(0).get("report")),Map.class));}
        catch(java.io.IOException e){throw new IllegalStateException("Invalid demo completion record");}
    }
    @Override public Map<String,Object> refresh(){
        settings.validate();if(!settings.isEnabled())throw new IllegalStateException("Demo is disabled");
        LOCK.writeLock().lock();
        try(Connection connection=source.getConnection()){
            if(settings.getSchema().equalsIgnoreCase(connection.getCatalog()))throw new IllegalArgumentException("Demo cannot replace the active source database");
            JdbcTemplate jdbc=new JdbcTemplate(new SingleConnectionDataSource(connection,true));
            List<String> tables=jdbc.queryForList("SELECT table_name FROM information_schema.tables WHERE table_schema=? AND table_type='BASE TABLE' AND LEFT(table_name,5)='nova_' ORDER BY table_name",String.class,settings.getSourceSchema());
            tables.remove("nova_demo_state");
            if(!tables.containsAll(Arrays.asList("nova_payment_order","nova_marketing_spend","nova_marketing_cohort","nova_user","nova_wallet","nova_billing_product","nova_stripe_subscription","nova_stripe_invoice","nova_payment_failure")))throw new IllegalStateException("Source business schema is not initialized");
            jdbc.execute("CREATE DATABASE IF NOT EXISTS "+DemoAdminProperties.identifier(settings.getSchema())+" CHARACTER SET utf8mb4");
            // LIKE copies no foreign keys/triggers: no copied trigger can write back to the source.
            List<String> old=jdbc.queryForList("SELECT table_name FROM information_schema.tables WHERE table_schema=? AND table_type='BASE TABLE'",String.class,settings.getSchema());
            for(String name:old)jdbc.execute("DROP TABLE "+table(name));
            for(String name:tables)jdbc.execute("CREATE TABLE "+table(name)+" LIKE "+DemoAdminProperties.identifier(settings.getSourceSchema())+"."+DemoAdminProperties.identifier(name));
            jdbc.execute("CREATE TABLE "+table("nova_demo_state")+" (id INT PRIMARY KEY,completed_at DATETIME(3) NOT NULL,report LONGTEXT NOT NULL)");
            // Separate read-only snapshot: not even INSERT SELECT locks are taken on source rows.
            try(Connection read=source.getConnection()){
                read.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);read.setReadOnly(true);read.setAutoCommit(false);
                connection.setAutoCommit(false);
                for(String name:tables)if(!EMPTY.contains(name))copy(read,jdbc,name);
                Map<String,Object> report=new Seeder(jdbc).seed();
                report.put("copiedTables",tables.size());report.put("emptyTables",new TreeSet<>(EMPTY));
                jdbc.update("INSERT INTO "+table("nova_demo_state")+"(id,completed_at,report) VALUES(1,UTC_TIMESTAMP(3),?)",json.writeValueAsString(report));
                connection.commit();read.rollback();return report;
            }catch(Exception e){connection.rollback();throw e;}
        }catch(Exception e){
            // Do not leak JDBC URLs, row contents, credentials or SQL parameter values in responses/logs.
            throw new IllegalStateException("Demo refresh failed; source was not modified. Check local schema permissions and business table compatibility.");
        }finally{LOCK.writeLock().unlock();}
    }
    private void copy(Connection read,JdbcTemplate write,String name)throws java.sql.SQLException{
        String from=DemoAdminProperties.identifier(settings.getSourceSchema())+"."+DemoAdminProperties.identifier(name);
        try(java.sql.Statement stmt=read.createStatement(java.sql.ResultSet.TYPE_FORWARD_ONLY,java.sql.ResultSet.CONCUR_READ_ONLY)){
            stmt.setFetchSize(Integer.MIN_VALUE);
            try(java.sql.ResultSet rows=stmt.executeQuery("SELECT * FROM "+from)){
                java.sql.ResultSetMetaData meta=rows.getMetaData();int count=meta.getColumnCount();List<String> columns=new ArrayList<>();
                for(int i=1;i<=count;i++)columns.add(DemoAdminProperties.identifier(meta.getColumnName(i)));
                String insert="INSERT INTO "+table(name)+" ("+String.join(",",columns)+") VALUES ("+String.join(",",Collections.nCopies(count,"?"))+")";
                List<Object[]> batch=new ArrayList<>();
                while(rows.next()){
                    Object[] values=new Object[count];for(int i=0;i<count;i++)values[i]=rows.getObject(i+1);
                    // Pixel credentials are not needed to render reports; do not replicate them.
                    if("nova_ad_pixel".equals(name))for(int i=0;i<count;i++)if("secret".equals(meta.getColumnName(i+1))||"test_code".equals(meta.getColumnName(i+1)))values[i]="";
                    batch.add(values);if(batch.size()==250){write.batchUpdate(insert,batch);batch.clear();}
                }
                if(!batch.isEmpty())write.batchUpdate(insert,batch);
            }
        }
    }
    private class Seeder {
        final JdbcTemplate jdbc;final List<String> warnings=new ArrayList<>();final List<Customer> customers=new ArrayList<>();
        final Map<String,Map<String,Object>> products=new HashMap<>();final Set<LocalDate> spendDays=new HashSet<>();
        final LocalDateTime now=LocalDateTime.now(ZoneOffset.UTC);long serial=0,orderSerial=0,firstAdded=0;
        Seeder(JdbcTemplate jdbc){this.jdbc=jdbc;}
        Map<String,Object> seed(){
            if(jdbc.queryForObject("SELECT COUNT(*) FROM "+table("nova_user")+" WHERE subject LIKE 'demo-admin:%'",Long.class)>0)throw new IllegalStateException("Reserved demo prefix already exists in source");
            List<Map<String,Object>> days=jdbc.queryForList("SELECT spend_day,currency,SUM(CASE WHEN dimension='DRAMA' THEN amount_minor ELSE 0 END) drama,SUM(CASE WHEN dimension='ACCOUNT' THEN amount_minor ELSE 0 END) account FROM "+table("nova_marketing_spend")+" GROUP BY spend_day,currency HAVING account>0 ORDER BY spend_day,currency");
            for(Map<String,Object> row:days)spendDays.add(LocalDate.parse(s(row.get("spend_day"))));
            for(Map<String,Object> row:days){
                LocalDate day=LocalDate.parse(s(row.get("spend_day")));String currency=s(row.get("currency"));
                long spend=n(row.get("account"));String dimension="ACCOUNT";
                long real=firstRevenue(day,currency),gap;
                try{gap=DemoSeedPlanner.additionalRevenue(day,spend,real);}catch(IllegalArgumentException e){warnings.add(day+" "+currency+": 消耗太小，无法按整分满足 ROI 区间");continue;}
                if(!DemoSeedPlanner.inRange(real+gap,spend))warnings.add(day+" "+currency+": 真实首日 ROI 已超过 0.25，原样保留");
                if(n(row.get("drama"))>0&&n(row.get("account"))>0&&n(row.get("drama"))!=n(row.get("account")))warnings.add(day+" "+currency+": 两账本消耗不一致，仅按账户消耗计算 ROI");
                List<Map<String,Object>> weights=jdbc.queryForList("SELECT operator_id,account_id,drama_id,amount_minor FROM "+table("nova_marketing_spend")+" WHERE spend_day=? AND currency=? AND dimension=? AND amount_minor>0 ORDER BY operator_id,resource_id",day,currency,dimension);
                long cumulative=0,allocated=0;
                for(Map<String,Object> weight:weights){
                    cumulative+=n(weight.get("amount_minor"));long upto=BigInteger.valueOf(gap).multiply(BigInteger.valueOf(cumulative)).divide(BigInteger.valueOf(spend)).longValueExact();
                    long share=upto-allocated;allocated=upto;
                    while(share>0){Map<String,Object> p=product(currency);long amount=Math.min(share,n(p.get("initial")));create(day,currency,amount,weight);firstAdded+=amount;share-=amount;}
                }
                if(firstRevenue(day,currency)!=real+gap)throw new IllegalStateException("Demo ROI verification failed");
            }
            Map<String,Object> counts=jdbc.queryForMap("SELECT COUNT(*) attempts,COALESCE(SUM(CASE WHEN "+REAL+" THEN 1 ELSE 0 END),0) successes FROM "+table("nova_payment_order")+" o WHERE o.charge_type='RENEWAL'");
            long[] additions=DemoSeedPlanner.renewalAdditions(n(counts.get("successes")),n(counts.get("attempts")));
            long success=additions[0],failed=additions[1],total=success+failed,done=0,paid=0;int cursor=0;
            while(done<total){
                Customer customer;
                if(cursor<customers.size())customer=customers.get(cursor++);
                else {LocalDate day=AdminTime.today().minusDays(400);if(!spendDays.isEmpty())day=Collections.min(spendDays).minusDays(30);while(spendDays.contains(day))day=day.minusDays(1);customer=create(day,"USD",n(product("USD").get("initial")),m("operator_id",0L,"account_id","","drama_id",null));cursor=customers.size();}
                for(int attempt=1;done<total;attempt++){
                    LocalDateTime at=customer.renewalAt(attempt);if(at.isAfter(now))break;
                    long desired=BigInteger.valueOf(done+1).multiply(BigInteger.valueOf(success)).divide(BigInteger.valueOf(total)).longValue();
                    boolean ok=desired>paid;order(customer,n(customer.product.get("price_minor")),at,"RENEWAL",ok,attempt);if(ok)paid++;done++;
                }
            }
            for(Customer c:customers)finish(c);
            return m("fakeCustomers",customers.size(),"fakeOrders",orderSerial,"addedFirstRevenueMinor",firstAdded,"addedRenewalPaid",success,"addedRenewalFailed",failed,"renewalSuccessRate",DemoSeedPlanner.ratio(n(counts.get("successes"))+success,n(counts.get("attempts"))+total),"warnings",warnings);
        }
        long firstRevenue(LocalDate day,String currency){
            return jdbc.queryForObject("SELECT COALESCE(SUM(o.price_minor),0) FROM "+table("nova_marketing_cohort")+" c JOIN "+table("nova_payment_order")+" o ON o.subject=c.subject WHERE c.cohort_day=? AND o.currency=? AND "+REAL+" AND "+AdminTime.sqlDay("o.paid_at")+"=c.cohort_day AND COALESCE(o.charge_type,'')<>'RENEWAL' AND NOT EXISTS (SELECT 1 FROM "+table("nova_payment_order")+" p WHERE p.subject=o.subject AND p.status='PAID' AND p.mode NOT IN ('mock','stripe_test') AND p.price_minor>0 AND p.paid_at IS NOT NULL AND (p.paid_at<o.paid_at OR (p.paid_at=o.paid_at AND p.id<o.id)))",Long.class,day,currency);
        }
        Map<String,Object> product(String currency){
            if(products.containsKey(currency))return products.get(currency);
            List<Map<String,Object>> rows=jdbc.queryForList("SELECT p.*,COALESCE(p.initial_price_minor,p.price_minor) initial FROM "+table("nova_billing_product")+" p WHERE p.currency=? AND p.price_minor>0 AND COALESCE(p.initial_price_minor,p.price_minor)>0 ORDER BY (p.kind='TIME') DESC,(p.enabled=TRUE) DESC,p.sort_order,p.id",currency);
            if(rows.isEmpty())throw new IllegalStateException("No positive billing product for currency");
            Map<String,Object> p=rows.get(0);
            List<Long> prices=jdbc.queryForList("SELECT price_minor FROM "+table("nova_payment_order")+" o WHERE "+REAL+" AND charge_type='INITIAL' AND product_id=? AND currency=? ORDER BY paid_at DESC,id LIMIT 1",Long.class,p.get("id"),currency);
            if(!prices.isEmpty())p.put("initial",prices.get(0));products.put(currency,p);return p;
        }
        Customer create(LocalDate day,String currency,long amount,Map<String,Object> weight){
            Customer c=new Customer(++serial,day,currency,product(currency));customers.add(c);
            int drama=(int)n(weight.get("drama_id"));String account=s(weight.get("account_id"));long owner=n(weight.get("operator_id"));
            List<Map<String,Object>> links=jdbc.queryForList("SELECT id,drama_id,account FROM "+table("nova_ad_link")+" WHERE COALESCE(operator_id,0)=? AND (?=0 OR drama_id=?) AND (?='' OR account=?) ORDER BY id LIMIT 1",owner,drama,drama,account,account);
            if(drama==0){if(!links.isEmpty())drama=(int)n(links.get(0).get("drama_id"));else {List<Integer> ids=jdbc.queryForList("SELECT id FROM "+table("nova_drama")+" ORDER BY id LIMIT 1",Integer.class);if(ids.isEmpty())throw new IllegalStateException("No drama available");drama=ids.get(0);}}
            if(account.isEmpty()&&!links.isEmpty())account=s(links.get(0).get("account"));
            jdbc.update("INSERT INTO "+table("nova_user")+" (subject,display_name,email,avatar,created_at,account_kind,status) VALUES(?,?,'','',FROM_UNIXTIME(?),'GUEST','ACTIVE')",c.subject,"演示客户 "+serial,c.start.toEpochSecond(ZoneOffset.UTC));
            String visit=id("visit:"+serial);
            jdbc.update("INSERT INTO "+table("nova_marketing_cohort")+" (subject,operator_id,account_id,drama_id,cohort_day,first_visit,captured_at) VALUES(?,?,?,?,?,?,?)",c.subject,owner,account,drama,day,visit,c.start);
            if(!links.isEmpty()){
                c.visit=visit;
                jdbc.update("INSERT INTO "+table("nova_ad_visitor")+" (id,first_visit,last_visit,consent,updated_at) VALUES(?,?,?,TRUE,?)",visit,visit,visit,c.start);
                jdbc.update("INSERT INTO "+table("nova_ad_visit")+" (id,visitor_id,link_id,params,source_url,ip,ua,created_at) VALUES(?,?,?,'{}','','','demo-admin',?)",visit,visit,links.get(0).get("id"),c.start);
                jdbc.update("INSERT INTO "+table("nova_ad_user")+" (subject,first_visit,last_visit) VALUES(?,?,?)",c.subject,visit,visit);
            }
            jdbc.update("INSERT INTO "+table("nova_stripe_customer")+" (subject,environment,customer_id) VALUES(?,'live',?)",c.subject,c.customerId);
            c.initial=order(c,amount,c.initialPaid,"INITIAL",true,0);
            jdbc.update("INSERT INTO "+table("nova_stripe_checkout")+" (order_id,session_id,subscription_id,customer_id,environment,created_at) VALUES(?,?,?,?,'live',?)",c.initial,"cs_demo_"+serial,c.subscriptionId,c.customerId,c.start);
            return c;
        }
        String order(Customer c,long amount,LocalDateTime at,String charge,boolean paid,int attempt){
            String oid=id("order:"+(++orderSerial)),invoice="in_demo_"+orderSerial;Map<String,Object> p=c.product;
            LocalDateTime end=c.renewalAt(attempt+1);
            jdbc.update("INSERT INTO "+table("nova_payment_order")+" (id,subject,request_key,product_id,title,kind,price_minor,currency,coins,bonus_coins,duration_hours,mode,status,provider_ref,created_at,expires_at,paid_at,checkout_type,billing_interval,interval_count,charge_type,renewal_price_minor,first_renewal_days,second_renewal_days,vip_entitlement_mode) VALUES(?,?,?,?,?,?,?,?,?,?,?,'stripe',?,?,?,?,?,'SUBSCRIPTION',?,?,?,?,?,?,'BILLING_PERIOD')",oid,c.subject,"demo-admin:"+orderSerial,p.get("id"),p.get("title"),p.get("kind"),amount,c.currency,p.get("coins"),p.get("bonus_coins"),p.get("duration_hours"),paid?"PAID":"FAILED",paid?invoice:null,at,at.plusHours(1),paid?at:null,p.get("billing_interval"),Math.max(1,n(p.get("interval_count"))),charge,p.get("price_minor"),c.firstDays,c.secondDays);
            // Existing invoice table is a successful-settlement checkpoint; failures only reference an invoice ID.
            if(paid){
                jdbc.update("INSERT INTO "+table("nova_stripe_invoice")+" (id,subscription_id,order_id,billing_reason,period_end,created_at) VALUES(?,?,?,?,?,?)",invoice,c.subscriptionId,oid,"INITIAL".equals(charge)?"subscription_create":"subscription_cycle",end,at);
                if("COINS".equals(p.get("kind"))){c.coins+=n(p.get("coins"));jdbc.update("INSERT INTO "+table("nova_coin_ledger")+" (subject,delta,balance_after,kind,reference_id,description,created_at) VALUES(?,?,?,'RECHARGE',?,'demo-admin',?)",c.subject,p.get("coins"),c.coins,oid,at);}else c.entitlement=end;
                c.periodEnd=end;
            }else jdbc.update("INSERT INTO "+table("nova_payment_failure")+" (dedupe_key,order_id,subject,environment,source,stage,event_type,code,decline_code,reason,advice,invoice_id,subscription_id,amount_minor,currency,attempt_count,happened_at,created_at) VALUES(?,?,?,'live','WEBHOOK','RENEWAL','invoice.payment_failed','card_declined','insufficient_funds','演示续订失败','演示记录，无需补扣',?,?,?,?,?,?,?)","demo-admin:"+oid,oid,c.subject,invoice,c.subscriptionId,amount,c.currency,1,at,at);
            if(c.visit!=null)jdbc.update("INSERT INTO "+table("nova_ad_order")+" (order_id,visit_id,created_at) VALUES(?,?,?)",oid,c.visit,at);
            c.last=at;c.lastPaid=paid;return oid;
        }
        void finish(Customer c){
            jdbc.update("INSERT INTO "+table("nova_wallet")+" (subject,coins,subscription_until) VALUES(?,?,?)",c.subject,c.coins,c.entitlement);
            jdbc.update("INSERT INTO "+table("nova_stripe_subscription")+" (id,order_id,subject,customer_id,environment,status,period_end,cancel_at_period_end,updated_at,entitlement_until) VALUES(?,?,?,?,'live',?,?,FALSE,?,?)",c.subscriptionId,c.initial,c.subject,c.customerId,c.lastPaid&&c.periodEnd.isAfter(now)?"active":"past_due",c.periodEnd,c.last,c.entitlement);
        }
        class Customer {
            final String subject,customerId,subscriptionId,currency;final LocalDateTime start,initialPaid;final Map<String,Object> product;
            final int firstDays,secondDays;String initial,visit;long coins;LocalDateTime periodEnd,entitlement,last;boolean lastPaid;
            Customer(long number,LocalDate day,String currency,Map<String,Object> p){
                this.subject="demo-admin:"+number;customerId="cus_demo_"+number;subscriptionId="sub_demo_"+number;this.currency=currency;product=p;
                LocalDateTime midnight=AdminTime.utcStart(day),proposed=midnight.plusSeconds(60+number%21600);
                // Today's roi-summary excludes future payments. Keep its INITIAL payment before snapshot time.
                if(midnight.isAfter(now))throw new IllegalStateException("Acquisition day has not started");
                LocalDateTime latest=now.minusSeconds(1).isBefore(midnight)?midnight:now.minusSeconds(1);
                start=proposed.isAfter(latest)?latest:proposed;
                initialPaid=start.plusMinutes(1).isAfter(now)?now:start.plusMinutes(1);
                firstDays=(int)(n(p.get("first_renewal_days"))>0?n(p.get("first_renewal_days")):3);secondDays=(int)(n(p.get("second_renewal_days"))>0?n(p.get("second_renewal_days")):7);
            }
            LocalDateTime renewalAt(int attempt){LocalDateTime first=initialPaid.plusDays(firstDays);if(attempt<=1)return first;LocalDateTime second=first.plusDays(secondDays);long cycles=(long)(attempt-2)*Math.max(1,n(product.get("interval_count")));String unit=s(product.get("billing_interval"));return "month".equals(unit)?second.plusMonths(cycles):"year".equals(unit)?second.plusYears(cycles):"day".equals(unit)?second.plusDays(cycles):second.plusWeeks(cycles);}
        }
        String id(String key){return "deadbeef"+UUID.nameUUIDFromBytes(("demo-admin:"+key).getBytes(StandardCharsets.UTF_8)).toString().replace("-","").substring(0,24);}
    }
}
