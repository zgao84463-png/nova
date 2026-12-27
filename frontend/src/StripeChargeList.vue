<script setup>
import { computed, ref, watch } from 'vue'
import { ChevronRight } from '@lucide/vue'
import AdminPagination from './AdminPagination.vue'
import StudioDialog from './StudioDialog.vue'
import StripeRecordDetail from './StripeRecordDetail.vue'
import { money, failureLabel, chargeReason, declineSources, attemptFilters, filterCharges, chargeHours, chargesInHour } from './stripe-monitor.js'
import { adminDate } from './admin-time.js'
import { detailLabel } from './stripe-details.js'

const props=defineProps({ charges:Object, generatedAt:String, api:Function, profile:String, test:Boolean, selection:{type:Object,default:()=>({})} })
defineEmits(['close'])
const hourStart=ref(props.selection.hour?.from ?? '')
const hours=computed(()=>chargeHours(props))
const hour=computed(()=>hours.value.find(h=>h.from===hourStart.value))
const stage=ref(props.selection.stage || (props.selection.hour ? 'all' : 'failed'))
const when=seconds=>adminDate(seconds*1000).slice(5)
const source=ref(props.selection.source || ''), reason=ref(props.selection.reason || ''), metric=ref(props.selection.metric || '')
const page=ref(1), size=ref(10), selected=ref(props.selection.focus || '')
const rows=computed(()=>chargesInHour(props.charges.rows,hour.value))
const tabs=computed(()=>['all','failed','succeeded','pending'].map(id=>({id,name:id==='all'?'全部':detailLabel(id),
  count:rows.value.filter(r=>id==='all'||r.status===id).length})))
// Keep the full choice of reasons while moving between hours, including hours
// where the active combination has zero matches.
const codes=computed(()=>[...new Set(props.charges.rows.filter(r=>r.status==='failed').map(chargeReason))])
const matches=computed(()=>filterCharges(props.charges.rows,{
  stage:stage.value,source:source.value,reason:reason.value,metric:metric.value
}))
const filtered=computed(()=>chargesInHour(matches.value,hour.value))
const periods=computed(()=>hours.value.map(h=>({
  ...h, matched:chargesInHour(matches.value,h).length
})))
const byIntent=computed(()=>['failedIntents','recovered','unrecovered'].includes(metric.value))
const narrowed=computed(()=>!!(source.value || reason.value || metric.value))
function clearFilters() {
  source.value=''
  reason.value=''
  metric.value=''
}
watch(stage,clearFilters)
const items=computed(()=>filtered.value.slice((page.value-1)*size.value,page.value*size.value))
watch([stage,reason,source,metric,size,rows],()=>{page.value=1;selected.value=''})
watch(page,()=>selected.value='')
const cause=code=>failureLabel(code,props.charges?.reasons?.[code])
</script>
<template>
  <StudioDialog :title="hour ? '按小时查看扣款明细' : '近 24 小时扣款明细'"
    :subtitle="'快照 '+adminDate(generatedAt)+' · UTC−7 · '+(byIntent?'每个支付意图一条':'按创建时间倒序')" size="wide" stable @close="$emit('close')">
    <div v-if="hours.length" class="charge-period">
      <label>时段
        <select v-model="hourStart" aria-label="切换扣款时段">
          <option value="">近 24 小时 · 匹配 {{ matches.length }}</option>
          <option v-for="h in periods" :key="h.from" :value="h.from" :disabled="!h.observed">
            {{ h.day.slice(5) }} {{ h.label }} 起 · {{ h.observed ? '匹配 '+h.matched : '未覆盖' }}{{ h.partial ? '（部分覆盖）' : '' }}
          </option>
        </select>
      </label>
      <template v-if="hour">
        <strong>{{ when(hour.from) }} 至 {{ when(hour.until) }} · UTC−7</strong>
        <button type="button" @click="hourStart=''">查看完整 24 小时</button>
      </template>
    </div>
    <div class="charge-filters">
      <button v-for="tab in tabs" :key="tab.id" type="button" :aria-pressed="stage===tab.id" @click="stage=tab.id">{{ tab.name }} {{ tab.count }}</button>
    </div>
    <div v-if="stage==='failed'" class="charge-tools">
      <select v-model="source" aria-label="筛选失败来源">
        <option value="">全部失败来源</option>
        <option v-for="(label,id) in declineSources" :key="id" :value="id">{{ label }}</option>
      </select>
      <select v-model="metric" aria-label="筛选尝试类型">
        <option value="">全部失败尝试</option>
        <option v-for="(label,id) in attemptFilters" :key="id" :value="id">{{ label }}</option>
      </select>
      <select v-model="reason" aria-label="筛选扣款失败原因">
        <option value="">全部失败原因</option>
        <option v-for="code in codes" :key="code" :value="code">{{ cause(code) }} · {{ code }}</option>
      </select>
      <div class="charge-matches">
        <span aria-live="polite">匹配 {{ filtered.length }} {{ byIntent ? '个支付意图' : '次尝试' }}</span>
        <button v-if="narrowed" type="button" @click="clearFilters">清除筛选</button>
      </div>
    </div>
    <p v-if="stage==='failed' && (metric || reason==='previously_declined_do_not_retry')" class="charge-hint">
      <span v-if="byIntent">按已读记录中的首次失败筛选时段、来源和原因。</span>
      <span v-if="metric==='unrecovered'">截至快照时间未见后续成功，之后仍可能成功。</span>
      <span v-if="metric==='repeatFailures'">同一支付意图在窗口内第 2 次及以后的失败，每次单独列出。</span>
      <span v-if="metric==='unlinkedFailures'">这些失败没有可用于关联的支付意图，未计入重复失败或后续成功。</span>
      <span v-if="reason==='previously_declined_do_not_retry'">Stripe 的重试限制可能涉及更早的尝试。</span>
    </p>
    <p v-if="hour && stage==='failed'" class="charge-hint">失败序号与后续成功按近 24 小时计算。</p>
    <p v-if="charges?.more" class="charge-hint">仅覆盖最近 {{ charges.rows.length }} 笔扣款。{{ hour?.partial ? '本时段仅部分覆盖。' : '最早时段可能不完整。' }}</p>
    <p v-if="!items.length">当前筛选范围没有扣款记录。</p>
    <article v-for="(r,i) in items" :key="r.detailRef||i" class="charge-item">
      <div class="charge-row">
        <div><strong>{{ money(r.amount,r.currency) }}</strong><small>{{ adminDate(r.created*1000) }}</small></div>
        <div><strong :class="r.status">{{ detailLabel(r.status) }}</strong> · {{ r.status==='failed' ? cause(chargeReason(r)) : detailLabel(r.type) }}
          <small>{{ r.status==='failed' ? chargeReason(r) : '实扣 '+money(r.captured,r.currency) }}</small>
          <small v-if="r.status==='failed'" class="charge-meta">
            <span v-if="declineSources[r.type]">{{ declineSources[r.type] }}</span><span v-else>{{ detailLabel(r.type) }}</span>
            <span v-if="r.failureIndex===0">未关联支付意图</span>
            <span v-else-if="r.failureCount>1">同一支付意图 · 第 {{ r.failureIndex }} / {{ r.failureCount }} 次失败</span>
            <span v-if="r.recoveredAt" class="succeeded">{{ r.recoveredAt===r.created ? '同秒有成功记录' : '后续成功' }} {{ adminDate(r.recoveredAt*1000) }}</span>
          </small>
        </div>
        <button v-if="r.detailRef" type="button" :aria-expanded="selected===r.detailRef" @click="selected=selected===r.detailRef?'':r.detailRef">
          {{ selected===r.detailRef?'收起':'详情' }}<ChevronRight :size="14"/>
        </button>
      </div>
      <StripeRecordDetail v-if="selected && selected===r.detailRef" :api="api" :handle="selected" :profile="profile" :test="test"/>
    </article>
    <template #footer>
      <AdminPagination :page="page" :total="filtered.length" :size="size" @update:page="page=$event" @update:size="size=$event"/>
    </template>
  </StudioDialog>
