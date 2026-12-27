<script setup>
import { ref, onMounted, onBeforeUnmount, computed } from 'vue'
import { ChevronRight } from '@lucide/vue'
import StudioDialog from './StudioDialog.vue'
import AdminPagination from './AdminPagination.vue'
import StripeOrderDiagnosis from './StripeOrderDiagnosis.vue'
import { adminDate } from './admin-time.js'
import { money } from './stripe-monitor.js'

const props = defineProps({ api:Function, range:Object, stripeOnly:Boolean, stage:{type:String,default:'initial'} })
// An in-flight dashboard refresh can finish after this dialog opens at midnight.
const {from, to, currency} = props.range
const heading=computed(()=>({initial:'初始支付失败明细',all:'全部失败明细',renewal:'续费失败明细',other:'其他事件明细'})[props.stage])
defineEmits(['close'])
const result=ref(null), selected=ref(null), busy=ref(false), error=ref('')
const view=ref('events')
const grouped=computed(()=>view.value!=='events')
function changeView(next) {
  if (next===view.value) return
  const size=result.value?.size || 20
  view.value=next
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
    const endpoint=props.stage==='initial'?'initial':'records'
    const next=await props.api('/api/admin/stripe-monitor/'+endpoint+'?'+query,{signal:owner.signal})
    if (owner.signal.aborted) return
    if (grouped.value && next.view!==view.value) throw new Error('账单视图已变更，请刷新监控后重试')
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
    <div v-if="stage==='renewal'" class="invoice-views" role="group" aria-label="续费查看方式">
      <button v-for="[key,label] in [['events','逐条事件'],['invoices','按账单合并'],['repeated','仅多次失败']]" :key="key"
        type="button" :aria-pressed="view===key" @click="changeView(key)">{{ label }}</button>
    </div>
    <div class="initial-stats">
      <span v-if="grouped && result" aria-live="polite">{{ result.total }} 张账单 · {{ result.events }} 条失败事件</span>
      <span v-else-if="result">{{ result.total }} 条记录 · {{ result.orders }} 笔订单<template v-if="result.invoices"> · {{ result.invoices }} 张续费账单</template></span>
      <small v-if="grouped">{{ view==='repeated' ? '仅列出期间内至少两次失败的账单。' : '每张账单只列一次。' }}显示最近一次失败。无编号的记录见「逐条事件」。</small>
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
          <small>{{ grouped?'最近':item.source==='BROWSER'?'浏览器上报 · 未核验':'Stripe 回调' }} · {{ adminDate(item.atTime) }}</small></div>
        <div><span>{{ money(item.amount,currency) }} · {{ item.stage==='RENEWAL' ? '续费账单' : item.status==='PAID'?'已支付':'未支付' }}</span>
          <small v-if="item.attemptCount">账单尝试次数 {{ item.attemptCount }}</small>
          <small v-if="item.nextRetryAt">当时计划重试 {{ adminDate(item.nextRetryAt) }}</small>
          <small>{{ item.orderId || '未关联订单' }}</small></div>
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
