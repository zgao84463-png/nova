package com.shortdrama.service;

import java.util.*;

/**
 * Display-only Chinese names for payment failure codes. Stored raw codes are never rewritten.
 * Sources: Stripe "Decline codes" and "Error codes" documentation (docs.stripe.com/declines/codes, /error-codes),
 * Visa response codes (developer.visa.com request-response-codes), Mastercard Merchant Advice Codes as listed in the
 * renewal retry strategy document (V1.0, 2026-11-11), and this system's own recovery reasons.
 */
public final class PaymentFailureCodes {
    private PaymentFailureCodes(){}
    public static final String UNKNOWN="未知原因";
    private static final Map<String,String> STRIPE=new HashMap<>();
    private static final Map<String,String> NETWORK=new HashMap<>();
    private static final Map<String,String> MAC=new HashMap<>();
    private static final Map<String,String> SYSTEM=new HashMap<>();
    private static final Map<String,String> TYPES=new HashMap<>();
    private static void put(Map<String,String> m,String name,String... codes){for(String c:codes)m.put(c,name);}
    static {
        // Stripe card decline codes (decline_code).
        put(STRIPE,"需要身份验证（如 3D Secure）","authentication_required");
        put(STRIPE,"未完成发卡行要求的身份验证，再次被拒","authentication_not_handled");
        put(STRIPE,"付款无法获得授权","approve_with_id");
        put(STRIPE,"银行卡被拒，原因未知，需联系发卡行","call_issuer");
        put(STRIPE,"银行卡不支持此类消费","card_not_supported");
        put(STRIPE,"超出卡片余额、信用额度或交易金额限制","card_velocity_exceeded");
        put(STRIPE,"银行卡不支持该币种","currency_not_supported");
        put(STRIPE,"发卡行拒绝交易（不予承兑），原因未知","do_not_honor");
        put(STRIPE,"不要再尝试（发卡行拒绝，原因未知）","do_not_try_again");
        put(STRIPE,"短时间内已提交过金额和卡信息相同的交易","duplicate_transaction");
        put(STRIPE,"银行卡已过期","expired_card");
        put(STRIPE,"Stripe 怀疑欺诈，已拒绝付款","fraudulent");
        put(STRIPE,"银行卡被拒，原因未知或被 Stripe Radar 拦截","generic_decline");
        put(STRIPE,"地址错误","incorrect_address");
        put(STRIPE,"安全码（CVC）错误","incorrect_cvc","invalid_cvc");
        put(STRIPE,"卡号错误","incorrect_number","invalid_number");
        put(STRIPE,"PIN 码错误","incorrect_pin","invalid_pin");
        put(STRIPE,"邮编错误","incorrect_zip");
        put(STRIPE,"支付方式的邮编错误","incorrect_postal_code");
        put(STRIPE,"余额不足","insufficient_funds");
        put(STRIPE,"银行卡或关联账户无效","invalid_account");
        put(STRIPE,"付款金额无效或超出允许金额","invalid_amount");
        put(STRIPE,"有效期月份无效","invalid_expiry_month");
        put(STRIPE,"有效期年份无效","invalid_expiry_year");
        put(STRIPE,"无法联系发卡行，付款未获授权","issuer_not_available");
        put(STRIPE,"银行卡已挂失","lost_card");
        put(STRIPE,"命中 Stripe 账户的拦截名单","merchant_blacklist");
        put(STRIPE,"银行卡或关联账户无效，发卡行有新的账户信息","new_account_information_available");
        put(STRIPE,"银行卡被拒，原因未知（发卡行未处理）","no_action_taken");
        put(STRIPE,"付款不被允许","not_permitted");
        put(STRIPE,"需要插卡并输入 PIN","offline_pin_required");
        put(STRIPE,"需要输入 PIN","online_or_offline_pin_required");
        put(STRIPE,"此卡不能用于本次付款（可能已挂失或被盗）","pickup_card");
        put(STRIPE,"PIN 输入次数超过上限","pin_try_exceeded");
        put(STRIPE,"处理银行卡时出错","processing_error");
        put(STRIPE,"发卡行因未知原因无法处理，需重新提交","reenter_transaction");
        put(STRIPE,"银行卡受限，不能用于本次付款（可能已挂失或被盗）","restricted_card");
        put(STRIPE,"持卡人已撤销全部授权","revocation_of_all_authorizations");
        put(STRIPE,"持卡人已撤销本商户的授权","revocation_of_authorization");
        put(STRIPE,"银行卡被拒（安全违规），原因未知","security_violation");
        put(STRIPE,"银行卡被拒（服务不允许），原因未知","service_not_allowed");
        put(STRIPE,"银行卡已被盗","stolen_card");
        put(STRIPE,"持卡人已要求止付","stop_payment_order");
        put(STRIPE,"使用了 Stripe 测试卡号","testmode_decline");
        put(STRIPE,"交易不被允许，原因未知","transaction_not_allowed");
        put(STRIPE,"暂时被拒，原因未知，可稍后再试","try_again_later");
        put(STRIPE,"超出卡片余额或信用额度（取款次数限制）","withdrawal_count_limit_exceeded","withdrawal_count_limit");
        put(STRIPE,"超出交易金额限制","transaction_limit_exceeded");
        put(STRIPE,"需要在移动设备上再次验证","mobile_device_authentication_required");
        put(STRIPE,"银行卡已挂失或被盗","lost_or_stolen_card");
        put(STRIPE,"Stripe 判定为最高风险，已拦截","highest_risk_level");
        // Stripe advice_code.
        put(STRIPE,"建议核对并更新卡信息后再试","confirm_card_data");
        // Stripe API error codes (error.code / charge.failure_code).
        put(STRIPE,"银行卡被拒","card_declined");
        put(STRIPE,"该卡被拒次数过多，24 小时后才能再试","card_decline_rate_limit_exceeded");
        put(STRIPE,"支付方式已过期","expired_payment_method");
        put(STRIPE,"支付方式身份验证失败","authentication_failure","payment_intent_authentication_failure","setup_intent_authentication_failure");
        put(STRIPE,"账单付款需要用户进一步操作","invoice_payment_intent_requires_action");
        put(STRIPE,"支付方式需要用户操作才能完成","payment_intent_action_required");
        put(STRIPE,"需要身份验证或其他操作","authentication_or_other_action_required");
        put(STRIPE,"最近一次付款尝试失败","payment_intent_payment_attempt_failed");
        put(STRIPE,"最近一次付款尝试已过期","payment_intent_payment_attempt_expired");
        put(STRIPE,"付款意图状态不允许此操作","payment_intent_unexpected_state");
        put(STRIPE,"付款意图与所给支付方式不匹配","payment_intent_incompatible_payment_method");
        put(STRIPE,"付款意图参数无效","payment_intent_invalid_parameter");
        put(STRIPE,"授权书（mandate）无效","payment_intent_mandate_invalid");
        put(STRIPE,"金额已变化，需要用户重新确认","payment_intent_amount_reconfirmation_required");
        put(STRIPE,"用户未批准付款","payment_method_customer_decline");
        put(STRIPE,"付款被发卡行或用户拒绝","payment_method_provider_decline");
        put(STRIPE,"支付方式处理超时","payment_method_provider_timeout");
        put(STRIPE,"支付方式受限（如已挂失或被盗）","payment_method_restricted");
        put(STRIPE,"该支付方式暂时不可用","payment_method_not_available");
        put(STRIPE,"支付方式状态不允许此操作","payment_method_unexpected_state");
        put(STRIPE,"不支持该支付方式类型","payment_method_unsupported_type");
        put(STRIPE,"支付方式未启用","payment_method_unactivated");
        put(STRIPE,"支付方式参数无效","payment_method_invalid_parameter");
        put(STRIPE,"币种与支付方式不匹配","payment_method_currency_mismatch");
        put(STRIPE,"支付方式缺少账单地址","payment_method_billing_details_address_missing");
        put(STRIPE,"账单无法开具：没有可用的支付方式类型","invoice_no_payment_method_types");
        put(STRIPE,"账单已不可编辑","invoice_not_editable");
        put(STRIPE,"持卡人已向银行申明此付款未经授权","debit_not_authorized");
        put(STRIPE,"用户已通过银行止付","refer_to_customer");
        put(STRIPE,"银行账户已关闭","account_closed");
        put(STRIPE,"Stripe 账户余额不足","balance_insufficient");
        put(STRIPE,"金额超过允许的最大值","amount_too_large");
        put(STRIPE,"金额低于允许的最小值","amount_too_small");
        put(STRIPE,"扣款金额无效","invalid_charge_amount");
        put(STRIPE,"超出 Stripe 处理限额","charge_exceeds_source_limit","charge_exceeds_transaction_limit");
        put(STRIPE,"该笔扣款已被拒付争议","charge_disputed");
        put(STRIPE,"该卡不支持 3DS2 验证","three_d_secure_authentication_not_supported");
        put(STRIPE,"邮箱地址无效","email_invalid","invalid_email");
        put(STRIPE,"邮编无效","postal_code_invalid");
        put(STRIPE,"国家代码无效","country_code_invalid");
        put(STRIPE,"API 密钥已过期","api_key_expired","platform_api_key_expired");
        put(STRIPE,"API 密钥无效","api_key_invalid");
        put(STRIPE,"需要使用私钥","secret_key_required");
        put(STRIPE,"API 密钥无权访问该账户","account_invalid");
        put(STRIPE,"接口权限不足","permission_missing");
        put(STRIPE,"账户缺少所需功能权限","capability_not_active");
        put(STRIPE,"测试与正式环境不一致","livemode_mismatch");
        put(STRIPE,"账户只能进行测试扣款","testmode_charges_only");
        put(STRIPE,"请求过于频繁（限流）","rate_limit");
        put(STRIPE,"对象被其他请求占用（锁超时）","lock_timeout");
        put(STRIPE,"幂等键正被另一请求使用","idempotency_key_in_use");
        put(STRIPE,"Stripe 检测到异常资金流动并拦截","anomalous_money_movement_request");
        put(STRIPE,"账户审批规则阻止此操作","action_blocked");
        put(STRIPE,"资源不存在或 ID 无效","resource_missing");
        put(STRIPE,"缺少必填参数","parameter_missing","parameter_invalid_empty","parameter_invalid_string_empty");
        put(STRIPE,"参数无效","parameter_invalid_integer","parameter_invalid_string_blank","parameter_unknown","parameters_exclusive");
        put(STRIPE,"服务器 TLS 版本过低","tls_version_unsupported");
        put(STRIPE,"令牌已被使用","token_already_used");
        put(STRIPE,"令牌正被另一请求使用","token_in_use");
        put(STRIPE,"优惠券已过期","coupon_expired");
        put(STRIPE,"客户订阅数量已达上限","customer_max_subscriptions");
        put(STRIPE,"持卡人姓名与银行记录不符","account_holder_name_verification_failed");
        put(STRIPE,"银行账户不能用于扣款","bank_account_declined","bank_account_unusable");
        // Stripe.js client-side validation codes.
        put(STRIPE,"卡号未填写完整","incomplete_number");
        put(STRIPE,"安全码未填写完整","incomplete_cvc");
        put(STRIPE,"有效期未填写完整","incomplete_expiry");
        put(STRIPE,"邮编未填写完整","incomplete_zip");
        put(STRIPE,"有效期年份已过","invalid_expiry_year_past");
        put(STRIPE,"有效期月份已过","invalid_expiry_month_past");
        put(STRIPE,"支付表单校验未通过","validation_error");
        // Codes produced by this system for failures (webhook, browser and backend reports).
        put(SYSTEM,"支付会话已过期，未完成付款","checkout_expired");
        put(SYSTEM,"支付已取消","payment_canceled");
        put(SYSTEM,"账单扣款失败，Stripe 未给出具体原因","invoice_payment_failed");
        put(SYSTEM,"账单生成失败，无法发起扣款","invoice_finalization_failed");
        put(SYSTEM,"结账请求处理失败","checkout_request_failed");
        put(SYSTEM,"安全支付表单加载超时","form_load_timeout");
        put(SYSTEM,"安全支付表单加载失败","form_load_error");
        put(SYSTEM,"钱包支付加载失败","wallet_load_error");
        put(SYSTEM,"网络连接失败","network_error","api_connection_error");
        put(SYSTEM,"支付接口请求超时","api_timeout");
        put(SYSTEM,"Stripe 风控拦截","risk_blocked");
        put(SYSTEM,"未提供拒付码","unknown_decline");
        // Renewal recovery reasons (nova_renewal_recovery.reason).
        put(SYSTEM,"等待按计划重试（D+1/3/7/14/21）","scheduled_retry");
        put(SYSTEM,"等待发薪日加扣（每月1/5/15日）","payday_retry");
        put(SYSTEM,"等待后台手动补扣","manual_retry");
        put(SYSTEM,"首次失败后21天重试窗口已结束","retry_window_exhausted");
        put(SYSTEM,"同一拒付码连续3次，停止重试","same_decline_repeated");
        put(SYSTEM,"发卡行临时故障已重试2次，停止重试","temporary_retry_limit");
        put(SYSTEM,"卡信息错误已重试1次，停止重试","card_data_retry_limit");
        put(SYSTEM,"用户发起了拒付争议，停止扣款","customer_dispute");
        put(SYSTEM,"本计费周期已结束，停止扣款","billing_period_ended");
        put(SYSTEM,"订阅已取消或不可续扣","subscription_not_collectible");
        put(SYSTEM,"已有更新的账期","newer_billing_period_exists");
        put(SYSTEM,"账单已不是待付款状态","invoice_not_open");
        put(SYSTEM,"用户更换了支付方式，计数重置","payment_details_reset");
        put(SYSTEM,"账单缺少付款意图","missing_payment_intent");
        put(SYSTEM,"账单信息核验未通过","verification_failed");
        put(SYSTEM,"处理超时，需人工核查","idempotency_window_expiring");
        put(SYSTEM,"已请求扣款，等待结果","payment_requested");
        put(SYSTEM,"付款处理中","payment_processing","processing");
        put(SYSTEM,"付款结果待确认","payment_result_pending","provider_result_pending");
        put(SYSTEM,"已收到付款","payment_received");
        put(SYSTEM,"付款成功并已核销","paid_and_reconciled","direct_paid_and_reconciled");
        put(SYSTEM,"账单结清确认中","invoice_settlement_pending");
        put(SYSTEM,"账单已在别处结清","invoice_settled_without_direct_confirmation");
        put(SYSTEM,"本账单已完成一次独立付款尝试","direct_attempt_already_finished");
        put(SYSTEM,"独立付款功能未开启","direct_collection_disabled");
        put(SYSTEM,"独立付款确认已关闭或已过期","direct_confirmation_disabled_or_expired");
        put(SYSTEM,"已请求独立付款确认","direct_confirmation_requested");
        put(SYSTEM,"独立付款处理中","direct_payment_processing");
        put(SYSTEM,"独立付款准备中","direct_preparing");
        put(SYSTEM,"独立付款结果待确认","direct_result_pending");
        put(SYSTEM,"原付款不可重试","source_payment_not_retryable");
        put(SYSTEM,"原拒付码不可重试","source_decline_not_retryable");
        put(SYSTEM,"减免后不足最低付款金额（旧规则）","positive_amount_exhausted");
        // Visa / ISO 8583 response codes (charge.outcome.network_decline_code).
        put(NETWORK,"请联系发卡行","01");put(NETWORK,"请联系发卡行（特殊情况）","02");put(NETWORK,"商户无效","03");
        put(NETWORK,"没收卡（无欺诈）","04");put(NETWORK,"不予承兑","05");put(NETWORK,"处理错误","06");
        put(NETWORK,"没收卡（特殊情况，欺诈账户）","07");put(NETWORK,"交易无效","12");put(NETWORK,"金额无效","13");
        put(NETWORK,"卡号无效（无此卡号）","14");put(NETWORK,"发卡行不存在","15");put(NETWORK,"请重新提交交易","19");
        put(NETWORK,"未处理","21");put(NETWORK,"无信用账户","39");put(NETWORK,"遗失卡","41");put(NETWORK,"被盗卡","43");
        put(NETWORK,"账户已关闭","46");put(NETWORK,"余额不足","51");put(NETWORK,"无支票账户","52");put(NETWORK,"无储蓄账户","53");
        put(NETWORK,"卡已过期或缺少有效期","54");put(NETWORK,"PIN 错误或未提供","55");put(NETWORK,"持卡人不允许此类交易","57");
        put(NETWORK,"终端不允许此交易","58");put(NETWORK,"疑似欺诈","59");put(NETWORK,"超出批准金额限制","61");
        put(NETWORK,"受限卡（在该地区或国家无效）","62");put(NETWORK,"安全违规","63");put(NETWORK,"超出取款次数限制","65");
        put(NETWORK,"需要 PIN 数据","70");put(NETWORK,"PIN 输入次数超限","75");put(NETWORK,"新卡未正确激活（首次使用被阻止）","78");
        put(NETWORK,"CAM/dCVV/iCVV/CVV 校验未通过","82");put(NETWORK,"疑似欺诈（发卡行代授权）","83");put(NETWORK,"无法验证 PIN","86");
        put(NETWORK,"发卡行或交换系统不可用","91");put(NETWORK,"无法路由到发卡机构","92");put(NETWORK,"违反法律，交易无法完成","93");
        put(NETWORK,"重复交易","94");put(NETWORK,"系统故障","96");put(NETWORK,"需要额外的持卡人身份验证","1A");
        put(NETWORK,"发卡行不支持或已阻止该交易","5C");put(NETWORK,"验证数据未通过","6P");put(NETWORK,"被持卡人阻止，请联系持卡人","9G");
        put(NETWORK,"取现服务不可用","N3");put(NETWORK,"取现金额超出发卡行限制","N4");put(NETWORK,"CVV2 校验失败","N7");
        put(NETWORK,"止付该笔付款","R0");put(NETWORK,"止付今后所有付款（撤销授权）","R1");put(NETWORK,"止付所有商户（撤销全部授权）","R3");
        // Mastercard Merchant Advice Codes (charge.outcome.network_advice_code).
        put(MAC,"有新的卡信息，需先更新","01");put(MAC,"此时无法批准，24 小时后再试","02");put(MAC,"不要再试","03");
        put(MAC,"付款已取消（停止定期扣款）","21");
        put(MAC,"余额不足，1 小时后再试","24");put(MAC,"余额不足，24 小时后再试","25");put(MAC,"余额不足，2 天后再试","26");
        put(MAC,"余额不足，4 天后再试","27");put(MAC,"余额不足，6 天后再试","28");put(MAC,"余额不足，8 天后再试","29");
        put(MAC,"余额不足，10 天后再试","30");
        // Stripe error types.
        put(TYPES,"银行卡错误","card_error");put(TYPES,"请求参数错误","invalid_request_error");put(TYPES,"Stripe 服务端错误","api_error");
        put(TYPES,"幂等键冲突","idempotency_error");put(TYPES,"表单校验错误","validation_error");put(TYPES,"认证错误","authentication_error");
        put(TYPES,"请求限流","rate_limit_error");put(TYPES,"网络连接错误","api_connection_error");
    }
    private static String clean(String code){return code==null?"":StripeFailureReasons.token(code.trim());}
    /** Chinese name for one code, or null when the code is not documented. */
    public static String name(String code){
        String c=clean(code);if(c.isEmpty())return null;
        String lower=c.toLowerCase(Locale.ROOT);
        String v=SYSTEM.get(lower);if(v!=null)return v;
        v=STRIPE.get(lower);if(v!=null)return v;
        if(lower.startsWith("network_"))return network(c.substring(8));
        if(lower.startsWith("advice_")){String m=MAC.get(c.substring(7).toUpperCase(Locale.ROOT));return m==null?null:"万事达建议："+m;}
        if(c.matches("[0-9A-Za-z]{2}"))return network(c);
        return null;
    }
    private static String network(String raw){String v=NETWORK.get(raw.toUpperCase(Locale.ROOT));return v==null?null:"发卡行响应："+v;}
    /** "中文说明（原始代码）"; unknown codes become "未知原因（原始代码）"; empty stays empty. */
    public static String label(String code){
        String c=clean(code);if(c.isEmpty())return "";
        String n=name(c);return (n==null?UNKNOWN:n)+"（"+c+"）";
    }
    /** Most specific code first: decline_code, then error code. */
    public static String label(String code,String decline){
        String d=clean(decline);return d.isEmpty()?label(code):label(d);
    }
    public static String type(String type){
        String t=clean(type);if(t.isEmpty())return "";
        String n=TYPES.get(t.toLowerCase(Locale.ROOT));return n==null?t:n+"（"+t+"）";
    }
    /** Client reports are untrusted. Only allow known labels into operator views. */
    public static String browserReason(String code,String decline,String message){
        return Objects.toString(name(browserCode(code,decline,message)),"支付未完成，未提供具体原因");
    }
    /** Normalize only exact, known codes/messages. Do not reflect arbitrary client text. */
    public static String browserCode(String code,String decline,String message){
        if(name(decline)!=null)return clean(decline);
        String m=Objects.toString(message,"").trim().toLowerCase(Locale.ROOT);
        if(m.equals("your card does not support this type of purchase."))return "card_not_supported";
        if(m.equals("your card has insufficient funds."))return "insufficient_funds";
        if(name(code)!=null)return clean(code);
        if(m.equals("your card has been declined.")||m.equals("your card was declined."))return "card_declined";
        return "";
    }
    /** Number of documented codes, for coverage reporting. */
    public static int size(){return STRIPE.size()+NETWORK.size()+MAC.size()+SYSTEM.size();}
    public static Set<String> stripeCodes(){return Collections.unmodifiableSet(STRIPE.keySet());}
    public static Set<String> systemCodes(){return Collections.unmodifiableSet(SYSTEM.keySet());}
}
