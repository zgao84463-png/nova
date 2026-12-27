<script setup>
import { computed, ref, watch } from 'vue'
import { ShieldAlert, ChevronRight, ArrowUpRight } from '@lucide/vue'
import { adminDate } from './admin-time.js'
import { label as disputeLabel } from './dispute-review.js'
import { money, problem, disputeReason, stripeLink } from './stripe-monitor.js'
import StudioDialog from './StudioDialog.vue'
import StripeRecordDetail from './StripeRecordDetail.vue'
import { evidenceStatus } from './stripe-details.js'
const props = defineProps({api:Function,profile:String, disputes: Object, pending: Array, updated: String, test: Boolean})
defineEmits(['review'])
const show=ref(false), filter=ref(''), selected=ref(''), evidence=ref(''), query=ref('')
const groups=computed(()=>[...new Set((props.pending||[]).map(x=>x.reason))].map(reason =>
  ({reason,count:props.pending.filter(x=>x.reason===reason).length})))
const items=computed(()=>(props.pending||[]).filter(d=>{
  if (filter.value && d.reason!==filter.value) return false
  if (evidence.value==='unsubmitted' && d.submissions!==0) return false
  if (evidence.value==='urgent' && !urgent(d)) return false
  if (evidence.value==='submitted' && !(d.submissions>0)) return false
  const q=query.value.trim().toLowerCase()
  return !q || [d.dispute,d.payment,d.networkCode,d.network,d.reason,disputeReason(d.reason)].some(value=>value?.toLowerCase().includes(q))
}))
watch([query,filter,evidence],()=>selected.value='')
watch(groups,rows=>{if (filter.value && !rows.some(row=>row.reason===filter.value)) filter.value=''})
function open(){filter.value='';selected.value='';query.value='';evidence.value='';show.value=true}
const due=d=>d.due ? adminDate(d.due*1000) : '未提供'
const urgent=d=>d.due && d.due*1000-Date.parse(props.updated)<48*3600000
</script>
<template>
  <article class="sm-panel disputes-summary">
    <h3><ShieldAlert :size="17"/>争议待回复 <b>{{ pending?.length ?? '—' }}</b></h3>
    <p>按举证截止时间排序 · 已查看最近 {{ disputes.rows?.length ?? '—' }} 笔争议</p>
    <p v-if="disputes.error">{{ problem(disputes.error) }}</p>
    <p v-else-if="!pending.length">已查看的争议中没有待回复项</p>
    <div v-for="(d,i) in pending?.slice(0,5)" :key="i" class="case-preview">
      <div><strong>{{ money(d.amount,d.currency) }}</strong><small>{{ disputeReason(d.reason) }}</small></div>
      <span :class="{urgent:urgent(d)}">{{ d.due ? (d.due*1000<Date.parse(updated)?'已过期 ':'截止 ') + due(d).slice(5,16) : '无截止时间' }}</span>
    </div>
    <div class="case-links">
      <button v-if="pending?.length" type="button" aria-haspopup="dialog" @click="open">逐笔查看拒付原因 <ChevronRight :size="15"/></button>
      <button type="button" @click="$emit('review')">进入争议审核 <ChevronRight :size="15"/></button>
    </div>
    <StudioDialog v-if="show && pending?.length" title="待回复争议与拒付原因" subtitle="按所选 Stripe 账户查询 · 截止时间为 UTC−7 · 以下为持卡人申报理由" size="wide" @close="show=false">
      <div class="case-filters">
        <button type="button" :aria-pressed="!filter" @click="filter=''">全部 {{ pending.length }}</button>
        <button v-for="g in groups" :key="g.reason" type="button" :aria-pressed="filter===g.reason" @click="filter=g.reason">{{ disputeReason(g.reason) }} {{ g.count }}</button>
      </div>
      <div class="case-tools">
        <input type="search" v-model="query" aria-label="搜索争议或付款" placeholder="争议编号、付款编号或原因码" maxlength="110"/>
        <select v-model="evidence" aria-label="筛选举证进度">
          <option value="">全部举证进度</option><option value="unsubmitted">未提交</option>
          <option value="submitted">已提交过</option><option value="urgent">48 小时内截止或已过期</option>
        </select>
        <span>匹配 {{ items.length }} 笔</span>
      </div>
      <p v-if="disputes.more">范围限于最近 100 笔争议。</p>
      <p v-if="!items.length">当前筛选条件下没有争议记录。</p>
      <article v-for="(d,i) in items" :key="d.dispute || i" class="case-info">
        <div><strong>{{ disputeReason(d.reason) }}</strong><small>{{ d.reason }} · {{ money(d.amount,d.currency) }}</small><small>{{ evidenceStatus(d) }}</small></div>
        <div>{{ disputeLabel(d.network,true) }}<small>卡组织原因码 {{ d.networkCode || '未提供' }}</small></div>
        <div :class="{urgent:urgent(d)}">截止 {{ due(d) }}<small>{{ disputeLabel(d.status,true) }} · 发起 {{ d.created ? adminDate(d.created*1000) : '—' }}</small></div>
        <div class="case-links">
          <button v-if="d.detailRef" type="button" :aria-expanded="selected===d.detailRef" @click="selected=selected===d.detailRef?'':d.detailRef">{{ selected===d.detailRef?'收起':'查看详情' }} <ChevronRight :size="15"/></button>
          <a v-if="stripeLink('payments',d.payment,test)" :href="stripeLink('payments',d.payment,test)" target="_blank" rel="noopener noreferrer">原付款 <ArrowUpRight :size="14"/></a>
          <a v-if="stripeLink('disputes',d.dispute,test)" :href="stripeLink('disputes',d.dispute,test)" target="_blank" rel="noopener noreferrer">争议详情 <ArrowUpRight :size="14"/></a>
        </div>
        <StripeRecordDetail v-if="selected && selected===d.detailRef" :api="api" :profile="profile" :handle="selected" :test="test"/>
      </article>
    </StudioDialog>
  </article>
