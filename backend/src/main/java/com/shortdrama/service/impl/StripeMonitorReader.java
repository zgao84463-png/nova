package com.shortdrama.service.impl;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.shortdrama.config.StripeMonitorKey;
import com.shortdrama.service.StripeAccountService.Credentials;
import com.shortdrama.service.PaymentFailureCodes;
import com.shortdrama.service.StripeFailureReasons;
import com.stripe.StripeClient;
import com.stripe.exception.StripeException;
import com.stripe.model.*;
import com.stripe.param.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Function;
import java.util.function.BiFunction;
import javax.annotation.PreDestroy;
import org.springframework.stereotype.Component;

/** SDK reads only. No payment client, write transaction, global key, raw SDK object or error body in the cache. */
@Component
public class StripeMonitorReader {
    private final StripeMonitorKey monitorKey;
    private final Cache<String,Boolean> verifiedAccounts = Caffeine.newBuilder()
        .maximumSize(8).expireAfterWrite(10, TimeUnit.MINUTES).build();
    private final Cache<String,Load> snapshots = Caffeine.newBuilder()
        .maximumSize(32).expireAfterWrite(60, TimeUnit.SECONDS).build();
    private final Cache<String,Map<String,Object>> recent = Caffeine.newBuilder()
        .maximumSize(32).expireAfterWrite(5, TimeUnit.MINUTES).build();
    private final Cache<String,FutureTask<Map<String,Object>>> orderReports = Caffeine.newBuilder()
        .maximumSize(128).expireAfterWrite(60, TimeUnit.SECONDS).build();
    // Only IDs returned in a verified, short-lived snapshot may be opened. A client
    // can never choose an arbitrary Stripe path, charge or dispute to retrieve.
    private final Cache<String,String> references = Caffeine.newBuilder()
        .maximumSize(16000).expireAfterWrite(10, TimeUnit.MINUTES).build();
    // Coordinators may wait for SDK requests; never put both jobs on the same bounded pool.
    private final ExecutorService coordinators = new ThreadPoolExecutor(2,2,0,TimeUnit.SECONDS,
        new SynchronousQueue<>(), task -> {
            Thread thread = new Thread(task, "stripe-monitor-coordinator");
            thread.setDaemon(true);
            return thread;
        });
    private final ExecutorService workers = new ThreadPoolExecutor(6,6,0,TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(20), task -> {
            Thread thread = new Thread(task, "stripe-monitor-read");
            thread.setDaemon(true);
            return thread;
        });

    public StripeMonitorReader(StripeMonitorKey monitorKey) { this.monitorKey = monitorKey; }

    @PreDestroy public void shutdown() { coordinators.shutdownNow(); workers.shutdownNow(); }

    private static final class Load {
        final CompletableFuture<Map<String,Object>> preview = new CompletableFuture<>();
        final CompletableFuture<Map<String,Object>> complete = new CompletableFuture<>();

        void finish(Map<String,Object> result) {
            complete.complete(result);
            preview.complete(result);
        }
    }

    Map<String,Object> read(Credentials credentials, String env) {
        return read(credentials, env, false);
    }

    Map<String,Object> read(Credentials credentials, String env, boolean preview) {
        if (credentials.secret == null || !credentials.secret.matches("[sr]k_" + env + "_[a-zA-Z0-9]{20,}"))
            return fields("error", "unconfigured");
        Credentials dedicated;
        try {
            dedicated = monitorKey.load(credentials, env);
        } catch (IllegalStateException unavailable) {
            return fields("error", "monitor_credential");
        }
        // Both key rotations and account switches invalidate cached identity and financial data.
        String binding = scope(credentials, env, dedicated);
        try {
            Load load = snapshots.get(binding, ignored -> start(binding, credentials, dedicated));
            if (load.complete.isDone() || !preview)
                return delivered(binding, load, load.complete.get(18, TimeUnit.SECONDS));
            Map<String,Object> previous = recent.getIfPresent(binding);
            if (previous != null && (dedicated == null || verifiedAccounts.getIfPresent(binding) != null)) {
                Map<String,Object> cached = new LinkedHashMap<>(previous);
                cached.put("refreshing", true);
                return cached;
            }
            Map<String,Object> early = load.preview.get(18, TimeUnit.SECONDS);
            return delivered(binding, load, load.complete.getNow(early));
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return fields("error", "interrupted");
        } catch (TimeoutException ex) {
            return fields("error", "timeout");
        } catch (ExecutionException | RejectedExecutionException ex) {
            return fields("error", "busy");
        }
    }

