<script setup>
import { computed, ref, watch } from 'vue'
import { ArrowUpRight, ShieldAlert } from '@lucide/vue'
import { isDemoAdmin } from './admin-routing.js'
import { adminDate } from './admin-time.js'
import { label } from './dispute-review.js'
import { disputeReason, stripeLink, failureLabel, money, problem } from './stripe-monitor.js'
import { canRetryRead, evidenceStatus, orderTimeline } from './stripe-details.js'

const props = defineProps({ api:Function, orderId:String, failureId:[Number,String], mode:String })
const visible = computed(() => !!props.api && !isDemoAdmin() && /^[a-f0-9]{32}$/.test(props.orderId || '') &&
  ['stripe','stripe_test'].includes(props.mode))
const result=ref(null), error=ref(''), loading=ref(false), refresh=ref(0)
const provider=computed(()=>result.value?.provider)
const timeline=computed(()=>orderTimeline(result.value))
const types={issuer_declined:'发卡行拒绝',blocked:'Stripe 拦截',invalid:'支付信息无效',payment_error:'支付错误'}
const link=(kind,id)=>stripeLink(kind,id,props.mode==='stripe_test')
watch([visible,()=>props.orderId,()=>props.failureId,()=>props.mode,refresh],async ([show,id,record],_,cleanup)=>{
  result.value=null
  error.value=''
  loading.value=false
  if (!show) return
  const owner=new AbortController()
  cleanup(()=>owner.abort())
  loading.value=true
  try {
    const path='/api/admin/stripe-monitor/orders/'+id+(record ? '?failure='+encodeURIComponent(record) : '')
    const next=await props.api(path,{signal:owner.signal})
    if (!owner.signal.aborted) result.value=next
  } catch (e) {
    if (!owner.signal.aborted) error.value=e.message || '读取失败'
  } finally {
    if (!owner.signal.aborted) loading.value=false
  }
},{immediate:true})
</script>