</template>
<style scoped>
h3,.case-preview,.case-links,.case-links button,.case-links a,.case-filters{display:flex;align-items:center;gap:7px;flex-wrap:wrap}
h3{margin:0;font-size:16px}
h3 svg,.case-links button,.case-links a{color:var(--ui-accent)}
h3 b{margin-left:auto;color:var(--ui-warning);font-size:13px;background:var(--ui-wash);padding:3px 8px;border-radius:7px}
p,small{color:var(--ui-muted);display:block;margin:4px 0 0;font-size:13px}
.case-preview{justify-content:space-between}
.case-info,.case-preview{padding:11px 0;border-bottom:1px solid var(--ui-line);font-size:14px;overflow-wrap:anywhere}
.case-info{display:grid;grid-template-columns:1.2fr .9fr 1.4fr 100px;gap:12px;align-items:center}
.case-links{gap:12px}
.case-links button{font:inherit;border:0;background:none;padding:8px 0;cursor:pointer}
.case-links a{text-decoration:none}
.case-links a:hover,.case-links button:hover{text-decoration:underline}
.case-filters button{border-radius:8px;border:1px solid var(--ui-line);color:var(--ui-ink);background:var(--ui-paper);padding:8px;cursor:pointer}
.case-filters [aria-pressed=true]{color:var(--ui-accent);background:var(--ui-tint);border-color:var(--ui-accent)}
.urgent{color:var(--ui-danger)}
.case-info .stripe-record{grid-column:1/-1}
.case-info .case-links{gap:6px}
.case-info .case-links button{font-weight:650;padding:0}
.case-tools{display:flex;gap:8px;align-items:center;flex-wrap:wrap;margin:12px 0}
.case-tools input,.case-tools select{min-width:0;max-width:100%;font:inherit;font-size:13px;padding:8px;border-radius:8px;color:var(--ui-ink);border:1px solid var(--ui-line);background:var(--ui-paper)}
.case-tools input{flex:1 1 210px}
.case-tools span{font-size:13px;color:var(--ui-muted)}
@media(max-width:740px){.case-info{grid-template-columns:minmax(0,1fr) minmax(0,1fr)}.case-info small{font-size:12px}}
</style>
