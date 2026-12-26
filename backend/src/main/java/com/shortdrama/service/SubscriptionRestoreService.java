package com.shortdrama.service;

import java.util.List;
import java.util.Map;

/**
 * 恢复“到期取消”的订阅。
 *
 * <p>只看 Stripe 里仍然是 {@code active}、只是打过 {@code cancel_at_period_end=true} 标记的订阅：
 * 把标记撤销即可恢复续费，本期钱已经付过，不会产生任何扣款，也不需要客户授权。</p>
 *
 * <p>已经真正取消（{@code status=canceled}）的订阅不在处理范围内：Stripe 明确不支持重新激活，
 * 这类只能由商家另行新建订阅，本任务不做任何改动。</p>
 */
public interface SubscriptionRestoreService {
    /** 每日一次的自动恢复，返回本轮成功撤销取消的订阅数。 */
    int restoreDue();

    /** 恢复单条订阅；dryRun 为 true 时只返回计划动作，不请求 Stripe、不写库。 */
    Map<String, Object> restoreOne(String subscriptionId, boolean dryRun);

    /** 当前配置下待恢复的订阅编号（拉取条数受批次限制）。 */
    List<String> pending();
}
