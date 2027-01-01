package com.shortdrama.service;

/** Reporting-only evidence for the Stripe card checkout, including card-based wallets. */
public final class SubmittedCardPayment {
    private SubmittedCardPayment() {}

    /** Historical subscription updates may be stored as INITIAL. Check the invoice as well. */
    private static String cycleInvoice(String alias, String prefix) {
        return "EXISTS (SELECT 1 FROM "+prefix+"nova_stripe_invoice cycle WHERE cycle.order_id="+alias+
            ".id AND cycle.billing_reason IN ('subscription_cycle','subscription_update'))";
    }
    public static String activePurchase(String alias) {
        return activePurchase(alias, "");
    }
    public static String activePurchase(String alias, String tablePrefix) {
        return alias+".charge_type='INITIAL' AND NOT "+cycleInvoice(alias,tablePrefix);
    }
    public static String autoRenewal(String alias) {
        return "("+alias+".charge_type='RENEWAL' OR "+cycleInvoice(alias,"")+")";
    }
    public static String nonRenewalFailure(String alias) {
        return alias+".stage<>'RENEWAL'"+
            " AND NOT EXISTS (SELECT 1 FROM nova_payment_failure renewal"+
            " WHERE renewal.order_id="+alias+".order_id AND renewal.environment="+alias+".environment AND renewal.stage='RENEWAL'"+
            " AND (("+alias+".invoice_id<>'' AND renewal.invoice_id="+alias+".invoice_id)"+
            " OR ("+alias+".payment_intent_id<>'' AND renewal.payment_intent_id="+alias+".payment_intent_id)))"+
            " AND NOT EXISTS (SELECT 1 FROM nova_stripe_invoice cycle"+
            " WHERE cycle.id=CAST("+alias+".invoice_id AS BINARY) AND cycle.billing_reason IN ('subscription_cycle','subscription_update'))";
    }

    public static final String SETTLED="o.status='PAID' AND o.price_minor>0 AND o.paid_at<=UTC_TIMESTAMP(3)";

    /** Only a confirmation against an existing checkout counts as a submitted card payment. */
    public static final String BROWSER_CONFIRMATION =
            "f.source='BROWSER' AND f.stage='CONFIRM' AND f.event_type='client.reported'" +
            " AND f.code IN ('paymentFailed','card_declined','insufficient_funds','fraudulent','generic_decline'," +
            "'do_not_honor','transaction_not_allowed','authentication_required','payment_intent_authentication_failure')" +
            " AND EXISTS (SELECT 1 FROM nova_stripe_checkout checkout WHERE checkout.order_id=o.id" +
            " AND checkout.environment=f.environment)";

    /** The payment success tile on the Orders page requires evidence of submission. */
    public static final String CONDITION = activeOrders(false, false);

    /** Other checkout reports also include verified session expiry, once per order. */
    public static final String CHECKOUT_ORDER = activeOrders(true, false);

    public static String submittedOrder(boolean activeOnly) {
        return activeOnly ? activeOrders(false, true) : CONDITION;
    }

    public static String checkoutOrder(boolean activeOnly) {
        return activeOnly ? activeOrders(true, true) : CHECKOUT_ORDER;
    }

    public static String statisticalOrder(boolean activeOnly) {
        return activeOnly ? "(o.status='PAID' OR (" + checkoutOrder(true) + "))" : STATISTICAL_ORDER;
    }

    private static String activeOrders(boolean includeExpired, boolean activeOnly) {
        // Local EXPIRED status alone can be an unsubmitted order timeout.
        // Match the provider's session event in the same environment, even
        // when the order was cancelled or had other attempts before expiry.
        String expiry = includeExpired
            ? " OR (f.source='STRIPE' AND (f.stage='SESSION_EXPIRED' OR f.event_type='checkout.session.expired' OR f.code='checkout_expired'))"
            : "";
        return "o.mode IN ('stripe','stripe_test') AND "+activePurchase("o")+" AND o.price_minor>0" +
            " AND (o.status='PAID' OR EXISTS (" +
            "SELECT 1 FROM nova_payment_failure f WHERE f.order_id=o.id" +
            " AND f.environment=CASE WHEN o.mode='stripe_test' THEN 'test' ELSE 'live' END" +
            (activeOnly ? " AND "+nonRenewalFailure("f") : "") +
            " AND ((f.source='STRIPE' AND f.stage='INITIAL' AND (" +
            " (f.event_type IN ('payment_intent.payment_failed','charge.failed','checkout.session.async_payment_failed')" +
            " AND f.payment_intent_id REGEXP '^pi_[A-Za-z0-9]+$') OR" +
            " (f.event_type='invoice.payment_failed' AND (f.error_type='card_error' OR f.decline_code<>'')) OR" +
            " (f.event_type='invoice.payment_action_required' AND f.payment_intent_id REGEXP '^pi_[A-Za-z0-9]+$')))" +
            " OR (" + BROWSER_CONFIRMATION + ")" + expiry + ")))";
    }

    /** The order funnel also retains paid orders from other payment methods. */
    public static final String STATISTICAL_ORDER = "(o.status='PAID' OR (" + CHECKOUT_ORDER + "))";

    /** The original checkout order supplies scope for failures before a renewal order exists. */
    public static final String RENEWAL_FACTS =
            "SELECT COALESCE(i.id,CONCAT('order:',paid.id)) AS attempt_id,paid.id AS paid_order_id," +
            " NULL AS original_order_id,paid.created_at AS attempted_at" +
            " FROM nova_payment_order paid LEFT JOIN nova_stripe_invoice i ON i.order_id=paid.id" +
            " WHERE "+autoRenewal("paid")+" AND paid.mode IN ('stripe','stripe_test')" +
            " AND paid.price_minor>0 AND paid.status='PAID' AND paid.currency=?" +
            " UNION ALL SELECT f.invoice_id,NULL,f.order_id,f.happened_at FROM nova_payment_failure f" +
            " JOIN nova_payment_order original ON original.id=f.order_id" +
            " WHERE original.mode IN ('stripe','stripe_test') AND f.source='STRIPE' AND f.stage='RENEWAL'" +
            " AND f.environment=CASE WHEN original.mode='stripe_test' THEN 'test' ELSE 'live' END" +
            " AND f.invoice_id REGEXP '^in_[A-Za-z0-9]+$' AND f.subscription_id<>'' AND f.currency=?" +
            " AND COALESCE(f.amount_minor,original.renewal_price_minor,original.price_minor)>0" +
            " AND ((f.event_type='invoice.payment_failed' AND (f.error_type='card_error' OR f.decline_code<>'' OR f.code='card_declined'))" +
            " OR (f.event_type='invoice.payment_action_required' AND f.payment_intent_id REGEXP '^pi_[A-Za-z0-9]+$'))";
}
