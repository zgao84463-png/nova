package com.shortdrama.config;

import com.shortdrama.service.StripeAccountService.Credentials;
import java.nio.file.*;
import java.util.Map;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/** Optional, server-only key for the original live account. Never changes billing properties. */
@Component
public class StripeMonitorKey {
    private final Environment env;

    public StripeMonitorKey(Environment env) { this.env = env; }

    public Credentials load(Credentials selected, String mode) {
        if (!"live".equals(mode) || !("base".equals(selected.profile) || "legacy-config".equals(selected.account)))
            return null;
        try {
            String override = env.getProperty("app.stripe.monitor-sealed-config", "").trim();
            String existing = env.getProperty("app.r2.sealed-config", "").trim();
            if (override.isEmpty() && existing.isEmpty()) return null;
            Path path = override.isEmpty() ? Paths.get(existing).resolveSibling("stripe-monitor.sealed.json") : Paths.get(override);
            if (override.isEmpty() && Files.notExists(path, LinkOption.NOFOLLOW_LINKS)) return null;
            if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path) > 16384)
                throw new IllegalArgumentException();
            Path privateKey = Paths.get(env.getRequiredProperty("app.r2.sealing-key"));
            Map<String,String> config = R2SecretEnvelope.openEnvelope(path, privateKey);
            String account = config.get("account"), secret = config.get("secret");
            if (!"stripe-monitor-live-v1".equals(config.get("purpose")) || account == null ||
                !account.matches("acct_[A-Za-z0-9]+") || secret == null || !secret.matches("rk_live_[A-Za-z0-9]{20,200}"))
                throw new IllegalArgumentException();
            return new Credentials(selected.profile, account, secret, "", "");
        } catch (Exception ex) {
            // Do not expose parser input, paths or decryption errors through logs or responses.
            throw new IllegalStateException("Stripe monitoring credential unavailable");
        }
    }
}