    private static boolean retryable(Object code) {
        return "unavailable".equals(code) || "timeout".equals(code)
            || "interrupted".equals(code) || "busy".equals(code);
    }

    private Map<String,Object> delivered(String binding, Load load, Map<String,Object> result) {
        // A preview and the subsequent full request must share the same in-flight work.
        // Evict only after delivering the complete error, and never evict a newer load.
        if (Boolean.TRUE.equals(result.get("partial"))) return result;
        boolean retry = retryable(result.get("error"));
        for (Object section : result.values()) {
            if (!(section instanceof Map)) continue;
            Object error = ((Map<?,?>)section).get("error");
            if ("limited".equals(error)) return result; // respect provider backoff across the snapshot
            retry |= retryable(error);
        }
        if (retry) snapshots.asMap().remove(binding, load);
        return result;
    }

    private Load start(String binding, Credentials original, Credentials dedicated) {
        Load load = new Load();
        coordinators.execute(() -> {
            try {
                Map<String,Object> result = authorized(binding, original, dedicated, (client, verified) ->
                    snapshot(client, dedicated == null ? original.account : dedicated.account, verified, load, dedicated != null, binding));
                if (!result.containsKey("error") && result.values().stream().noneMatch(
                    v -> v instanceof Map && ((Map<?,?>)v).containsKey("error"))) recent.put(binding, result);
                else recent.invalidate(binding);
                load.finish(result);
            } catch (RuntimeException ex) {
                recent.invalidate(binding);
                load.finish(fields("error", "unavailable"));
            }
        });
        return load;
    }

    private static String scope(Credentials credentials, String env, Credentials dedicated) {
        String key = env + "/" + credentials.profile + "/" + credentials.account + "/" + fingerprint(credentials.secret);
        return dedicated == null ? key : key + "/" + dedicated.account + "/" + fingerprint(dedicated.secret);
    }

    Map<String,Object> order(Credentials original, String env, StripeOrderEvidence reference) {
        return readDetails(original, env, reference, null);
    }

    Map<String,Object> record(Credentials original, String env, String handle) {
        return readDetails(original, env, null, handle);
    }

    private String remember(String binding, String id) {
        if (id == null || !id.matches("(?:ch|du|dp)_[A-Za-z0-9]+")) return null;
        String handle = UUID.randomUUID().toString().replace("-", "");
        references.put(binding + "/" + handle, id);
        return handle;
    }

    private Map<String,Object> readDetails(Credentials original, String env, StripeOrderEvidence reference, String handle) {
        if (original.secret == null || !original.secret.matches("[sr]k_" + env + "_[a-zA-Z0-9]{20,}"))
            return fields("error", "unconfigured");
        Credentials dedicated;
        try {
            dedicated = monitorKey.load(original, env);
        } catch (IllegalStateException ex) {
            return fields("error", "monitor_credential");
        }
        String binding = scope(original, env, dedicated);
        String object = reference == null ? references.getIfPresent(binding + "/" + handle) : null;
        if (reference == null && object == null) return fields("error", "expired_record");
        String cacheKey = reference == null ? "record:" + object : "order:" + reference.scope();
        String key = binding + "/" + fingerprint(cacheKey);
        // Share the provider read even during an outage. Run outside Caffeine's atomic
        // mapping function so a slow network call never holds the cache's write lock.
        FutureTask<Map<String,Object>> task = orderReports.get(key, ignored -> new FutureTask<>(() ->
            authorized(binding, original, dedicated, (client, verified) -> {
                try {
                    if (dedicated == null && original.account != null && original.account.startsWith("acct_")
                        && !original.account.equals(client.v1().accounts().retrieveCurrent().getId()))
                        return fields("error", "mismatch");
                    return reference == null ? StripeOrderEvidence.record(client, object, "live".equals(env)) : reference.read(client);
                } catch (StripeException ex) {
                    return fields("error", problem(ex));
                } catch (IllegalArgumentException ex) {
                    return fields("error", "order_mismatch");
                } catch (RuntimeException ex) {
                    return fields("error", "unavailable");
                }
            })));
        task.run();
        try {
            Map<String,Object> result = task.get(18, TimeUnit.SECONDS);
            if (retryable(result.get("error")) || retryable(result.get("invoiceError"))
                || retryable(result.get("disputeError"))) orderReports.asMap().remove(key, task);
            return result;
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return fields("error", "interrupted");
        } catch (TimeoutException ex) {
            return fields("error", "timeout");
        } catch (ExecutionException | CancellationException ex) {
            orderReports.asMap().remove(key, task);
            return fields("error", "unavailable");
        }
    }

