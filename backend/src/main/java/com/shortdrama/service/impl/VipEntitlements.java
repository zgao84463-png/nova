package com.shortdrama.service.impl;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;

/** Paid access is independent of the next charge; legacy orders retain their old rule. */
final class VipEntitlements {
    private VipEntitlements() {}

    static Instant paidUntil(JdbcTemplate jdbc, String subject, String environment, Instant prepaid) {
        List<Map<String,Object>> rows = jdbc.queryForList(
            "SELECT CASE WHEN o.vip_entitlement_mode='FIXED_DURATION' THEN s.entitlement_until ELSE s.period_end END AS until_date FROM nova_stripe_subscription s JOIN nova_payment_order o ON o.id=s.order_id WHERE s.subject=? AND o.kind='TIME' AND s.environment=? FOR UPDATE",
            subject, environment);
        // Current reads are necessary after waiting for the wallet lock: a Stripe lookup
        // may already have established a repeatable-read snapshot before another grant committed.
        Instant latest = prepaid;
        for (Map<String,Object> row : rows) {
            Object value = row.get("until_date");
            if (value != null) {
                Instant paid = utc(value);
                if (latest == null || paid.isAfter(latest)) latest = paid;
            }
        }
        return latest;
    }

    static Instant utc(Object value) {
        return (value instanceof LocalDateTime ? (LocalDateTime)value : ((java.sql.Timestamp)value).toLocalDateTime()).toInstant(ZoneOffset.UTC);
    }
}
