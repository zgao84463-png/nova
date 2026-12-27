<script setup>
import StudioTableFocus from './StudioTableFocus.vue'
import StudioDialog from './StudioDialog.vue'
import { CircleAlert, RefreshCw } from '@lucide/vue'
import AdminCopy from './AdminCopy.vue'
import { onMounted,reactive,ref } from 'vue'
import AdminDateRange from './AdminDateRange.vue'
import AdminPagination from './AdminPagination.vue'
import AdminRenewalRecoveryHistory from './AdminRenewalRecoveryHistory.vue'
import StripeOrderDiagnosis from './StripeOrderDiagnosis.vue'
import { adminDate,adminRange } from './admin-time.js'
const props=defineProps({api:Function})
const filters=reactive({...adminRange(1),source:'',environment:'live',order_id:'',code:''})
const rows=ref({items:[],page:1,size:20,total:0}),busy=ref(false),error=ref('')
const showRecovery=ref(false), recovery=ref(null), failure=ref(null)
const sources={STRIPE:'Stripe 已验证',BACKEND:'服务端',BROWSER:'浏览器上报（未核验）'}
const stages={INITIAL:'首次支付',RENEWAL:'自动续费',SESSION_EXPIRED:'会话过期',PAYMENT_CANCELED:'支付取消',STRIPE_API:'Stripe 接口',CHECKOUT_REQUEST:'结账请求',FORM_LOAD:'表单加载',FORM_TIMEOUT:'表单超时',WALLET_LOAD:'钱包加载',CONFIRM:'提交表单',VERIFY:'支付状态核对'}
async function load(page=1,size=rows.value.size){
  if(busy.value)return
  busy.value=true;error.value=''
  try{rows.value=await props.api('/api/admin/billing/failures?'+new URLSearchParams({...filters,page,size}))}
  catch(e){error.value=e.message}finally{busy.value=false}
}
onMounted(()=>load())
</script>
<template>
  <section class="admin-card payment-failures">
    <div class="section-head"><div><h2><CircleAlert :size="18"/>支付失败记录</h2><p class="admin-hint">按 Stripe 错误码、拒付码逐码翻译为中文，括号内为原始代码；未收录的代码显示“未知原因”。后续支付成功后仍保留失败尝试。浏览器上报不代表实际扣款失败。</p></div><div class="failure-actions"><button class="admin-secondary" aria-haspopup="dialog" @click="showRecovery=true">{{ showRecovery?'收起历史补扣':'历史续订失败补扣' }}</button><button class="admin-secondary" :disabled="busy" @click="load()"><RefreshCw :size="15"/>刷新</button></div></div>
    <StudioDialog v-if="showRecovery" title="历史续订失败补扣" size="full" stable
      :locked="recovery?.submitting" @close="showRecovery=false">
      <AdminRenewalRecoveryHistory ref="recovery" :api="props.api" />
    </StudioDialog>
    <StudioDialog v-if="failure" title="支付失败关联详情" :subtitle="failure.order_id || '未关联订单'" size="wide" @close="failure=null">
      <StripeOrderDiagnosis :api="props.api" :order-id="failure.order_id" :failure-id="failure.id" :mode="failure.environment==='test' ? 'stripe_test' : 'stripe'" />
      <dl class="studio-pairs">
        <template v-for="[label,value] in [
          ['发生时间',adminDate(failure.happened_at)],['来源',sources[failure.source] || failure.source],
          ['失败原因',failure.reason_label || failure.reason],['处理建议',failure.advice],
          ['事件',failure.event_type],['请求',failure.request_id],['支付',failure.payment_intent_id],
          ['账单',failure.invoice_id],['订阅',failure.subscription_id],['计划重试',adminDate(failure.next_retry_at)]
        ]" :key="label"><dt>{{ label }}</dt><dd>{{ value || '—' }}</dd></template>
      </dl>
    </StudioDialog>
    <form class="failure-filters" @submit.prevent="load()">
      <AdminDateRange v-model:from="filters.from" v-model:to="filters.to" label="发生日期（UTC−7）" :max-days="366" :disabled="busy" />
      <label>订单编号<input v-model.trim="filters.order_id" maxlength="32" placeholder="全部订单" /></label>
      <label>错误码<input v-model.trim="filters.code" maxlength="100" placeholder="例如 card_declined" /></label>
      <label>来源<select v-model="filters.source"><option value="">全部来源</option><option v-for="(name,key) in sources" :key="key" :value="key">{{ name }}</option></select></label>
      <label>环境<select v-model="filters.environment"><option value="live">正式支付</option><option value="test">沙盒支付</option><option value="">全部</option></select></label>
      <button class="admin-primary" :disabled="busy">{{ busy?'查询中…':'查询' }}</button>
    </form>
    <p v-if="error" class="failure-error" role="alert">{{ error }}</p>
    <StudioTableFocus adaptive title="支付失败记录" :page="rows.page" :total="rows.total" :error="error">
      <div class="table-wrap"><table><thead><tr><th>发生时间 / 来源</th><th>用户 / 订单</th><th>阶段 / 金额</th><th>失败原因</th><th>Stripe 错误码</th><th>处理建议 / 详情</th></tr></thead><tbody>
      <tr v-for="row in rows.items" :key="row.id">
        <td>{{ adminDate(row.happened_at) }}<small :class="{'failure-unverified':row.source==='BROWSER'}">{{ sources[row.source]||row.source }}</small><small>{{ row.environment==='test'?'沙盒':'正式' }}</small></td>
        <td>{{ row.email||row.subject||'未关联用户' }}<AdminCopy :value="row.email" label="邮箱"/><small>{{ row.title||'未关联套餐' }}</small><small>{{ row.order_id||'未关联订单' }}<AdminCopy :value="row.order_id" label="订单编号"/></small></td>
        <td>{{ stages[row.stage]||row.stage }}<small v-if="row.amount_minor!=null">{{ row.currency.toUpperCase() }} {{ (Number(row.amount_minor)/100).toFixed(2) }}</small><small v-if="row.attempt_count!=null">Stripe 第 {{ row.attempt_count }} 次尝试</small></td>
        <td class="failure-reason">{{ row.reason_label||row.reason }}<small>{{ row.message?(row.source==='BROWSER'?'浏览器提示：':'原始提示：')+row.message:'Stripe 未提供详细提示' }}</small></td>
        <td>{{ row.code_label||row.code||'未提供' }}<small v-if="row.decline_code">拒付码：{{ row.decline_label||row.decline_code }}</small><small v-if="row.error_type">类型：{{ row.error_type_label||row.error_type }}</small></td>
        <td>{{ row.advice }} <button type="button" class="admin-secondary" aria-haspopup="dialog" @click="failure=row">关联详情</button></td>
      </tr>
      <tr v-if="!rows.items.length"><td colspan="6">{{ busy?'正在加载…':'此日期范围暂无已记录的支付失败' }}</td></tr>
    </tbody></table></div>
    <AdminPagination :page="rows.page" :size="rows.size" :total="rows.total" :busy="busy" @update:page="load($event)" @update:size="load(1,$event)" />
      </StudioTableFocus>
    <p class="admin-hint">从功能上线后开始记录；会话过期、支付取消和表单校验错误不等同于银行卡拒付。历史缺失原因无法凭空补齐。</p>
  </section>