    private Map<String,Object> authorized(String binding, Credentials original, Credentials dedicated,
                                         BiFunction<StripeClient,Account,Map<String,Object>> request) {
        if (dedicated == null) return request.apply(client(original.secret), null);
        // The legacy profile stores a placeholder, not a Stripe account ID. Check /v1/account
        // with both clients before requesting any financial resources. Never merge two snapshots.
        StripeClient monitor = client(dedicated.secret);
        Account verified = null;
        if (verifiedAccounts.getIfPresent(binding) == null) {
            List<Callable<Account>> checks = Arrays.asList(
                () -> client(original.secret).v1().accounts().retrieveCurrent(),
                () -> monitor.v1().accounts().retrieveCurrent());
            try {
                List<Future<Account>> results = workers.invokeAll(checks, 5, TimeUnit.SECONDS);
                Account current = results.get(0).get();
                verified = results.get(1).get();
                if (!dedicated.account.equals(current.getId()) || !dedicated.account.equals(verified.getId()))
                    return fields("error", "mismatch");
                verifiedAccounts.put(binding, true);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                return fields("error", "interrupted");
            } catch (ExecutionException ex) {
                String error = problem(ex.getCause());
                // Keep a failed identity check closed. A transient endpoint failure
                // can be retried, while rejected credentials still require attention.
                return fields("error", "permission".equals(error) || "authentication".equals(error)
                    ? "monitor_identity" : error);
            } catch (CancellationException ex) {
                return fields("error", "timeout");
            } catch (RejectedExecutionException ex) {
                return fields("error", "busy");
            }
        }
        return request.apply(monitor, verified);
    }

    StripeClient client(String key) {
        return StripeClient.builder().setApiKey(key).setMaxNetworkRetries(0)
            .setConnectTimeout(2500).setReadTimeout(5000).build();
    }