<template>
  <section v-if="visible" class="order-proof" :aria-busy="loading">
    <header><h3><ShieldAlert :size="16"/>拒付与扣款失败原因</h3>
      <a v-if="link('payments',provider?.payment)" :href="link('payments',provider.payment)" target="_blank" rel="noopener noreferrer">原付款 <ArrowUpRight :size="14"/></a>
      <a v-if="link('invoices',provider?.invoice)" :href="link('invoices',provider.invoice)" target="_blank" rel="noopener noreferrer">关联账单 <ArrowUpRight :size="14"/></a>
    </header>
    <p v-if="result?.renewal">本期续费 · {{ result.order?.status==='PAID'?'本站已确认到账':'本站未匹配到本期入账订单' }}</p>
    <p v-if="loading" role="status">正在向 Stripe 核对本笔交易…</p>
    <p v-else-if="error || provider?.error" role="alert">{{ error || problem(provider.error) }}
      <button v-if="error || canRetryRead(provider?.error)" type="button" class="admin-secondary" @click="refresh++">重试读取</button></p>
    <p v-else-if="provider?.unlinked">没有可精确关联的 Stripe 支付记录，无法确认发卡行拒绝原因。</p>
    <template v-else-if="provider">
      <div v-for="(d,i) in provider.disputes" :key="d.dispute || i" class="proof-entry">
        <strong>付款后争议 · {{ disputeReason(d.reason) }}</strong>（{{ d.reason }}）
        <p>{{ label(d.status,true) }} · {{ money(d.amount,d.currency) }} · {{ label(d.network,true) }} · 卡组织原因码 {{ d.networkCode || '未提供' }}</p>
        <p>{{ evidenceStatus(d) }}</p>
        <p v-if="d.due">举证截止 {{ adminDate(d.due*1000) }} UTC−7</p>
        <a v-if="link('disputes',d.dispute)" :href="link('disputes',d.dispute)" target="_blank" rel="noopener noreferrer">Stripe 争议详情 <ArrowUpRight :size="14"/></a>
      </div>
      <p v-if="provider.disputeError" role="alert">争议详情 · {{ problem(provider.disputeError) }}
        <button v-if="canRetryRead(provider.disputeError)" type="button" class="admin-secondary" @click="refresh++">重试读取</button>
      </p>
      <div v-for="(f,i) in provider.failed" :key="i" class="proof-entry">
        <strong>{{ types[f.type] || '扣款失败' }} · {{ failureLabel(f.code,f.label) }}</strong>
        <p>{{ f.code || '未提供原因码' }}<template v-if="f.decline && f.decline!==f.code"> · 拒绝码 {{ f.decline }}</template>
          <template v-if="f.networkCode"> · 网络码 {{ f.networkCode }}</template><template v-if="f.at"> · {{ adminDate(f.at*1000) }} UTC−7</template></p>
      </div>
      <p v-if="provider.status==='succeeded' && provider.failed?.length">该笔付款曾失败，随后已支付成功。</p>
      <p v-if="!provider.disputes?.length && !provider.failed?.length && !provider.disputeError">本笔关联交易暂未查到拒付或失败记录。</p>
      <p v-if="provider.more || provider.moreDisputes">仅显示最近 10 笔扣款或争议，完整明细请查原付款。</p>
    </template>
    <details v-if="timeline.length" :open="!!provider?.unlinked || !!provider?.error || !!failureId">
      <summary>交易时间线 · {{ timeline.length }} 条</summary>
      <p>时间从新到旧 · UTC−7。同一次支付可能同时有上报、扣款与回调。</p>
      <ol class="proof-timeline">
        <li v-for="(event,i) in timeline" :key="i" :class="[event.tone,{'chosen':event.selected}]">
          <div><strong>{{ event.title }}</strong><small v-if="event.selected">所选记录</small></div>
          <time>{{ event.time }}</time><p>{{ event.note }}</p>
        </li>
      </ol>
      <p v-if="result.moreLocal">最多展示 20 条相关本站记录，保留所选记录。</p>
    </details>
  </section>
</template>

<style scoped>
.order-proof{padding:14px 16px;border:1px solid var(--ui-line);border-radius:12px;background:var(--ui-wash);margin-bottom:16px;color:var(--ui-ink);font-size:14px;overflow-wrap:anywhere}
.order-proof header,.order-proof h3,.order-proof a{display:flex;align-items:center;flex-wrap:wrap;gap:7px}
.order-proof header{justify-content:space-between;padding:0}
.order-proof h3{font-size:15px;margin:0}
.order-proof p{color:var(--ui-muted);font-size:13px;margin:7px 0 0}
.order-proof a,.order-proof summary{color:var(--ui-accent);cursor:pointer}
.order-proof summary{list-style:revert}
.order-proof a{display:inline-flex;margin-top:5px}
.order-proof details{margin-top:10px}
.proof-entry{padding:11px 0 2px;margin-top:10px;border-top:1px solid var(--ui-line)}
.proof-entry strong{color:var(--ui-danger)}
.proof-timeline{list-style:none;margin:14px 0 0 5px;padding:0;border-left:1px solid var(--ui-line)}
.proof-timeline li{position:relative;padding:0 0 15px 17px}
.proof-timeline li:last-child{padding-bottom:0}
.proof-timeline li:before{content:'';position:absolute;top:6px;left:-5px;width:9px;height:9px;border-radius:50%;background:var(--ui-muted)}
.proof-timeline li.success:before{background:var(--ui-teal)}
.proof-timeline li.failed:before{background:var(--ui-danger)}
.proof-timeline li.chosen:before{background:var(--ui-accent)}
.proof-timeline small{margin-left:7px;background:var(--ui-tint);color:var(--ui-accent);padding:2px 5px;border-radius:5px}
.proof-timeline time{color:var(--ui-muted);font-size:12px}
.proof-timeline p{margin:1px 0 0}
</style>
