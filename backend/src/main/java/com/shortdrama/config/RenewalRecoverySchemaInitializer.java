package com.shortdrama.config;

import javax.annotation.PostConstruct;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.context.annotation.DependsOn;

@Component
@DependsOn("paymentFailureSchemaInitializer")
public class RenewalRecoverySchemaInitializer {
    private final JdbcTemplate jdbc;
    public RenewalRecoverySchemaInitializer(JdbcTemplate jdbc){this.jdbc=jdbc;}
    @PostConstruct public void init(){
        String collation=jdbc.queryForObject("SELECT collation_name FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='nova_payment_order' AND column_name='id'",String.class);
        if(collation==null||!collation.matches("utf8mb4_[A-Za-z0-9_]+"))throw new IllegalStateException("Unsupported payment collation");
        String end=" ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE="+collation;
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_renewal_recovery_history (invoice_id VARCHAR(100) PRIMARY KEY,environment VARCHAR(8) NOT NULL,failure_id BIGINT NOT NULL,source_payment_intent_id VARCHAR(100) NOT NULL,route VARCHAR(16) NOT NULL,batch_id CHAR(32) NOT NULL,administrator VARCHAR(100) NOT NULL,created_at DATETIME(3) NOT NULL,INDEX(environment,batch_id),INDEX(failure_id))"+end);
        // Fail closed. Enabling requires a verified API permission/sandbox check and a fixed cutoff.
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_renewal_recovery_policy (environment VARCHAR(8) PRIMARY KEY,enabled BOOLEAN NOT NULL DEFAULT FALSE,start_at DATETIME(3) NOT NULL)"+end);
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_renewal_recovery (invoice_id VARCHAR(100) PRIMARY KEY,environment VARCHAR(8) NOT NULL,order_id CHAR(32) NOT NULL,subscription_id VARCHAR(100) NOT NULL,customer_id VARCHAR(100) NOT NULL,original_minor BIGINT NOT NULL,step_no INT NOT NULL DEFAULT 0,state VARCHAR(24) NOT NULL DEFAULT 'WAITING',reason VARCHAR(100) NOT NULL DEFAULT '',next_at DATETIME(3) NOT NULL,created_at DATETIME(3) NOT NULL,updated_at DATETIME(3) NOT NULL,INDEX(environment,state,next_at))"+end);
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_renewal_recovery_attempt (invoice_id VARCHAR(100) NOT NULL,step_no INT NOT NULL,target_minor BIGINT NOT NULL,credit_note_id VARCHAR(100) NOT NULL DEFAULT '',state VARCHAR(24) NOT NULL DEFAULT 'CREDIT_PENDING',code VARCHAR(100) NOT NULL DEFAULT '',decline_code VARCHAR(100) NOT NULL DEFAULT '',created_at DATETIME(3) NOT NULL,updated_at DATETIME(3) NOT NULL,PRIMARY KEY(invoice_id,step_no),UNIQUE(credit_note_id,invoice_id,step_no))"+end);
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_renewal_direct_payment (invoice_id VARCHAR(100) PRIMARY KEY,environment VARCHAR(8) NOT NULL,source_payment_intent_id VARCHAR(100) NOT NULL,payment_intent_id VARCHAR(100) NOT NULL DEFAULT '',payment_method_id VARCHAR(100) NOT NULL,amount_minor BIGINT NOT NULL,currency VARCHAR(8) NOT NULL,state VARCHAR(24) NOT NULL DEFAULT 'PREPARING',attempt_no INT NOT NULL DEFAULT 1,code VARCHAR(100) NOT NULL DEFAULT '',decline_code VARCHAR(100) NOT NULL DEFAULT '',created_at DATETIME(3) NOT NULL,updated_at DATETIME(3) NOT NULL,INDEX(environment,state,updated_at))"+end);
        if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='nova_renewal_direct_payment' AND column_name='attempt_no'",Integer.class)==0)
            jdbc.execute("ALTER TABLE nova_renewal_direct_payment ADD COLUMN attempt_no INT NOT NULL DEFAULT 1");
        if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='nova_renewal_direct_payment' AND column_name='code'",Integer.class)==0)
            jdbc.execute("ALTER TABLE nova_renewal_direct_payment ADD COLUMN code VARCHAR(100) NOT NULL DEFAULT ''");
        if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='nova_renewal_direct_payment' AND column_name='decline_code'",Integer.class)==0)
            jdbc.execute("ALTER TABLE nova_renewal_direct_payment ADD COLUMN decline_code VARCHAR(100) NOT NULL DEFAULT ''");
        // Full-price D+1/3/7/14/21 + payday schedule. Additive, nullable or defaulted: older code ignores them.
        column("schedule_version","VARCHAR(16) NOT NULL DEFAULT ''");
        column("anchor_at","DATETIME(3) NULL");
        column("retry_day","INT NOT NULL DEFAULT 0");
        column("retry_count","INT NOT NULL DEFAULT 0");
        column("last_attempt_at","DATETIME(3) NULL");
        column("last_decline","VARCHAR(100) NOT NULL DEFAULT ''");
        column("same_decline_count","INT NOT NULL DEFAULT 0");
        column("last_category","VARCHAR(16) NOT NULL DEFAULT ''");
        column("category_count","INT NOT NULL DEFAULT 0");
        column("payment_method_id","VARCHAR(100) NOT NULL DEFAULT ''");
        column("manual_at","DATETIME(3) NULL");
    }
    private void column(String name,String definition){
        if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='nova_renewal_recovery' AND column_name=?",Integer.class,name)==0)
            jdbc.execute("ALTER TABLE nova_renewal_recovery ADD COLUMN "+name+" "+definition);
    }
}
