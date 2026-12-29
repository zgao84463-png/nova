<script setup>
import { metricTone, fieldTone } from './admin-metrics.js'
import { computed } from 'vue'
import {
  ArrowUpRight, ChartPie, CirclePlay, LogIn, MousePointerClick, PanelTopOpen,
  UserRoundCheck, Users, Wallet
} from '@lucide/vue'

const props = defineProps({
  summary: Object, currency: String, periodLabel: String,
  initialPaymentsOnly: Boolean, canInspect: Boolean
})
defineEmits(['inspect'])
const activity = [
  ['访问次数', 'visits', MousePointerClick, '次'],
  ['去重访客', 'visitors', Users, '人'],
  ['播放次数', 'views', CirclePlay, '次'],
  ['套餐弹窗', 'paywalls', PanelTopOpen, '次'],
  ['登录/注册弹窗', 'loginPopupViews', LogIn, '次'],
  ['正式注册人数', 'registrations', UserRoundCheck, '人']
]
const conversions = [
  ['提交订单', 'orders', '续订提交', 'submittedRenewalOrders', '笔', '按下单日查看提交订单'],
  ['成交订单', 'paidOrders', '续订成交', 'paidRenewalOrders', '笔', '按到账日查看成交订单'],
  ['付费用户', 'paidUsers', '续订付费用户', 'paidRenewalUsers', '人', '']
]
const num = n => n == null ? '—' : Number(n).toLocaleString('zh-CN')
const count = key => props.summary ? num(props.summary[key] ?? 0) : '—'
const moneyFormat = computed(() => new Intl.NumberFormat('en-US', {style:'currency', currency:props.currency}))
const money = n => n == null ? '—' : moneyFormat.value.format(n / 100)
const split = computed(() => props.initialPaymentsOnly ? null : props.summary?.renewalBreakdown)
const billCount = computed(() => split.value ? split.value.selectedCurrent + split.value.selectedPrior : 0)
// Only usable as an order total if every order is represented by one distinct bill.
const oneToOne = computed(() => billCount.value === Number(props.summary?.paidRenewalOrders || 0))
const currentShare = computed(() => billCount.value ? 100 * split.value.selectedCurrent / billCount.value : 0)
</script>

