package com.shortdrama.service;

import java.util.Map;

/** 支付通道契约：替换 PayPal 适配器时，订单、权益及归因服务无需复制支付逻辑。 */
public interface PaymentProvider {
    /** 持久化订单的通道标识，例如 mock 或 paypal。 */
    String mode();
    default boolean available() { return true; }
    /** 返回安全的结账信息；真实通道可返回 checkoutUrl，不能返回支付密钥。 */
    Map<String,Object> checkout(Map<String,Object> order);
    /** 服务端捕获并核验支付，未成功必须抛出异常，不能返回成功凭据。 */
    Receipt capture(Map<String,Object> order);

    /** 只在服务器内部传递的已核验凭据，统一结算再次核对订单、金额、币种和通道。 */
    final class Receipt {
        public final String orderId,reference,currency,mode;
        public final int amountMinor;
        public Receipt(String orderId,String reference,int amountMinor,String currency,String mode) {
            this.orderId=orderId;this.reference=reference;this.amountMinor=amountMinor;this.currency=currency;this.mode=mode;
        }
    }
}