</template>
<style scoped>

.payment-failures .section-head{flex-wrap:wrap;align-items:flex-start}
.payment-failures .section-head>div:first-child{flex:1 1 450px}
.payment-failures h2,.failure-actions,.failure-actions button{display:flex;align-items:center;gap:8px}
.payment-failures h2 svg{color:var(--ui-accent)}
.failure-actions{flex-wrap:wrap}
.failure-actions button{white-space:nowrap}
.failure-filters{display:flex;flex-wrap:wrap;align-items:flex-end;gap:12px;margin:16px 0}
.failure-filters label{display:grid;gap:7px;font-size:14px;color:var(--ui-muted);min-width:0;flex:1 1 135px}
.failure-filters input,.failure-filters select{padding:9px 10px;border:1px solid var(--ui-line);border-radius:9px;font:inherit;box-sizing:border-box;width:100%;min-width:0;margin:0;background:var(--ui-paper);color:var(--ui-ink);min-height:40px}
.payment-failures table{min-width:1120px;font-size:14px}
.payment-failures td{vertical-align:top;max-width:300px;overflow-wrap:anywhere}
.payment-failures td small{display:block;margin-top:6px;color:var(--ui-muted);font-size:13px;line-height:1.6}
.payment-failures .failure-unverified{color:var(--night-warning,#90510d)}
.failure-reason,.failure-error{color:var(--night-danger,#ae3447)}
.payment-failures details{margin-top:8px}
.payment-failures summary{cursor:pointer;color:var(--ui-accent)}
.payment-failures code{font-size:13px}
@container orders (max-width:590px){
 .failure-filters :deep(.admin-date-range){width:100%;min-width:0}
 .failure-filters :deep(.admin-date-trigger){font-size:13px;padding-inline:7px;gap:6px}
 .failure-filters button{width:100%}
 .failure-actions button{font-size:13px;padding-inline:9px}
}

</style>