<template>
  <div class="traffic-overview">
    <div class="analytics-money" :class="{solo: initialPaymentsOnly}">
      <section class="report-panel revenue">
        <div class="revenue-top">
          <div class="amount" :data-metric="metricTone('income',summary?.revenueMinor)">
            <h2><Wallet :size="18" />业务成交金额 <small>{{ currency }}</small></h2>
            <strong>{{ summary ? money(summary.revenueMinor || 0) : '—' }}</strong>
          </div>
          <div class="unit-metric">
            <span>客单价</span>
            <b :data-metric="metricTone('income',summary?.paidOrders ? summary.revenueMinor : null)">{{ summary?.paidOrders ? money(summary.revenueMinor / summary.paidOrders) : '—' }}</b>
          </div>
          <div class="unit-metric">
            <span>访客付费比例</span>
            <b :data-metric="metricTone('rate',summary?.visitors ? summary.paidUsers : null)">{{ summary?.visitors ? (100 * (summary.paidUsers || 0) / summary.visitors).toFixed(2) + '%' : '—' }}</b>
          </div>
        </div>
        <p v-if="summary" class="visitor-basis">
          {{count('paidUsers')}} 个到账付费账户 ÷ {{count('visitors')}} 位去重访客。按到账日统计，可能包含早前到访或下单的账户，比例可能超过 100%。
          <button v-if="canInspect" type="button" @click="$emit('inspect',true)">查看到账明细</button>
        </p>
        <div class="order-counts">
          <component v-for="[label,key,sub,subKey,unit,hint] in conversions" :key="key"
            :is="canInspect && hint ? 'button' : 'div'" class="order-count" :data-metric="fieldTone(key,summary?.[key])"
            :type="canInspect && hint ? 'button' : undefined"
            :title="canInspect && hint ? hint : undefined"
            @click="canInspect && hint && $emit('inspect',key==='paidOrders')">
            <span>{{ label }}<ArrowUpRight v-if="canInspect && hint" :size="15" aria-hidden="true" /></span>
            <strong>{{ count(key) }} <small>{{ unit }}</small></strong>
            <span v-if="!initialPaymentsOnly" class="sub-count">{{ sub }} <b :data-metric="fieldTone(key,summary?.[subKey])">{{ count(subKey) }}</b></span>
          </component>
        </div>
      </section>
      <section v-if="!initialPaymentsOnly" class="report-panel receipts">
        <header><h2><ChartPie :size="18" />续订到账构成</h2><span>按到账日 · 当前筛选</span></header>
        <div v-if="split" class="receipt-chart">
          <div class="donut">
            <svg viewBox="0 0 120 120" aria-hidden="true">
              <circle cx="60" cy="60" r="53" fill="none" pathLength="100" stroke-width="11"
                :stroke="billCount ? 'var(--prior)' : 'var(--track)'" />
              <circle v-if="currentShare" cx="60" cy="60" r="53" fill="none" pathLength="100" stroke-width="11"
                stroke="var(--current)" :stroke-dasharray="currentShare + ' 100'" transform="rotate(-90 60 60)" />
            </svg>
            <div><strong :data-metric="metricTone('orders',billCount)" :class="{wide:billCount>=1000}">{{ num(billCount) }}</strong><span>{{ oneToOne ? '续订成交' : '去重账单' }}</span></div>
          </div>
          <div class="receipt-legend">
            <div class="current-arrivals">
              <span>{{ periodLabel }}发起、{{ periodLabel }}到账</span>
              <strong :data-metric="metricTone('orders',split.selectedCurrent)">{{ num(split.selectedCurrent) }} <small>笔</small></strong>
              <small>计入{{ periodLabel }}续订成功率</small>
            </div>
            <div class="prior-arrivals">
              <span>往期发起、{{ periodLabel }}到账</span>
              <strong :data-metric="metricTone('orders',split.selectedPrior)">{{ num(split.selectedPrior) }} <small>笔</small></strong>
              <small>不计入{{ periodLabel }}续订成功率</small>
            </div>
          </div>
        </div>
        <p v-else class="admin-hint">{{ summary ? '暂无续订拆分数据' : '—' }}</p>
      </section>
    </div>
    <section class="report-panel activity" aria-label="访问与行为">
      <div v-for="[label,key,icon,unit] in activity" :key="key" :data-metric="fieldTone(key,summary?.[key])">
        <span><component :is="icon" :size="16" aria-hidden="true" />{{ label }}</span>
        <strong>{{ key==='loginPopupViews' ? num(summary?.[key]) : count(key) }} <small>{{ unit }}</small></strong>
      </div>
    </section>
  </div>
</template>

