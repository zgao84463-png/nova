<script setup>
import { ref, onMounted, onBeforeUnmount, computed } from 'vue'
import { ChevronRight } from '@lucide/vue'
import StudioDialog from './StudioDialog.vue'
import AdminPagination from './AdminPagination.vue'
import StripeOrderDiagnosis from './StripeOrderDiagnosis.vue'
import { adminDate } from './admin-time.js'
import { metricTone } from './admin-metrics.js'
import { money, rate, receiptTiming, settlementOptions } from './stripe-monitor.js'

const props = defineProps({ api:Function, range:Object, stripeOnly:Boolean, stage:{type:String,default:'initial'} })
// An in-flight dashboard refresh can finish after this dialog opens at midnight.
const {from, to, currency} = props.range
const heading=computed(()=>({initial:'初始支付失败明细',all:'全部失败明细',renewal:'续费失败明细',other:'其他事件明细'})[props.stage])
defineEmits(['close'])
const result=ref(null), selected=ref(null), busy=ref(false), error=ref('')
const renewal=props.stage==='renewal'
const views=[['events','逐条事件'],renewal ? ['invoices','按账单合并'] : ['orders','按订单合并'],['repeated','仅多次失败']]
const view=ref('events'), settlement=ref('all'), summary=ref(null)
const grouped=computed(()=>view.value!=='events')
function changeView(next, filter='all') {
  if (next===view.value && filter===settlement.value) return
  const size=result.value?.size || lastSize || 20
  if (view.value!==next) {
    summary.value=null
    view.value=next
  }
  settlement.value=filter
  result.value=null
  load(1,size)
}
let request, lastPage, lastSize
async function load(page=1, size=result.value?.size || 20) {
  request?.abort()
  lastPage=page
  lastSize=size
  const owner=request=new AbortController()
  busy.value=true
  error.value=''
  selected.value=null
  try {
    const query=new URLSearchParams({from,to,currency,stripeOnly:props.stripeOnly,page,size,stage:props.stage,view:view.value})
    if (grouped.value) query.set('settlement',settlement.value)
    const endpoint=props.stage==='initial' && !grouped.value?'initial':'records'
    const next=await props.api('/api/admin/stripe-monitor/'+endpoint+'?'+query,{signal:owner.signal})
    if (owner.signal.aborted) return
    if (grouped.value && (next.view!==view.value || (next.settlement ?? 'all')!==settlement.value))
      throw new Error('合并视图已变更，请刷新监控后重试')
    summary.value=grouped.value ? next.summary : null
    result.value=next
  } catch(e) {
    if (!owner.signal.aborted) error.value=e.message || '读取明细失败'
  } finally {
    if (!owner.signal.aborted) busy.value=false
  }
}
onMounted(()=>load())
onBeforeUnmount(()=>request?.abort())
</script>
<template>
  <StudioDialog :title="heading" size="wide" stable :error="error" @close="$emit('close')"
    :subtitle="from+' 至 '+to+' · UTC−7 · '+currency+(stripeOnly?' · 仅看回调':'')">
    <div v-if="renewal || stage==='initial'" class="invoice-views" role="group" :aria-label="renewal?'续费查看方式':'初始支付查看方式'">
      <button v-for="[key,label] in views" :key="key"
        type="button" :aria-pressed="view===key" @click="changeView(key)">{{ label }}</button>
    </div>
    <template v-if="summary">
      <div class="receipt-filters" role="group" aria-label="本站入账状态">
        <button v-for="option in settlementOptions(summary,renewal)" :key="option.id" type="button"
          :aria-pressed="settlement===option.id" @click="changeView(view,option.id)">
          {{ option.label }}
          <strong :data-metric="metricTone(option.tone,option.count)">{{ option.count }}</strong>
        </button>
      </div>
      <div class="receipt-total">
        <span>全部{{ renewal?'账单':'订单' }}入账占比 <strong>{{ rate(summary.paid,summary.groupsTotal) }}</strong></span>
        <span>合计入账 <strong>{{ money(summary.paidAmount,currency) }}</strong></span>
        <details>
          <summary>如何核对入账</summary>
          <p>日期按失败时间筛选。占比和金额按当前合并视图的全部{{ renewal?'账单':'订单' }}统计，不受入账筛选和分页影响。每笔只计一次，包含选期之后的入账，未扣退款和手续费。</p>
          <p>{{ renewal?'按当期发票、订阅和原订单关联本站收款记录。':'按同一订单核对本站收款记录，浏览器上报的失败原因未经核验。' }}未匹配时，仍可能已在 Stripe 支付。入账记录不能说明哪次尝试促成了支付。</p>
        </details>
      </div>
    </template>
    <div class="initial-stats">
      <span v-if="grouped && result" aria-live="polite">{{ result.total }} {{ renewal?'张账单':'笔订单' }} · {{ result.events }} 条失败事件</span>
      <span v-else-if="result">{{ result.total }} 条记录 · {{ result.orders }} 笔订单<template v-if="result.invoices"> · {{ result.invoices }} 张续费账单</template></span>
      <small v-if="grouped">{{ view==='repeated' ? '仅含期间内至少两条失败记录。' : '' }}显示最近一次失败。无有效{{ renewal?'账单':'订单' }}编号的记录见「逐条事件」。</small>
      <small v-else>{{ stage==='renewal' ? '续费按当期账单核对。原订阅已支付，不代表本期续费已到账。' : '仅在展开该笔详情时向 Stripe 核对。后续付款成功的订单也会保留失败记录。' }}</small>
    </div>
    <p v-if="busy" role="status">正在读取失败记录…</p>
    <button v-else-if="error" class="admin-secondary" type="button" @click="load(lastPage,lastSize)">重试</button>
    <p v-if="result && !result.total">当前筛选范围内没有记录。</p>
    <div v-for="item in result?.items" :key="item.failureId" class="initial-order">
      <div class="initial-line">
        <div><strong>{{ item.reason || '未提供明确原因' }}</strong>
          <span v-if="grouped" class="event-count">{{ item.eventCount }} 条失败</span>
          <small v-if="grouped && item.eventCount>1">首次 {{ adminDate(item.firstAt) }}</small>
          <small>{{ grouped?'最近 · ':'' }}{{ item.source==='BROWSER'?'浏览器上报 · 未核验':'Stripe 回调' }} · {{ adminDate(item.atTime) }}</small></div>
        <div>
          <template v-if="grouped && summary">
            <strong v-if="item.paidAt" :data-metric="metricTone('income',item.paidAmount)">本站已入账 {{ money(item.paidAmount,currency) }}</strong>
            <strong v-else data-metric="warning">未匹配入账</strong>
            <small v-if="item.paidAt">{{ adminDate(item.paidAt) }} <em>{{ receiptTiming(item,to) }}</em></small>
            <small>{{ renewal?'本期尝试金额':'失败记录金额' }} {{ money(item.amount,currency) }}</small>
          </template>
          <span v-else>{{ money(item.amount,currency) }} · {{ item.stage==='RENEWAL' ? '续费账单' : item.status==='PAID'?'已支付':'未支付' }}</span>
          <small v-if="item.attemptCount">账单尝试次数 {{ item.attemptCount }}</small>
          <small v-if="item.nextRetryAt">当时计划重试 {{ adminDate(item.nextRetryAt) }}</small>
          <small>{{ item.orderId ? (item.stage==='RENEWAL'?'原订单 ':'订单 ')+item.orderId : '未关联订单' }}</small></div>
        <button v-if="item.orderId" type="button" :disabled="busy" :aria-expanded="selected===item.failureId"
          @click="selected=selected===item.failureId?null:item.failureId">{{ selected===item.failureId?'收起':'详情' }}<ChevronRight :size="15"/></button>
      </div>
      <StripeOrderDiagnosis v-if="selected===item.failureId" :api="api" :order-id="item.orderId" :mode="item.mode" :failure-id="item.failureId"/>
    </div>
    <template v-if="result" #footer>
      <AdminPagination :page="result.page" :total="result.total" :size="result.size" :busy="busy" @update:page="load($event)" @update:size="load(1,$event)" />
    </template>
  </StudioDialog>
