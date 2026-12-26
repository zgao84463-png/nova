package com.shortdrama.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** 支付运行模式配置。当前只开放模拟收款，真实 PayPal 尚未接入时禁止发放权益。 */
@Component
@ConfigurationProperties(prefix = "app.billing")
public class BillingProperties {
    private String mode = "mock";
    private boolean mockConversionsEnabled;
    private TimePass timePass = new TimePass();
    public String getMode() { return mode; }
    public void setMode(String mode) { this.mode = mode; }
    /** 只有明确的 mock 模式才允许模拟付款，未知或真实模式均关闭模拟入口。 */
    public boolean isMock() { return "mock".equals(mode); }
    /** 联调时允许模拟成交走平台回传；仍保留模拟标记，不改变实际收款方式。 */
    public boolean isMockConversionsEnabled() { return mockConversionsEnabled; }
    public void setMockConversionsEnabled(boolean value) { this.mockConversionsEnabled=value; }
    public TimePass getTimePass() { return timePass; }
    public void setTimePass(TimePass value) { timePass=value; }

    /** 时间套餐回收策略：只回收本站会员时长，支付端订阅保持原样。 */
    public static class TimePass {
        private boolean revokeEnabled = true;
        private int revokeAfterHours = 3;
        private String applyFrom = "";
        public boolean isRevokeEnabled() { return revokeEnabled; }
        public void setRevokeEnabled(boolean value) { revokeEnabled=value; }
        /** 购买后多少小时回收会员时长，范围 1–720，异常值按 3 小时处理。 */
        public int getRevokeAfterHours() { return revokeAfterHours; }
        public void setRevokeAfterHours(int value) { revokeAfterHours=value; }
        /** ISO-8601 UTC 起始时间；留空表示历史时间套餐订单同样适用。 */
        public String getApplyFrom() { return applyFrom; }
        public void setApplyFrom(String value) { applyFrom=value==null?"":value; }
    }
}