    private static String fingerprint(String key) {
        try {
            return Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256")
                .digest(key.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private Map<String,Object> snapshot(StripeClient client, String accountId, Account verified, Load load, boolean dedicated, String binding) {
        Instant now = Instant.now();
        long since = now.getEpochSecond() - 86400L;
        Map<String,Callable<Map<String,Object>>> calls = new LinkedHashMap<>();
        calls.put("access", () -> access(verified == null ? client.v1().accounts().retrieveCurrent() : verified, accountId));
        calls.put("balance", () -> balance(client.v1().balance().retrieve()));
        // Inclusive, non-overlapping seconds. Each list retains Stripe's newest-first cursor order.
        // Four six-hour windows leave two of the existing six workers for the preview.
        for (int i = 0; i < 4; i++) {
            long end = now.getEpochSecond() - i * 21600L;
            long start = i == 3 ? since : end - 21599L;
            calls.put("charges" + i, () -> chargeWindow(client, start, end));
        }
        calls.put("refunds", () -> recent(client.v1().refunds().list(RefundListParams.builder().setLimit(100L)
            .setCreated(RefundListParams.Created.builder().setGte(since).setLte(now.getEpochSecond()).build()).build()), 500,
            r -> fields("status", r.getStatus(), "amount", r.getAmount(), "currency", r.getCurrency(), "created", r.getCreated())));
        calls.put("payouts", () -> page(client.v1().payouts().list(PayoutListParams.builder().setLimit(5L).build()),
            p -> fields("status", p.getStatus(), "arrival", p.getArrivalDate(), "amount", p.getAmount(),
                "currency", p.getCurrency(), "failure", p.getFailureCode())));
        calls.put("disputes", () -> page(client.v1().disputes().list(DisputeListParams.builder().setLimit(100L).build()),
            d -> {
                Map<String,Object> row = StripeOrderEvidence.dispute(d);
                row.put("detailRef", remember(binding, d.getId()));
                return row;
            }));
        calls.put("events", () -> page(client.v1().events().list(EventListParams.builder().setLimit(100L)
            .setDeliverySuccess(false).setCreated(EventListParams.Created.builder().setGte(since).build()).build()),
            e -> fields("type", e.getType(), "created", e.getCreated(), "pending", e.getPendingWebhooks())));

        Map<String,Object> result = fields("generatedAt", now.toString());
        if (dedicated) result.put("dedicated", true);
        List<Future<Map<String,Object>>> futures = new ArrayList<>();
        List<Map<String,Object>> chargeParts = new ArrayList<>();
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(12);
        try {
            for (Callable<Map<String,Object>> call : calls.values()) futures.add(workers.submit(call));
            int index = 0;
            for (String name : calls.keySet()) {
                Map<String,Object> section;
                try {
                    section = futures.get(index++).get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
                } catch (ExecutionException ex) {
                    section = fields("error", problem(ex.getCause()));
                } catch (TimeoutException | CancellationException ex) {
                    section = fields("error", "timeout");
                }
                if ("mismatch".equals(section.get("error"))) return fields("error","mismatch");
                if (name.startsWith("charges")) chargeParts.add(section);
                else result.put(name, section);
                if ("balance".equals(name)) {
                    Map<String,Object> early = new LinkedHashMap<>(result);
                    early.put("partial", true);
                    load.preview.complete(early);
                }
            }
            result.put("charges", combineCharges(chargeParts, binding));
        } catch (RejectedExecutionException ex) {
            return fields("error","busy");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return fields("error","interrupted");
        } finally {
            for (Future<?> job : futures) if (!job.isDone()) job.cancel(true);
        }
        return result;
    }

    static String problem(Throwable ex) {
        if (ex instanceof StripeException) {
            Integer status = ((StripeException) ex).getStatusCode();
            if (Integer.valueOf(403).equals(status)) return "permission";
            if (Integer.valueOf(401).equals(status)) return "authentication";
            if (Integer.valueOf(429).equals(status)) return "limited";
        }
        return "unavailable";
    }

    private static Map<String,Object> access(Account a, String expected) {
        if (expected != null && expected.startsWith("acct_") && !expected.equals(a.getId()))
            return fields("error", "mismatch");
        Account.Requirements requirements = a.getRequirements();
        return fields("chargesEnabled", a.getChargesEnabled(), "payoutsEnabled", a.getPayoutsEnabled(),
            "due", requirements == null || requirements.getCurrentlyDue() == null ? null : requirements.getCurrentlyDue().size(),
            "overdue", requirements == null || requirements.getPastDue() == null ? null : requirements.getPastDue().size(),
            "deadline", requirements == null ? null : requirements.getCurrentDeadline());
    }

    private static Map<String,Object> balance(Balance balance) {
        List<Map<String,Object>> available = new ArrayList<>(), pending = new ArrayList<>();
        for (Balance.Available b : balance.getAvailable())
            available.add(fields("currency", b.getCurrency(), "amount", b.getAmount()));
        for (Balance.Pending b : balance.getPending())
            pending.add(fields("currency", b.getCurrency(), "amount", b.getAmount()));
        return fields("available", available, "pending", pending);
    }

    private static Map<String,Object> chargeWindow(StripeClient client, long since, long until) throws StripeException {
        List<Attempt> items = new ArrayList<>();
        StripeCollection<Charge> charges = client.v1().charges().list(ChargeListParams.builder().setLimit(100L)
            .setCreated(ChargeListParams.Created.builder().setGte(since).setLte(until).build()).build());
        for (Charge charge : charges.autoPagingIterable()) {
            if (Thread.currentThread().isInterrupted()) throw new CancellationException();
            items.add(new Attempt(charge));
            if (items.size() > 1000) break;
        }
        return fields("items", items);
    }

    @SuppressWarnings("unchecked")
    private Map<String,Object> combineCharges(List<Map<String,Object>> parts, String binding) {
        AttemptSummary attempts = new AttemptSummary();
        List<Map<String,Object>> rows = new ArrayList<>();
        boolean more = false;
        // Never present an incomplete series as a successful 24-hour total.
        for (Map<String,Object> window : parts) {
            if (window.containsKey("error")) return window;
            for (Attempt attempt : (List<Attempt>) window.get("items")) {
                if (rows.size() == 1000) { more = true; break; }
                Map<String,Object> row = attempts.observe(attempt);
                row.put("detailRef", remember(binding, attempt.chargeId));
                row.put("amount", attempt.amount);
                row.put("type", attempt.type);
                rows.add(row);
            }
        }
        Map<String,Object> totals = attempts.totals();
        return fields("rows", rows, "more", more, "attempts", totals, "reasons", attempts.reasons);
    }

    private static final class Attempt {
        final String id, chargeId, status, currency, failure, type;
        final Long captured, amount;
        final long created;

        Attempt(Charge charge) {
            id = charge.getPaymentIntent();
            chargeId = charge.getId();
            amount = charge.getAmount();
            status = charge.getStatus();
            currency = charge.getCurrency();
            captured = charge.getAmountCaptured();
            created = Objects.requireNonNull(charge.getCreated());
            Charge.Outcome outcome = charge.getOutcome();
            type = outcome==null ? null : StripeFailureReasons.token(outcome.getType());
            String code = StripeFailureReasons.token(outcome == null ? null : outcome.getReason());
            if (code.isEmpty()) code = StripeFailureReasons.token(charge.getFailureCode());
            failure = "failed".equals(status) ? (code.isEmpty() ? "unknown" : code) : null;
        }
    }

    // Attempt grouping only uses PaymentIntent IDs in memory, not in the response.
    static final class AttemptSummary {
        private final Map<String,List<Map<String,Object>>> failures = new HashMap<>();
        private final Map<String,Long> lastSuccess = new HashMap<>();
        private final Map<String,String> reasons = new LinkedHashMap<>();
        private int linkedFailures, unlinkedFailures;

        Map<String,Object> observe(Charge charge) {
            return observe(new Attempt(charge));
        }

        private Map<String,Object> observe(Attempt attempt) {
            String id = attempt.id;
            boolean linked = id != null && id.matches("pi_[a-zA-Z0-9]+");
            long created = attempt.created;
            String failure = attempt.failure;
            Map<String,Object> row = fields("status", attempt.status, "captured", attempt.captured,
                "currency", attempt.currency, "created", created, "failure", failure);
            if ("failed".equals(attempt.status)) {
                if (linked) {
                    linkedFailures++;
                    failures.computeIfAbsent(id, ignored -> new ArrayList<>()).add(row);
                } else {
                    unlinkedFailures++;
                    row.put("failureIndex", 0);
                }
                reasons.putIfAbsent(failure, Objects.toString(PaymentFailureCodes.name(failure), PaymentFailureCodes.UNKNOWN));
            } else if (linked && "succeeded".equals(attempt.status)) {
                lastSuccess.merge(id, created, Math::max);
            }
            return row;
        }

        Map<String,Object> totals() {
            int recovered = 0;
            for (Map.Entry<String,List<Map<String,Object>>> entry : failures.entrySet()) {
                Long success = lastSuccess.get(entry.getKey());
                List<Map<String,Object>> group = entry.getValue();
                // Keep the processor's newest-first order when times tie. Only expose
                // the position in this window, never the grouping key or customer.
                group.sort(Comparator.comparingLong(row -> -(Long)row.get("created")));
                for (int i = 0; i < group.size(); i++) {
                    Map<String,Object> row = group.get(i);
                    int index = group.size() - i;
                    row.put("failureIndex", index);
                    row.put("failureCount", group.size());
                    if (success != null && success >= (Long)row.get("created")) {
                        row.put("recoveredAt", success);
                        if (index == 1) recovered++;
                    }
                }
            }
            return fields("failedIntents", failures.size(), "repeatFailures", linkedFailures - failures.size(),
                "unlinkedFailures", unlinkedFailures, "recovered", recovered);
        }
    }

    // Let the SDK own the cursor and read one extra item to distinguish an exact from a truncated window.
    private static <T extends HasId> Map<String,Object> recent(StripeCollection<T> source, int limit, Function<T,Map<String,Object>> select) {
        List<Map<String,Object>> rows = new ArrayList<>();
        for (T row : source.autoPagingIterable()) {
            if (rows.size() == limit) return fields("rows", rows, "more", true);
            if (Thread.currentThread().isInterrupted()) throw new CancellationException();
            rows.add(select.apply(row));
        }
        return fields("rows", rows, "more", false);
    }

    private static <T extends HasId> Map<String,Object> page(StripeCollection<T> source, Function<T,Map<String,Object>> select) {
        List<Map<String,Object>> rows = new ArrayList<>();
        for (T row : source.getData()) rows.add(select.apply(row));
        return fields("rows", rows, "more", source.getHasMore());
    }

    static Map<String,Object> fields(Object... pairs) {
        Map<String,Object> map = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) map.put((String) pairs[i], pairs[i+1]);
        return map;
    }
}
