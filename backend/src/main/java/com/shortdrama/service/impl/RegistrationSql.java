package com.shortdrama.service.impl;

import com.shortdrama.service.AccountIdentityService;

/** Reporting only. A guest identity exists before registration. Never date registration from a visit. */
final class RegistrationSql {
    private RegistrationSql() {}

    // Collapse retries and merged identities before joining to orders. Activity is already UTC DATETIME.
    private static final String CHECKOUT = "event_name='REGISTER' AND content_id='" +
        AccountIdentityService.GUEST_CHECKOUT_REGISTRATION + "'";
    static final String JOIN =
        " LEFT JOIN (SELECT subject AS guest_subject,MIN(created_at) AS guest_at FROM nova_account_activity" +
        " WHERE " + CHECKOUT + " GROUP BY subject) gr ON gr.guest_subject=u.subject";
    private static final String ACCOUNT_UTC =
        "TIMESTAMPADD(SECOND,UNIX_TIMESTAMP(u.created_at),'1970-01-01 00:00:00')";
    // The new event pins the real click at signup. Older builds sent the first browser
    // visit instead. Only look back on that same browser, never beyond signup. A
    // reserved event with no visit is an organic signup, even after a later login.
    static final String REGISTRATION_KEY = "first:reg2:";
    static String touchJoins(String user, String adUser) {
        String at = ACCOUNT_UTC.replace("u.",user+".");
        // A legacy guest checkout could already have claimed CompleteRegistration.
        // It is not a formal signup, so do not use the checkout event as one.
        String guestEvent="reg.content_id='"+AccountIdentityService.GUEST_CHECKOUT_REGISTRATION+"'";
        String historical =
            "(SELECT prev.id FROM nova_ad_visit prev WHERE prev.visitor_id=original.visitor_id"+
            " AND prev.created_at>original.created_at AND prev.created_at<"+at+
            " AND prev.created_at>="+at+"-INTERVAL 7 DAY ORDER BY prev.created_at DESC,prev.id DESC LIMIT 1)";
        return " LEFT JOIN nova_ad_first_conversion fc ON fc.subject="+user+".subject"+
            " AND fc.event_name='CompleteRegistration' AND fc.channel='live'"+
            " LEFT JOIN nova_ad_event reg ON reg.id=fc.event_id AND reg.subject=fc.subject"+
            " AND reg.event_name='CompleteRegistration' AND reg.mode='live'"+
            " LEFT JOIN nova_ad_visit original ON original.id=reg.visit_id"+
            " LEFT JOIN nova_ad_visit prior ON prior.id="+adUser+".last_visit AND (fc.subject IS NULL OR "+guestEvent+")"+
            " AND prior.created_at<"+at+" AND prior.created_at>="+at+"-INTERVAL 7 DAY"+
            " LEFT JOIN nova_ad_visit signup ON signup.id=CASE"+
            " WHEN "+guestEvent+" THEN prior.id"+
            " WHEN fc.subject IS NULL THEN COALESCE(prior.id,"+adUser+".first_visit)"+
            " WHEN reg.dedupe_key LIKE 'first:%' AND reg.dedupe_key NOT LIKE '"+REGISTRATION_KEY+"%' AND reg.visit_id="+adUser+".first_visit"+
            " AND reg.content_id IN ('email','google') THEN COALESCE("+historical+",reg.visit_id)"+
            " ELSE reg.visit_id END AND "+user+".account_kind IN ('EMAIL','GOOGLE')"+
            " AND signup.created_at<"+at+"+INTERVAL 1 SECOND AND signup.created_at>="+at+"-INTERVAL 7 DAY";
    }
    static final String FORMAL_FROM=" FROM nova_user u LEFT JOIN nova_ad_user au ON au.subject=u.subject"+
        " LEFT JOIN nova_manual_attribution ma ON ma.subject=u.subject"+touchJoins("u","au");
    static final String FORMAL_RANGE=" WHERE u.account_kind IN ('EMAIL','GOOGLE')"+
        " AND u.created_at>=FROM_UNIXTIME(?) AND u.created_at<FROM_UNIXTIME(?)";
    static final String FORMAL_LINKS=FORMAL_FROM+
        " JOIN nova_ad_link l ON l.id=COALESCE(ma.link_id,signup.link_id)"+FORMAL_RANGE;
    // Keep the earliest real registration after an email upgrade or a merge into an existing member.
    private static String registration(String guest) {
        return "CAST(CASE WHEN u.account_kind='GUEST' THEN " + guest +
            " ELSE COALESCE(LEAST(" + guest + "," + ACCOUNT_UTC + ")," + ACCOUNT_UTC + ") END AS DATETIME(3))";
    }
    static final String UTC = registration("gr.guest_at");
    // In the checkout transaction only consult this subject, avoiding locks on other guests' events.
    static final String CAPTURE_UTC = registration(
        "(SELECT MIN(created_at) FROM nova_account_activity WHERE subject=u.subject AND " + CHECKOUT + ")");
    static final String USERS = " FROM nova_user u" + JOIN;
    static final String USER_LIST = "SELECT u.subject,u.display_name,u.email,u.avatar,u.status,u.account_kind," +
        UTC + " AS registered_at,u.created_at" + USERS;
    static final String USER_SORT = " ORDER BY registered_at DESC,u.created_at DESC,u.subject LIMIT ? OFFSET ?";
}
