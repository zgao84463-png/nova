package com.shortdrama;

import com.shortdrama.service.PaymentFailureCodes;
import com.shortdrama.service.RenewalRetryPolicy;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PaymentFailureCodesTest {
    private static void known(String code){
        String label=PaymentFailureCodes.label(code);
        assertFalse(label.startsWith(PaymentFailureCodes.UNKNOWN),"untranslated: "+code);
        assertTrue(label.endsWith("（"+code+"）"),label);
    }
    @Test void formatIsChineseThenOriginalCode(){
        assertEquals("余额不足（insufficient_funds）",PaymentFailureCodes.label("insufficient_funds"));
        assertEquals("银行卡已过期（expired_card）",PaymentFailureCodes.label("expired_card"));
        assertEquals("银行卡被拒（card_declined）",PaymentFailureCodes.label("card_declined"));
        assertEquals("需要身份验证（如 3D Secure）（authentication_required）",PaymentFailureCodes.label("authentication_required"));
        assertEquals("同一拒付码连续3次，停止重试（same_decline_repeated）",PaymentFailureCodes.label("same_decline_repeated"));
    }
    @Test void declineCodeWinsOverGenericErrorCode(){
        assertEquals("余额不足（insufficient_funds）",PaymentFailureCodes.label("card_declined","insufficient_funds"));
        assertEquals("银行卡被拒（card_declined）",PaymentFailureCodes.label("card_declined",""));
        assertEquals("银行卡被拒（card_declined）",PaymentFailureCodes.label("card_declined",null));
    }
    @Test void unknownAndEmptyCodes(){
        assertEquals("未知原因（some_new_code）",PaymentFailureCodes.label("some_new_code"));
        assertEquals("未知原因（network_ZZ）",PaymentFailureCodes.label("network_ZZ"));
        assertEquals("未知原因（advice_99）",PaymentFailureCodes.label("advice_99"));
        assertEquals("",PaymentFailureCodes.label(""));
        assertEquals("",PaymentFailureCodes.label(null));
        assertEquals("",PaymentFailureCodes.label("bad code; <script>"));
    }
    @Test void networkResponseCodesAndMerchantAdvice(){
        assertEquals("发卡行响应：余额不足（network_51）",PaymentFailureCodes.label("network_51"));
        assertEquals("发卡行响应：发卡行不支持或已阻止该交易（network_5c）",PaymentFailureCodes.label("network_5c"));
        assertEquals("发卡行响应：止付今后所有付款（撤销授权）（network_R1）",PaymentFailureCodes.label("network_R1"));
        assertEquals("万事达建议：不要再试（advice_03）",PaymentFailureCodes.label("advice_03"));
        assertEquals("万事达建议：余额不足，10 天后再试（advice_30）",PaymentFailureCodes.label("advice_30"));
        // A system code that merely starts with "network_" is not treated as an issuer response code.
        assertEquals("网络连接失败（network_error）",PaymentFailureCodes.label("network_error"));
    }
    @Test void everyCodeTheRetryPolicyCanStoreIsTranslated(){
        for(String c:RenewalRetryPolicy.stopTokens())known(c);
        for(String c:RenewalRetryPolicy.FINAL_REASONS)known(c);
        for(String c:Arrays.asList("insufficient_funds","card_velocity_exceeded","withdrawal_count_limit_exceeded","withdrawal_count_limit","transaction_limit_exceeded",
            "issuer_not_available","processing_error","try_again_later","reenter_transaction","incorrect_cvc","invalid_cvc","incorrect_zip","incorrect_address",
            "incorrect_pin","invalid_pin","pin_try_exceeded","invalid_expiry_month","invalid_expiry_year","generic_decline","do_not_honor","call_issuer","fraudulent",
            "restricted_card","security_violation","unknown_decline","scheduled_retry","payday_retry","manual_retry","processing"))known(c);
        for(String n:Arrays.asList("04","07","12","14","15","41","43","46","57","54","R0","R1","R3","1A","70","91","96","5C","N7","82","6P","55","51","61","65"))known("network_"+n);
        for(String n:Arrays.asList("01","03","21","24","25","26","27","28","29","30"))known("advice_"+n);
    }
    @Test void everyCodeRecordedByTheFailureLogIsTranslated(){
        for(String c:Arrays.asList("checkout_expired","payment_canceled","invoice_payment_failed","invoice_finalization_failed","checkout_request_failed","unknown_decline",
            "form_load_timeout","form_load_error","wallet_load_error","validation_error","invalid_email","network_error","api_connection_error","api_timeout",
            "incomplete_cvc","incomplete_number","incomplete_expiry","api_key_expired","api_key_invalid","permission_missing","account_invalid","rate_limit",
            "duplicate_transaction","highest_risk_level","merchant_blacklist","lost_card","stolen_card","pickup_card","card_not_supported","transaction_not_allowed",
            "service_not_allowed","currency_not_supported","invalid_amount","testmode_decline","invalid_account","new_account_information_available",
            "revocation_of_authorization","revocation_of_all_authorizations","stop_payment_order","payment_intent_authentication_failure","invoice_payment_intent_requires_action",
            "subscription_not_collectible","newer_billing_period_exists","invoice_not_open","verification_failed","idempotency_window_expiring","positive_amount_exhausted",
            "paid_and_reconciled","direct_paid_and_reconciled","direct_attempt_already_finished","risk_blocked","authentication_or_other_action_required"))known(c);
    }
    @Test void codesAreCaseInsensitiveButOriginalIsShown(){
        assertEquals("余额不足（INSUFFICIENT_FUNDS）",PaymentFailureCodes.label("INSUFFICIENT_FUNDS"));
    }
    @Test void errorTypesAndCoverageCount(){
        assertEquals("银行卡错误（card_error）",PaymentFailureCodes.type("card_error"));
        assertEquals("StripeFailureException",PaymentFailureCodes.type("StripeFailureException"));
        assertTrue(PaymentFailureCodes.size()>=200,"coverage "+PaymentFailureCodes.size());
        for(String c:PaymentFailureCodes.stripeCodes())assertFalse(PaymentFailureCodes.label(c).startsWith(PaymentFailureCodes.UNKNOWN),c);
    }
}
