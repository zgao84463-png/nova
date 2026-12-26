package com.shortdrama.service.impl;

import com.shortdrama.config.DemoDataSourceContext;
import com.shortdrama.config.SiteWorkspaceContext;
import com.shortdrama.config.StripeProperties;
import com.shortdrama.service.StripeAccountService;
import com.shortdrama.service.StripeClient;
import com.shortdrama.service.StripeFailureException;
import com.shortdrama.service.SubscriptionRestoreService;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

/**
 * 每天一次恢复“到期取消”的订阅。
 *
 * <p>只处理 Stripe 里 {@code active} 且 {@code cancel_at_period_end=true} 的订阅：
 * 把标记改成 false 即恢复续费。本期已经付过款，因此不扣款、不改金额、不动订单，
 * 也不需要客户任何操作；已终结（{@code canceled}）的订阅 Stripe 不能复活，直接跳过。</p>
 */
@Service("subscriptionRestoreService")
public class SubscriptionRestoreServiceImpl implements SubscriptionRestoreService {
    private static final Logger log = LoggerFactory.getLogger(SubscriptionRestoreServiceImpl.class);
    /** 已恢复过的订阅留一条账户活动，用于幂等。 */
    static final String RESTORED = "SUBSCRIPTION_RESTORED";
    private static final LocalDateTime FLOOR = LocalDateTime.of(1970, 1, 1, 0, 0);

    private final JdbcTemplate jdbc;
    private final StripeClient api;
    private final StripeProperties config;

    public SubscriptionRestoreServiceImpl(JdbcTemplate jdbc, StripeClient api, StripeProperties config) {
        this.jdbc = jdbc;
        this.api = api;
        this.config = config;
    }

    /** 默认每天 UTC 04:10（北京时间 12:10）执行一次，可用 app.stripe.restore.cron 调整。 */
    @Override
    @Scheduled(cron = "${app.stripe.restore.cron:0 10 4 * * *}", zone = "UTC")
    public int restoreDue() {
        StripeProperties.Restore restore = config.getRestore();
        if (!restore.isEnabled()) {
            log.info("取消订阅恢复：开关已关闭，跳过");
            return 0;
        }
        if (!config.secretConfigured()) {
            log.warn("取消订阅恢复：缺少可用的 Stripe Secret Key（当前环境 {}），本轮跳过", env());
            return 0;
        }
        List<String> candidates = pending();
        log.info("取消订阅恢复：环境 {}，本轮候选 {} 条{}", env(), candidates.size(), restore.isDryRun() ? "（演练模式）" : "");
        int restored = 0;
        for (String sid : candidates) {
            try {
                Map<String, Object> result = restoreOne(sid, restore.isDryRun());
                if (Boolean.TRUE.equals(result.get("restored"))) restored++;
                else log.info("取消订阅恢复：{} 跳过（{}）", sid, result.get("reason"));
            } catch (StripeFailureException failure) {
                log.warn("恢复订阅 {} 失败：HTTP {} {} {}（request {}，下一轮自动重试）", sid,
                        failure.providerStatus, failure.code, failure.providerMessage, failure.requestId);
            } catch (RuntimeException error) {
                log.warn("恢复订阅 {} 失败：{}（下一轮自动重试）", sid, error.getClass().getSimpleName());
            }
        }
        log.info("取消订阅恢复完成：候选 {} 条，生效 {} 条", candidates.size(), restored);
        return restored;
    }

    /**
     * 部署后立即补跑一轮：启动 5 秒（等连接池就绪）后按站点各执行一次，之后交给每日 cron。
     * 已恢复过的订阅会被账户活动记录挡住，重复补跑不会再调 Stripe。
     */
    @EventListener(ApplicationReadyEvent.class)
    public void startupPass() {
        if (!config.getRestore().isEnabled()) return;
        if (!config.secretConfigured()) {
            log.warn("取消订阅恢复：启动补跑未执行，缺少可用的 Stripe Secret Key（当前环境 {}）", env());
            return;
        }
        long delay = config.getRestore().getStartupDelayMs();
        if (delay < 0) delay = 0;
        if (delay > 600000) delay = 600000;
        final long wait = delay;
        Thread worker = new Thread(() -> {
            try {
                if (wait > 0) Thread.sleep(wait);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            }
            log.info("取消订阅恢复：启动补跑开始");
            List<String> sites;
            try {
                sites = SiteWorkspaceContext.sites();
            } catch (RuntimeException error) {
                log.warn("取消订阅恢复启动补跑跳过：站点数据库配置无效");
                return;
            }
            for (String site : sites) {
                try (SiteWorkspaceContext.Scope ignored = SiteWorkspaceContext.use(site)) {
                    restoreDue();
                } catch (RuntimeException error) {
                    log.warn("站点 {} 的取消订阅恢复启动补跑失败：{}", site, error.getClass().getSimpleName());
                }
            }
        }, "subscription-restore-startup");
        worker.setDaemon(true);
        worker.start();
    }

