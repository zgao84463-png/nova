package com.shortdrama.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** Stripe credentials are server configuration only; API responses expose the publishable key only. */
@Component
@ConfigurationProperties(prefix="app.stripe")
public class StripeProperties {
    private com.shortdrama.service.StripeAccountService accounts;
    public void setAccounts(com.shortdrama.service.StripeAccountService value){accounts=value;}
    private com.shortdrama.service.StripeAccountService.Credentials credentials(){return accounts==null?null:accounts.current();}
    public String baseSecretKey(){return secretKey;} public String basePublishableKey(){return publishableKey;} public String baseWebhookSecret(){return webhookSecret;}
    public boolean baseConfigured(){return valid(secretKey,publishableKey,webhookSecret);}
    public com.shortdrama.service.StripeAccountService.Scope orderScope(String id,boolean create){return accounts==null?()->{}:accounts.order(id,create);}
    public com.shortdrama.service.StripeAccountService.Scope invoiceScope(String id){return accounts==null?()->{}:accounts.invoice(id);}
    public com.shortdrama.service.StripeAccountService.Scope subscriptionScope(String id){return accounts==null?()->{}:accounts.subscription(id);}
    public com.shortdrama.service.StripeAccountService.Scope webhookScope(byte[] payload,String signature){return accounts==null?()->{}:accounts.webhook(payload,signature);}
    public java.util.List<String> accountCustomers(org.springframework.jdbc.core.JdbcTemplate jdbc,String subject,String environment){return accounts==null?jdbc.queryForList("SELECT customer_id FROM nova_stripe_customer WHERE subject=? AND environment=?",String.class,subject,environment):accounts.customer(subject,environment);}
    public void accountCustomer(org.springframework.jdbc.core.JdbcTemplate jdbc,String subject,String environment,String customer){if(accounts==null)jdbc.update("INSERT INTO nova_stripe_customer(subject,environment,customer_id) VALUES (?,?,?)",subject,environment,customer);else accounts.customer(subject,environment,customer);}
    private String secretKey="",publishableKey="",webhookSecret="",apiVersion="2025-06-30.basil";
    private boolean test=true;
    private String origin="nova";
    private Restore restore=new Restore();
    public Restore getRestore(){return restore;} public void setRestore(Restore v){restore=v;}
    public String getOrigin(){return SiteWorkspaceContext.primary()?origin:origin+":"+SiteWorkspaceContext.current();} public void setOrigin(String v){origin=v;}
    public String getSecretKey(){com.shortdrama.service.StripeAccountService.Credentials c=credentials();return c==null?secretKey:c.secret;} public void setSecretKey(String v){secretKey=v;}
    public String getPublishableKey(){com.shortdrama.service.StripeAccountService.Credentials c=credentials();return c==null?publishableKey:c.publishable;} public void setPublishableKey(String v){publishableKey=v;}
    public String getWebhookSecret(){com.shortdrama.service.StripeAccountService.Credentials c=credentials();return c==null?webhookSecret:c.webhook;} public void setWebhookSecret(String v){webhookSecret=v;}
    public String getApiVersion(){return apiVersion;} public void setApiVersion(String v){apiVersion=v;}
    public boolean isTest(){return test;} public void setTest(boolean v){test=v;}
    public String mode(){return test?"stripe_test":"stripe";}
    private boolean valid(String secret,String publishable,String webhook){return secret.matches((test?"[sr]k_test_":"[sr]k_live_")+"[A-Za-z0-9]{20,}") && publishable.matches((test?"pk_test_":"pk_live_")+"[A-Za-z0-9]{20,}") && webhook.matches("whsec_[A-Za-z0-9]{20,}");}
    public boolean configured(){return valid(getSecretKey(),getPublishableKey(),getWebhookSecret());}

    /** 服务端任务只需要 Secret Key；公开密钥与 webhook 密钥缺失不应阻止订阅恢复。 */
    public boolean secretConfigured(){return getSecretKey().matches((test?"[sr]k_test_":"[sr]k_live_")+"[A-Za-z0-9]{20,}");}

    /** 取消订阅的自动恢复策略：只撤销“到期取消”，默认启用并直接执行，每日一次。 */
    public static class Restore {
        private boolean enabled=true;
        private boolean dryRun=false;
        private int batch=50;
        private String applyFrom="";
        /** 启动补跑的等待毫秒数；默认 5 秒，等应用与数据库连接池就绪后立即执行。 */
        private long startupDelayMs=5000;
        public boolean isEnabled(){return enabled;} public void setEnabled(boolean v){enabled=v;}
        /** true 只记录将要执行的动作，不请求 Stripe、不写库。 */
        public boolean isDryRun(){return dryRun;} public void setDryRun(boolean v){dryRun=v;}
        public int getBatch(){return batch;} public void setBatch(int v){batch=v;}
        public long getStartupDelayMs(){return startupDelayMs;} public void setStartupDelayMs(long v){startupDelayMs=v;}
        /** ISO-8601 UTC 起始时间，只恢复该时间之后取消的订阅；留空表示不限。 */
        public String getApplyFrom(){return applyFrom;} public void setApplyFrom(String v){applyFrom=v==null?"":v;}
    }
}
