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

    private static LocalDate[] range(String from, String to, String currency) {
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
        return new LocalDate[]{start,end};
    }

    @Override
    @Transactional(readOnly=true)
    public Map<String,Object> site(String from, String to, String currency) {
        LocalDate[] days = range(from,to,currency);
        LocalDate start=days[0],end=days[1];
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
        // Initial Checkout failures can be reported only in the browser. A renewal invoice
        // also points at the original checkout, so never infer its stage from the order alone.
        out.put("confirmations", confirmations(low, high, env, currency));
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

    private static final String CONFIRMATION = "(o.price_minor>0 AND " + SubmittedCardPayment.activePurchase("o") +
        " AND " + SubmittedCardPayment.BROWSER_CONFIRMATION +
        " AND NOT EXISTS (SELECT 1 FROM nova_payment_failure w WHERE w.order_id=o.id AND w.environment=f.environment " +
        "AND w.source='STRIPE' AND w.stage='INITIAL' AND w.happened_at>=? AND w.happened_at<? " +
        "AND COALESCE(NULLIF(w.currency,''),o.currency)=o.currency))";

    private List<Map<String,Object>> confirmations(LocalDateTime low, LocalDateTime high, String env, String currency) {
        // Keep client input separate from verified webhooks. Never return arbitrary decline
        // text, identifiers or messages. Form validation is diagnostic only, not a payment.
        String form = "f.code IN ('incomplete_number','incomplete_expiry','incomplete_cvc','incomplete_zip'," +
            "'invalid_number','invalid_expiry_month','invalid_expiry_year','invalid_cvc','incorrect_number')";
        Map<String,Map<String,Object>> groups = new LinkedHashMap<>();
        jdbc.query(
            "SELECT f.code,f.decline_code,f.message,(" + form + ") AS formError,f.happened_at " +
            "FROM nova_payment_failure f JOIN nova_payment_order o ON o.id=f.order_id " +
            "WHERE f.environment=? AND o.mode=? AND o.currency=? AND f.happened_at>=? AND f.happened_at<? " +
            "AND f.source='BROWSER' AND f.stage='CONFIRM' AND f.event_type='client.reported' AND ((" + form +
            " AND o.price_minor>0 AND " + SubmittedCardPayment.activePurchase("o") + ") OR " + CONFIRMATION + ")",
            row -> {
                boolean validation = row.getBoolean("formError");
                String code = validation ? row.getString("code") :
                    PaymentFailureCodes.browserCode(row.getString("code"),row.getString("decline_code"),row.getString("message"));
                if (code.isEmpty()) code = "paymentFailed";
                String key = (validation ? "form/" : "confirm/") + code;
                LocalDateTime at = row.getObject("happened_at",LocalDateTime.class);
                Map<String,Object> group = groups.get(key);
                if (group==null) {
                    group=StripeMonitorReader.fields("failureCode",code,"formError",validation?1:0,
                        "reason",Objects.toString(PaymentFailureCodes.name(code),"付款确认失败，未提供具体原因"),
                        "events",0,"lastAt",at);
                    groups.put(key,group);
                }
                group.put("events",(Integer)group.get("events")+1);
                if (at.isAfter((LocalDateTime)group.get("lastAt"))) group.put("lastAt",at);
            },
            env, config.mode(), currency, low, high, low, high);
        List<Map<String,Object>> items=new ArrayList<>(groups.values());
        items.sort(Comparator.comparing(r -> r.get("failureCode").toString()));
        return AdminTime.utcRows(items, "lastAt");
    }

    @Override
    @Transactional(readOnly=true)
    public Map<String,Object> initial(String from, String to, String currency, boolean stripeOnly, int page, int size) {
        return records(from,to,currency,"initial","events","all",stripeOnly,page,size);
    }

    private static final String FAILURE_FROM = " FROM nova_payment_failure f LEFT JOIN nova_payment_order o ON o.id=f.order_id AND o.mode=? ";
    private static final String INVOICE_KEY = "CAST(f.invoice_id AS BINARY)";
    private static final String VALID_INVOICE = "LEFT("+INVOICE_KEY+",3)='in_' AND f.invoice_id REGEXP '^in_[a-zA-Z0-9]+$'";
    private static final String RECORD_COLUMNS =
        "SELECT o.id AS orderId,o.status,o.mode,f.id AS failureId,f.happened_at AS atTime,f.stage," +
        "CASE WHEN f.stage='RENEWAL' THEN f.amount_minor ELSE COALESCE(f.amount_minor,o.price_minor) END AS amount," +
        "f.attempt_count AS attemptCount,f.next_retry_at AS nextRetryAt,f.source,f.code,f.decline_code,f.message";

    // A renewal event usually names the original checkout. Only the separate, verified
    // receipt for this invoice can settle the cycle. Every join below is to a unique key.
    // Use an indexed equality as well as binary equality for case-sensitive Stripe IDs.
    private static final String RENEWAL_RECEIPT =
        " LEFT JOIN nova_stripe_invoice i ON i.id=f.invoice_id AND CAST(i.id AS BINARY)="+INVOICE_KEY+
        " AND i.billing_reason IN ('subscription_cycle','subscription_update')"+
        " LEFT JOIN nova_stripe_subscription s ON s.id=i.subscription_id AND CAST(s.id AS BINARY)=CAST(i.subscription_id AS BINARY)"+
        " AND s.environment=f.environment AND s.order_id=o.id AND s.subject=o.subject"+
        " AND (f.subscription_id='' OR CAST(s.id AS BINARY)=CAST(f.subscription_id AS BINARY))"+
        " LEFT JOIN nova_stripe_checkout c ON c.order_id=s.order_id AND c.environment=f.environment"+
        " AND c.customer_id<>'' AND CAST(c.customer_id AS BINARY)=CAST(s.customer_id AS BINARY)"+
        " AND (COALESCE(c.subscription_id,'')='' OR CAST(c.subscription_id AS BINARY)=CAST(s.id AS BINARY))"+
        " LEFT JOIN nova_stripe_order_account original ON original.order_id=o.id"+
        " LEFT JOIN nova_stripe_order_account binding ON binding.order_id=i.order_id"+
        " LEFT JOIN (SELECT o.id,o.title,o.status,o.mode,o.subject,o.currency,o.provider_ref,o.price_minor,o.created_at,o.paid_at"+
        " FROM nova_payment_order o WHERE "+SubmittedCardPayment.SETTLED+") receipt"+
        " ON receipt.id=i.order_id AND receipt.id<>o.id AND c.order_id IS NOT NULL"+
        " AND receipt.mode=o.mode AND receipt.subject=o.subject AND receipt.currency=o.currency"+
        " AND receipt.currency=COALESCE(NULLIF(f.currency,''),o.currency) AND CAST(receipt.provider_ref AS BINARY)="+INVOICE_KEY+
        " AND (binding.profile_id IS NULL OR binding.profile_id=COALESCE(original.profile_id,"+
        " (SELECT MIN(legacy.id) FROM nova_stripe_account_profile legacy WHERE legacy.is_legacy=TRUE"+
        " AND legacy.environment=f.environment HAVING COUNT(*)=1),'base'))";

    private static String failureGroups(boolean renewal, boolean repeated, String where) {
        String key=renewal ? INVOICE_KEY : "CAST(o.id AS BINARY)";
        String matched=renewal ? "receipt.id IS NOT NULL" :
            SubmittedCardPayment.SETTLED+" AND o.currency=COALESCE(NULLIF(f.currency,''),o.currency) AND "+
                SubmittedCardPayment.activePurchase("o");
        String alias=renewal ? "receipt" : "o";
        // Reject conflicting evidence within a group. One payment contributes its
        // recorded amount just once, even when many callbacks refer to the same bill.
        return "SELECT "+key+" AS groupKey,COUNT(*) AS eventCount,"+
            " MIN(f.happened_at) AS firstAt,MAX(f.happened_at) AS lastAt,"+
            " IF(MIN("+matched+"),MAX("+alias+".paid_at),NULL) AS paidAt,"+
            " IF(MIN("+matched+"),MAX("+alias+".price_minor),NULL) AS paidAmount"+
            FAILURE_FROM+(renewal ? RENEWAL_RECEIPT : "")+where+
            " AND "+(renewal ? VALID_INVOICE : "o.id IS NOT NULL")+" GROUP BY "+key+
            (repeated ? " HAVING COUNT(*)>1" : "");
    }

    private Map<String,Object> groupSummary(String groups, List<Object> args, String settlement) {
        Map<String,Object> summary=jdbc.queryForMap(
            "SELECT COUNT(*) AS groupsTotal,COALESCE(SUM(eventCount),0) AS eventsTotal,"+
            " COUNT(paidAt) AS paid,COALESCE(SUM(paidAmount),0) AS paidAmount,"+
            " COALESCE(SUM(IF(paidAt IS NULL,0,eventCount)),0) AS paidEvents FROM ("+groups+") g",args.toArray());
        long count=((Number)summary.get("groupsTotal")).longValue(), events=((Number)summary.get("eventsTotal")).longValue();
        long paid=((Number)summary.get("paid")).longValue(), paidEvents=((Number)summary.get("paidEvents")).longValue();
        summary.put("unmatched",count-paid);
        boolean onlyPaid="paid".equals(settlement), onlyUnmatched="unmatched".equals(settlement);
        Map<String,Object> out=new LinkedHashMap<>();
        out.put("summary",summary);
        out.put("settlement",settlement);
        out.put("total",onlyPaid ? paid : onlyUnmatched ? count-paid : count);
        out.put("events",onlyPaid ? paidEvents : onlyUnmatched ? events-paidEvents : events);
        return out;
    }

    @Override
    @Transactional(readOnly=true)
    public Map<String,Object> records(String from, String to, String currency, String stage, String view,
                                      String settlement, boolean stripeOnly, int page, int size) {
        LocalDate[] days = range(from,to,currency);
        if (page<1 || page>100000 || !Arrays.asList(10,20,50,100).contains(size))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"分页参数无效");
        boolean grouped=!"events".equals(view);
        boolean renewal="renewal".equals(stage), initial="initial".equals(stage);
        if (grouped && (!(initial || renewal) || !("repeated".equals(view) || (renewal ? "invoices" : "orders").equals(view))))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"初始支付按订单合并，续费按账单合并");
        if (!"all".equals(settlement) && (!grouped || !Arrays.asList("paid","unmatched").contains(settlement)))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"请在合并视图选择有效的入账状态");
        LocalDateTime low=AdminTime.utcStart(days[0]), high=AdminTime.utcStart(days[1].plusDays(1));
        String filter;
        switch (stage) {
            case "initial": filter="f.stage='INITIAL'"; break;
            case "renewal": filter="f.stage='RENEWAL'"; break;
            case "other": filter="f.stage NOT IN ('INITIAL','RENEWAL')"; break;
            case "all": filter="1=1"; break;
            default: throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"未知支付阶段");
        }
        boolean browser=!stripeOnly && ("initial".equals(stage) || "all".equals(stage));
        String where=" WHERE f.environment=? AND f.happened_at>=? AND f.happened_at<? AND " +
            "((f.source='STRIPE' AND " + filter + " AND COALESCE(NULLIF(f.currency,''),o.currency)=?)" +
            (browser ? " OR (o.currency=? AND " + CONFIRMATION + ")" : "") + ")";
        String sql=FAILURE_FROM+where;
        List<Object> args=new ArrayList<>(Arrays.asList(config.mode(),environment(),low,high,currency));
        if (browser) Collections.addAll(args,currency,low,high);
        // Group before pagination. The same subscription may have several cycles, and
        // missing or invalid invoice identifiers must never collapse into a single row.
        String groups=grouped ? failureGroups(renewal,"repeated".equals(view),where) : null;
        Map<String,Object> out=grouped
            ? groupSummary(groups,args,settlement)
            : jdbc.queryForMap("SELECT COUNT(*) AS total, COUNT(DISTINCT o.id) AS orders," +
                "COUNT(DISTINCT CASE WHEN f.stage='RENEWAL' AND "+VALID_INVOICE+" THEN "+INVOICE_KEY+" END) AS invoices"+
                sql,args.toArray());
        int pages=(int)Math.ceil(((Number)out.get("total")).doubleValue()/size);
        page=Math.min(page,Math.max(1,pages));
        List<Map<String,Object>> items;
        if (grouped) {
            // MySQL 5.7 compatible. Resolve ties on the event ID, not its insertion
            // time. Reapply the very same site/currency scope on the outer query.
            String match="paid".equals(settlement) ? " WHERE paidAt IS NOT NULL" :
                "unmatched".equals(settlement) ? " WHERE paidAt IS NULL" : "";
            String pageSql="SELECT * FROM ("+groups+") scoped"+match+" ORDER BY lastAt DESC,groupKey ASC LIMIT ? OFFSET ?";
            List<Object> bindings=new ArrayList<>();
            bindings.add(config.mode());
            bindings.addAll(args);
            Collections.addAll(bindings,size,(page-1)*size);
            bindings.addAll(args.subList(1,args.size()));
            String key=renewal ? "f.invoice_id" : "o.id";
            items=jdbc.queryForList(RECORD_COLUMNS+","+key+" AS groupKey,g.eventCount,g.firstAt,g.paidAt,g.paidAmount"+
                FAILURE_FROM+" JOIN ("+pageSql+") g ON g.lastAt=f.happened_at AND g.groupKey=CAST("+key+" AS BINARY)"+
                where+" ORDER BY g.lastAt DESC,g.groupKey ASC,f.id DESC",bindings.toArray());
            Set<String> seen=new HashSet<>();
            items.removeIf(row -> !seen.add((String)row.remove("groupKey")));
        } else {
            Collections.addAll(args,size,(page-1)*size);
            items=jdbc.queryForList(RECORD_COLUMNS+sql+" ORDER BY f.happened_at DESC,f.id DESC LIMIT ? OFFSET ?",args.toArray());
        }
        for (Map<String,Object> item : items) {
            String code=StripeFailureReasons.token(item.remove("code")), decline=StripeFailureReasons.token(item.remove("decline_code"));
            String message=Objects.toString(item.remove("message"),"");
            item.put("reason","BROWSER".equals(item.get("source")) ? PaymentFailureCodes.browserReason(code,decline,message)
                : PaymentFailureCodes.label(code,decline));
        }
        out.put("items",AdminTime.utcRows(items,"atTime","nextRetryAt","firstAt","paidAt"));
        out.put("view",view);
        out.put("page",page);
        out.put("size",size);
        return out;
    }

    private static final String ORDER_SCOPE =
            "SELECT o.id,o.provider_ref,o.title,o.status,o.price_minor,o.currency,o.created_at,o.paid_at," +
            "c.session_id,c.customer_id,i.id AS paid_invoice, " +
            "COALESCE(a.profile_id,original.profile_id,legacy.id,'base') AS profile_id " +
            "FROM nova_payment_order o LEFT JOIN nova_stripe_invoice i ON i.order_id=o.id " +
            "LEFT JOIN nova_stripe_subscription s ON s.id=i.subscription_id AND s.environment=? " +
            "LEFT JOIN nova_stripe_checkout c ON c.order_id=COALESCE(s.order_id,o.id) AND c.environment=? " +
            "LEFT JOIN nova_stripe_order_account a ON a.order_id=o.id " +
            "LEFT JOIN nova_stripe_order_account original ON original.order_id=c.order_id " +
            "LEFT JOIN nova_stripe_account_profile legacy ON legacy.is_legacy=TRUE AND legacy.environment=? ";

    private static Map<String,Object> orderSummary(Map<String,Object> row) {
        return StripeMonitorReader.fields("id",row.get("id"),"title",row.get("title"),"amount",row.get("price_minor"),
            "currency",row.get("currency"),"status",row.get("status"),"createdAt",AdminTime.isoUtc(row.get("created_at")),
            "paidAt",AdminTime.isoUtc(row.get("paid_at")));
    }

    @Override
    public Map<String,Object> record(String profile,String ref) {
        if (!ref.matches("[a-f0-9]{32}") || !profile.matches("base|[a-f0-9]{32}"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"请选择当前账户列表中的记录");
        String env=environment();
        Map<String,Object> remote=reader.record(accounts.monitorCredentials(profile),env,ref);
        Map<String,Object> result=new LinkedHashMap<>(remote);
        if (remote.containsKey("error")) return result;
        String payment=Objects.toString(remote.get("payment"),"");
        Object info=remote.get("invoice");
        String invoice=info instanceof Map ? Objects.toString(((Map<?,?>)info).get("id"),"") : "";
        if (payment.isEmpty() && invoice.isEmpty()) return result;
        // Credentials are shared, order identities are not. Resolve only in the request's site
        // after fetching the cached provider projection, and never cache a site join across sites.
        List<Map<String,Object>> matches=jdbc.queryForList(ORDER_SCOPE+
            "WHERE o.mode=? AND o.provider_ref<>'' AND o.provider_ref IN (?,?) LIMIT 2",
            env,env,env,config.mode(),invoice,payment);
        if (matches.size()==1 && profile.equals(matches.get(0).get("profile_id")))
            result.put("siteOrder",orderSummary(matches.get(0)));
        return result;
    }

    @Override
    public Map<String,Object> order(String id, Long failure) {
        if (!id.matches("[a-f0-9]{32}") || (failure!=null && failure<1))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"订单或记录编号无效");
        String env=environment();
        List<Map<String,Object>> rows=jdbc.queryForList(ORDER_SCOPE+"WHERE o.id=? AND o.mode=?",env,env,env,id,config.mode());
        if (rows.size()!=1) throw new ResponseStatusException(HttpStatus.NOT_FOUND,"本站当前环境没有此订单");
        Map<String,Object> row=rows.get(0);
        String receipt=Objects.toString(row.get("provider_ref"),"");
        String invoice=Objects.toString(row.get("paid_invoice"),receipt.startsWith("in_") ? receipt : "");
        String intent=receipt.startsWith("pi_") ? receipt : "";
        String session=Objects.toString(row.get("session_id"),"");
        String customer=Objects.toString(row.get("customer_id"),"");
        // Renewal failures can be logged against the original checkout. For an exact
        // receipt, include only failures for that invoice, never subsequent renewals.
        String select="SELECT id,source,stage,code,decline_code,message,happened_at,payment_intent_id,invoice_id,currency,attempt_count,next_retry_at " +
            "FROM nova_payment_failure WHERE environment=? ";
        List<Map<String,Object>> history = failure==null
            ? jdbc.queryForList(select+"AND ((order_id=? AND stage<>'RENEWAL') OR (?<>'' AND CAST(invoice_id AS BINARY)=?)) " +
                "ORDER BY happened_at DESC,id DESC LIMIT 21",env,id,invoice,invoice)
            : jdbc.queryForList(select+"AND order_id=? AND id=?",env,id,failure);
        if (failure!=null && history.isEmpty())
            throw new ResponseStatusException(HttpStatus.NOT_FOUND,"失败记录不属于此订单");
        boolean renewal=false;
        if (failure!=null) {
            Map<String,Object> selected=history.get(0);
            renewal="RENEWAL".equals(selected.get("stage"));
            boolean callback="STRIPE".equals(selected.get("source"));
            intent=callback ? StripeFailureReasons.token(selected.get("payment_intent_id")) : "";
            invoice=callback ? StripeFailureReasons.token(selected.get("invoice_id")) : "";
            if (renewal) session="";
            // Preserve the selected attempt even when it is older than the most recent twenty.
            history=new ArrayList<>(history);
            if (renewal && invoice.matches("in_[A-Za-z0-9]+")) {
                String currency=Objects.toString(selected.get("currency"),"");
                history.addAll(jdbc.queryForList(select+"AND order_id=? AND id<>? AND stage='RENEWAL' AND source='STRIPE' "+
                    "AND CAST(invoice_id AS BINARY)=? AND COALESCE(NULLIF(currency,''),?)=? "+
                    "ORDER BY happened_at DESC,id DESC LIMIT 20",env,id,failure,invoice,row.get("currency"),
                    currency.isEmpty()?row.get("currency"):currency));
            } else if (!renewal) {
                history.addAll(jdbc.queryForList(select+"AND order_id=? AND id<>? AND stage<>'RENEWAL' "+
                    "ORDER BY happened_at DESC,id DESC LIMIT 20",env,id,failure));
            }
        }
        List<Map<String,Object>> local=new ArrayList<>();
        for (Map<String,Object> f:history) {
            if (local.size()==20) break;
            String source=Objects.toString(f.get("source"),"");
            String code=StripeFailureReasons.token(f.get("code")), decline=StripeFailureReasons.token(f.get("decline_code"));
            boolean browser="BROWSER".equals(source);
            String label=browser ? PaymentFailureCodes.browserReason(code,decline,Objects.toString(f.get("message"),""))
                : PaymentFailureCodes.label(code,decline);
            local.add(StripeMonitorReader.fields("source",source,"stage",f.get("stage"),"reason",label,
                "selected",failure!=null && ((Number)f.get("id")).longValue()==failure,
                "attempt",f.get("attempt_count"),"retryAt",AdminTime.isoUtc(f.get("next_retry_at")),
                "at",AdminTime.isoUtc(f.get("happened_at"))));
            if (failure==null && intent.isEmpty() && invoice.isEmpty() && "STRIPE".equals(source)
                      && "INITIAL".equals(f.get("stage"))) {
                intent=StripeFailureReasons.token(f.get("payment_intent_id"));
                invoice=StripeFailureReasons.token(f.get("invoice_id"));
            }
        }
        Map<String,Object> result=new LinkedHashMap<>();
        result.put("local",local);
        result.put("moreLocal",history.size()>20);
        result.put("renewal",renewal);
        if (!renewal) result.put("order",orderSummary(row));
        else if (invoice.matches("in_[A-Za-z0-9]+")) {
            List<Map<String,Object>> receipts=jdbc.queryForList("SELECT receipt.*"+FAILURE_FROM+RENEWAL_RECEIPT+
                " WHERE f.id=? AND f.order_id=? AND f.environment=? AND f.source='STRIPE' AND receipt.id IS NOT NULL",
                config.mode(),failure,id,env);
            if (receipts.size()==1) result.put("order",orderSummary(receipts.get(0)));
        }
        if (customer.isEmpty() || (session.isEmpty() && invoice.isEmpty() && intent.isEmpty()))
            result.put("provider",Collections.singletonMap("unlinked",true));
        else {
            StripeOrderEvidence reference=new StripeOrderEvidence(SiteWorkspaceContext.current(),id,
                customer,session,invoice,intent,!config.isTest());
            result.put("provider",reader.order(accounts.monitorCredentials(row.get("profile_id").toString()),env,reference));
        }
        return result;
    }

    @Override
    public Map<String,Object> account(String profile, boolean preview) {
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
        out.put("snapshot", reader.read(accounts.monitorCredentials(id), env, preview));
        return out;
    }
}
