package com.shortdrama.service;

import com.shortdrama.utils.AdminTime;
import java.time.*;
import java.util.*;
import static com.shortdrama.service.RenewalRecoveryAmounts.*;

/**
 * Renewal decline recovery policy (V1.0 2026-11-11 retry document).
 * Full original price only: D0 is Stripe's own renewal attempt, then D+1, D+3, D+7, D+14, D+21,
 * plus the 1st, 5th and 15th of each month (business calendar UTC-7) inside the same 21-day window.
 * At most one attempt per subscription in any 24 hours; hard, cancelled and authentication declines never retry.
 */
public final class RenewalRetryPolicy {
    private RenewalRetryPolicy(){}
    public static final String SCHEDULE_VERSION="d21p1";
    public static final long TECHNICAL_RETRY_SECONDS=60;
    public static final int[] RETRY_DAYS={1,3,7,14,21};
    public static final int[] PAYDAYS={1,5,15};
    public static final int WINDOW_DAYS=21;
    /** Late worker runs may still use the D+21 slot for this long; never into the next billing period. */
    public static final long WINDOW_GRACE_HOURS=12;
    public static final long MIN_SPACING_HOURS=24;
    public static final int SAME_DECLINE_LIMIT=3;
    public static final int TEMPORARY_RETRY_LIMIT=2;
    public static final int CARD_DATA_RETRY_LIMIT=1;
    public static final ZoneOffset BUSINESS_OFFSET=AdminTime.OFFSET;

    public enum Category { HARD, CANCELED, AUTHENTICATION, INSUFFICIENT, TEMPORARY, CARD_DATA, GENERIC, PROCESSING, RESET, MISSING }

    // Raw issuer response codes (charge.outcome.network_decline_code) and Mastercard MAC (network_advice_code).
    private static final Set<String> RAW_HARD=set("04","07","12","14","15","41","43","46","57","54");
    private static final Set<String> RAW_CANCELED=set("R0","R1","R3");
    private static final Set<String> RAW_AUTH=set("1A","70");
    private static final Set<String> RAW_TEMPORARY=set("91","96","5C");
    private static final Set<String> RAW_CARD_DATA=set("N7","82","6P","55");
    private static final Set<String> RAW_INSUFFICIENT=set("51","61","65");
    private static final Set<String> MAC_HARD=set("01","03");
    private static final Set<String> MAC_CANCELED=set("21");
    // Stripe normalized decline_code / error code / advice_code.
    static final Set<String> STRIPE_CANCELED=set("revocation_of_authorization","revocation_of_all_authorizations","stop_payment_order");
    static final Set<String> STRIPE_AUTH=set("authentication_required","authentication_not_handled","payment_intent_authentication_failure",
        "invoice_payment_intent_requires_action","authentication_or_other_action_required","offline_pin_required","online_or_offline_pin_required");
    static final Set<String> STRIPE_HARD=set("pickup_card","lost_card","stolen_card","expired_card","incorrect_number","invalid_number","invalid_account",
        "card_not_supported","transaction_not_allowed","service_not_allowed","not_permitted","currency_not_supported","new_account_information_available",
        "do_not_try_again","merchant_blacklist");
    static final Set<String> STRIPE_TEMPORARY=set("issuer_not_available","processing_error","try_again_later","reenter_transaction");
    static final Set<String> STRIPE_CARD_DATA=set("incorrect_cvc","invalid_cvc","incorrect_zip","incorrect_address","incorrect_pin","invalid_pin","pin_try_exceeded","invalid_expiry_month","invalid_expiry_year");
    static final Set<String> STRIPE_INSUFFICIENT=set("insufficient_funds","card_velocity_exceeded","withdrawal_count_limit_exceeded","withdrawal_count_limit","transaction_limit_exceeded");
    /** Schedule outcomes that also block administrator re-queueing. */
    public static final Set<String> FINAL_REASONS=set("retry_window_exhausted","same_decline_repeated","temporary_retry_limit","card_data_retry_limit",
        "customer_dispute","billing_period_ended","subscription_not_collectible","newer_billing_period_exists","invoice_not_open","payment_details_reset","missing_payment_intent");
    private static Set<String> set(String... v){return Collections.unmodifiableSet(new HashSet<>(Arrays.asList(v)));}

    public static final class Decision {
        public final Category category;public final String code;public final String networkAdvice;
        Decision(Category category,String code,String networkAdvice){this.category=category;this.code=code;this.networkAdvice=networkAdvice;}
        public boolean retryable(){return category==Category.INSUFFICIENT||category==Category.TEMPORARY||category==Category.CARD_DATA||category==Category.GENERIC;}
        /** Issuer-specified minimum wait (Mastercard MAC 24-30), in hours; 0 when absent. */
        public long issuerWaitHours(){return macWaitHours(networkAdvice);}
        @Override public String toString(){return category+":"+code;}
    }
    public static Decision of(Category category,String code){return new Decision(category,code,"");}

