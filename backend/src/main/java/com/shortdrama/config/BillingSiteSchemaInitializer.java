package com.shortdrama.config;

import com.shortdrama.utils.BillingSites;
import java.util.*;
import java.util.stream.Collectors;
import javax.annotation.PostConstruct;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.context.annotation.DependsOn;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Copy current plans once per new site; subsequent restarts never reseed site edits or deletions. */
@Component
@DependsOn("stripeSchemaInitializer")
public class BillingSiteSchemaInitializer {
    private final JdbcTemplate jdbc;
    private final PlatformTransactionManager transactions;
    public BillingSiteSchemaInitializer(JdbcTemplate jdbc,PlatformTransactionManager transactions){this.jdbc=jdbc;this.transactions=transactions;}
    @PostConstruct public void init() {
        column("site_key","VARCHAR(253) NOT NULL DEFAULT 'novadramasshort.com'");
        column("site_product_key","VARCHAR(40) NULL");
        jdbc.update("UPDATE nova_billing_product SET site_product_key=id WHERE site_product_key IS NULL");
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_billing_site (site_key VARCHAR(253) PRIMARY KEY,initialized BOOLEAN NOT NULL DEFAULT FALSE,initialized_at DATETIME(3) NULL) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
        new TransactionTemplate(transactions).execute(status->{
            for(String site:BillingSites.keys()) {
                jdbc.update("INSERT INTO nova_billing_site(site_key) VALUES (?) ON DUPLICATE KEY UPDATE site_key=site_key",site);
                Map<String,Object> marker=jdbc.queryForMap("SELECT * FROM nova_billing_site WHERE site_key=? FOR UPDATE",site);
                if(Boolean.TRUE.equals(marker.get("initialized"))||"1".equals(String.valueOf(marker.get("initialized"))))continue;
                if(!BillingSites.PRIMARY.equals(site)) {
                    for(Map<String,Object> original:jdbc.queryForList("SELECT * FROM nova_billing_product WHERE site_key=? AND deleted=FALSE ORDER BY id",BillingSites.PRIMARY)) {
                        Map<String,Object> row=new LinkedHashMap<>(original);
                        row.put("id",BillingSites.productId(site,original.get("site_product_key").toString()));row.put("site_key",site);
                        String columns=row.keySet().stream().map(name->"`"+name+"`").collect(Collectors.joining(","));
                        jdbc.update("INSERT INTO nova_billing_product ("+columns+") VALUES ("+String.join(",",Collections.nCopies(row.size(),"?"))+")",row.values().toArray());
                    }
                }
                jdbc.update("UPDATE nova_billing_site SET initialized=TRUE,initialized_at=UTC_TIMESTAMP(3) WHERE site_key=?",site);
            }
            return null;
        });
    }
    private void column(String name,String definition) {
        if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='nova_billing_product' AND column_name=?",Integer.class,name)==0)
            jdbc.execute("ALTER TABLE nova_billing_product ADD COLUMN "+name+" "+definition);
    }
}
