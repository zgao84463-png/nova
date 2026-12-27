package com.shortdrama.service.impl;

import com.shortdrama.config.SiteWorkspaceContext;
import com.shortdrama.config.StripeProperties;
import com.shortdrama.service.*;
import com.shortdrama.utils.AdminTime;
import java.time.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/** Local metrics use the selected site's database. A processor account can span several sites. */
@Service
public class StripeMonitorServiceImpl implements StripeMonitorService {
    private final JdbcTemplate jdbc;
    private final StripeProperties config;
    private final StripeAccountService accounts;
    private final StripeMonitorReader reader;

    public StripeMonitorServiceImpl(JdbcTemplate jdbc, StripeProperties config, StripeAccountService accounts, StripeMonitorReader reader) {
        this.jdbc = jdbc;
        this.config = config;
        this.accounts = accounts;
        this.reader = reader;
    }

    private String environment() { return config.isTest() ? "test" : "live"; }

    @Override
    @Transactional(readOnly=true)
    public Map<String,Object> site(String from, String to, String currency) {
        LocalDate today = AdminTime.today(), start, end;
        try {
            end = to.isEmpty() ? today : LocalDate.parse(to);
            start = from.isEmpty() ? end.minusDays(6) : LocalDate.parse(from);
            if (start.getYear() < 2000 || end.isAfter(today) || end.isBefore(start) || end.toEpochDay() - start.toEpochDay() >= 31)
                throw new DateTimeException("range");
        } catch (DateTimeException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择截至今天、最多 31 天的日期范围");
        }
        if (!currency.matches("[A-Z]{3}"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "请选择单一币种");
        LocalDateTime low = AdminTime.utcStart(start), high = AdminTime.utcStart(end.plusDays(1));
        String env = environment();
        Map<String,Object> out = new LinkedHashMap<>();
        out.put("site", SiteWorkspaceContext.current());
        out.put("environment", env);
        out.put("currency", currency);
        out.put("from", start.toString());
        out.put("to", end.toString());
        out.put("generatedAt", Instant.now().toString());
        out.put("currencies", jdbc.queryForList("SELECT DISTINCT UPPER(currency) FROM nova_payment_order WHERE mode=? " +
            "UNION SELECT DISTINCT UPPER(currency) FROM nova_billing_product ORDER BY 1", String.class, config.mode()));

        // Use the same evidence and invoice rules as the order report. An order can be paid on a later day.
        String renewal = SubmittedCardPayment.autoRenewal("o");
        String paidDay = AdminTime.sqlDay("o.paid_at"), createdDay = AdminTime.sqlDay("o.created_at");
        String filter = " FROM nova_payment_order o WHERE o.mode=? AND o.currency=? AND ";
        Object[] args = { config.mode(), currency, low, high };
        out.put("payments", jdbc.queryForList("SELECT DATE_FORMAT(" + paidDay + ",'%Y-%m-%d') AS day, " +
            "COUNT(*) AS paid, SUM(o.price_minor) AS grossMinor, SUM(" + renewal + ") AS renewals, " +
            "SUM(IF(" + renewal + ",o.price_minor,0)) AS renewalMinor" + filter +
            "o.paid_at>=? AND o.paid_at<? AND " + SubmittedCardPayment.SETTLED + " GROUP BY day ORDER BY day", args));
        out.put("submissions", jdbc.queryForList("SELECT DATE_FORMAT(" + createdDay + ",'%Y-%m-%d') AS day, " +
            "COUNT(*) AS submitted, SUM(o.status='PAID') AS converted" + filter +
            "o.created_at>=? AND o.created_at<? AND " + SubmittedCardPayment.CONDITION + " GROUP BY day ORDER BY day", args));

        // Never return the logged request, error text, customer, payment method or raw webhook payload.
        List<Map<String,Object>> reasons = jdbc.queryForList(
            "SELECT COALESCE(NULLIF(f.decline_code,''),NULLIF(f.code,''),'unknown') AS failureCode, " +
            "COUNT(*) AS events, MAX(f.happened_at) AS lastAt, " +
            "SUM(f.stage='RENEWAL') AS renewalEvents, MAX(IF(f.stage='RENEWAL',f.happened_at,NULL)) AS renewalAt, " +
            "SUM(f.stage='INITIAL') AS initialEvents, MAX(IF(f.stage='INITIAL',f.happened_at,NULL)) AS initialAt, " +
            "MAX(IF(f.stage NOT IN ('RENEWAL','INITIAL'),f.happened_at,NULL)) AS otherAt " +
            "FROM nova_payment_failure f LEFT JOIN nova_payment_order o ON f.order_id=o.id AND o.mode=? " +
            "WHERE f.source='STRIPE' AND f.environment=? AND f.happened_at>=? AND f.happened_at<? " +
            "AND COALESCE(NULLIF(f.currency,''),o.currency)=? GROUP BY failureCode ORDER BY events DESC, failureCode",
            config.mode(), env, low, high, currency);
        for (Map<String,Object> reason : reasons) {
            String code = StripeFailureReasons.token(reason.get("failureCode"));
            reason.put("failureCode", code);
            reason.put("reason", PaymentFailureCodes.name(code));
        }
        // Rank after stage selection, otherwise a common renewal error could hide an initial failure.
        out.put("failures", AdminTime.utcRows(reasons, "lastAt", "renewalAt", "initialAt", "otherAt"));
        out.put("subscriptions", jdbc.queryForMap(
            "SELECT COUNT(IF(status='active',1,NULL)) AS active, COUNT(IF(status='trialing',1,NULL)) AS trialing, " +
            "COUNT(IF(status IN ('past_due','unpaid'),1,NULL)) AS overdue, " +
            "COUNT(IF(status IN ('active','trialing') AND cancel_at_period_end=1,1,NULL)) AS ending " +
            "FROM nova_stripe_subscription WHERE environment=?", env));
        Map<String,Object> hooks = jdbc.queryForMap("SELECT COUNT(*) AS processed, MAX(processed_at) AS lastAt " +
            "FROM nova_stripe_event WHERE processed_at>=UTC_TIMESTAMP(3)-INTERVAL 24 HOUR");
        hooks.put("lastAt", AdminTime.isoUtc(hooks.get("lastAt")));
        out.put("webhooks", hooks);
        return out;
    }

    @Override
    public Map<String,Object> account(String profile) {
        String env = environment();
        List<Map<String,Object>> choices = jdbc.queryForList(
            "SELECT id,name,active FROM nova_stripe_account_profile WHERE environment=? ORDER BY active DESC,created_at,id", env);
        if (choices.isEmpty()) {
            Map<String,Object> base = new LinkedHashMap<>();
            base.put("id","base");
            base.put("name","原服务器账户");
            base.put("active",true);
            choices.add(base);
        }
        String id = profile.isEmpty() ? choices.get(0).get("id").toString() : profile;
        if (choices.stream().noneMatch(row -> id.equals(row.get("id"))))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "收款账户不存在，请刷新重试");
        Map<String,Object> out = new LinkedHashMap<>();
        out.put("profiles", choices);
        out.put("profile", id);
        out.put("environment", env);
        // Do not hold a JDBC connection while the SDK is waiting for Stripe.
        out.put("snapshot", reader.read(accounts.monitorCredentials(id), env));
        return out;
    }
}
