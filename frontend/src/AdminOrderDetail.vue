<script setup>
import { computed, inject, onBeforeUnmount, onMounted, ref } from 'vue'
import { usePaymentAccess } from './staff-access.js'
import { shareOrder } from './marketing-order.js'
import { adminBase } from './admin-routing.js'
import { adminDate, adminDay } from './admin-time.js'
import AdminCopy from './AdminCopy.vue'
import StudioDialog from './StudioDialog.vue'
import StripeOrderDiagnosis from './StripeOrderDiagnosis.vue'

// A list row already has its snapshot. A receipt from a batch needs an exact,
// authorised lookup by payment day. Never substitute a neighbouring row.
const props = defineProps({ order: {type:Object,required:true}, api: Function, diagnosticsApi: Function })
defineEmits(['close'])
const { isAdmin, canViewPayment } = usePaymentAccess()
const item = ref(!props.api && canViewPayment(props.order) ? props.order : null)
const loading = ref(false), error = ref('')
const states = {PAID:'已支付',PENDING:'待支付',CANCELLED:'已取消',EXPIRED:'已过期'}
const types = {COINS:'金币充值',SUBSCRIPTION:'首订',RENEWAL:'主动续购'}
const params = computed(()=>{
  const day = adminDay(props.order.paid_at ?? null)
  return new URLSearchParams({from:day,to:day,orderId:props.order.id,currency:props.order.currency || 'USD'})
})
async function load() {
  if (!props.api || loading.value) return
  loading.value = true
  error.value = ''
  try {
    if (!props.order.id || !params.value.get('from')) throw new Error('缺少订单编号或到账日')
    const data = await props.api('/api/admin/orders?'+params.value+'&dateField=paid&mode=live&page=1&size=20')
    item.value = data.items.find(row=>canViewPayment(row) && row.id===props.order.id)
    if (!item.value) error.value = '没有找到与该编号和到账日期一致的订单'
  } catch (e) { error.value = e.message }
  finally { loading.value = false }
}
const site = inject('adminSite', ref(''))
const scope = inject('adminPreferenceScope', ref('admin'))
const transfer = ref('')
let sender
onMounted(async () => {
  if (!props.api) return
  try {
    sender = shareOrder(() => item.value && ({
      site: site.value, scope: scope.value, order: Object.fromEntries(params.value),
      state: JSON.parse(sessionStorage.getItem('nova-marketing-state-' + scope.value))
    }))
    transfer.value = sender?.key || ''
  } catch { /* An unavailable cross-tab channel never affects the in-place lookup. */ }
  await load()
})
onBeforeUnmount(() => sender?.close())
const amount = computed(()=>new Intl.NumberFormat('en-US',{style:'currency',currency:item.value?.currency || 'USD'}).format(Number(item.value?.price_minor || 0)/100))
const pairs = computed(()=>{
  const row=item.value
  return [['订单编号',row.id],['用户 ID',row.subject],['邮箱',row.email],['注册时间',adminDate(row.registered_at)],
    ['套餐',row.title],['套餐编号',row.product_id],['购买类型',Number(row.auto_renewal)?'自动续订':types[row.purchase_type] || row.purchase_type],
    ['支付状态',states[row.status] || row.status],['金额',amount.value],['支付模式',row.mode],['支付凭证',row.provider_ref],
    ['到账金币',row.coins],['其中赠送',row.bonus_coins],['订阅小时',row.duration_hours],['投流链接',row.link_name],
    ['投手',row.operator_name],['创建时间',adminDate(row.created_at)],['过期时间',adminDate(row.expires_at)],['支付时间',adminDate(row.paid_at)]]
})
</script>
<template>
  <StudioDialog v-if="canViewPayment(order)" title="订单详情" :subtitle="(order.id || '')+' · UTC−7'" size="wide" class="orders-detail-modal"
    :stable="!!api" :error="error" @close="$emit('close')">
    <p v-if="loading" class="studio-status" role="status">正在读取订单…</p>
    <button v-else-if="error" type="button" class="admin-secondary" @click="load">重试</button>
    <StripeOrderDiagnosis v-if="isAdmin && item && diagnosticsApi" :api="diagnosticsApi" :order-id="item.id" :mode="item.mode" />
    <dl v-if="item" class="studio-pairs orders-detail">
      <template v-for="[label,value] in pairs" :key="label">
        <dt>{{ label }}</dt>
        <dd>{{ value ?? '—' }}<AdminCopy v-if="['订单编号','邮箱','支付凭证'].includes(label)" :value="value" :label="label" /></dd>
      </template>
    </dl>
    <template v-if="api" #footer>
      <a v-if="item && transfer" class="admin-secondary" :href="adminBase+'/orders?source=marketing#'+transfer" target="_blank" rel="noopener noreferrer">在新标签页打开订单管理</a>
      <span v-else-if="item">当前浏览器不支持新页核单，请在此查看。</span>
    </template>
  </StudioDialog>
</template>