    private static String raw(Object v){String t=StripeFailureReasons.token(v);return t.toUpperCase(Locale.ROOT);}
    /** Classify one decline. Any stop signal on any field wins; otherwise the most specific code decides. */
    public static Decision classify(String declineCode,String errorCode,String networkDecline,String networkAdvice,String adviceCode){
        String decline=StripeFailureReasons.token(declineCode),code=StripeFailureReasons.token(errorCode),advice=StripeFailureReasons.token(adviceCode);
        String net=raw(networkDecline),mac=raw(networkAdvice);
        String primary=!decline.isEmpty()?decline:(!code.isEmpty()?code:(net.isEmpty()?"unknown_decline":"network_"+net));
        List<String> tokens=Arrays.asList(decline,code,advice);
        for(String t:tokens)if(STRIPE_CANCELED.contains(t))return new Decision(Category.CANCELED,t,mac);
        if(RAW_CANCELED.contains(net))return new Decision(Category.CANCELED,"network_"+net,mac);
        if(MAC_CANCELED.contains(mac))return new Decision(Category.CANCELED,"advice_"+mac,mac);
        for(String t:tokens)if(STRIPE_AUTH.contains(t))return new Decision(Category.AUTHENTICATION,t,mac);
        if(RAW_AUTH.contains(net))return new Decision(Category.AUTHENTICATION,"network_"+net,mac);
        for(String t:tokens)if(STRIPE_HARD.contains(t))return new Decision(Category.HARD,t,mac);
        if(RAW_HARD.contains(net))return new Decision(Category.HARD,"network_"+net,mac);
        if(MAC_HARD.contains(mac))return new Decision(Category.HARD,"advice_"+mac,mac);
        if(RAW_TEMPORARY.contains(net)||STRIPE_TEMPORARY.contains(decline)||decline.isEmpty()&&STRIPE_TEMPORARY.contains(code))return new Decision(Category.TEMPORARY,primary,mac);
        if(RAW_CARD_DATA.contains(net)||STRIPE_CARD_DATA.contains(decline)||decline.isEmpty()&&STRIPE_CARD_DATA.contains(code))return new Decision(Category.CARD_DATA,primary,mac);
        if(RAW_INSUFFICIENT.contains(net)||macWaitHours(mac)>0||STRIPE_INSUFFICIENT.contains(decline)||decline.isEmpty()&&STRIPE_INSUFFICIENT.contains(code))return new Decision(Category.INSUFFICIENT,primary,mac);
        if("processing".equals(primary))return new Decision(Category.PROCESSING,primary,mac);
        if("payment_details_reset".equals(primary))return new Decision(Category.RESET,primary,mac);
        if("missing_payment_intent".equals(primary))return new Decision(Category.MISSING,primary,mac);
        return new Decision(Category.GENERIC,primary,mac);
    }
    public static Decision classify(String reason){return classify(reason,"","","","");}
    /** Reads Stripe's PaymentIntent error and the charge outcome (raw issuer code and Mastercard advice code). */
    public static Decision evaluate(Map<String,Object> intent,Map<String,Object> charge){
        Map<String,Object> error=map(intent.get("last_payment_error")),outcome=map(charge.get("outcome"));
        String advice=StripeFailureReasons.token(error.get("advice_code"));if(advice.isEmpty())advice=StripeFailureReasons.token(outcome.get("advice_code"));
        String decline=StripeFailureReasons.token(error.get("decline_code"));
        if(decline.isEmpty()&&STRIPE_CANCELED.contains(StripeFailureReasons.token(outcome.get("reason"))))decline=StripeFailureReasons.token(outcome.get("reason"));
        return classify(decline,StripeFailureReasons.token(error.get("code")),StripeFailureReasons.token(outcome.get("network_decline_code")),StripeFailureReasons.token(outcome.get("network_advice_code")),advice);
    }
    /** Codes that never enter the schedule automatically (checked again against live Stripe data before any charge). */
    public static List<String> stopTokens(){
        TreeSet<String> all=new TreeSet<>();all.addAll(STRIPE_CANCELED);all.addAll(STRIPE_AUTH);all.addAll(STRIPE_HARD);return new ArrayList<>(all);
    }
    public static boolean retryable(String reason){return classify(reason).retryable();}
    public static boolean hardStop(String reason){Category c=classify(reason).category;return c==Category.HARD||c==Category.CANCELED||c==Category.AUTHENTICATION;}
    /** Kept for the standalone-payment resume path: any decline that the schedule may retry. */
    public static boolean directRetryable(String reason){return !StripeFailureReasons.token(reason).isEmpty()&&retryable(reason);}
    /** Non-empty when the intent/charge carries a stop signal (hard, cancelled, authentication). */
    public static String blockReason(Map<String,Object> intent,Map<String,Object> charge){
        Decision d=evaluate(intent,charge);
        return d.category==Category.HARD||d.category==Category.CANCELED||d.category==Category.AUTHENTICATION?d.code:"";
    }
    public static String decline(Map<String,Object> intent){
        Map<String,Object> error=map(intent.get("last_payment_error"));
        String decline=StripeFailureReasons.token(error.get("decline_code"));
        return decline.isEmpty()?StripeFailureReasons.token(error.get("code")):decline;
    }
    public static long macWaitHours(String mac){
        switch(raw(mac)){case "24":return 1;case "25":return 24;case "26":return 48;case "27":return 96;case "28":return 144;case "29":return 192;case "30":return 240;default:return 0;}
    }
    /** Stop reason after counting one more declined retry, or empty to keep the schedule. */
    public static String retryLimitReason(Decision d,int sameDeclineCount,int categoryCount){
        if(!d.retryable())return d.code;
        if(sameDeclineCount>=SAME_DECLINE_LIMIT)return "same_decline_repeated";
        if(d.category==Category.TEMPORARY&&categoryCount>=TEMPORARY_RETRY_LIMIT)return "temporary_retry_limit";
        if(d.category==Category.CARD_DATA&&categoryCount>=CARD_DATA_RETRY_LIMIT)return "card_data_retry_limit";
        return "";
    }

