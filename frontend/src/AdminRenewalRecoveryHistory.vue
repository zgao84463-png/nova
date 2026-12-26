<script setup>
import StudioDialog from './StudioDialog.vue'
import { History } from '@lucide/vue'
import { computed,onMounted,onUnmounted,reactive,ref } from 'vue'
import AdminDateRange from './AdminDateRange.vue'
import AdminPagination from './AdminPagination.vue'
import { adminDate,adminRange } from './admin-time.js'
const props=defineProps({api:Function})
const filters=reactive({...adminRange(30)})
const appliedFilters=ref({...filters})
const rows=ref({items:[],page:1,size:20,total:0,environment:'',enabled:false})
const selected=ref([]),busy=ref(false),submitting=ref(false),error=ref(''),result=ref(null)
const progress=ref(0)
const stateNames={WAITING:'排队等待',CREDIT_PENDING:'旧规则减免处理中',PAY_PENDING:'原账单付款处理中',DIRECT_PENDING:'独立付款处理中',RECONCILE:'正在核销',PAID:'已支付',STOPPED:'已停止',REVIEW:'待人工核查'}
const pageIds=computed(()=>rows.value.items.map(row=>row.failure_id))
const allSelected=computed(()=>pageIds.value.length>0&&pageIds.value.every(id=>selected.value.includes(id)))
const pending=computed(()=>rows.value.items.some(row=>['WAITING','CREDIT_PENDING','PAY_PENDING','DIRECT_PENDING','RECONCILE'].includes(row.recovery_state)))
function toggleAll(){selected.value=allSelected.value?selected.value.filter(id=>!pageIds.value.includes(id)):[...new Set([...selected.value,...pageIds.value])]}
async function selectAllResults(){
  if(busy.value||submitting.value)return
  busy.value=true;error.value=''
  try{const data=await props.api('/api/admin/billing/recovery-history/selection?'+new URLSearchParams({...appliedFilters.value,environment:rows.value.environment}));selected.value=data.failureIds}
  catch(e){error.value=e.message}finally{busy.value=false}
}
async function load(page=1,size=rows.value.size,newQuery=false,preserveError=false){
  if(busy.value||submitting.value)return
  busy.value=true;if(!preserveError)error.value=''
  const queryFilters=newQuery?{...filters}:appliedFilters.value
  if(newQuery){selected.value=[];result.value=null}
  try{rows.value=await props.api('/api/admin/billing/recovery-history?'+new URLSearchParams({...queryFilters,page,size}));if(newQuery)appliedFilters.value={...queryFilters}}
  catch(e){error.value=e.message}finally{busy.value=false}
}
async function enqueue(){
  if(submitting.value||busy.value||!selected.value.length)return
  const ids=[...selected.value]
  submitting.value=true;error.value='';progress.value=0;result.value={queued:0,skipped:0,items:[]}
  try{
    for(let offset=0;offset<ids.length;offset+=50){
      const batch=ids.slice(offset,offset+50)
      const data=await props.api('/api/admin/billing/recovery-history/enqueue',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({environment:rows.value.environment,failureIds:batch})})
      result.value.queued+=data.queued;result.value.skipped+=data.skipped;result.value.items.push(...data.items)
      selected.value=selected.value.filter(id=>!batch.includes(id));progress.value+=batch.length
    }
  }catch(e){error.value=`已提交 ${progress.value}/${ids.length} 笔，${e.message}。未完成的记录仍保持选中，可重试。`}
  finally{submitting.value=false}
  await load(rows.value.page,rows.value.size,false,true)
}
let refreshTimer
onMounted(()=>{load();refreshTimer=setInterval(()=>{if(pending.value&&!selected.value.length&&!document.hidden)load(rows.value.page)},15000)})
onUnmounted(()=>clearInterval(refreshTimer))
const showReasons=ref(false)
defineExpose({ submitting })
</script>
<template>
  <section class="recovery-history">
    <div class="section-head"><div><h3><History :size="17"/>历史续订失败补扣</h3><p class="admin-hint">选择账单后提交，由后端按续订重试规则处理：一律按原价在原账单上扣款，距上次扣款满 24 小时才发起；超过首次失败后 21 天的不再补扣；硬拒付、需要身份验证、持卡人撤销授权或止付、同一拒付码已连续 3 次、已有争议的会跳过。已成功或正在处理的不会重复扣款。</p></div><button class="admin-secondary" :disabled="busy||submitting" @click="load(rows.page)">刷新处理结果</button></div>
    <form class="recovery-controls" @submit.prevent="load(1,rows.size,true)">
      <AdminDateRange v-model:from="filters.from" v-model:to="filters.to" label="最近失败日期（UTC−7）" :max-days="366" :disabled="busy||submitting" />
      <button class="admin-secondary" :disabled="busy||submitting">{{ busy?'查询中…':'查询历史续订失败' }}</button>
      <button type="button" class="admin-secondary" :disabled="busy||submitting||!rows.total" @click="selectAllResults">选择全部查询结果</button>
      <button type="button" class="admin-secondary" :disabled="busy||submitting||!selected.length" @click="selected=[]">取消选择</button>
      <button type="button" class="admin-primary" :disabled="busy||submitting||!selected.length||!rows.enabled" @click="enqueue">{{ submitting?`正在提交（${progress} 笔）…`:`提交选中账单（${selected.length}）` }}</button>
      <span>{{ rows.environment==='test'?'Stripe 沙盒':'Stripe 正式环境' }}</span>
    </form>
    <p v-if="!busy&&!rows.enabled" class="recovery-error">当前环境的补扣任务未启用，暂不能加入队列。</p>
    <p v-if="error" class="recovery-error" role="alert">{{ error }}</p>
    <div v-if="result" class="recovery-result" role="status">本批加入 {{ result.queued }} 笔，跳过 {{ result.skipped }} 笔。加入队列不代表付款成功。
      <button v-if="result.skipped" type="button" class="admin-secondary" aria-haspopup="dialog" @click="showReasons=true">查看跳过原因</button>
      <StudioDialog v-if="showReasons && result.skipped" title="补扣跳过原因" :subtitle="'共 '+result.skipped+' 笔'" @close="showReasons=false">
        <div class="table-wrap"><table><thead><tr><th>账单</th><th>跳过原因</th></tr></thead>
          <tbody><tr v-for="item in result.items.filter(item=>item.result==='SKIPPED')" :key="item.failure_id">
            <td>{{ item.invoice_id || '记录 '+item.failure_id }}</td><td>{{ item.reason }}</td>
          </tr></tbody>
        </table></div>
      </StudioDialog>
    </div>
    <div class="table-wrap"><table><thead><tr><th><input type="checkbox" aria-label="选中本页全部账单" :checked="allSelected" :disabled="busy||submitting||!pageIds.length" @change="toggleAll" /></th><th>最近失败时间 / 用户</th><th>原订单 / 续订账单</th><th>金额 / 失败原因</th><th>处理结果</th></tr></thead><tbody>
      <tr v-for="row in rows.items" :key="row.failure_id">
        <td><input v-model="selected" type="checkbox" :value="row.failure_id" :aria-label="`选择账单 ${row.invoice_id}`" :disabled="busy||submitting" /></td>
        <td>{{ adminDate(row.happened_at) }}<small>{{ row.email||'未关联邮箱' }}</small></td>
        <td>{{ row.title }}<small>{{ row.order_id }}</small><small>{{ row.invoice_id }}</small></td>
        <td>{{ row.currency.toUpperCase() }} {{ (Number(row.original_minor)/100).toFixed(2) }}<small>{{ row.failure_reason_label||row.failure_reason }}</small></td>
        <td>{{ stateNames[row.recovery_state]|| (row.direct_state?'已有付款记录':'—') }}<small v-if="row.recovery_reason">{{ row.recovery_reason_label||row.recovery_reason }}</small><small v-if="row.enqueued_at">{{ adminDate(row.enqueued_at) }} 由 {{ row.administrator }} 提交</small></td>
      </tr>
      <tr v-if="!rows.items.length"><td colspan="5">{{ busy?'正在查询…':'此日期范围没有本站已验证的续订失败记录' }}</td></tr>
    </tbody></table></div>
    <AdminPagination :page="rows.page" :size="rows.size" :total="rows.total" :busy="busy||submitting" :sizes="[10,20,50]" @update:page="load($event)" @update:size="load(1,$event)" />
    <p class="admin-hint">支持跨页全选。自动重试按首次失败后第 1、3、7、14、21 天原价扣款，另在每月 1、5、15 日（UTC−7）发薪日加扣一次，同一天最多一次；不再降额或减免。已停止的任务不会自动重开。</p>
  </section>
