<script setup>
import { ShieldCheck } from '@lucide/vue'
import { computed, ref } from 'vue'
const props=defineProps({admin:Boolean,brand:String})
const cn=ref(props.admin)
const t=(en,zh)=>cn.value?zh:en
const steps=computed(()=>[
 [t('Identify the transaction','定位原交易'),t('Match the dispute, Charge or PaymentIntent to the original order or subscription invoice. Verify amount, currency, purchase time and the response deadline in Stripe.','用争议、扣款或 PaymentIntent 编号查找原订单或订阅发票，核对金额、币种、交易时间及 Stripe 回应期限。')],
 [t('Check the case type','确认案件类型'),t('Distinguish an inquiry, a prevented case and a formal chargeback. Check refunds and network resolutions before considering any further credit.','区分查询、已阻止的争议和正式拒付。先核对已退款项及卡组织处理结果，避免重复退款。')],
 [t('Review evidence and respond','核实材料并回应'),t('Compare the claim with delivery, activity and support records. The merchant decides whether to accept or challenge an open dispute in Stripe. Verify the evidence before submitting it.','核对交付、使用及客服记录。对于待回应争议，由商户授权人员在 Stripe 决定接受或申诉，提交前复核证据。')],
 [t('Record the outcome','核对处理结果'),t('Confirm the final status and any funds withdrawn or reinstated in Stripe. Check the related subscription separately if future billing is in question.','在 Stripe 核对最终状态、扣款或资金返还。如涉及后续扣费，单独核查对应订阅的状态。')]
])
const evidence=computed(()=>[
 [t('Unrecognized or unauthorized payment','无法识别的付款或未授权交易'),t('Transaction receipt, authentication result such as 3D Secure when available, account access and viewing timestamps. Activity alone does not establish cardholder authorization.','交易收据、可用的 3D Secure 等验证结果、账户访问和观看时间。仅凭账户活动无法证明持卡人授权。')],
 [t('Subscription canceled','订阅取消后仍扣费'),t('Accepted renewal terms, invoice date and billing period, cancellation request and effective date, confirmation and relevant customer messages.','订阅时确认的续费条款、发票日期与账期、取消申请及生效时间、取消确认和相关沟通记录。')],
 [t('Digital service not received','未收到数字服务'),t('Package and delivery date, coin ledger credit or pass activation and expiry, episode access or playback after payment, and any reported access issue.','所购套餐与交付日期、金币入账或会员开通及到期时间、付款后的解锁或播放记录，以及用户反馈的访问问题。')],
 [t('Service not as described','服务与描述不符'),t('Original offer, price, coin quantity or access duration, actual entitlement delivered, and support or remediation records.','购买时的商品说明、价格、金币数量或服务时长、实际交付权益、客服处理或补救记录。')],
 [t('Duplicate payment','重复扣款'),t('Both payment references, amounts and timestamps. Compare the order, invoice, service period and delivery for each payment, including any reversal.','核对两笔付款编号、金额和时间，分别比对订单、发票、服务周期及权益发放情况，并检查是否已冲正。')],
 [t('Refund not received','退款未到账'),t('Refund terms disclosed at purchase, request history, refund amount, timestamp, status, reference and correspondence. Verify the original payment before any further action.','购买时披露的退款政策、退款申请记录、金额、时间、状态、参考号和沟通记录。进一步处理前先核对原付款。')]
])
function printGuide(){window.print()}
</script>
<template>
  <div class="guide" :lang="cn?'zh-CN':'en'" translate="no">
    <div class="tools"><span>{{ brand }} · {{ t('Digital entertainment','数字内容服务') }}</span><div><button @click="cn=!cn">{{ cn?'English':'中文' }}</button> <button v-if="!admin" @click="printGuide">{{ t('Print / PDF','打印 / PDF') }}</button></div></div>
    <div class="intro">
      <span class="pill"><ShieldCheck :size="15" />{{ t('Read-only review','只读审核') }}</span>
      <h1>{{ t('Payment dispute handling','付款争议处理说明') }}</h1>
      <p>{{ t('The service provides short dramas through digital coin purchases, time-limited access passes and subscriptions. Delivery is electronic. No physical goods are shipped.','本站通过金币购买、限时会员及订阅提供短剧观看服务。商品均在线交付，不涉及实物配送。') }}</p>
      <p class="note">{{ t('This page describes the review process and relevant records. Live cases are not connected. No customer information or individual case evidence is displayed.','此页说明处理流程和相关材料。当前未接入实时案件，不展示客户资料或单笔案件证据。') }}</p>
    </div>
    <section>
      <h2>{{ t('Review process','争议处理流程') }}</h2>
      <ol><li v-for="([title,text],i) in steps" :key="i"><span>{{ i+1 }}</span><div><h3>{{ title }}</h3><p>{{ text }}</p></div></li></ol>
    </section>
    <section class="network">
      <h2>{{ t('Card network resolution','卡组织争议预处理') }}</h2>
      <div class="cards">
        <div><h3>Visa · Verifi RDR</h3><p>{{ t('Rapid Dispute Resolution can resolve eligible cases under configured rules before a formal chargeback. Check the resolution and related payment adjustment in Stripe.','开通并配置规则后，符合条件的争议可在正式拒付前通过 RDR 处理。应在 Stripe 核实处理结果及付款调整。') }}</p></div>
        <div><h3>Mastercard · Ethoca</h3><p>{{ t('For supported alerts, check the matching payment, existing credits and the network outcome. Follow the action shown in Stripe for any unresolved case.','对于支持的预警，核对付款、已有退款及卡组织处理结果。仍待处理的案件以 Stripe 显示的操作为准。') }}</p></div>
      </div>
      <small>{{ t('Availability depends on account enrollment, network rules and eligibility. This page does not confirm enrollment in either program or initiate a refund.','服务取决于账户开通情况、卡组织规则和案件资格。此页不代表已开通上述服务，也不会执行退款。') }}</small>
    </section>
    <section><h2>{{ t('Evidence by dispute reason','按争议原因核对材料') }}</h2>
      <p>{{ t('Use only verifiable records relevant to the specific payment. The Stripe case determines which evidence is required.','仅使用与本笔付款相关、可核实的材料。实际必需的证据以 Stripe 案件要求为准。') }}</p>
      <dl><div v-for="([reason,records],i) in evidence" :key="i"><dt>{{ reason }}</dt><dd>{{ records }}</dd></div></dl>
    </section>
    <div class="foot"><span>{{ t('Reference','参考资料') }}</span>
      <a href="https://docs.stripe.com/disputes/responding" rel="noreferrer" target="_blank">{{ t('Responding to disputes','回应争议') }} ↗</a>
      <a href="https://docs.stripe.com/disputes/categories" rel="noreferrer" target="_blank">{{ t('Reason codes','原因码') }} ↗</a>
      <a href="https://stripe.com/payments/dispute-management" rel="noreferrer" target="_blank">{{ t('Dispute prevention','争议预防') }} ↗</a>
    </div>
  </div>