</template>
<style scoped>
.invoice-views{display:flex;flex-wrap:wrap;gap:6px;margin-bottom:12px}
.invoice-views button{border:1px solid var(--ui-line);color:var(--ui-muted);background:var(--ui-paper);border-radius:8px;padding:7px 10px;font-size:13px;cursor:pointer}
.invoice-views button[aria-pressed=true]{color:var(--ui-accent);border-color:var(--ui-accent);background:var(--ui-tint);font-weight:600}
.receipt-filters{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:8px}
.receipt-filters button{display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;gap:4px;padding:10px 14px;border-radius:10px;background:var(--ui-paper);border:1px solid var(--ui-line);color:var(--ui-ink);font:inherit;cursor:pointer}
.receipt-filters button[aria-pressed=true]{background:var(--ui-tint);border-color:var(--ui-accent)}
.receipt-filters strong{font-size:20px;color:var(--metric-ink)}
.receipt-total{display:flex;align-items:baseline;flex-wrap:wrap;gap:6px 16px;color:var(--ui-muted);font-size:13px;margin:12px 0}
.receipt-total strong{color:var(--ui-ink)}
.receipt-total summary{list-style:revert;color:var(--ui-accent);cursor:pointer}
.receipt-total p{margin:6px 0 0}
.initial-line strong[data-metric]{color:var(--metric-ink)}
.initial-line em{color:var(--ui-warning);font-style:normal}
@media(max-width:660px){.receipt-filters{gap:5px}.receipt-filters button{font-size:12px;flex-direction:column;padding:7px 2px;gap:0}.receipt-filters strong{font-size:17px}.receipt-total{gap:4px 10px;margin:9px 0;font-size:12px}}
.event-count{display:inline-block;font-size:12px;color:var(--ui-accent);background:var(--ui-tint);border-radius:5px;padding:2px 6px;margin-left:6px}
@media(max-width:480px){.invoice-views{gap:4px}.invoice-views button{flex:1;padding:8px 1px;font-size:12px;white-space:nowrap}}
.initial-order{border-bottom:1px solid var(--ui-line)}
.initial-stats,.initial-line{display:flex;align-items:center;gap:8px;flex-wrap:wrap;font-size:14px}
.initial-stats{padding:10px;background:var(--ui-wash);border-radius:8px}
.initial-stats span{font-weight:650}
.initial-line{display:grid;grid-template-columns:1fr 1fr auto;padding:12px 0;overflow-wrap:anywhere}
.initial-line>*{min-width:0}
.initial-line strong{color:var(--ui-ink)}
.initial-line small,.initial-stats small{display:block;font-size:12px;color:var(--ui-muted);margin-top:3px}
.initial-line button{cursor:pointer;border:none;background:var(--ui-tint);color:var(--ui-accent);font-size:13px;padding:7px 10px;border-radius:7px;display:flex;align-items:center}
.initial-line button[aria-expanded=true] svg{transform:rotate(90deg)}
@media(max-width:660px){.initial-line{grid-template-columns:minmax(0,1fr) auto}.initial-line button{grid-column:2;grid-row:1/3}.initial-line div{grid-column:1}}
</style>
