<script setup>
import { computed } from 'vue'
import { Info, ChevronDown } from '@lucide/vue'

const props = defineProps({ summary: { type: Object, required: true } })
const bills = computed(() => props.summary.renewalOrders)
const split = computed(() => props.summary.renewalBreakdown)
const thresholds = computed(() => props.summary.renewalSuccess)
const num = n => Number(n).toLocaleString('zh-CN')
const percent = n => bills.value.attempts ? (100 * n / bills.value.attempts).toFixed(2) + '%' : '—'
// 上方成交按订单计，成功率按账单计。两者取交集后才能解释跨期和筛选差异。
const extraOrders = computed(() => Number(props.summary.paidRenewalOrders || 0) - split.value.selectedCurrent - split.value.selectedPrior)
const outside = computed(() => bills.value.paid - split.value.selectedCurrent)
</script>

<template>
  <section class="renewal-analysis">
    <div v-if="split && (outside || split.priorPaid !== split.selectedPrior || extraOrders)" class="reconcile-alert">
      <Info :size="16" /><div>
        <p v-if="outside || split.priorPaid !== split.selectedPrior">全站另有 {{ num(outside + split.priorPaid - split.selectedPrior) }} 笔到账账单未匹配上方筛选，其中本期发起 {{ num(outside) }} 笔、往期发起 {{ num(split.priorPaid - split.selectedPrior) }} 笔。</p>
        <p v-if="extraOrders">另有 {{ num(extraOrders) }} 笔订单因账单去重或不属于本期 Stripe 到账账单，未单独计入。</p>
      </div>
    </div>
    <div class="threshold-heading">
      <h3>续订成功次数分布</h3><span>按原始订单去重 · 分母 {{ num(bills.attempts) }} 笔发起账单</span>
    </div>
    <div v-if="bills.attempts" class="thresholds">
      <div v-for="row in thresholds" :key="row.cycle" class="threshold" :class="{empty: !row.paid}">
        <span>至少 {{ row.cycle }} 次</span>
        <strong>{{ percent(row.paid) }}</strong>
        <span>{{ num(row.paid) }} 单</span>
        <div class="track" aria-hidden="true"><i :style="{width: percent(row.paid)}"></i></div>
      </div>
    </div>
    <p v-else>本期没有新发起的续订账单，成功率和各档占比暂无数据。</p>
    <div class="analysis-notes">
      <p v-if="split && (split.repeatPaid || split.unlinkedPaid)">本期发起并到账的 {{ num(bills.paid) }} 笔中，{{ num(split.repeatPaid) }} 笔为同一原单的后续成功，{{ num(split.unlinkedPaid) }} 笔无法关联原单，共计 {{ num(thresholds[0].paid) }} 个不同原单。</p>
      <details>
        <summary><Info :size="15" />续订成交对账与统计口径<ChevronDown :size="14" /></summary>
        <div>
          <p v-if="split">上方筛选范围内成交 <b>{{ num(summary.paidRenewalOrders || 0) }} 笔</b>，对应本期发起 <b>{{ num(split.selectedCurrent) }}</b> 笔、往期发起 <b>{{ num(split.selectedPrior) }}</b> 笔 Stripe 账单。</p>
          <p>成功率只统计本期首次尝试扣款的账单，同一账单重试只算一次。<template v-if="bills.attempts">期内到账 <b>{{ num(bills.paid) }} 笔</b>，截至期末未到账 {{ num(bills.attempts - bills.paid) }} 笔。</template></p>
          <p v-if="bills.attempts">仅累计本期发起且本期到账的续订。成功 2 次的原单在「至少 1 次」和「至少 2 次」各计 1 单，各档不可相加。<template v-if="summary.unclassifiedRenewalOrders">有 {{ num(summary.unclassifiedRenewalOrders) }} 笔发起账单无法关联原单，仍计入分母。</template></p>
        </div>
      </details>
    </div>
  </section>
</template>

<style scoped>
.renewal-analysis{min-width:0;font-size:13px;line-height:1.55;color:var(--muted);margin-top:20px;padding-top:18px;border-top:1px solid var(--line)}
.threshold-heading,.reconcile-alert,summary{display:flex;align-items:center;gap:7px}
.threshold-heading{flex-wrap:wrap;gap:4px 12px;margin-bottom:13px}
.threshold-heading h3{font-size:15px;font-weight:650;margin:0;color:var(--ink)}
.renewal-analysis p{margin:0}
.renewal-analysis p+p{margin-top:5px}
.reconcile-alert{padding:10px 12px;color:var(--night-warning,#8d5315);background:var(--night-warning-soft,#fff7e8);border-radius:9px;margin-bottom:15px;align-items:flex-start}
.reconcile-alert svg{flex-shrink:0;margin-top:2px}
.thresholds{display:grid;grid-template-columns:repeat(auto-fit,minmax(105px,1fr));gap:8px}
.threshold{display:grid;grid-template-columns:1fr auto;gap:3px;padding:11px 13px 13px;background:var(--wash);border-radius:9px;align-items:baseline}
.threshold strong{grid-column:1/-1;font-size:clamp(17px,1.5cqi,22px);font-weight:650;color:var(--accent);letter-spacing:-.02em}
.threshold span:nth-of-type(2){grid-column:2;grid-row:1;font-size:12px}
.threshold.empty strong{color:var(--muted);font-weight:500}
.track{grid-column:1/-1;height:4px;background:var(--night-line,#e0e5ee);border-radius:4px;overflow:hidden;margin-top:4px}
.track i{display:block;height:100%;background:var(--current)}
.analysis-notes{margin-top:13px;display:flex;align-items:baseline;gap:8px 16px;flex-wrap:wrap}
.analysis-notes details{margin-left:auto}
.analysis-notes details[open]{flex-basis:100%}
summary{cursor:pointer;list-style:none;justify-content:flex-end;color:var(--accent);width:fit-content;margin-left:auto}
summary::-webkit-details-marker{display:none}
details[open] summary svg:last-child{transform:rotate(180deg)}
.analysis-notes details div{margin-top:10px;padding:12px 14px;border-radius:9px;background:var(--wash)}
@container traffic (min-width:1450px){
 .threshold-heading h3{font-size:16px}
 .renewal-analysis,.threshold span:nth-of-type(2){font-size:14px}
}
@container traffic (max-width:980px){
 .threshold{padding:10px}
 .thresholds{grid-template-columns:repeat(auto-fit,minmax(95px,1fr))}
 .threshold span{font-size:12px}
}
@container traffic (max-width:770px){
 .thresholds{display:block}
 .threshold{display:grid;grid-template-columns:68px minmax(0,1fr) 58px 70px;gap:6px;background:none;border-radius:0;padding:8px 0;align-items:center}
 .threshold+.threshold{border-top:1px solid var(--line)}
 .threshold span:nth-of-type(2){grid-column:3;text-align:right;font-size:13px}
 .threshold strong{grid-column:4;text-align:right;font-size:14px}
 .track{grid-row:1;grid-column:2;margin:0}
 .threshold-heading{margin-bottom:6px}
 .threshold-heading span{font-size:12px}
}
@container traffic (max-width:350px){
 .threshold{grid-template-columns:58px minmax(0,1fr) 48px 63px;gap:4px}
}
</style>
