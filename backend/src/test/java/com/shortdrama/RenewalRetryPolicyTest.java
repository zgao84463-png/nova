package com.shortdrama;

import com.shortdrama.service.RenewalRetryPolicy;
import com.shortdrama.service.RenewalRetryPolicy.Category;
import com.shortdrama.service.RenewalRetryPolicy.Slot;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static com.shortdrama.StripeBillingIntegrationTest.m;
import static org.junit.jupiter.api.Assertions.*;

class RenewalRetryPolicyTest {
    static LocalDateTime utc(String v){return LocalDateTime.parse(v);}
    /** Walk the schedule as if every attempt ran exactly on time and declined. */
    static List<Integer> days(LocalDateTime anchor,LocalDateTime periodEnd){
        List<Integer> days=new ArrayList<>();int last=0;LocalDateTime lastAt=anchor;
        for(Slot s=RenewalRetryPolicy.next(anchor,last,lastAt,null,periodEnd);s!=null;s=RenewalRetryPolicy.next(anchor,last,lastAt,null,periodEnd)){
            assertFalse(s.at.isBefore(lastAt.plusHours(24)),"spacing "+s);days.add(s.day);last=s.day;lastAt=s.at;
        }
        return days;
    }
    @Test void documentScheduleWithPaydayAndNoPaydayOutsideWindow(){
        // 2027-03-10 08:00Z = 01:00 UTC-7. 03-15 is D+5 (payday); 04-01 is D+22 and stays outside the 21-day window.
        LocalDateTime anchor=utc("2027-03-10T08:00");
        assertEquals(Arrays.asList(1,3,5,7,14,21),days(anchor,null));
        assertEquals("payday_retry",RenewalRetryPolicy.next(anchor,3,anchor.plusDays(3),null,null).reason());
        assertEquals("scheduled_retry",RenewalRetryPolicy.next(anchor,0,anchor,null,null).reason());
        assertNull(RenewalRetryPolicy.next(anchor,21,anchor.plusDays(21),null,null));
    }
    @Test void paydayOnAScheduledDayIsOneAttempt(){
        // 2027-03-31 08:00Z: D+1 is 04-01 (scheduled and payday), D+5 = 04-05, D+15 = 04-15.
        LocalDateTime anchor=utc("2027-03-31T08:00");
        assertEquals(Arrays.asList(1,3,5,7,14,15,21),days(anchor,null));
        Slot first=RenewalRetryPolicy.next(anchor,0,anchor,null,null);
        assertEquals(1,first.day);assertTrue(first.payday);assertEquals("scheduled_retry",first.reason());
    }
    @Test void allThreePaydaysInsideOneWindow(){
        assertEquals(Arrays.asList(1,3,4,7,8,14,18,21),days(utc("2027-03-28T08:00"),null));
    }
    @Test void paydayUsesTheUtcMinusSevenBusinessCalendar(){
        // 06:00Z is 23:00 the previous day in UTC-7: D+1 (04-01 06:00Z) is still 03-31 locally; D+2 is 04-01 locally.
        LocalDateTime anchor=utc("2027-03-31T06:00");
        assertFalse(RenewalRetryPolicy.payday(anchor.plusDays(1)));assertTrue(RenewalRetryPolicy.payday(anchor.plusDays(2)));
        assertEquals(Arrays.asList(1,2,3,6,7,14,16,21),days(anchor,null));
        assertEquals(ZoneOffset.ofHours(-7),RenewalRetryPolicy.BUSINESS_OFFSET);
    }
    @Test void neverTwiceInTwentyFourHoursAndLateRunsArePushed(){
        LocalDateTime anchor=utc("2027-03-28T08:00");
        // D+3 ran 20 hours late; the D+4 payday slot waits until 24 hours after it.
        LocalDateTime late=anchor.plusDays(3).plusHours(20);
        Slot s=RenewalRetryPolicy.next(anchor,3,late,null,null);
        assertEquals(4,s.day);assertEquals(late.plusHours(24),s.at);
        // Stripe's own retry 3 hours after D0 pushes D+1 to 27 hours.
        assertEquals(anchor.plusHours(27),RenewalRetryPolicy.next(anchor,0,anchor.plusHours(3),null,null).at);
    }
    @Test void windowAndBillingPeriodCloseTheSchedule(){
        LocalDateTime anchor=utc("2027-03-10T08:00");
        assertNull(RenewalRetryPolicy.next(anchor,14,anchor.plusDays(21).plusHours(1),null,null));
        assertNull(RenewalRetryPolicy.next(anchor,3,anchor.plusDays(3),null,anchor.plusDays(5)));
        assertEquals(Arrays.asList(1,3),days(anchor,anchor.plusDays(4)));
    }
    @Test void mastercardIssuerIntervalSkipsEarlierSlots(){
        LocalDateTime anchor=utc("2027-03-10T08:00");
        Slot s=RenewalRetryPolicy.next(anchor,0,anchor,anchor.plusHours(96),null);
        assertEquals(5,s.day);
        assertEquals(96L,RenewalRetryPolicy.classify("","card_declined","","27","").issuerWaitHours());
        assertEquals(Category.INSUFFICIENT,RenewalRetryPolicy.classify("","card_declined","","27","").category);
        assertEquals(240L,RenewalRetryPolicy.macWaitHours("30"));assertEquals(0L,RenewalRetryPolicy.macWaitHours("02"));
    }
    @Test void administratorRequestStillWaitsTwentyFourHours(){
        LocalDateTime anchor=utc("2027-03-10T08:00"),now=anchor.plusDays(2);
        Slot scheduled=RenewalRetryPolicy.next(anchor,1,anchor.plusDays(1),null,null);
        Slot manual=RenewalRetryPolicy.manual(anchor,now,anchor.plusDays(1),null,null,scheduled);
        assertTrue(manual.manual);assertEquals(now,manual.at);
        Slot pushed=RenewalRetryPolicy.manual(anchor,now,now.minusHours(2),null,null,scheduled);
        assertEquals(now.plusHours(22),pushed.at);
        assertSame(scheduled,RenewalRetryPolicy.manual(anchor,anchor.plusDays(30),anchor.plusDays(1),null,null,scheduled));
    }
    @Test void declineCodeMapping(){
        Map<Category,List<String>> expected=new LinkedHashMap<>();
        expected.put(Category.HARD,Arrays.asList("pickup_card","lost_card","stolen_card","expired_card","incorrect_number","invalid_account","transaction_not_allowed","card_not_supported","new_account_information_available","do_not_try_again","merchant_blacklist"));
        expected.put(Category.CANCELED,Arrays.asList("revocation_of_authorization","revocation_of_all_authorizations","stop_payment_order"));
        expected.put(Category.AUTHENTICATION,Arrays.asList("authentication_required","authentication_not_handled","payment_intent_authentication_failure","invoice_payment_intent_requires_action","authentication_or_other_action_required","offline_pin_required"));
        expected.put(Category.INSUFFICIENT,Arrays.asList("insufficient_funds","card_velocity_exceeded","withdrawal_count_limit_exceeded"));
        expected.put(Category.TEMPORARY,Arrays.asList("issuer_not_available","processing_error","try_again_later","reenter_transaction"));
        expected.put(Category.CARD_DATA,Arrays.asList("incorrect_cvc","invalid_cvc","incorrect_zip","incorrect_pin","invalid_expiry_year"));
        expected.put(Category.GENERIC,Arrays.asList("generic_decline","do_not_honor","card_declined","call_issuer","fraudulent","restricted_card","security_violation","duplicate_transaction","unknown_decline","some_future_code"));
        for(Map.Entry<Category,List<String>> e:expected.entrySet())for(String code:e.getValue())assertEquals(e.getKey(),RenewalRetryPolicy.classify(code).category,code);
        for(String stop:Arrays.asList("lost_card","authentication_required","stop_payment_order"))assertTrue(RenewalRetryPolicy.hardStop(stop),stop);
        for(String go:Arrays.asList("insufficient_funds","generic_decline","do_not_honor","processing_error"))assertTrue(RenewalRetryPolicy.retryable(go),go);
    }
    @Test void rawIssuerAndMastercardAdviceCodes(){
        String[][] cases={{"04","HARD"},{"07","HARD"},{"12","HARD"},{"14","HARD"},{"15","HARD"},{"41","HARD"},{"43","HARD"},{"46","HARD"},{"57","HARD"},{"54","HARD"},
            {"R0","CANCELED"},{"R1","CANCELED"},{"R3","CANCELED"},{"1A","AUTHENTICATION"},{"70","AUTHENTICATION"},{"91","TEMPORARY"},{"96","TEMPORARY"},{"5C","TEMPORARY"},
            {"N7","CARD_DATA"},{"82","CARD_DATA"},{"6P","CARD_DATA"},{"51","INSUFFICIENT"},{"61","INSUFFICIENT"},{"65","INSUFFICIENT"},{"05","GENERIC"},{"59","GENERIC"},{"62","GENERIC"}};
        for(String[] c:cases){
            RenewalRetryPolicy.Decision d=RenewalRetryPolicy.evaluate(m("last_payment_error",m("code","card_declined","decline_code","generic_decline")),m("outcome",m("network_decline_code",c[0])));
            assertEquals(Category.valueOf(c[1]),d.category,c[0]);
        }
        assertEquals(Category.HARD,RenewalRetryPolicy.evaluate(m("last_payment_error",m("decline_code","insufficient_funds")),m("outcome",m("network_advice_code","03"))).category);
        assertEquals(Category.HARD,RenewalRetryPolicy.evaluate(m("last_payment_error",m("decline_code","insufficient_funds")),m("outcome",m("network_advice_code","01"))).category);
        assertEquals(Category.CANCELED,RenewalRetryPolicy.evaluate(m("last_payment_error",m("decline_code","insufficient_funds")),m("outcome",m("network_advice_code","21"))).category);
        assertEquals(Category.HARD,RenewalRetryPolicy.evaluate(m("last_payment_error",m("decline_code","generic_decline")),m("outcome",m("advice_code","do_not_try_again"))).category);
        assertEquals("network_46",RenewalRetryPolicy.blockReason(m("last_payment_error",m("decline_code","generic_decline")),m("outcome",m("network_decline_code","46"))));
    }
    @Test void stopCountersFollowTheDocument(){
        RenewalRetryPolicy.Decision funds=RenewalRetryPolicy.classify("insufficient_funds"),outage=RenewalRetryPolicy.classify("issuer_not_available"),cvc=RenewalRetryPolicy.classify("incorrect_cvc");
        assertEquals("",RenewalRetryPolicy.retryLimitReason(funds,2,5));
        assertEquals("same_decline_repeated",RenewalRetryPolicy.retryLimitReason(funds,3,3));
        assertEquals("",RenewalRetryPolicy.retryLimitReason(outage,1,1));
        assertEquals("temporary_retry_limit",RenewalRetryPolicy.retryLimitReason(outage,1,2));
        assertEquals("card_data_retry_limit",RenewalRetryPolicy.retryLimitReason(cvc,1,1));
        assertEquals("lost_card",RenewalRetryPolicy.retryLimitReason(RenewalRetryPolicy.classify("lost_card"),1,1));
        assertArrayEquals(new int[]{1,3,7,14,21},RenewalRetryPolicy.RETRY_DAYS);assertArrayEquals(new int[]{1,5,15},RenewalRetryPolicy.PAYDAYS);
        assertEquals(21,RenewalRetryPolicy.WINDOW_DAYS);assertEquals(24L,RenewalRetryPolicy.MIN_SPACING_HOURS);
    }
    @Test void riskOutcomeDoesNotBlockCollection(){
        Map<String,Object> pi=m("last_payment_error",m("code","card_declined","decline_code","processing_error"));
        assertEquals("",RenewalRetryPolicy.blockReason(pi,m("outcome",m("risk_level","highest","network_status","not_sent_to_network","reason","highest_risk_level"))));
        assertEquals("",RenewalRetryPolicy.blockReason(pi,m("outcome",m("type","blocked"))));
    }
    @Test void authenticationAndRevokedAuthorizationStillStop(){
        for(String stop:Arrays.asList("authentication_required","authentication_not_handled","payment_intent_authentication_failure","invoice_payment_intent_requires_action","revocation_of_authorization","revocation_of_all_authorizations","stop_payment_order")){
            assertEquals(stop,RenewalRetryPolicy.blockReason(m("last_payment_error",m("code",stop,"decline_code","issuer_not_available")),Collections.emptyMap()));
            assertEquals(stop,RenewalRetryPolicy.blockReason(m("last_payment_error",m("decline_code","issuer_not_available")),m("outcome",m("advice_code",stop))));
        }
    }
}