</template>
<style scoped>
.charge-filters,.charge-row button{display:flex;gap:6px;align-items:center;flex-wrap:wrap}
.charge-tools select,.charge-filters button,.charge-row button{color:var(--ui-ink);background:var(--ui-wash);border:1px solid var(--ui-line);font-size:13px;border-radius:8px;padding:7px 10px;cursor:pointer}
.charge-row button,.charge-filters [aria-pressed=true]{background:var(--ui-tint);color:var(--ui-accent)}
.charge-tools{display:grid;grid-template-columns:minmax(120px,.85fr) minmax(160px,1.2fr) minmax(140px,1.65fr) auto;align-items:center;gap:9px;margin:12px 0 5px}
.charge-tools select{width:100%;min-width:0;text-overflow:ellipsis}
.charge-matches,.charge-row .charge-meta{display:flex;align-items:center;flex-wrap:wrap;gap:4px 10px}
.charge-matches{font-size:13px;color:var(--ui-muted);justify-content:space-between}
.charge-period{margin:0 0 12px;padding:9px 12px;border-radius:9px;background:var(--ui-wash);font-size:13px;display:flex;align-items:center;flex-wrap:wrap;gap:4px 12px;justify-content:space-between}
.charge-period label{display:flex;align-items:center;gap:8px;min-width:0;white-space:nowrap}
.charge-period select{min-width:0;color:var(--ui-ink);background:var(--ui-paper);border:1px solid var(--ui-line);border-radius:7px;font:inherit;padding:6px;cursor:pointer;text-overflow:ellipsis}
.charge-period button,.charge-matches button{color:var(--ui-accent);background:none;cursor:pointer;border:0;padding:4px 0;font:inherit}
.charge-hint{font-size:13px;color:var(--ui-muted);margin:9px 0}
.charge-meta span:first-child{color:var(--ui-ink)}
@media(max-width:860px){.charge-tools{grid-template-columns:repeat(2,minmax(0,1fr))}.charge-tools select:nth-child(3),.charge-matches{grid-column:1/-1}}
.charge-item{border-bottom:1px solid var(--ui-line);padding:12px 0}
.charge-row{display:grid;gap:8px;align-items:center;grid-template-columns:minmax(150px,.65fr) minmax(0,1fr) auto;overflow-wrap:anywhere;font-size:14px}
.charge-row small{color:var(--ui-muted);font-size:12px;display:block;margin-top:3px}
.charge-item .stripe-record{margin-top:12px}
.succeeded{color:var(--ui-teal)}.failed{color:var(--ui-danger)}
.charge-row [aria-expanded=true] svg{transform:rotate(90deg)}
@media(max-width:680px){.charge-row{grid-template-columns:minmax(0,1fr) auto}.charge-row button{grid-row:1/3;grid-column:2}.charge-row div{grid-column:1}.charge-tools{gap:6px}.charge-tools select{padding:7px 4px}}
</style>
