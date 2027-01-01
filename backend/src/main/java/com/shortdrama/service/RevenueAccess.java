package com.shortdrama.service;

/** Receipt visibility is independent of which operators or sites the account can access. */
public enum RevenueAccess {
    ADMIN, ACTIVE_ONLY;

    public static RevenueAccess forAdmin(boolean admin) {
        return admin ? ADMIN : ACTIVE_ONLY;
    }

    public boolean allowsRenewals() {
        return this == ADMIN;
    }

    public String activePurchase(String alias) {
        return allowsRenewals() ? SubmittedCardPayment.activePurchase(alias) : orderCondition(alias);
    }

    public String orderCondition(String alias) {
        return allowsRenewals() ? "1=1" : SubmittedCardPayment.activePurchase(alias)+" AND NOT "+repeatedPass(alias);
    }

    public static String renewalOrder(String alias) {
        return "("+SubmittedCardPayment.autoRenewal(alias)+" OR "+repeatedPass(alias)+")";
    }

    private static String repeatedPass(String alias) {
        return "("+alias+".mode NOT IN ('stripe','stripe_test') AND "+alias+".kind='TIME'"+
            " AND EXISTS (SELECT 1 FROM nova_payment_order prior WHERE prior.subject="+alias+".subject"+
            " AND prior.kind='TIME' AND prior.status='PAID' AND (prior.paid_at<"+alias+".paid_at"+
            " OR (prior.paid_at="+alias+".paid_at AND prior.id<"+alias+".id))))";
    }
}