</template>
<style scoped>

.recovery-history{margin:20px 0;padding-block:20px;border-block:1px solid var(--ui-line)}
.recovery-history .section-head,.recovery-controls{display:flex;gap:10px;flex-wrap:wrap;align-items:end;margin:16px 0}
.recovery-history .section-head{margin-top:0;align-items:flex-start}
.recovery-history .section-head>div{flex:1 1 450px}
.recovery-controls span{font-size:14px;color:var(--ui-muted);padding:10px 0}
.recovery-history h3{display:flex;align-items:center;gap:7px;margin:0;font-size:16px;color:var(--ui-ink)}
.recovery-history h3 svg{color:var(--ui-accent)}
.recovery-history td{vertical-align:top;overflow-wrap:anywhere}
.recovery-history td small{display:block;margin-top:6px;font-size:13px;color:var(--ui-muted)}
.recovery-history input[type=checkbox]{width:18px;height:18px;accent-color:var(--indigo-9);cursor:pointer}
.recovery-history table{min-width:1050px;font-size:14px}
.recovery-error{color:var(--night-danger,#ad3144)}
.recovery-result{padding:12px;border-radius:9px;background:var(--indigo-3);color:var(--ui-accent);margin-bottom:12px}
.recovery-result summary{cursor:pointer;margin-top:8px}
@container orders (max-width:535px){
 .recovery-controls :deep(.admin-date-range){min-width:0;width:100%}
 .recovery-controls :deep(.admin-date-trigger){padding-inline:7px;font-size:13px;gap:6px}
 .recovery-controls button{flex:auto}
}

</style>
