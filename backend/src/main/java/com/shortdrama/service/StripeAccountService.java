package com.shortdrama.service;

import java.util.*;

/** Credentials never leave the server; order bindings survive active-account changes. */
public interface StripeAccountService {
    interface Scope extends AutoCloseable { @Override void close(); }
    final class Credentials {
        public final String profile,account,secret,publishable,webhook;
        public Credentials(String profile,String account,String secret,String publishable,String webhook){this.profile=profile;this.account=account;this.secret=secret;this.publishable=publishable;this.webhook=webhook;}
    }
    Credentials current();
    /** Read a profile without switching the active account or creating an order binding. */
    Credentials monitorCredentials(String profileId);
    Scope disputeAccount(String profileId);
    Scope order(String orderId,boolean create);
    Scope invoice(String invoiceId);
    Scope subscription(String subscriptionId);
    Scope webhook(byte[] payload,String signature);
    List<String> customer(String subject,String environment);
    void customer(String subject,String environment,String customerId);
    List<Map<String,Object>> list();
    String save(String id,String name,String secret,String publishable,String webhook);
    void activate(String id);
}
