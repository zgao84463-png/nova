package com.shortdrama.config;

import javax.annotation.PostConstruct;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.context.annotation.DependsOn;

/** 增量创建钱包、套餐、订单、流水、解锁及短剧定价表，重复启动不覆盖管理员修改。 */
@Component
@DependsOn("databaseSchemaInitializer")
public class BillingSchemaInitializer {
    private final JdbcTemplate jdbc;
    public BillingSchemaInitializer(JdbcTemplate jdbc) { this.jdbc = jdbc; }
    /** 金额统一保存为最小货币单位，订单保存购买时快照，支付记录不随用户或片库删除。 */
    @PostConstruct
    public void init() {
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_wallet (subject VARCHAR(255) PRIMARY KEY, coins BIGINT NOT NULL DEFAULT 0, subscription_until DATETIME(3) NULL) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_billing_product (id VARCHAR(40) PRIMARY KEY, title VARCHAR(80) NOT NULL, kind VARCHAR(20) NOT NULL, price_minor INT NOT NULL, currency CHAR(3) NOT NULL DEFAULT 'USD', coins INT NOT NULL DEFAULT 0, duration_hours INT NOT NULL DEFAULT 0, enabled BOOLEAN NOT NULL DEFAULT TRUE, offer_only BOOLEAN NOT NULL DEFAULT FALSE, sort_order INT NOT NULL DEFAULT 0) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_payment_order (id CHAR(32) PRIMARY KEY, subject VARCHAR(255) NOT NULL, request_key VARCHAR(64) NOT NULL, product_id VARCHAR(40) NOT NULL, title VARCHAR(80) NOT NULL, kind VARCHAR(20) NOT NULL, price_minor INT NOT NULL, currency CHAR(3) NOT NULL, coins INT NOT NULL, duration_hours INT NOT NULL, mode VARCHAR(20) NOT NULL, status VARCHAR(20) NOT NULL DEFAULT 'PENDING', provider_ref VARCHAR(100) NULL, created_at DATETIME(3) NOT NULL, expires_at DATETIME(3) NOT NULL, paid_at DATETIME(3) NULL, UNIQUE KEY uk_nova_order_request(subject,request_key), UNIQUE KEY uk_nova_order_provider(provider_ref), INDEX idx_nova_order_user(subject,created_at)) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_coin_ledger (id BIGINT AUTO_INCREMENT PRIMARY KEY, subject VARCHAR(255) NOT NULL, delta BIGINT NOT NULL, balance_after BIGINT NOT NULL, kind VARCHAR(20) NOT NULL, reference_id VARCHAR(100) NOT NULL, description VARCHAR(160) NOT NULL, created_at DATETIME(3) NOT NULL, UNIQUE KEY uk_nova_ledger_ref(subject,kind,reference_id), INDEX idx_nova_ledger_user(subject,created_at)) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_episode_unlock (subject VARCHAR(255) NOT NULL, drama_id INT NOT NULL, episode_number INT NOT NULL, coins_spent INT NOT NULL, created_at DATETIME(3) NOT NULL, PRIMARY KEY(subject,drama_id,episode_number)) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
        jdbc.execute("CREATE TABLE IF NOT EXISTS nova_drama_pricing (drama_id INT PRIMARY KEY, free_episodes INT NOT NULL DEFAULT 3, coin_price INT NOT NULL DEFAULT 350) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
        // Upgrade only the column default; explicit drama prices remain administrator-controlled.
        if(!"350".equals(jdbc.queryForObject("SELECT column_default FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='nova_drama_pricing' AND column_name='coin_price'",String.class)))
            jdbc.execute("ALTER TABLE nova_drama_pricing ALTER COLUMN coin_price SET DEFAULT 350");
        boolean upgradedBonus = addBonusColumn("nova_billing_product");
        if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='nova_billing_product' AND column_name='deleted'",Integer.class)==0)
            jdbc.execute("ALTER TABLE nova_billing_product ADD COLUMN deleted BOOLEAN NOT NULL DEFAULT FALSE");
        if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='nova_billing_product' AND column_name='price_display_mode'",Integer.class)==0)
            jdbc.execute("ALTER TABLE nova_billing_product ADD COLUMN price_display_mode VARCHAR(8) NOT NULL DEFAULT 'AUTO'");
        if(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='nova_billing_product' AND column_name='price_display_style'",Integer.class)==0)
            jdbc.execute("ALTER TABLE nova_billing_product ADD COLUMN price_display_style VARCHAR(8) NOT NULL DEFAULT 'STANDARD'");
        addBonusColumn("nova_payment_order");
        Integer placementColumns = jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name='nova_billing_product' AND column_name='display_stage'", Integer.class);
        if (placementColumns == null || placementColumns == 0) {
            jdbc.execute("ALTER TABLE nova_billing_product ADD COLUMN display_stage VARCHAR(16) NOT NULL DEFAULT 'AUTO'");
        }
        // 首次升级只拆分未调价的示例套餐，不改变到账总量；旧订单不追溯添加赠送说明。
        if (upgradedBonus) {
            jdbc.update("UPDATE nova_billing_product SET bonus_coins=200 WHERE id='coins-1200' AND kind='COINS' AND coins=1200 AND price_minor=999 AND currency='USD'");
            jdbc.update("UPDATE nova_billing_product SET bonus_coins=1000 WHERE id='coins-3000' AND kind='COINS' AND coins=3000 AND price_minor=1999 AND currency='USD'");
        }
        seed("coins-500", "轻松开看", "COINS", 499, 500, 0, 0, false, 1);
        seed("coins-1200", "人气之选", "COINS", 999, 1200, 200, 0, false, 2);
        seed("coins-3000", "畅享追剧", "COINS", 1999, 3000, 1000, 0, false, 3);
        seed("pass-day", "24 小时通行证", "TIME", 299, 0, 0, 24, false, 4);
        seed("pass-week", "7 天畅看", "TIME", 999, 0, 0, 168, false, 5);
        seed("pass-month", "30 天畅看", "TIME", 1999, 0, 0, 720, false, 6);
        seed("pass-day-offer", "体验 24 小时畅看", "TIME", 199, 0, 0, 24, true, 7);
        // 年套餐按固定 365 天开通，与周（7 天）、月（30 天）共同组成关闭金币后的订阅选择。
        seed("pass-year", "365 天畅看", "TIME", 5999, 0, 0, 8760, false, 8);
    }
    /** 仅首次创建示例美元套餐；后续价格、上下架和优惠资格由后台控制。 */
    private void seed(String id, String title, String kind, int price, int coins, int bonus, int hours, boolean offer, int sort) {
        jdbc.update("INSERT INTO nova_billing_product(id,title,kind,price_minor,coins,bonus_coins,duration_hours,offer_only,sort_order) VALUES (?,?,?,?,?,?,?,?,?) ON DUPLICATE KEY UPDATE id=id", id,title,kind,price,coins,bonus,hours,offer,sort);
    }
    /** 幂等增加赠送快照字段；coins 始终代表包含赠送的到账总量，避免付款时重复发放。 */
    private boolean addBonusColumn(String table) {
        Integer count=jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.columns WHERE table_schema=DATABASE() AND table_name=? AND column_name='bonus_coins'",Integer.class,table);
        if(count!=null && count>0) return false;
        jdbc.execute("ALTER TABLE "+table+" ADD COLUMN bonus_coins INT NOT NULL DEFAULT 0");
        return true;
    }
}