    public static boolean scheduledDay(int day){for(int d:RETRY_DAYS)if(d==day)return true;return false;}
    public static boolean payday(LocalDateTime utc){int dom=utc.atOffset(ZoneOffset.UTC).withOffsetSameInstant(BUSINESS_OFFSET).getDayOfMonth();for(int d:PAYDAYS)if(d==dom)return true;return false;}
    public static boolean eligibleDay(LocalDateTime anchor,int day){return day>=1&&day<=WINDOW_DAYS&&(scheduledDay(day)||payday(anchor.plusDays(day)));}
    public static LocalDateTime windowEnd(LocalDateTime anchor){return anchor.plusDays(WINDOW_DAYS).plusHours(WINDOW_GRACE_HOURS);}
    public static int dayIndex(LocalDateTime anchor,LocalDateTime at){long d=Duration.between(anchor,at).toDays();return (int)Math.max(0,Math.min(Integer.MAX_VALUE,d));}

    public static final class Slot {
        public final int day;public final LocalDateTime at;public final boolean payday;public final boolean manual;
        Slot(int day,LocalDateTime at,boolean payday,boolean manual){this.day=day;this.at=at;this.payday=payday;this.manual=manual;}
        public String reason(){return manual?"manual_retry":(payday&&!scheduledDay(day)?"payday_retry":"scheduled_retry");}
        @Override public String toString(){return "D+"+day+"@"+at+(payday?" payday":"")+(manual?" manual":"");}
    }
    /**
     * Next attempt strictly after the last used day. A slot is the anchor time-of-day on an eligible day;
     * it is pushed (never pulled) to respect 24 hours since the last attempt and any issuer wait.
     * Returns null when the 21-day window or the billing period is exhausted.
     */
    public static Slot next(LocalDateTime anchor,int lastDay,LocalDateTime lastAttempt,LocalDateTime notBefore,LocalDateTime periodEnd){
        LocalDateTime spacing=lastAttempt==null?anchor:lastAttempt.plusHours(MIN_SPACING_HOURS);
        LocalDateTime earliest=notBefore!=null&&notBefore.isAfter(spacing)?notBefore:spacing;
        for(int day=Math.max(1,lastDay+1);day<=WINDOW_DAYS;day++){
            if(!eligibleDay(anchor,day))continue;
            LocalDateTime slot=anchor.plusDays(day);
            if(notBefore!=null&&slot.isBefore(notBefore)&&day<WINDOW_DAYS)continue;
            LocalDateTime at=slot.isBefore(earliest)?earliest:slot;
            return within(anchor,at,periodEnd)?new Slot(day,at,payday(slot),false):null;
        }
        return null;
    }
    /** Administrator request: as soon as spacing allows, inside the same window, sooner than the schedule only. */
    public static Slot manual(LocalDateTime anchor,LocalDateTime requested,LocalDateTime lastAttempt,LocalDateTime notBefore,LocalDateTime periodEnd,Slot scheduled){
        LocalDateTime at=requested;
        if(lastAttempt!=null&&at.isBefore(lastAttempt.plusHours(MIN_SPACING_HOURS)))at=lastAttempt.plusHours(MIN_SPACING_HOURS);
        if(notBefore!=null&&at.isBefore(notBefore))at=notBefore;
        if(!within(anchor,at,periodEnd)||Duration.between(anchor,at).toHours()<MIN_SPACING_HOURS)return scheduled;
        if(scheduled!=null&&!scheduled.at.isAfter(at))return scheduled;
        return new Slot(dayIndex(anchor,at),at,false,true);
    }
    private static boolean within(LocalDateTime anchor,LocalDateTime at,LocalDateTime periodEnd){
        return !at.isAfter(windowEnd(anchor))&&(periodEnd==null||at.isBefore(periodEnd));
    }
}
