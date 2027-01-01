<script setup>
import { useOperatorPermission } from './operator-permissions.js'
import { usePaymentAccess } from './staff-access.js'
const can = useOperatorPermission()
const { isAdmin, canViewPayment } = usePaymentAccess()
import { metricTone } from './admin-metrics.js'
import { onBeforeUnmount, onMounted, ref } from 'vue'
import AdminCopy from './AdminCopy.vue'
import AdminOrderDetail from './AdminOrderDetail.vue'
import { adminDate, adminDay } from './admin-time.js'
import AdminPagination from './AdminPagination.vue'
const props = defineProps({ api: Function, user: Object })
const type = ref('ALL'), page = ref(1), size = ref(20), total = ref(0)
const items = ref([]), error = ref(''), loading = ref(false)
const selected = ref(null), opening = ref(''), lookupError = ref('')
async function openOrder(row) {
  if (!row.order_id || opening.value) return
  const day = adminDay(row.order_created_at || row.created_at)
  if (!day) {lookupError.value='缺少订单创建日期，请复制编号到订单页核对';return}
  const version = generation
  opening.value=row.order_id;lookupError.value=''
  try {
    const params=new URLSearchParams({orderId:row.order_id,from:day,to:day,dateField:'created',mode:'all',currency:row.order_currency||row.currency||'USD',page:1,size:20})
    const result=await props.api('/api/admin/orders?'+params)
    if(version!==generation)return
    selected.value=result.items.find(item=>canViewPayment(item) && item.id===row.order_id && item.subject===props.user.subject)
    if(!selected.value)lookupError.value='未找到该用户的对应订单，请刷新后重试'
  } catch(e) {if(version===generation)lookupError.value=e.message}
  finally {if(version===generation)opening.value=''}
}
let generation = 0
const statuses = { PAID: '支付成功', PENDING: '待支付', EXPIRED: '已过期', FAILED: '扣款失败', REQUIRES_ACTION: '需要验证', CANCELLED: '已取消', CANCELED: '已取消', REFUNDED: '已退款', PROCESSING: '处理中' }
const subscriptions = { active: '有效', trialing: '试用中', past_due: '欠费', unpaid: '未付费', canceled: '已取消', incomplete: '未完成', incomplete_expired: '已失效', paused: '已暂停' }
function money(item) {
  if (item.amount_minor == null) return '—'
  const currency = String(item.currency || '').toUpperCase()
  try { const format = new Intl.NumberFormat('en-US', { style: 'currency', currency }); return format.format(Number(item.amount_minor) / 10 ** format.resolvedOptions().maximumFractionDigits) }
  catch { return currency + ' ' + item.amount_minor + '（最小单位）' }
}
async function load(next = 1, limit = size.value) {
  const version = ++generation
  opening.value=lookupError.value='';selected.value=null
  loading.value = true; error.value = ''; items.value = []
  try {
    const result = await props.api('/api/admin/users/' + encodeURIComponent(props.user.subject) + '/consumption-page?' + new URLSearchParams({ type: isAdmin.value ? type.value : 'INITIAL', page: next, size: limit }))
    if (version === generation) { items.value = result.items.filter(canViewPayment); page.value = result.page; size.value = result.size; total.value = result.total }
  } catch (e) { if (version === generation) { error.value = e.message; total.value = 0 } }
  finally { if (version === generation) loading.value = false }
}
onMounted(() => load())
onBeforeUnmount(() => { generation++ })
</script>
<template>
  <div class="user-consumption">
    <div class="consumption-toolbar"><label v-if="isAdmin">订单类型 <select v-model="type" @change="load(1)"><option value="ALL">全部订单</option><option value="INITIAL">消费订单</option><option value="RENEWAL">续订订单</option></select></label><button type="button" class="admin-secondary" :disabled="loading" @click="load(page)">刷新</button></div>
    <p class="admin-hint">当前网站已同步的<template v-if="isAdmin">支付记录。同一续订账单重试合并展示；失败账单显示最近一次失败，成功补扣后显示成功订单。</template><template v-else>主动付款记录。</template>时间为 UTC−7。</p>
    <p v-if="error" role="alert">{{ error }}</p>
    <p v-if="lookupError" class="admin-error" role="alert">{{ lookupError }}</p>
    <AdminOrderDetail v-if="selected" :order="selected" :diagnostics-api="can('stripe-monitor.view') ? api : undefined" @close="selected=null" />
    <div class="table-wrap"><table><thead><tr><th>类型 / 套餐</th><th>金额</th><th>支付状态</th><th>订单 / 账单</th><th v-if="isAdmin">订阅情况</th><th>时间（UTC−7）</th><th>失败信息</th></tr></thead>
      <tbody><tr v-for="item in items" :key="item.record_id">
        <td><strong>{{ item.charge_type === 'RENEWAL' ? '续订订单' : '消费订单' }}</strong><div>{{ item.title }}</div><small v-if="item.mode === 'mock' || item.mode === 'stripe_test'" class="test-label">{{ item.mode === 'mock' ? '模拟支付' : '沙盒测试' }}</small></td>
        <td class="amount" :data-metric="item.status==='PAID' ? metricTone('income',item.amount_minor) : undefined">{{ money(item) }}</td>
        <td><span class="payment-state" :class="{ paid: item.status === 'PAID', failed: item.status === 'FAILED' || item.status === 'REQUIRES_ACTION' }">{{ statuses[item.status] || item.status }}</span></td>
        <td class="references"><div>{{ item.failed_at && item.charge_type === 'RENEWAL' ? '原订单：' : '订单：' }}{{ item.order_id }}<AdminCopy v-if="item.order_id" :value="item.order_id" label="订单号" /></div>
          <button v-if="item.order_id && can('orders.view')" type="button" class="admin-secondary" :disabled="!!opening" @click="openOrder(item)">{{opening===item.order_id?'正在读取…':item.record_id?.startsWith('invoice:')?'查看原订单':'查看该单'}}</button><div v-if="item.invoice_id">账单：{{ item.invoice_id }}</div></td>
        <td v-if="isAdmin" class="references"><template v-if="item.subscription_id"><div>{{ item.subscription_id }}</div><div>{{ subscriptions[item.subscription_status] || item.subscription_status || '状态未同步' }}{{ item.cancel_at_period_end ? ' · 到期取消' : '' }}</div><div v-if="item.period_end">当前账期结束：{{ adminDate(item.period_end) }}</div></template><template v-else>—</template></td>
        <td class="times"><div>发起：{{ adminDate(item.created_at) }}</div><div v-if="item.paid_at">成功：{{ adminDate(item.paid_at) }}</div><div v-if="item.failed_at">最近失败：{{ adminDate(item.failed_at) }}</div><div v-if="isAdmin && item.next_retry_at">记录的下次重试：{{ adminDate(item.next_retry_at) }}</div></td>
        <td class="failure"><template v-if="item.failed_at"><div>{{ item.failure_reason || '未提供明确原因' }}</div><small>{{ item.decline_code || item.code || '—' }}</small></template><template v-else>—</template></td>
      </tr><tr v-if="!items.length"><td :colspan="isAdmin ? 7 : 6" class="admin-hint">{{ loading ? '正在加载…' : error ? '加载失败，请刷新重试' : isAdmin ? '暂无消费订单或续订记录' : '暂无消费订单' }}</td></tr></tbody>
    </table></div>
    <AdminPagination :page="page" :size="size" :total="total" :busy="loading" @update:page="load($event)" @update:size="load(1, $event)" />
  </div>
</template>
<style scoped>
.consumption-toolbar{display:flex;align-items:center;gap:12px;flex-wrap:wrap}.consumption-toolbar label{display:flex;align-items:center;gap:8px}.consumption-toolbar select{width:auto;margin:0}.user-consumption table{min-width:1120px}.user-consumption td{vertical-align:top}.references{max-width:265px;overflow-wrap:anywhere;font-size:13px;line-height:1.7}.times{min-width:185px;font-size:13px;line-height:1.8}.amount{white-space:nowrap;font-weight:600}.payment-state{display:inline-block;white-space:nowrap;padding:5px 9px;border-radius:6px;background:var(--night-subtle,#eee8f5);color:var(--night-text,#654679)}.payment-state.paid{background:var(--night-subtle,#e2f5e9);color:var(--night-success,#17683a)}.payment-state.failed{background:var(--night-danger-soft,#fce7e7);color:var(--night-danger,#a62937)}.failure{min-width:160px;max-width:260px;overflow-wrap:anywhere}.failure small,.test-label{color:var(--night-warning,#805517)}.test-label{display:inline-block;background:var(--night-warning-soft,#fff1d8);padding:2px 6px;border-radius:4px;margin-top:5px}
</style>
