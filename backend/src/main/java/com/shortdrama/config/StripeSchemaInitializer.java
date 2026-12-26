package com.shortdrama.config;

import javax.annotation.PostConstruct;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.context.annotation.DependsOn;

/** Additive migration; existing orders and prepaid entitlements are retained. */
@Component
@DependsOn("billingSchemaInitializer")
public class StripeSchemaInitializer {
    private final JdbcTemplate jdbc;
    public StripeSchemaInitializer(JdbcTemplate jdbc){this.jdbc=jdbc;}
    private boolean column(String table,String name,String ddl){
        if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name=? AND column_name=?",Integer.class,table,name)>0)return false;
        jdbc.execute("ALTER TABLE "+table+" ADD COLUMN "+name+" "+ddl);return true;
    }
    @PostConstruct public void init(){
        boolean added=column("nova_billing_product","checkout_type","VARCHAR(16) NOT NULL DEFAULT 'DEFAULT'");
        column("nova_billing_product","billing_interval","VARCHAR(8) NOT NULL DEFAULT 'week'");
        column("nova_billing_product","interval_count","INT NOT NULL DEFAULT 1");
        column("nova_billing_product","display_price_minor","INT NULL");
        column("nova_billing_product","display_price_unit","VARCHAR(8) NOT NULL DEFAULT ''");
        column("nova_billing_product","initial_price_minor","INT NULL");
        column("nova_billing_product","first_renewal_days","INT NULL");
        column("nova_billing_product","second_renewal_days","INT NULL");
        if(added){
            jdbc.update("UPDATE nova_billing_product SET interval_count=0 WHERE kind='COINS'");
            jdbc.update("UPDATE nova_billing_product SET billing_interval=CASE WHEN duration_hours=8760 THEN 'year' WHEN duration_hours=720 THEN 'month' WHEN MOD(duration_hours,168)=0 THEN 'week' ELSE 'day' END, interval_count=CASE WHEN duration_hours IN (8760,720) THEN 1 WHEN MOD(duration_hours,168)=0 THEN duration_hours/168 ELSE GREATEST(1,CEIL(duration_hours/24)) END WHERE kind='TIME'");
        }
        column("nova_payment_order","checkout_type","VARCHAR(16) NOT NULL DEFAULT 'ONE_TIME'");
        column("nova_payment_order","billing_interval","VARCHAR(8) NOT NULL DEFAULT 'week'");
        column("nova_payment_order","interval_count","INT NOT NULL DEFAULT 1");
        column("nova_payment_order","charge_type","VARCHAR(16) NOT NULL DEFAULT 'INITIAL'");
        column("nova_payment_order","renewal_price_minor","INT NULL");
        column("nova_payment_order","first_renewal_days","INT NULL");
        column("nova_payment_order","second_renewal_days","INT NULL");
        // Old subscription snapshots keep their paid-billing-period access semantics.
        column("nova_payment_order","vip_entitlement_mode","VARCHAR(20) NOT NULL DEFAULT 'BILLING_PERIOD'");
        String collation=jdbc.queryForObject("SELECT collation_name FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='nova_payment_order' AND column_name='id'",String.class);
        if(collation==null||!collation.matches("utf8mb4_[A-Za-z0-9_]+"))throw new IllegalStateException("Unsupported payment order collation");
        String suffix=" ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE="+collation;
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_stripe_settings (id INT PRIMARY KEY,default_checkout_type VARCHAR(16) NOT NULL DEFAULT 'SUBSCRIPTION',enabled BOOLEAN NOT NULL DEFAULT TRUE)"+suffix);
        jdbc.update("INSERT INTO nova_stripe_settings(id) VALUES (1) ON DUPLICATE KEY UPDATE id=id");
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_stripe_customer (subject VARCHAR(255) NOT NULL,environment VARCHAR(8) NOT NULL,customer_id VARCHAR(100) NOT NULL UNIQUE,PRIMARY KEY(subject,environment))"+suffix);
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_stripe_checkout (order_id CHAR(32) PRIMARY KEY,session_id VARCHAR(100) NOT NULL UNIQUE,subscription_id VARCHAR(100) NULL,customer_id VARCHAR(100) NOT NULL,environment VARCHAR(8) NOT NULL,created_at DATETIME(3) NOT NULL)"+suffix);
        column("nova_stripe_checkout","schedule_id","VARCHAR(100) NULL");
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_stripe_subscription (id VARCHAR(100) PRIMARY KEY,order_id CHAR(32) NOT NULL,subject VARCHAR(255) NOT NULL,customer_id VARCHAR(100) NOT NULL,environment VARCHAR(8) NOT NULL,status VARCHAR(32) NOT NULL,period_end DATETIME(3) NULL,cancel_at_period_end BOOLEAN NOT NULL DEFAULT FALSE,updated_at DATETIME(3) NOT NULL,INDEX(subject,environment),INDEX(order_id))"+suffix);
        column("nova_stripe_subscription","entitlement_until","DATETIME(3) NULL");
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_stripe_invoice (id VARCHAR(100) PRIMARY KEY,subscription_id VARCHAR(100) NOT NULL,order_id CHAR(32) NOT NULL UNIQUE,billing_reason VARCHAR(40) NOT NULL,period_end DATETIME(3) NOT NULL,created_at DATETIME(3) NOT NULL)"+suffix);
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_stripe_event (id VARCHAR(100) PRIMARY KEY,event_type VARCHAR(100) NOT NULL,processed_at DATETIME(3) NOT NULL)"+suffix);
        // Existing installations can have a database default different from the order table.
        // Upgrade only Stripe-owned tables so indexed order-id joins use the same collation.
        for(String table:new String[]{"nova_stripe_settings","nova_stripe_customer","nova_stripe_checkout","nova_stripe_subscription","nova_stripe_invoice","nova_stripe_event"})
            if(!collation.equalsIgnoreCase(jdbc.queryForObject("SELECT table_collation FROM information_schema.tables WHERE table_schema=DATABASE() AND table_name=?",String.class,table)))
                jdbc.execute("ALTER TABLE "+table+" CONVERT TO CHARACTER SET utf8mb4 COLLATE "+collation);
    }
}