<style scoped>
.traffic-overview{container:overview / inline-size;min-width:0;color:var(--ink);font-variant-numeric:tabular-nums}
.analytics-money{display:grid;grid-template-columns:minmax(0,1.25fr) minmax(0,1fr);gap:16px}
.report-panel{border:1px solid var(--line);background:var(--paper);border-radius:16px;padding:clamp(18px,2cqi,28px);min-width:0;box-shadow:0 2px 5px #15234c04}
.revenue{background:color-mix(in srgb,var(--grass-3) 61%,var(--paper))}
.receipts{background:color-mix(in srgb,var(--plum-3) 50%,var(--paper))}
.receipt-legend strong[data-metric]{color:var(--metric-ink)}
.report-panel h2,.order-count>span,.activity span,.receipts header{display:flex;align-items:center;gap:8px}
.report-panel h2{font-size:16px;font-weight:650;margin:0;letter-spacing:0}
.report-panel h2 svg,.order-count svg{color:var(--accent)}
.report-panel small,.sub-count,.unit-metric span,.receipts header>span,.donut span{font-size:13px;font-weight:400;color:var(--muted);letter-spacing:0}
.revenue-top,.order-counts{display:grid;align-items:center;grid-template-columns:minmax(0,1.75fr) minmax(0,1fr) minmax(0,1fr);gap:12px}
.amount strong{display:block;letter-spacing:-.04em;font-size:clamp(29px,3.2cqi,40px);font-weight:680;line-height:1.16;margin-top:10px;overflow-wrap:anywhere}
.amount small{font-size:12px;letter-spacing:.02em}
.unit-metric{display:grid;gap:9px;align-self:end;padding-bottom:3px;overflow-wrap:anywhere}
.unit-metric b{font-size:clamp(17px,1.6cqi,21px);font-weight:620;letter-spacing:-.02em}
.order-counts{grid-template-columns:repeat(3,minmax(0,1fr));padding-top:17px;margin-top:19px;border-top:1px solid var(--line);gap:0}
.order-counts .order-count{font:inherit;display:grid;gap:5px;justify-items:start;text-align:left;min-width:0;padding:0 10px 0 clamp(12px,2cqi,36px);background:none;border:0;color:var(--ink);overflow-wrap:anywhere}
.order-counts .order-count:first-child{padding-left:0}
.order-counts .order-count:last-child{padding-right:0}
.order-count+.order-count,.activity>div+div{border-left:1px solid var(--line)}
.order-count>span:first-child,.activity span{font-size:14px;color:var(--muted);gap:5px}
.order-counts button:hover>span:first-child{text-decoration:underline;text-underline-offset:3px}
.order-count strong,.activity strong,.receipt-legend strong,.donut strong{font-size:clamp(24px,2.1cqi,30px);line-height:1.25;font-weight:650;letter-spacing:-.025em}
.sub-count b{font-weight:600;color:var(--metric-ink,var(--ink))}
.receipts{display:flex;flex-direction:column}
.receipts header{justify-content:space-between;flex-wrap:wrap;row-gap:4px}
.receipt-chart{flex:1;display:grid;align-items:center;grid-template-columns:minmax(106px,31%) 1fr;gap:clamp(16px,2.3cqi,40px);margin-top:14px}
.donut{position:relative;display:grid;place-items:center;max-width:170px;width:100%;justify-self:center}
.donut svg{display:block;width:100%}
.donut div{position:absolute;text-align:center;display:grid;gap:3px;max-width:82%}
.donut svg{aspect-ratio:1}
.donut{container-type:inline-size}
.donut strong{font-size:clamp(20px,24cqi,36px)}
.donut .wide{font-size:clamp(14px,17cqi,30px)}
.receipt-legend>div{display:grid;grid-template-columns:1fr auto;gap:4px 8px;align-items:center;position:relative;padding:14px 0 14px 17px}
.receipt-legend>div:before{content:'';position:absolute;top:20px;left:0;width:9px;height:9px;background:var(--current);border-radius:50%}
.receipt-legend .prior-arrivals{border-top:1px solid var(--line)}
.receipt-legend .prior-arrivals:before{background:var(--prior)}
.receipt-legend span{font-weight:550;font-size:14px;line-height:1.5}
.receipt-legend strong{grid-column:2;grid-row:1/3}
.receipt-legend strong small{font-size:14px}
.activity{display:grid;grid-template-columns:repeat(6,minmax(0,1fr));padding-block:18px;margin-top:16px}
.activity>div{display:grid;gap:8px;padding-left:clamp(12px,2cqi,42px);overflow-wrap:anywhere}
.activity>div:first-child{padding-left:0}
.activity span{gap:7px}
.activity strong{font-size:clamp(22px,1.85cqi,27px)}
.analytics-money.solo{grid-template-columns:minmax(0,1fr)}
.solo .revenue{display:grid;grid-template-columns:1fr 1fr;gap:22px}
.solo .order-counts{padding:0 0 0 22px;margin:0;border-top:0;border-left:1px solid var(--line)}
@container overview (min-width:1450px){
 .report-panel h2{font-size:18px}
 .order-count>span:first-child,.activity span,.receipt-legend span{font-size:16px}
 .report-panel small,.sub-count,.unit-metric span,.receipts header>span,.donut span{font-size:14px}
}
@container overview (max-width:1020px){
 .report-panel{padding:18px}
 .analytics-money{grid-template-columns:minmax(0,1.15fr) minmax(0,1fr);gap:12px}
 .receipt-chart{gap:12px}
 .receipt-legend>div{padding-left:14px;column-gap:4px}
 .receipt-legend>div:before{width:7px;height:7px}
 .activity>div{padding-left:12px}
 .activity span,.receipt-legend span{font-size:13px;gap:5px}
 .sub-count,.receipt-legend small,.receipts header>span{font-size:12px}
}
@container overview (max-width:854px){
 .analytics-money{grid-template-columns:1fr}
 .receipt-chart{grid-template-columns:minmax(94px,20%) 1fr;gap:20px}
 .donut{max-width:115px}
 .receipt-legend{display:grid;grid-template-columns:1fr 1fr;gap:10px}
 .receipt-legend>div{grid-template-columns:1fr;gap:4px;padding-block:0}
 .receipt-legend>div:before{top:6px}
 .receipt-legend .prior-arrivals{border:0}
 .receipt-legend strong{grid-column:1;grid-row:auto}
 .activity{grid-template-columns:repeat(3,minmax(0,1fr));row-gap:20px;margin-top:12px}
 .activity>div:nth-child(4){border:0;padding-left:0}
 .solo .revenue{display:block}
 .solo .order-counts{margin-top:16px;padding:15px 0 0;border:0;border-top:1px solid var(--line)}
}
@container overview (max-width:520px){
 .report-panel{padding:16px}
 .revenue-top{grid-template-columns:repeat(2,minmax(0,1fr));gap:12px}
 .amount{grid-column:1/-1}
 .unit-metric{display:flex;align-items:baseline;gap:5px;padding:0;flex-wrap:wrap}
 .unit-metric span{font-size:12px}
 .unit-metric b{font-size:15px}
 .order-counts{margin-top:13px;padding-top:13px}
 .order-counts .order-count{padding:0 3px 0 9px;gap:4px}
 .order-count>span:first-child{font-size:13px;gap:2px}
 .order-count strong{font-size:22px}
 .order-count>span.sub-count{gap:3px;font-size:12px;flex-wrap:wrap}
 .receipt-chart{grid-template-columns:minmax(86px,28%) 1fr;gap:14px;margin-top:8px}
 .receipt-legend{grid-template-columns:1fr;gap:0}
 .receipt-legend>div{grid-template-columns:1fr auto;padding-block:10px;gap:1px 4px;align-items:center}
 .receipt-legend>div:before{top:16px}
 .receipt-legend .prior-arrivals{border-top:1px solid var(--line)}
 .receipt-legend strong{grid-column:2;grid-row:1/3;font-size:21px}
 .receipt-legend strong small,.donut span{font-size:12px}
 .donut strong{font-size:22px}
 .activity{row-gap:16px}
 .activity>div{gap:5px;padding-left:10px}
 .activity span{font-size:12px;gap:4px}
 .activity strong{font-size:19px}
 .activity svg{display:none}
}
@container overview (max-width:350px){
 .report-panel{padding:13px}
 .receipt-chart{grid-template-columns:1fr}
 .donut{display:flex;max-width:none;gap:8px;margin:5px 0 0}
 .donut svg{width:38px}
 .donut div{position:static;display:flex;align-items:center;gap:6px;flex-direction:row-reverse}
 .donut strong{font-size:20px}
 .order-counts .order-count{padding-left:6px}
 .order-count>span:first-child{font-size:12px}
 .order-count>span.sub-count{flex-direction:column;align-items:start}
 .activity{grid-template-columns:repeat(2,minmax(0,1fr))}
 .activity>div:nth-child(odd){border:0;padding-left:0}
 .activity>div:nth-child(even){border-left:1px solid var(--line);padding-left:14px}
 .activity svg{display:block}
}
.visitor-basis{margin:8px 0;font-size:13px;line-height:1.55;color:var(--ui-muted)}
.visitor-basis button{font:inherit;color:var(--ui-accent);background:none;border:0;text-decoration:underline;cursor:pointer}
</style>
