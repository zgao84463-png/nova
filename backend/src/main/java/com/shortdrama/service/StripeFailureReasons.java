package com.shortdrama.service;

import java.util.*;

/** Stripe codes describe reported causes, not proof of a particular bank decision. */
public final class StripeFailureReasons {
    private StripeFailureReasons(){}
    public static String[] explain(String code,String decline){
        String value=decline==null||decline.isEmpty()?code:decline;
        if(value==null)value="";
        switch(value){
        case "insufficient_funds":return result("银行卡余额不足","更换银行卡或补足余额后重试");
        case "expired_card":return result("银行卡已过期","更新银行卡有效期或更换银行卡");
        case "incorrect_cvc":case "invalid_cvc":case "incomplete_cvc":return result("银行卡安全码错误或未填写完整","核对并重新填写 CVC/CVV");
        case "incorrect_number":case "invalid_number":case "incomplete_number":return result("银行卡号错误或未填写完整","核对并重新填写银行卡号");
        case "invalid_expiry_month":case "invalid_expiry_year":case "incomplete_expiry":return result("银行卡有效期错误或未填写完整","核对并重新填写有效期");
        case "authentication_required":case "payment_intent_authentication_failure":case "invoice_payment_intent_requires_action":return result("付款需要身份验证或验证未通过","让用户返回支付页面完成 3D Secure 银行验证");
        case "do_not_honor":case "generic_decline":case "card_declined":case "call_issuer":return result("发卡行拒绝付款，未提供具体原因","联系发卡行或更换支付方式；不要连续重复扣款");
        case "fraudulent":case "merchant_blacklist":case "highest_risk_level":return result("付款被支付风控规则拦截","检查 Stripe 风控详情，不要绕过风控重试");
        case "lost_card":case "stolen_card":case "pickup_card":case "restricted_card":case "security_violation":return result("银行卡受限，发卡行拒绝付款","更换支付方式或由持卡人联系发卡行");
        case "card_not_supported":case "transaction_not_allowed":case "service_not_allowed":return result("银行卡不支持本次交易","更换支持在线付款的银行卡或联系发卡行");
        case "currency_not_supported":return result("银行卡不支持交易币种","更换银行卡或检查套餐币种");
        case "card_velocity_exceeded":case "withdrawal_count_limit_exceeded":case "withdrawal_count_limit":return result("付款次数超过发卡行限制","稍后重试或联系发卡行");
        case "transaction_limit_exceeded":case "invalid_amount":return result("交易金额超过限制或无效","核对金额并联系发卡行");
        case "issuer_not_available":case "processing_error":case "try_again_later":case "reenter_transaction":return result("发卡行或支付网络暂时无法处理","稍后重试，先确认是否已扣款");
        case "duplicate_transaction":return result("支付机构识别为重复交易","先核对订单及收款状态，避免重复支付");
        case "incorrect_zip":case "incorrect_address":return result("账单地址或邮编校验失败","核对银行卡账单地址");
        case "api_key_expired":case "api_key_invalid":case "permission_missing":case "account_invalid":return result("支付账户配置或接口权限异常","管理员检查 Stripe 账户及接口权限");
        case "rate_limit":return result("支付接口请求过于频繁","稍后重试并检查请求频率");
        case "network_error":case "api_connection_error":case "api_timeout":return result("支付服务网络连接失败或超时","检查网络并核对最终支付状态，超时不代表未扣款");
        case "form_load_timeout":case "form_load_error":case "wallet_load_error":return result("安全支付表单或钱包加载失败","检查网络或重新打开支付表单");
        case "checkout_expired":return result("支付会话已过期，未完成付款","这是会话过期记录，不代表银行卡拒付");
        case "payment_canceled":return result("支付意图已取消","查看取消原因；不代表订阅已取消");
        case "validation_error":case "invalid_email":return result("支付表单校验未通过","按支付页面提示补全或修正信息");
        case "invoice_payment_failed":return result("账单扣款失败，Stripe 未提供明确原因","查看关联支付意图及 Stripe 账单详情");
        case "invoice_finalization_failed":return result("账单生成失败，尚不能发起扣款","检查 Stripe 账单配置及错误详情");
        default:return result("Stripe 未提供可识别的明确失败原因","结合下方错误码、原始安全提示和 Stripe 请求编号排查");
        }
    }
    private static String[] result(String reason,String advice){return new String[]{reason,advice};}
    public static String token(Object value){String s=value==null?"":value.toString();return s.matches("[A-Za-z0-9_.:-]{1,100}")?s:"";}
    public static String message(Object value){return LogSanitizer.clean(value==null?"":value.toString(),600)
        .replaceAll("(?<![0-9])(?:[0-9][ -]?){12,19}(?![0-9])","[CARD REDACTED]")
        .replaceAll("(?i)(cvc|cvv|security.?code)\\s*[:=]\\s*[0-9]{3,4}","$1 [REDACTED]");}
}
