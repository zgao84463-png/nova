package com.shortdrama.service.impl;

import com.shortdrama.config.StripeProperties;
import com.shortdrama.config.SiteWorkspaceContext;
import com.shortdrama.config.DemoDataSourceContext;
import com.shortdrama.service.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import javax.annotation.PostConstruct;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.DependsOn;
import org.springframework.http.*;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.server.ResponseStatusException;

@Service
@DependsOn("stripeSchemaInitializer")
public class StripeAccountServiceImpl implements StripeAccountService {
    private final JdbcTemplate jdbc;private final StripeProperties config;private final ObjectMapper json;private final StripeCredentialVault vault;
    private String sharedSchema;
    private final RestTemplate http;private final ThreadLocal<Credentials> context=new ThreadLocal<>();
    public StripeAccountServiceImpl(JdbcTemplate jdbc,StripeProperties config,ObjectMapper json,@Value("${app.stripe.credentials-key-file:./storage/stripe-credentials/.key}") String keyFile){
        this.jdbc=jdbc;this.config=config;this.json=json;this.vault=new StripeCredentialVault(Paths.get(keyFile));
        SimpleClientHttpRequestFactory f=new SimpleClientHttpRequestFactory();f.setConnectTimeout(10000);f.setReadTimeout(15000);http=new RestTemplate(f);
    }
    @PostConstruct public void init(){
        sharedSchema=jdbc.queryForObject("SELECT DATABASE()",String.class);check(sharedSchema!=null&&sharedSchema.matches("[a-zA-Z][a-zA-Z0-9_]{0,63}"),"Invalid primary schema");
        String collation=jdbc.queryForObject("SELECT table_collation FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name='nova_stripe_settings'",String.class);
        check(collation!=null&&collation.matches("utf8mb4_[A-Za-z0-9_]+"),"Stripe schema unavailable");String suffix=" ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE="+collation;
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_stripe_account_profile (id VARCHAR(32) PRIMARY KEY,name VARCHAR(80) NOT NULL,account_id VARCHAR(100) NOT NULL,credentials MEDIUMTEXT NOT NULL,active BOOLEAN NOT NULL DEFAULT FALSE,is_legacy BOOLEAN NOT NULL DEFAULT FALSE,ready BOOLEAN NOT NULL DEFAULT FALSE,charges_enabled BOOLEAN NOT NULL DEFAULT FALSE,environment VARCHAR(8) NOT NULL,created_at DATETIME(3) NOT NULL,updated_at DATETIME(3) NOT NULL)"+suffix);
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_stripe_order_account (order_id CHAR(32) PRIMARY KEY,profile_id VARCHAR(32) NOT NULL,INDEX(profile_id))"+suffix);
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_stripe_account_customer (subject VARCHAR(255) NOT NULL,profile_id VARCHAR(32) NOT NULL,customer_id VARCHAR(100) NOT NULL,PRIMARY KEY(subject,profile_id),UNIQUE(profile_id,customer_id))"+suffix);
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_stripe_account_audit (id BIGINT AUTO_INCREMENT PRIMARY KEY,profile_id VARCHAR(32) NOT NULL,action VARCHAR(24) NOT NULL,created_at DATETIME(3) NOT NULL)"+suffix);
        config.setAccounts(this);
    }
    private static String s(Map<String,Object> row,String key){return row.get(key)==null?"":row.get(key).toString();}
    private static void check(boolean ok,String reason){if(!ok)throw new ResponseStatusException(HttpStatus.CONFLICT,reason);}
    private String env(){return config.isTest()?"test":"live";}
    private void administrative(){if(DemoDataSourceContext.isDemo())throw new ResponseStatusException(HttpStatus.FORBIDDEN,"演示后台不允许管理支付密钥");}
    private Credentials decode(Map<String,Object> row){
        try{Map v=json.readValue(vault.decrypt(s(row,"credentials"),s(row,"id")),Map.class);return new Credentials(s(row,"id"),s(row,"account_id"),s(v,"secret"),s(v,"publishable"),s(v,"webhook"));}
        catch(Exception e){throw new IllegalStateException("Stripe credentials unavailable; retain the server encryption key");}
    }
    private String encode(String id,String secret,String publishable,String webhook){
        try{Map<String,String> v=new LinkedHashMap<>();v.put("secret",secret);v.put("publishable",publishable);v.put("webhook",webhook);return vault.encrypt(json.writeValueAsString(v),id);}catch(Exception e){throw new IllegalStateException("Stripe credentials could not be saved");}
    }
    private Map<String,Object> profile(String id){List<Map<String,Object>> rows=jdbc.queryForList("SELECT * FROM nova_stripe_account_profile WHERE id=? AND environment=?",id,env());check(rows.size()==1,"支付账户配置不存在");return rows.get(0);}
    @Override public Credentials current(){
        Credentials c=context.get();if(c!=null)return c;
        if(DemoDataSourceContext.isDemo())return null;
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT * FROM nova_stripe_account_profile WHERE active=TRUE AND environment=?",env());check(rows.size()<=1,"支付账户配置冲突");return rows.isEmpty()?null:decode(rows.get(0));
    }
    @Override public Credentials monitorCredentials(String profileId){
        administrative();
        if("base".equals(profileId)){
            check(jdbc.queryForObject("SELECT COUNT(*) FROM nova_stripe_account_profile WHERE environment=?",Integer.class,env())==0,"收款账户已变化，请刷新");
            return new Credentials("base","",config.baseSecretKey(),"","");
        }
        Credentials c=decode(profile(profileId));
        return new Credentials(c.profile,c.account,c.secret,"","");
    }
    private Scope enter(Credentials next){Credentials before=context.get();context.set(next);return ()->{if(before==null)context.remove();else context.set(before);};}
    @Override public Scope disputeAccount(String profileId){
        administrative();
        check(context.get()==null && !config.isTest(),"Live dispute account required");
        if("base".equals(profileId)){
            check(config.baseConfigured() && jdbc.queryForObject("SELECT COUNT(*) FROM nova_stripe_account_profile WHERE environment='live'",Integer.class)==0,"Base profile unavailable");
            return enter(new Credentials("base","",config.baseSecretKey(),config.basePublishableKey(),config.baseWebhookSecret()));
        }
        return enter(decode(profile(profileId)));
    }
    private Scope unchanged(){return ()->{};}
    private String legacy(){List<String> rows=jdbc.queryForList("SELECT id FROM nova_stripe_account_profile WHERE is_legacy=TRUE AND environment=?",String.class,env());check(rows.size()==1,"原支付账户配置缺失");return rows.get(0);}
    @Override public Scope order(String oid,boolean create){
        if(DemoDataSourceContext.isDemo())return unchanged();
        Credentials selected=current();
        if(selected==null)return enter(new Credentials("","",config.baseSecretKey(),config.basePublishableKey(),config.baseWebhookSecret()));
        if(selected.profile.isEmpty())return unchanged();
        check(oid!=null&&oid.matches("[a-fA-F0-9]{32}"),"Invalid Stripe order binding");
        List<String> rows=jdbc.queryForList("SELECT profile_id FROM nova_stripe_order_account WHERE order_id=?",String.class,oid);String id;
        if(rows.isEmpty()){
            check(jdbc.queryForObject("SELECT COUNT(*) FROM nova_payment_order WHERE id=? AND mode=?",Integer.class,oid,config.mode())==1,"Stripe order not found");
            boolean existing=jdbc.queryForObject("SELECT COUNT(*) FROM nova_stripe_checkout WHERE order_id=?",Integer.class,oid)>0;
            id=create&&!existing?selected.profile:legacy();
            jdbc.update("INSERT IGNORE INTO nova_stripe_order_account(order_id,profile_id) VALUES (?,?)",oid,id);
            id=jdbc.queryForObject("SELECT profile_id FROM nova_stripe_order_account WHERE order_id=?",String.class,oid);
        }else id=rows.get(0);
        Credentials before=context.get();check(before==null||before.profile.equals(id),"Stripe account does not match order");return enter(decode(profile(id)));
    }
    private Scope linked(List<String> orders){
        if(current()==null)return enter(new Credentials("","",config.baseSecretKey(),config.basePublishableKey(),config.baseWebhookSecret()));
        if(!orders.isEmpty())return order(orders.get(0),false);
        return context.get()!=null?unchanged():enter(decode(profile(legacy())));
    }
    @Override public Scope invoice(String iid){return linked(jdbc.queryForList("SELECT order_id FROM nova_stripe_invoice WHERE id=? UNION SELECT order_id FROM nova_payment_failure WHERE invoice_id=? AND environment=? UNION SELECT order_id FROM nova_renewal_recovery WHERE invoice_id=? AND environment=?",String.class,iid,iid,env(),iid,env()));}
    @Override public Scope subscription(String sid){return linked(jdbc.queryForList("SELECT order_id FROM nova_stripe_checkout WHERE subscription_id=? AND environment=?",String.class,sid,env()));}
    @Override public List<String> customer(String subject,String environment){
        Credentials c=current();if(c==null||c.profile.isEmpty()||Boolean.TRUE.equals(profile(c.profile).get("is_legacy")))return jdbc.queryForList("SELECT customer_id FROM nova_stripe_customer WHERE subject=? AND environment=?",String.class,subject,environment);
        return jdbc.queryForList("SELECT customer_id FROM nova_stripe_account_customer WHERE subject=? AND profile_id=?",String.class,subject,c.profile);
    }
    @Override public void customer(String subject,String environment,String customer){
        Credentials c=current();if(c==null||c.profile.isEmpty()||Boolean.TRUE.equals(profile(c.profile).get("is_legacy")))jdbc.update("INSERT INTO nova_stripe_customer(subject,environment,customer_id) VALUES (?,?,?)",subject,environment,customer);
        else jdbc.update("INSERT INTO nova_stripe_account_customer(subject,profile_id,customer_id) VALUES (?,?,?)",subject,c.profile,customer);
    }
    private boolean signed(byte[] payload,String header,String secret){
        try{String timestamp=null;List<String> candidates=new ArrayList<>();for(String item:header.split(",")){String[] p=item.trim().split("=",2);if(p.length==2){if("t".equals(p[0]))timestamp=p[1];if("v1".equals(p[0]))candidates.add(p[1]);}}
            if(timestamp==null||Math.abs(Instant.now().getEpochSecond()-Long.parseLong(timestamp))>300)return false;
            Mac mac=Mac.getInstance("HmacSHA256");mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8),"HmacSHA256"));mac.update((timestamp+".").getBytes(StandardCharsets.UTF_8));byte[] expected=mac.doFinal(payload);
            for(String candidate:candidates)if(candidate.matches("[a-f0-9]{64}")){byte[] actual=new byte[32];for(int i=0;i<32;i++)actual[i]=(byte)Integer.parseInt(candidate.substring(i*2,i*2+2),16);if(MessageDigest.isEqual(expected,actual))return true;}
        }catch(Exception ignored){}return false;
    }
    @Override public Scope webhook(byte[] payload,String signature){
        List<Map<String,Object>> rows=jdbc.queryForList("SELECT * FROM nova_stripe_account_profile WHERE ready=TRUE AND environment=?",env());if(rows.isEmpty())return enter(new Credentials("","",config.baseSecretKey(),config.basePublishableKey(),config.baseWebhookSecret()));
        if(payload.length<=1048576&&signature!=null)for(Map<String,Object> row:rows){Credentials c=decode(row);if(signed(payload,signature,c.webhook))return enter(c);}
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Invalid Stripe signature.");
    }
    private void ensureLegacy(){
        jdbc.queryForMap("SELECT id FROM `"+sharedSchema+"`.nova_stripe_settings WHERE id=1 FOR UPDATE");
        if(jdbc.queryForObject("SELECT COUNT(*) FROM nova_stripe_account_profile WHERE environment=?",Integer.class,env())>0)return;
        check(config.baseConfigured(),"当前服务器支付配置不完整，无法保存原账户");
        String id=UUID.randomUUID().toString().replace("-","");
        jdbc.update("INSERT INTO nova_stripe_account_profile(id,name,account_id,credentials,active,is_legacy,ready,charges_enabled,environment,created_at,updated_at) VALUES (?,?,?, ?,TRUE,TRUE,TRUE,TRUE,?,UTC_TIMESTAMP(3),UTC_TIMESTAMP(3))",id,"原服务器账户","legacy-config",encode(id,config.baseSecretKey(),config.basePublishableKey(),config.baseWebhookSecret()),env());
    }
    @Override @Transactional public List<Map<String,Object>> list(){
        administrative();List<Map<String,Object>> rows=jdbc.queryForList("SELECT p.id,p.name,p.account_id,p.active,p.is_legacy,p.ready,p.charges_enabled,p.environment,p.created_at,p.updated_at,0 AS bound_orders FROM nova_stripe_account_profile p WHERE p.environment=? ORDER BY p.created_at,p.id",env());
        for(Map<String,Object> row:rows)row.put("bound_orders",boundOrders(s(row,"id")));
        if(rows.isEmpty()){Map<String,Object> legacy=new LinkedHashMap<>();legacy.put("id","");legacy.put("name","原服务器账户");legacy.put("account_id","");legacy.put("active",true);legacy.put("is_legacy",true);legacy.put("ready",config.baseConfigured());legacy.put("environment",env());rows.add(legacy);}
        return rows;
    }
    private long boundOrders(String profile){
        Set<String> schemas=new LinkedHashSet<>();schemas.add(sharedSchema);schemas.addAll(SiteWorkspaceContext.databases().values());long count=0;
        for(String schema:schemas)count+=jdbc.queryForObject("SELECT COUNT(*) FROM `"+schema+"`.nova_stripe_order_account WHERE profile_id=?",Long.class,profile);
        return count;
    }
    private Map<String,Object> inspect(String secret){
        HttpHeaders h=new HttpHeaders();h.setBearerAuth(secret);h.set("Stripe-Version",config.getApiVersion());
        try{String body=http.exchange("https://api.stripe.com/v1/account",HttpMethod.GET,new HttpEntity<Void>(h),String.class).getBody();Map<String,Object> account=json.readValue(body,Map.class);check(s(account,"id").matches("acct_[A-Za-z0-9]+"),"Stripe 账户核验失败");return account;}
        catch(ResponseStatusException e){throw e;}catch(Exception e){throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"无法核验 Stripe 密钥，请检查密钥及 Accounts 读取权限");}
    }
    @Override @Transactional public String save(String id,String name,String secret,String publishable,String webhook){
        administrative();ensureLegacy();name=name==null?"":name.trim();check(!name.isEmpty()&&name.length()<=80,"请填写 1–80 字的配置名称");
        boolean update=id!=null&&!id.isEmpty();Credentials old=null;if(update){Map<String,Object> row=profile(id);check(!Boolean.TRUE.equals(row.get("active"))&&!Boolean.TRUE.equals(row.get("is_legacy")),"当前使用和原账户配置不可覆盖，请新增配置");check(boundOrders(id)==0,"已有订单的账户配置不可覆盖，请新增配置");old=decode(row);}else id=UUID.randomUUID().toString().replace("-","");
        secret=secret==null||secret.trim().isEmpty()?old==null?"":old.secret:secret.trim();publishable=publishable==null||publishable.trim().isEmpty()?old==null?"":old.publishable:publishable.trim();webhook=webhook==null||webhook.trim().isEmpty()?old==null?"":old.webhook:webhook.trim();
        String mode=config.isTest()?"test":"live";check(secret.matches("[sr]k_"+mode+"_[A-Za-z0-9]{20,}"),"密钥与当前收款环境不一致");check(publishable.isEmpty()||publishable.matches("pk_"+mode+"_[A-Za-z0-9]{20,}"),"公钥格式不正确");check(webhook.isEmpty()||webhook.matches("whsec_[A-Za-z0-9]{20,}"),"Webhook 签名密钥须以 whsec_ 开头");
        Map<String,Object> account=inspect(secret);check(jdbc.queryForObject("SELECT COUNT(*) FROM nova_stripe_account_profile WHERE account_id=? AND environment=? AND id<>?",Integer.class,s(account,"id"),env(),id)==0,"该 Stripe 账户已有配置，请使用已有配置");
        if(!webhook.isEmpty())for(Map<String,Object> row:jdbc.queryForList("SELECT * FROM nova_stripe_account_profile WHERE environment=? AND id<>?",env(),id))check(!webhook.equals(decode(row).webhook),"不同账户不能共用 Webhook 签名密钥");
        boolean ready=!publishable.isEmpty()&&!webhook.isEmpty();String ciphertext=encode(id,secret,publishable,webhook);
        if(update)jdbc.update("UPDATE nova_stripe_account_profile SET name=?,account_id=?,credentials=?,ready=?,charges_enabled=?,updated_at=UTC_TIMESTAMP(3) WHERE id=?",name,s(account,"id"),ciphertext,ready,Boolean.TRUE.equals(account.get("charges_enabled")),id);
        else jdbc.update("INSERT INTO nova_stripe_account_profile(id,name,account_id,credentials,ready,charges_enabled,environment,created_at,updated_at) VALUES (?,?,?,?,?,?,?,UTC_TIMESTAMP(3),UTC_TIMESTAMP(3))",id,name,s(account,"id"),ciphertext,ready,Boolean.TRUE.equals(account.get("charges_enabled")),env());
        jdbc.update("INSERT INTO nova_stripe_account_audit(profile_id,action,created_at) VALUES (?, ?,UTC_TIMESTAMP(3))",id,update?"UPDATE":"ADD");return id;
    }
    @Override @Transactional public void activate(String id){
        administrative();jdbc.queryForMap("SELECT id FROM `"+sharedSchema+"`.nova_stripe_settings WHERE id=1 FOR UPDATE");Map<String,Object> row=profile(id);check(Boolean.TRUE.equals(row.get("ready")),"请先补全公钥和 Webhook 签名密钥");Credentials c=decode(row);Map<String,Object> account=inspect(c.secret);
        check("legacy-config".equals(c.account)||c.account.equals(s(account,"id")),"Stripe 账户不匹配");check(Boolean.TRUE.equals(account.get("charges_enabled")),"Stripe 账户当前不允许收款，未切换");
        jdbc.update("UPDATE nova_stripe_account_profile SET active=FALSE WHERE environment=?",env());jdbc.update("UPDATE nova_stripe_account_profile SET active=TRUE,charges_enabled=TRUE,updated_at=UTC_TIMESTAMP(3) WHERE id=?",id);
        jdbc.update("INSERT INTO nova_stripe_account_audit(profile_id,action,created_at) VALUES (?,'ACTIVATE',UTC_TIMESTAMP(3))",id);
    }
}
