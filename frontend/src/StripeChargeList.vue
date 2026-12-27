<script setup>
import { computed, ref, watch } from 'vue'
import { ChevronRight } from '@lucide/vue'
import AdminPagination from './AdminPagination.vue'
import StudioDialog from './StudioDialog.vue'
import StripeRecordDetail from './StripeRecordDetail.vue'
import { money, failureLabel } from './stripe-monitor.js'
import { adminDate } from './admin-time.js'
import { detailLabel } from './stripe-details.js'

const props=defineProps({ charges:Object, api:Function, profile:String, test:Boolean })
defineEmits(['close'])
const stage=ref(props.charges?.rows?.some(r=>r.status==='failed')?'failed':'all'), reason=ref(''), page=ref(1), size=ref(10), selected=ref('')
const rows=computed(()=>props.charges?.rows || [])
const tabs=computed(()=>['all','failed','succeeded','pending'].map(id=>({id,name:id==='all'?'全部':detailLabel(id),
  count:rows.value.filter(r=>id==='all'||r.status===id).length})))
const codes=computed(()=>[...new Set(rows.value.map(row=>row.failure).filter(Boolean))])
const filtered=computed(()=>rows.value.filter(r=>(stage.value==='all'||r.status===stage.value)&&
  (stage.value!=='failed'||!reason.value||r.failure===reason.value)))
const items=computed(()=>filtered.value.slice((page.value-1)*size.value,page.value*size.value))
watch([stage,reason,size,rows],()=>{page.value=1;selected.value=''})
watch(page,()=>selected.value='')
watch(codes,v=>{if (!v.includes(reason.value)) reason.value=''})
const cause=code=>failureLabel(code,props.charges?.reasons?.[code])
</script>
<template>
  <StudioDialog title="近 24 小时扣款明细" subtitle="按创建时间倒序 · UTC−7 · 每次扣款单独列出" size="wide" stable @close="$emit('close')">
    <div class="charge-filters">
      <button v-for="tab in tabs" :key="tab.id" type="button" :aria-pressed="stage===tab.id" @click="stage=tab.id">{{ tab.name }} {{ tab.count }}</button>
      <select v-if="stage==='failed'" v-model="reason" aria-label="筛选扣款失败原因">
        <option value="">全部失败原因</option>
        <option v-for="code in codes" :key="code" :value="code">{{ cause(code) }} · {{ code }}</option>
      </select>
    </div>
    <p v-if="charges?.more">仅覆盖最近 {{ rows.length }} 笔扣款。</p>
    <p v-if="!items.length">当前筛选范围没有扣款记录。</p>
    <article v-for="(r,i) in items" :key="r.detailRef||i" class="charge-item">
      <div class="charge-row">
        <div><strong>{{ money(r.amount,r.currency) }}</strong><small>{{ adminDate(r.created*1000) }}</small></div>
        <div><strong :class="r.status">{{ detailLabel(r.status) }}</strong> · {{ r.failure ? cause(r.failure) : detailLabel(r.type) }}
          <small>{{ r.failure || '实扣 '+money(r.captured,r.currency) }}</small>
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
.charge-filters select,.charge-filters button,.charge-row button{color:var(--ui-ink);background:var(--ui-wash);border:1px solid var(--ui-line);font-size:13px;border-radius:8px;padding:7px 10px;cursor:pointer}
.charge-row button,.charge-filters [aria-pressed=true]{background:var(--ui-tint);color:var(--ui-accent)}
.charge-filters select{margin-left:auto;max-width:min(100%,280px)}
.charge-item{border-bottom:1px solid var(--ui-line);padding:12px 0}
.charge-row{display:grid;gap:8px;align-items:center;grid-template-columns:minmax(150px,.65fr) minmax(0,1fr) auto;overflow-wrap:anywhere;font-size:14px}
.charge-row small{color:var(--ui-muted);font-size:12px;display:block;margin-top:3px}
.charge-item .stripe-record{margin-top:12px}
.succeeded{color:var(--ui-teal)}.failed{color:var(--ui-danger)}
.charge-row [aria-expanded=true] svg{transform:rotate(90deg)}
@media(max-width:680px){.charge-row{grid-template-columns:minmax(0,1fr) auto}.charge-row button{grid-row:1/3;grid-column:2}.charge-row div{grid-column:1}.charge-filters select{margin:0;width:100%;max-width:none}}
</style>
