package com.shortdrama.service.impl;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.shortdrama.service.StripeAccountService.Credentials;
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
import javax.annotation.PreDestroy;
import org.springframework.stereotype.Component;

/** SDK reads only. No payment client, write transaction, global key, raw SDK object or error body in the cache. */
@Component
public class StripeMonitorReader {
    private final Cache<String,Map<String,Object>> snapshots = Caffeine.newBuilder()
        .maximumSize(32).expireAfterWrite(60, TimeUnit.SECONDS).build();
    private final ExecutorService workers = new ThreadPoolExecutor(4,4,0,TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(16), task -> {
            Thread thread = new Thread(task, "stripe-monitor-read");
            thread.setDaemon(true);
            return thread;
        });

    @PreDestroy public void shutdown() { workers.shutdownNow(); }

    Map<String,Object> read(Credentials credentials, String env) {
        if (credentials.secret == null || !credentials.secret.matches("[sr]k_" + env + "_[a-zA-Z0-9]{20,}"))
            return fields("error", "unconfigured");
        // A credential edit or environment switch must invalidate even an unexpired snapshot.
        String key = env + "/" + credentials.profile + "/" + credentials.account + "/" + fingerprint(credentials.secret);
        return snapshots.get(key, ignored -> snapshot(client(credentials.secret), credentials.account));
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

    private Map<String,Object> snapshot(StripeClient client, String accountId) {
        Instant now = Instant.now();
        long since = now.getEpochSecond() - 86400L;
        Map<String,Callable<Map<String,Object>>> calls = new LinkedHashMap<>();
        calls.put("access", () -> access(client.v1().accounts().retrieveCurrent(), accountId));
        calls.put("balance", () -> balance(client.v1().balance().retrieve()));
        calls.put("charges", () -> recent(client.v1().charges().list(ChargeListParams.builder().setLimit(100L)
            .setCreated(ChargeListParams.Created.builder().setGte(since).build()).build()),
            ch -> fields("status", ch.getStatus(), "captured", ch.getAmountCaptured(), "currency", ch.getCurrency(),
                "created", ch.getCreated(), "failure", ch.getFailureCode())));
        calls.put("refunds", () -> recent(client.v1().refunds().list(RefundListParams.builder().setLimit(100L)
            .setCreated(RefundListParams.Created.builder().setGte(since).build()).build()),
            r -> fields("status", r.getStatus(), "amount", r.getAmount(), "currency", r.getCurrency(), "created", r.getCreated())));
        calls.put("payouts", () -> page(client.v1().payouts().list(PayoutListParams.builder().setLimit(5L).build()),
            p -> fields("status", p.getStatus(), "arrival", p.getArrivalDate(), "amount", p.getAmount(),
                "currency", p.getCurrency(), "failure", p.getFailureCode())));
        calls.put("disputes", () -> page(client.v1().disputes().list(DisputeListParams.builder().setLimit(100L).build()),
            d -> fields("status", d.getStatus(), "due", d.getEvidenceDetails() == null ? null : d.getEvidenceDetails().getDueBy(),
                "amount", d.getAmount(), "currency", d.getCurrency(), "reason", d.getReason())));
        calls.put("events", () -> page(client.v1().events().list(EventListParams.builder().setLimit(100L)
            .setDeliverySuccess(false).setCreated(EventListParams.Created.builder().setGte(since).build()).build()),
            e -> fields("type", e.getType(), "created", e.getCreated(), "pending", e.getPendingWebhooks())));

        Map<String,Object> result = fields("generatedAt", now.toString());
        try {
            // Bound total time and concurrency across all tabs. A missing resource permission affects just that section.
            List<Future<Map<String,Object>>> futures = workers.invokeAll(calls.values(), 12, TimeUnit.SECONDS);
            int index = 0;
            for (String name : calls.keySet()) {
                try {
                    Map<String,Object> section = futures.get(index++).get();
                    if ("mismatch".equals(section.get("error"))) return fields("error","mismatch");
                    result.put(name, section);
                } catch (ExecutionException ex) {
                    result.put(name, fields("error", problem(ex.getCause())));
                } catch (CancellationException ex) {
                    result.put(name, fields("error", "timeout"));
                }
            }
        } catch (RejectedExecutionException ex) {
            return fields("error","busy");
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return fields("error","interrupted");
        }
        return result;
    }

    private static String problem(Throwable ex) {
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

    // Only the rolling payment totals need more than one page. Let the SDK own the cursor and
    // read one extra item to distinguish exactly 500 from a truncated window.
    private static <T extends HasId> Map<String,Object> recent(StripeCollection<T> source, Function<T,Map<String,Object>> select) {
        List<Map<String,Object>> rows = new ArrayList<>();
        for (T row : source.autoPagingIterable()) {
            if (rows.size() == 500) return fields("rows", rows, "more", true);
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

    private static Map<String,Object> fields(Object... pairs) {
        Map<String,Object> map = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) map.put((String) pairs[i], pairs[i+1]);
        return map;
    }
}