</template>
<style scoped>
.guide{max-width:1100px;margin:auto;color:var(--night-ink,#152642);line-height:1.6}
.tools,.foot{display:flex;align-items:center;gap:12px;flex-wrap:wrap;font-size:13px;color:var(--night-text,#576884);padding:19px 0}.tools{justify-content:space-between}
.guide .intro,.guide section{border-radius:16px;background:var(--night-surface,#fff);border:1px solid var(--night-line,#dfe5f0);padding:26px 30px;margin:0 0 16px}
.guide .intro{background:var(--night-surface,#fff);padding:26px 30px;border:1px solid var(--night-line,#e3e8f0)}
.guide .intro h1{color:var(--night-ink,#17223a);margin:12px 0 8px;font:650 clamp(22px,2.2vw,28px)/1.3 'Segoe UI',sans-serif;letter-spacing:-.4px}
.guide .intro p{color:var(--night-muted,#5f6c81);font-size:14px;max-width:80ch}
.guide .intro .note{font-size:13px;margin:12px 0 0}
.guide .intro .pill{display:inline-flex;align-items:center;gap:6px;border:0;background:var(--night-success-soft,#e6f8f2);color:var(--night-success,#0b6d56);border-radius:7px;padding:4px 9px;font-size:12px;font-weight:600}
.guide h2,.guide h3{color:var(--night-ink,#152642);letter-spacing:0;margin:0;font:650 17px/1.45 'Segoe UI',sans-serif}.guide h3{font-size:15px}
.guide p,.guide dd,.guide small{color:var(--night-text,#4b5e7b);font-size:14px;line-height:1.62;margin:6px 0 0}.guide small{font-size:13px;display:block}
.guide ol,.guide .cards{list-style:none;display:grid;grid-template-columns:1fr 1fr;gap:20px 30px;padding:0;margin:18px 0 0}
.guide li{display:flex;gap:12px;align-items:flex-start}.guide li>span{flex:none;color:var(--night-accent,#4055bc);font-weight:650;display:grid;place-items:center;border-radius:50%;background:var(--night-info-soft,#ecf1ff);width:29px;height:29px}
.guide .cards{margin:16px 0;gap:14px}.cards>div{padding:16px 18px;border-radius:10px;background:var(--night-raised,#f4f6fa)}
.guide dl{margin:16px 0 0}.guide dl>div{display:grid;grid-template-columns:28% 1fr;gap:22px;border-top:1px solid var(--night-line,#e3e8f2);padding:14px 0}.guide dt{font-weight:650}.guide dd{margin:0}
.guide .cards>div{overflow-wrap:anywhere;min-width:0}
.guide dl>div{grid-template-columns:28% minmax(0,1fr)}
@media(max-width:740px){.guide ol,.guide .cards,.guide dl>div{grid-template-columns:1fr}.guide dl>div{gap:4px}.guide section,.guide .intro{padding:20px}.foot{flex-direction:column;align-items:start}}
@media print{.guide .tools,.guide .pill{display:none}.guide .intro,.guide section{border:0;padding:5px 0;margin:0 0 12px;background:var(--night-surface,white)!important}.guide .intro h1,.guide .intro p,.guide .intro .note{color:var(--night-ink,#14243e)}.guide dl>div,.guide li,.guide .cards>div{break-inside:avoid}.guide p,.guide dd,.guide dt,.guide .intro p{font-size:11px}.guide h2{break-after:avoid}}
</style>