    @Override
    public List<String> pending() {
        int batch = config.getRestore().getBatch();
        if (batch < 1 || batch > 200) batch = 50;
        return jdbc.queryForList("SELECT s.id FROM nova_stripe_subscription s"
                + " WHERE s.environment=? AND s.cancel_at_period_end=TRUE AND s.status<>'canceled' AND s.updated_at>=?"
                + " AND NOT EXISTS (SELECT 1 FROM nova_account_activity a WHERE a.subject=s.subject AND a.event_name=? AND a.content_id=s.id)"
                + " ORDER BY s.updated_at ASC, s.id LIMIT " + batch, String.class, env(), applyFrom(), RESTORED);
    }

    @Override
    public Map<String, Object> restoreOne(String subscriptionId, boolean dryRun) {
        require(subscriptionId != null && subscriptionId.matches("sub_[A-Za-z0-9]+"), "Invalid subscription id");
        List<Map<String, Object>> rows = jdbc.queryForList(
                "SELECT * FROM nova_stripe_subscription WHERE id=? AND environment=?", subscriptionId, env());
        require(!rows.isEmpty(), "Subscription is not recorded for this environment");
        Map<String, Object> row = rows.get(0);
        String subject = s(row, "subject");
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("subscriptionId", subscriptionId);
        if (alreadyRestored(subject, subscriptionId)) {
            result.put("action", "SKIPPED"); result.put("reason", "already-restored"); result.put("restored", false);
            return result;
        }
        try (StripeAccountService.Scope accountScope = config.subscriptionScope(subscriptionId)) {
            Map<String, Object> sub = get("/v1/subscriptions/" + subscriptionId);
            environment(sub);
            String status = s(sub, "status");
            if ("canceled".equals(status)) {
                // 已终结的订阅 Stripe 不能重新激活，本任务不做任何改动。
                result.put("action", "SKIPPED"); result.put("reason", "already-canceled"); result.put("restored", false);
                return result;
            }
            if (!Boolean.TRUE.equals(sub.get("cancel_at_period_end"))) {
                result.put("action", "SKIPPED"); result.put("reason", "not-scheduled-for-cancellation"); result.put("restored", false);
                return result;
            }
            result.put("action", "UNCANCEL");
            if (dryRun) { result.put("restored", false); return result; }
            // 本期费用已付，只撤销“到期不续费”的标记：不扣款、不改金额、不新建订阅。
            Map<String, Object> updated = post("/v1/subscriptions/" + subscriptionId,
                    form("cancel_at_period_end", "false"), "nova-uncancel-" + subscriptionId);
            environment(updated);
            jdbc.update("UPDATE nova_stripe_subscription SET status=?,cancel_at_period_end=?,updated_at=? WHERE id=? AND environment=?",
                    s(updated, "status"), Boolean.TRUE.equals(updated.get("cancel_at_period_end")), now(), subscriptionId, env());
            activity(subject, subscriptionId);
            result.put("status", s(updated, "status")); result.put("restored", true);
            log.info("已撤销取消：订阅 {} 恢复为 {}（未扣款）", subscriptionId, s(updated, "status"));
            return result;
        }
    }

    private boolean alreadyRestored(String subject, String subscriptionId) {
        return jdbc.queryForObject("SELECT COUNT(*) FROM nova_account_activity WHERE subject=? AND event_name=? AND content_id=?",
                Integer.class, subject, RESTORED, subscriptionId) > 0;
    }

    private void activity(String subject, String subscriptionId) {
        jdbc.update("INSERT INTO nova_account_activity(subject,event_name,content_id,created_at) VALUES (?,?,?,?)",
                subject, RESTORED, subscriptionId, now());
    }

    /** 起始时间只影响哪些订阅参与恢复；留空表示不限。 */
    private LocalDateTime applyFrom() {
        String value = config.getRestore().getApplyFrom();
        if (value == null || value.trim().isEmpty()) return FLOOR;
        try {
            return LocalDateTime.ofInstant(Instant.parse(value.trim()), ZoneOffset.UTC);
        } catch (DateTimeParseException e) {
            log.warn("取消订阅恢复起始时间无法解析，按不限时间处理：{}", value);
            return FLOOR;
        }
    }

    private String env() { return DemoDataSourceContext.paymentEnvironment(config.isTest() ? "test" : "live"); }
    private static LocalDateTime now() { return LocalDateTime.now(ZoneOffset.UTC); }
    private static String s(Map<String, Object> m, String k) { Object v = m.get(k); return v == null ? "" : v.toString(); }
    @SuppressWarnings("unchecked") private static Map<String, Object> map(Object v) { return v instanceof Map ? (Map<String, Object>) v : Collections.emptyMap(); }
    private static void require(boolean value, String message) { if (!value) throw new IllegalStateException(message); }
    private static Map<String, String> form(String... values) {
        Map<String, String> form = new LinkedHashMap<>();
        for (int i = 0; i < values.length; i += 2) form.put(values[i], values[i + 1]);
        return form;
    }
    private Map<String, Object> get(String path) { return api.request("GET", path, Collections.emptyMap(), null); }
    private Map<String, Object> post(String path, Map<String, String> values, String key) { return api.request("POST", path, values, key); }
    /** 账户密钥与测试/生产标记必须与本地环境一致，避免测试键操作真实订阅。 */
    private void environment(Map<String, Object> value) {
        require(value.get("livemode") instanceof Boolean && ((Boolean) value.get("livemode")) != config.isTest(), "Stripe environment mismatch");
    }
}
