package com.shortdrama.service.impl;

import com.shortdrama.config.BillingProperties;
import com.shortdrama.service.TimePassRevocationService;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 时间套餐到期回收：购买 kind=TIME 的套餐满配置时长（默认 3 小时）后，只回收本站的会员时间。
 *
 * <p>回收范围仅限两处“本站会员时长”：{@code nova_wallet.subscription_until} 与
 * {@code nova_stripe_subscription.entitlement_until}（固定时长权益）。
 * 订单状态、provider 引用、支付端订阅状态、计费周期、cancel_at_period_end 全部保持原样，
 * 也不调用任何 Stripe 或支付网关接口，因此支付端订阅不受影响。</p>
 *
 * <p>回收值按“购买时间 + 等待时长”计算，重复执行结果一致，不需要额外的回收标记字段。</p>
 */
@Service("timePassRevocationService")
public class TimePassRevocationServiceImpl implements TimePassRevocationService {
    private static final Logger log = LoggerFactory.getLogger(TimePassRevocationServiceImpl.class);
    /** 每轮最多处理的账户数，避免一次定时任务长时间占用数据库连接。 */
    private static final int BATCH = 500;
    /** 未配置起始时间时使用的时间下限，等价于“历史订单同样适用”。 */
    private static final LocalDateTime FLOOR = LocalDateTime.of(1970, 1, 1, 0, 0);

    private final JdbcTemplate jdbc;
    private final BillingProperties.TimePass config;
    /** 首次执行时打印一次策略，方便部署后确认回收范围。 */
    private volatile boolean announced;

    public TimePassRevocationServiceImpl(JdbcTemplate jdbc, BillingProperties billing) {
        this.jdbc = jdbc;
        this.config = billing.getTimePass();
    }

    @Override
    @Scheduled(initialDelay = 120000, fixedDelay = 60000)
    @Transactional
    public int revokeDue() {
        if (!config.isRevokeEnabled()) return 0;
        if (!announced) {
            announced = true;
            log.info("时间套餐回收任务已启用：购买满 {} 小时后回收本站会员时长，支付端订阅保持不变，起始时间 {}",
                    hours(), applyFrom());
        }
        LocalDateTime cutoff = LocalDateTime.now(ZoneOffset.UTC).minusHours(hours());
        int changed = revokeWallets(applyFrom(), cutoff, null) + revokeSubscriptions(applyFrom(), cutoff, null);
        if (changed > 0) log.info("时间套餐回收完成：{} 条会员时长回收到购买后 {} 小时，支付端订阅保持不变", changed, hours());
        return changed;
    }

    @Override
    @Transactional
    public int revokeSubject(String subject) {
        if (subject == null || subject.trim().isEmpty() || !config.isRevokeEnabled()) return 0;
        LocalDateTime cutoff = LocalDateTime.now(ZoneOffset.UTC).minusHours(hours());
        int changed = revokeWallets(applyFrom(), cutoff, subject) + revokeSubscriptions(applyFrom(), cutoff, subject);
        if (changed > 0) log.info("时间套餐回收完成：账户 {} 的 {} 条会员时长已回收到购买后 {} 小时", subject, changed, hours());
        return changed;
    }

    /** 钱包时长只由时间套餐写入，因此可以按“最近一次购买时间 + 等待时长”直接回收到位。 */
    private int revokeWallets(LocalDateTime since, LocalDateTime cutoff, String subject) {
        int changed = 0;
        for (Map<String, Object> row : candidates(
                "SELECT o.subject AS subject, MAX(o.paid_at) AS paid_at FROM nova_payment_order o"
                        + " WHERE o.kind='TIME' AND o.status='PAID' AND o.charge_type<>'RESTORE' AND o.paid_at IS NOT NULL AND o.paid_at>=?"
                        + (subject == null ? "" : " AND o.subject=?")
                        + " GROUP BY o.subject HAVING MAX(o.paid_at)<=? ORDER BY MAX(o.paid_at) LIMIT " + BATCH,
                since, cutoff, subject)) {
            LocalDateTime cap = time(row.get("paid_at")).plusHours(hours());
            changed += jdbc.update("UPDATE nova_wallet SET subscription_until=? WHERE subject=? AND subscription_until>?",
                    cap, row.get("subject"), cap);
        }
        return changed;
    }

    /**
     * 固定时长订阅的会员时间保存在订阅行的 entitlement_until 上；续费产生的订单通过发票表关联到同一订阅。
     * 这里只改 entitlement_until，订阅状态、period_end、cancel_at_period_end 不动，也不请求 Stripe。
     */
    private int revokeSubscriptions(LocalDateTime since, LocalDateTime cutoff, String subject) {
        int changed = 0;
        for (Map<String, Object> row : candidates(
                "SELECT s.id AS subscription_id, MAX(o.paid_at) AS paid_at FROM nova_stripe_subscription s"
                        + " JOIN nova_payment_order o ON o.kind='TIME' AND o.status='PAID' AND o.charge_type<>'RESTORE' AND o.paid_at IS NOT NULL AND o.paid_at>=?"
                        + " AND (o.id=s.order_id OR o.id IN (SELECT i.order_id FROM nova_stripe_invoice i WHERE i.subscription_id=s.id))"
                        + (subject == null ? "" : " AND s.subject=?")
                        + " GROUP BY s.id HAVING MAX(o.paid_at)<=? LIMIT " + BATCH,
                since, cutoff, subject)) {
            LocalDateTime cap = time(row.get("paid_at")).plusHours(hours());
            changed += jdbc.update("UPDATE nova_stripe_subscription SET entitlement_until=? WHERE id=? AND entitlement_until>?",
                    cap, row.get("subscription_id"), cap);
        }
        return changed;
    }

    private List<Map<String, Object>> candidates(String sql, LocalDateTime since, LocalDateTime cutoff, String subject) {
        return subject == null ? jdbc.queryForList(sql, since, cutoff) : jdbc.queryForList(sql, since, subject, cutoff);
    }

    /** 等待时长可配置，异常值回退到 3 小时，避免把合法订阅误回收。 */
    private int hours() {
        int value = config.getRevokeAfterHours();
        return value < 1 || value > 720 ? 3 : value;
    }

    /** 起始时间只影响哪些订单参与回收；留空表示历史订单同样适用。 */
    private LocalDateTime applyFrom() {
        String value = config.getApplyFrom();
        if (value == null || value.trim().isEmpty()) return FLOOR;
        try {
            return LocalDateTime.ofInstant(Instant.parse(value.trim()), ZoneOffset.UTC);
        } catch (DateTimeParseException e) {
            log.warn("时间套餐回收起始时间无法解析，按历史订单全部适用处理：{}", value);
            return FLOOR;
        }
    }

    private LocalDateTime time(Object value) {
        if (value instanceof LocalDateTime) return (LocalDateTime) value;
        return ((Timestamp) value).toLocalDateTime();
    }
}
