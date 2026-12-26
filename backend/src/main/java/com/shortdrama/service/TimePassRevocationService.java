package com.shortdrama.service;

/**
 * 时间套餐会员时长回收。
 *
 * 购买时间套餐（kind=TIME）满配置的等待时长后，只回收本站的会员时间；
 * 支付端订阅（Stripe 订阅状态、计费周期、是否续费）保持原样，不调用任何支付接口。
 */
public interface TimePassRevocationService {
    /** 回收全部已满等待期的时间套餐时长，返回被改动的记录数（钱包 + Stripe 固定时长权益）。 */
    int revokeDue();

    /** 立即回收指定账户的时间套餐时长（运维与测试用），返回被改动的记录数。 */
    int revokeSubject(String subject);
}
