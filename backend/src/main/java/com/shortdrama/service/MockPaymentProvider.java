package com.shortdrama.service;

import java.util.*;
import org.springframework.stereotype.Component;

/** 模拟收款适配器：不发生真实扣款，返回稳定的交易编号，复用正式支付的结算流程。 */
@Component
public class MockPaymentProvider implements PaymentProvider {
    @Override public String mode() { return "mock"; }
    @Override public Map<String,Object> checkout(Map<String,Object> order) { return Collections.singletonMap("action","capture"); }
    @Override public Receipt capture(Map<String,Object> order) {
        String id=order.get("id").toString();
        return new Receipt(id,"mock:"+id,((Number)order.get("price_minor")).intValue(),order.get("currency").toString(),mode());
    }
}
