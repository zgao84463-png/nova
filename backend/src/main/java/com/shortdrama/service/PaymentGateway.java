package com.shortdrama.service;

import com.shortdrama.config.BillingProperties;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** 按配置选择支付适配器；未接入的通道保持关闭，不能仅修改模式就模拟真实收款。 */
@Service
public class PaymentGateway {
    private final BillingProperties config;
    private final List<PaymentProvider> providers;
    public PaymentGateway(BillingProperties config,List<PaymentProvider> providers) { this.config=config;this.providers=providers; }
    public boolean available() { return providers.stream().anyMatch(p->p.mode().equals(config.getMode())&&p.available()); }
    public PaymentProvider current() {
        return providers.stream().filter(p->p.mode().equals(config.getMode())&&p.available()).findFirst()
            .orElseThrow(()->new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"支付通道尚未接入或已停用"));
    }
    /** 已有订单只能由相同通道处理，切换正式通道后不能继续模拟结算。 */
    public PaymentProvider forOrder(Map<String,Object> order) {
        PaymentProvider provider=providers.stream().filter(p->p.mode().equals(config.getMode())).findFirst()
            .orElseThrow(()->new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"支付通道尚未接入"));
        if(!provider.mode().equals(order.get("mode")))throw new ResponseStatusException(HttpStatus.CONFLICT,"订单支付通道已变更，请重新下单");
        return provider;
    }
}
