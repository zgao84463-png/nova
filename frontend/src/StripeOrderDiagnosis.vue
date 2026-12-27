<script setup>
import { computed, ref, watch } from 'vue'
import { ArrowUpRight, ShieldAlert } from '@lucide/vue'
import { isDemoAdmin } from './admin-routing.js'
import { adminDate } from './admin-time.js'
import { label } from './dispute-review.js'
import { disputeReason, stripeLink, failureLabel, money, problem } from './stripe-monitor.js'

const props = defineProps({ api:Function, orderId:String, failureId:[Number,String], mode:String })
const visible = computed(() => !!props.api && !isDemoAdmin() && /^[a-f0-9]{32}$/.test(props.orderId || '') &&
  ['stripe','stripe_test'].includes(props.mode))
const result=ref(null), error=ref(''), loading=ref(false), refresh=ref(0)
const provider=computed(()=>result.value?.provider)
const sources={STRIPE:'Stripe 回调',BROWSER:'浏览器上报 · 未核验',BACKEND:'服务端记录'}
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
    </header>
    <p v-if="loading" role="status">正在向 Stripe 核对本笔交易…</p>
    <p v-else-if="error || provider?.error" role="alert">{{ error || problem(provider.error) }}
      <button type="button" class="admin-secondary" @click="refresh++">重试读取</button></p>
    <p v-else-if="provider?.unlinked">没有可精确关联的 Stripe 支付记录，无法确认发卡行拒绝原因。</p>
    <template v-else-if="provider">
      <div v-for="(d,i) in provider.disputes" :key="d.dispute || i" class="proof-entry">
        <strong>付款后争议 · {{ disputeReason(d.reason) }}</strong>（{{ d.reason }}）
        <p>{{ label(d.status,true) }} · {{ money(d.amount,d.currency) }} · {{ label(d.network,true) }} · 卡组织原因码 {{ d.networkCode || '未提供' }}</p>
        <p v-if="d.due">举证截止 {{ adminDate(d.due*1000) }} UTC−7</p>
        <a v-if="link('disputes',d.dispute)" :href="link('disputes',d.dispute)" target="_blank" rel="noopener noreferrer">Stripe 争议详情 <ArrowUpRight :size="14"/></a>
      </div>
      <p v-if="provider.disputeError">争议详情暂不可用 · {{ problem(provider.disputeError) }}</p>
      <div v-for="(f,i) in provider.failed" :key="i" class="proof-entry">
        <strong>{{ types[f.type] || '扣款失败' }} · {{ failureLabel(f.code,f.label) }}</strong>
        <p>{{ f.code || '未提供原因码' }}<template v-if="f.decline && f.decline!==f.code"> · 拒绝码 {{ f.decline }}</template>
          <template v-if="f.networkCode"> · 网络码 {{ f.networkCode }}</template><template v-if="f.at"> · {{ adminDate(f.at*1000) }} UTC−7</template></p>
      </div>
      <p v-if="provider.status==='succeeded' && provider.failed?.length">该笔付款曾失败，随后已支付成功。</p>
      <p v-if="!provider.disputes?.length && !provider.failed?.length && !provider.disputeError">本笔关联交易暂未查到拒付或失败记录。</p>
      <p v-if="provider.more || provider.moreDisputes">仅显示最近 10 笔扣款或争议，完整明细请查原付款。</p>
    </template>
    <details v-if="result?.local?.length" :open="!!provider?.unlinked || !!provider?.error">
      <summary>本站记录（最近 {{ result.local.length }} 条）</summary>
      <div v-for="(f,i) in result.local" :key="i" class="proof-entry">
        {{ f.reason || '未提供原因' }}
        <p>{{ sources[f.source] || '本站' }} · {{ adminDate(f.at) }} UTC−7</p>
      </div>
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
</style>
