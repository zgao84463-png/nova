<script setup>
import { useOperatorPermission } from './operator-permissions.js'
import { usePaymentAccess } from './staff-access.js'
const can = useOperatorPermission()
const { isAdmin, canViewPayment } = usePaymentAccess()
import { metricTone } from './admin-metrics.js'
import StudioDialog from './StudioDialog.vue'
import { CalendarDays, Layers, Repeat2 } from '@lucide/vue' 
import { computed, onUnmounted, ref, watch } from 'vue'
import AdminPagination from './AdminPagination.vue'
import AdminUserActivity from './AdminUserActivity.vue'
import AdminOrderDetail from './AdminOrderDetail.vue'
import { adminDate } from './admin-time.js'
const props = defineProps({ api: Function, query: Object, operator: Boolean })
const heatmap = ref(null), renewals = ref(null), loading = ref(false), error = ref(''), renewalError = ref(''), page = ref(1), size = ref(20) 
const panel=ref('')
const showNotes=ref(false)
const showHeatmap=computed(()=>panel.value==='daily' || panel.value==='batch')
const showRenewals=computed(()=>panel.value==='renewals' && isAdmin.value)
const panelTitle=computed(()=>showRenewals.value?'管理员续订分析':panel.value==='daily'?'每日对账':'365 天批次热力表')
const basis = ref('ORDER')
const daily = computed(() => basis.value === 'PAID')
const receiptWindow = computed(() => ({ from: 0, to: daily.value ? 0 : 364 }))
const basisLabel = computed(() => daily.value ? '到账日' : basis.value === 'ORDER' ? '订单创建日' : '首次获客日')
const batchQuery = computed(() => ({ ...props.query, batchBasis: basis.value }))
let version = 0, renewalVersion = 0
const selectedOrder = ref(null), selectedDetail = ref(null), selectedCustomer = ref(null)
const detail = ref(null), detailLoading = ref(false), detailError = ref('')
const detailTitle = computed(() => selectedDetail.value?.window ? '回收明细' : '付款客户明细')
let detailVersion = 0
const params = v => new URLSearchParams(Object.entries(v).filter(([,v])=>v!==''&&v!=null))
const moneyFormat = computed(() => new Intl.NumberFormat('en-US', {
  style: 'currency', currency: heatmap.value?.currency || props.query.currency || 'USD'
}))
const money = value => moneyFormat.value.format(Number(value || 0) / 100)
import { recoveryMetrics } from './marketing-recovery.js'
const batches = computed(() => (heatmap.value?.items || []).map(row => ({...row, recovery: recoveryMetrics(row)})))
const max = computed(() => Math.max(1,...(heatmap.value?.items||[]).flatMap(r=>r.cells.map(c=>Number(c.revenueMinor||0)))))
const shade = cell => cell.future ? {} : {background:`rgba(38,155,119,${.05+Math.sqrt(Number(cell.revenueMinor||0)/max.value)*.42})`}
const statuses = { active:'生效中',canceled:'已取消',past_due:'逾期',unpaid:'未付款',incomplete:'首款未完成',incomplete_expired:'首款已过期',trialing:'试用中',paused:'已暂停' }
let heatTarget, detailTarget
async function load(next = 1, limit = size.value) {
  const current = ++version
  heatTarget = { next, limit }
  loading.value = true
  error.value = ''
  try {
    const result = await props.api('/api/admin/marketing/heatmap?' + params({
      ...batchQuery.value, page: next, size: limit
    }))
    if (current !== version) return
    heatmap.value = result
    page.value = result.page
    size.value = limit
  } catch (e) {
    if (current !== version) return
    if ([401, 403].includes(e.status)) { closeDetail(); heatmap.value = null }
    error.value = e.status || e.name === 'TimeoutError' ? e.message : '热力表加载失败，请检查网络后重试。'
  } finally { if (current === version) loading.value = false }
}
async function loadRenewals() {
  if (!isAdmin.value) return
  const v = ++renewalVersion; renewalError.value = ''
  try { const r=await props.api('/api/admin/marketing/renewal-insights?'+params(batchQuery.value));if(v===renewalVersion)renewals.value=r } catch(e){if(v===renewalVersion)renewalError.value=e.message}
}
function windowLabel(cell) {
  return cell.from === cell.to ? `D${cell.from}` : `D${cell.from}–${cell.to}`
}
function openDetail(row, window = null) {
  selectedDetail.value = { day: row.day, window }
  selectedCustomer.value = null
  detail.value = null
  void loadDetail()
}
async function loadDetail(next = 1) {
  if (props.operator) return
  const request = ++detailVersion
  detailTarget = next
  const { day, window } = selectedDetail.value
  detailLoading.value = true
  detailError.value = ''
  try {
    const query = { ...batchQuery.value, from: day, to: day, page: next, size: 20 }
    if (window) Object.assign(query, { dayFrom: window.from, dayTo: window.to, receiptType: isAdmin.value ? 'ALL' : 'INITIAL' })
    const endpoint = window ? 'payments' : 'payment-customers'
    const data = await props.api('/api/admin/marketing/' + endpoint + '?' + params(query))
    if (request === detailVersion) detail.value = window ? { ...data, items: data.items.filter(canViewPayment) } : data
  } catch (err) {
    if (request !== detailVersion) return
    if ([401, 403].includes(err.status)) {
      detail.value = selectedCustomer.value = selectedOrder.value = null
    }
    detailError.value = err.status || err.name === 'TimeoutError' ? err.message : '明细加载失败，请检查网络后重试。'
  } finally {
    if (request === detailVersion) detailLoading.value = false
  }
}
function closeDetail() {
  if (!selectedDetail.value) return
  detailVersion++
  selectedOrder.value = null
  selectedDetail.value = null
  selectedCustomer.value = null
}
function resetReport(){
  closeDetail()
  version++;renewalVersion++
  heatmap.value=null;renewals.value=null
  loading.value=false
  error.value='';renewalError.value='';page.value=1
  if(showHeatmap.value) void load()
  if(showRenewals.value) void loadRenewals()
}
watch(batchQuery,resetReport)
function openPanel(next){
  if(next==='renewals' && !isAdmin.value) return
  panel.value=next
  const requested=next==='daily'?'PAID':daily.value?'ORDER':basis.value
  if(requested!==basis.value){basis.value=requested;return}
  if(showHeatmap.value && !heatmap.value && !loading.value) void load()
  if(showRenewals.value && !renewals.value) void loadRenewals()
}
function closePanel(){
  closeDetail()
  showNotes.value=false
  panel.value=''
}
onUnmounted(()=>{version++;renewalVersion++;detailVersion++})
</script>
<template>
  <section class="insight-panel">
    <header><div><h3>每日对账与长期回报</h3><p>按当前查询条件，查看每日到账和批次回款。</p></div>
      <nav aria-label="回款报表">
        <button aria-haspopup="dialog" @click="openPanel('daily')"><CalendarDays :size="15"/>每日对账</button>
        <button aria-haspopup="dialog" @click="openPanel('batch')"><Layers :size="15"/>365 天批次热力表</button>
        <button v-if="isAdmin" aria-haspopup="dialog" @click="openPanel('renewals')"><Repeat2 :size="15"/>管理员续订分析</button>
      </nav>
    </header>
    <StudioDialog v-if="panel" :title="panelTitle" :subtitle="query.from+' 至 '+query.to+' · UTC−7 · '+(query.currency||'USD')"
      size="full" class="insight-dialog" stable @close="closePanel">
      <div class="insight-toolbar">
        <nav class="insight-views" aria-label="切换回款视图">
          <button type="button" :aria-pressed="panel==='daily'" @click="openPanel('daily')">按日到账</button>
          <button type="button" :aria-pressed="panel==='batch'" @click="openPanel('batch')">批次热力表</button>
          <button type="button" v-if="isAdmin" :aria-pressed="showRenewals" @click="openPanel('renewals')">续订分析</button>
        </nav>
        <div v-if="!daily && !operator" class="batch-basis">
          <label>归批方式
            <select v-model="basis" aria-label="归批方式">
              <option value="ORDER">订单创建日</option>
              <option value="ACQUISITION">首次获客日</option>
            </select>
          </label>
        </div>
        <span v-if="panel==='batch' && heatmap && !heatmap.byDrama" class="heat-scale">回款低<i></i>高</span>
        <button type="button" class="insight-help" aria-haspopup="dialog" @click="showNotes=true">统计说明</button>
      </div>
      <StudioDialog v-if="showNotes" title="统计说明" :subtitle="panelTitle+' · UTC−7'" @close="showNotes=false">
        <p v-if="daily">按 UTC−7 到账日核对投手面板。{{ !isAdmin ? '仅统计主动付款。' : '含主动复购，不含自动续订。' }}正式注册按建号日统计，游客结账不计注册。</p>
        <p v-else-if="!isAdmin">按{{ basisLabel }}分批，仅统计主动付款。</p>
        <p v-else-if="basis==='ORDER'">按原始订单创建日分批，复购另计，续订归回原订单。</p>
        <p v-else>按首次有效广告访问日分批，汇总此后创建的订单和关联续订。缺少访问记录的客户不计入。</p>
        <p v-if="!daily && isAdmin">日期筛选同时应用于热力表和订阅分析，按 UTC−7 统计。</p>
        <template v-if="showHeatmap">
          <p v-if="!daily && !heatmap?.byDrama">毛回本率 = 总回收 ÷ 批次当日的投放总消耗。首次达到 100% 时记录回本日，D0 为当天。</p>
          <p v-if="daily" class="basis-note">成交金额仅含主动付款，未扣退款、拒付及手续费。<template v-if="!operator">点击金额查看订单，点击人数核对同一账号的多笔付款。<template v-if="!query.operatorId">当前为全站汇总，包含未分配订单。核对个人面板时请先选择投手。</template></template></p>
          <p v-else class="basis-note">{{ !isAdmin ? "总回收仅含主动付款" : "总回收包含首付和续订" }}，未扣退款、拒付损失和手续费。消耗为零或缺失时，毛回本率显示「—」。</p>
          <p v-if="heatmap?.note">{{ heatmap.note }}</p>
        </template>
      </StudioDialog>
    <template v-if="showHeatmap">
      <p v-if="error" class="insight-error" role="alert">{{ error }} <button @click="load(heatTarget.next, heatTarget.limit)">重试</button></p>
      <template v-if="heatmap">
        <p v-if="!daily && heatmap.byDrama" class="basis-note">单剧无法分摊投放消耗，仅展示回收金额。</p>
        <div :key="page + '-' + size" class="heatmap-scroll studio-table-viewport" role="region" tabindex="0" :class="{'daily-receipts':daily}" :aria-label="daily ? '每日对账' : '365 天批次回款'" :aria-busy="loading"><table>
          <thead><tr>
            <th scope="col">{{ basisLabel }}</th><th scope="col" data-metric="spend">投放消耗</th>
            <th scope="col" data-metric="income" :title="daily ? '当日主动付款到账金额' : !isAdmin ? 'D0–D364 主动付款合计' : 'D0–D364 已到账回款合计，含关联续订，未扣退款'">{{ daily ? '业务成交金额' : '总回收' }}</th>
            <th scope="col" data-metric="rate" class="heat-rate" title="回款 ÷ 当日投放消耗 × 100%">{{ daily ? '当日 ROI' : '毛回本率' }}</th>
            <th v-if="daily" data-metric="people" scope="col">正式注册人数</th>
            <th v-if="!operator" data-metric="people" scope="col" title="同一账号只计一人">付款客户（去重）</th>
            <th v-if="!operator" data-metric="orders" scope="col" :title="isAdmin ? '已付款的原始订单笔数，续订除外' : '主动付款笔数'">付款订单数</th>
            <th v-for="w in (daily ? [] : heatmap.windows)" :key="w.from" scope="col">{{ w.label }}</th>
          </tr></thead>
          <tbody>
            <tr v-for="row in batches" :key="row.day">
              <th scope="row">{{ row.day }}</th>
              <td :data-metric="metricTone('spend',row.spendRecorded === false ? null : row.spendMinor)">{{ row.spendRecorded === false ? '—' : money(row.spendMinor) }}</td>
              <td class="heat-total">
                <button v-if="!operator" type="button" class="heatmap-payment" aria-haspopup="dialog"
                  :data-metric="metricTone('income',row.recovery.total)" :aria-label="row.day+(daily ? ' 成交明细' : ' 总回收明细')" @click="openDetail(row,receiptWindow)">{{ money(row.recovery.total) }}</button>
                <span v-else :data-metric="metricTone('income',row.recovery.total)">{{ money(row.recovery.total) }}</span>
              </td>
              <td class="heat-rate" :class="{covered:row.recovery.covered}">
                <span v-if="row.recovery.progress == null" class="heat-none" :title="heatmap.byDrama ? '投放消耗无法按剧集分摊' : row.spendRecorded === false ? '未录入投放消耗' : '投放消耗为零'">—</span>
                <template v-else>
                  <strong>{{ row.recovery.percent }}</strong>
                  <small v-if="!daily && row.paybackDay != null">D{{ row.paybackDay }} 回本</small>
                  <div class="heat-track" aria-hidden="true"><i :style="{width:row.recovery.progress+'%'}"></i></div>
                </template>
              </td>
              <td v-if="daily" :data-metric="metricTone('people',row.registrations)">{{ row.registrations ?? '—' }}</td>
              <td v-if="!operator">
                <button v-if="row.paidCustomers > 0" data-metric="people" type="button" class="heatmap-payment" aria-haspopup="dialog"
                  :aria-label="`${row.day} 付款客户明细 ${row.paidCustomers} 人`" @click="openDetail(row)">{{ row.paidCustomers }}</button>
                <span v-else>{{ row.paidCustomers ?? '—' }}</span>
              </td>
              <td v-if="!operator" :data-metric="metricTone('orders',row.paidOrders)">{{ row.paidOrders ?? '—' }}</td>
              <td v-for="cell in (daily ? [] : row.cells)" :key="cell.from" :style="shade(cell)" :class="{future:cell.future}">
                <button v-if="!operator && !cell.future" type="button" class="heatmap-payment"
                  :aria-label="`${row.day} ${windowLabel(cell)} 回收明细 ${money(cell.revenueMinor)}`"
                  aria-haspopup="dialog" @click="openDetail(row, cell)">{{ money(cell.revenueMinor) }}</button>
                <span v-else>{{ cell.future ? '未到期' : money(cell.revenueMinor) }}</span>
                <small v-if="!cell.future && !cell.mature">统计中</small>
              </td>
            </tr>
            <tr v-if="!heatmap.items.length"><td :colspan="heatmap.windows.length + (operator ? 4 : 6)">暂无投放批次</td></tr>
          </tbody>
        </table></div>
        <AdminPagination :page="page" :size="size" :sizes="[10,20]" :total="heatmap.total" :busy="loading" @update:page="load($event)" @update:size="load(1, $event)" />
      </template>
      <p v-else-if="loading" role="status">正在查询回款…</p>
    </template>
    <StudioDialog v-if="!operator && selectedDetail" class="renewal-detail" size="full" stable :title="detailTitle"
      :subtitle="basisLabel+' '+selectedDetail.day+' · '+(daily?'主动付款':selectedDetail.window?windowLabel(selectedDetail.window):'365 天内主动付款')+' · UTC−7'"
      @close="closeDetail">
        <p v-if="detailError" class="insight-error" role="alert">{{ detailError }} <button type="button" @click="loadDetail(detailTarget)">重试</button></p>
        <p v-else-if="detailLoading && !detail" role="status">正在查询明细…</p>
        <AdminUserActivity v-if="selectedCustomer" :key="selectedCustomer.subject" :api="api" :user="selectedCustomer"
          @close="selectedCustomer = null" />
        <template v-if="detail">
          <p v-if="detail.summary" class="renewal-detail-summary">
            <template v-if="isAdmin && !daily">首付 {{ money(detail.summary.initialMinor) }} + 续订 {{ money(detail.summary.renewalMinor) }} =</template><template v-else>主动付款</template>
            <strong>{{ money(isAdmin ? detail.summary.revenueMinor : detail.summary.initialMinor) }}</strong> · {{ detail.summary.orders }} 笔 · {{ detail.summary.customers }} 人
          </p>
          <p v-else class="renewal-detail-summary">共 <strong>{{ detail.total }}</strong> 位付款客户 · {{ detail.paidOrders }} 笔主动付款</p>
          <div v-if="detail.items.length" :key="detail.page" class="renewal-detail-table studio-table-viewport" tabindex="0" role="region" :aria-label="detailTitle" :aria-busy="detailLoading">
            <table v-if="selectedDetail.window">
              <thead><tr><th>订单</th><th>类型</th><th v-if="daily">投手 / 投流链接 ID</th><th>客户邮箱</th><th>{{ daily ? '订单创建时间' : '原订单首付时间' }}（UTC−7）</th><th>到账时间（UTC−7）</th><th>到账金额</th></tr></thead>
              <tbody>
                <tr v-for="row in detail.items" :key="row.id">
                  <td><button type="button" class="heatmap-payment" aria-haspopup="dialog" v-if="can('orders.view')" @click="selectedOrder=row">{{ row.id }}</button><span v-else>{{row.id}}</span></td>
                  <td>{{ !isAdmin || daily ? '主动付款' : row.charge_type === 'RENEWAL' ? '续订' : '首付' }}</td>
                  <td v-if="daily">{{ row.operator_name || '未分配' }}<small>{{ row.traffic_id || '无投流链接' }}</small></td>
                  <td>{{ row.email || '—' }}</td>
                  <td>{{ adminDate(daily ? row.order_created_at : row.first_paid_at) }}</td>
                  <td>{{ adminDate(row.paid_at) }}</td>
                  <td :data-metric="metricTone('income',row.price_minor)">{{ money(row.price_minor) }}</td>
                </tr>
              </tbody>
            </table>
            <table v-else>
              <thead><tr><th>客户</th><th>客户邮箱</th><th>主动付款笔数</th><th>主动到账金额</th><th>操作</th></tr></thead>
              <tbody>
                <tr v-for="row in detail.items" :key="row.subject">
                  <td>{{ row.display_name || row.subject }}</td>
                  <td>{{ row.email || '—' }}</td>
                  <td>{{ row.orders }}</td>
                  <td :data-metric="metricTone('income',row.revenueMinor)">{{ money(row.revenueMinor) }}</td>
                  <td><button type="button" class="heatmap-payment" v-if="can('users.activity')" @click="selectedCustomer = { ...row, display_name: row.display_name || row.email || row.subject }">用户详情</button><span v-else>—</span></td>
                </tr>
              </tbody>
            </table>
          </div>
          <p v-else>{{ selectedDetail.window ? '该区间暂无到账记录。' : '该批次暂无付款客户。' }}</p>
          <AdminPagination v-if="detail.total > detail.pageSize" :page="detail.page" :size="detail.pageSize"
            :sizes="[20]" :total="detail.total" :busy="detailLoading" @update:page="loadDetail" />
        </template>
        <AdminOrderDetail v-if="selectedOrder" :order="selectedOrder" :api="api" :diagnostics-api="can('stripe-monitor.view') ? api : undefined" @close="selectedOrder=null"/>
    </StudioDialog>
    <div v-if="showRenewals"><p v-if="renewalError" class="insight-error" role="alert">{{ renewalError }} <button @click="loadRenewals">重试</button></p><template v-if="renewals"><p>{{ basisLabel }} · 订阅回款（D0–D364）</p><div class="renewal-kpis"><article :data-metric="metricTone('orders',renewals.summary.subscriptions)"><span>已首款成功的订阅</span><strong>{{ renewals.summary.subscriptions }}</strong></article><article :data-metric="metricTone('people',renewals.summary.customers)"><span>去重订阅客户</span><strong>{{ renewals.summary.customers }}</strong></article><article :data-metric="metricTone('people',renewals.summary.retainedCustomers)"><span>持续扣款留存客户</span><strong>{{ renewals.summary.retainedCustomers }}</strong></article><article :data-metric="metricTone('income',renewals.summary.revenueMinor)"><span>已关联订阅真实回款</span><strong>{{ money(renewals.summary.revenueMinor) }}</strong></article></div><div class="renewal-layout"><div class="renewal-scroll"><table><thead><tr><th>订阅状态</th><th>份数</th><th>客户数（分组不可相加）</th></tr></thead><tbody><tr v-for="r in renewals.statuses" :key="r.status+'-'+r.cancelAtPeriodEnd"><td>{{ statuses[r.status]||r.status }}{{ r.cancelAtPeriodEnd?' · 到期取消':'' }}</td><td :data-metric="metricTone('orders',r.subscriptions)">{{ r.subscriptions }}</td><td :data-metric="metricTone('people',r.customers)">{{ r.customers }}</td></tr></tbody></table></div><div class="renewal-scroll"><table><thead><tr><th>实际成功轮次</th><th>订阅份数</th><th>真实回款</th></tr></thead><tbody><tr v-for="r in renewals.rounds" :key="r.round"><td>{{ r.round===0?'首次订阅':'第 '+r.round+' 次续订' }}</td><td :data-metric="metricTone('orders',r.subscriptions)">{{ r.subscriptions }}</td><td :data-metric="metricTone('income',r.revenueMinor)">{{ money(r.revenueMinor) }}</td></tr></tbody></table></div></div><p>{{ renewals.note }}</p></template><p v-else-if="!renewalError">正在查询订阅数据…</p></div>
    </StudioDialog>
  </section>
</template>
<style scoped>
.insight-panel{background:var(--mk-paper);border:1px solid var(--mk-line);border-radius:16px;min-width:0;color:var(--mk-ink);padding:var(--mk-pad)}
.insight-panel header{display:flex;align-items:center;justify-content:space-between;gap:12px;flex-wrap:wrap}
.insight-panel h3{font-size:17px;margin:0;color:var(--mk-ink)}
.insight-panel p{font-size:13px;line-height:1.65;color:var(--mk-muted)}
.insight-panel nav{display:flex}
.insight-panel :where(nav, .insight-error) button{font:inherit;display:inline-flex;gap:6px;align-items:center;justify-content:center;border:1px solid var(--mk-line);border-radius:8px;background:var(--mk-paper);color:var(--mk-accent);padding:8px 12px;cursor:pointer}
.insight-panel .heatmap-payment{padding:2px 0;border:0;border-radius:3px;background:transparent;color:var(--mk-accent);text-decoration:underline;text-underline-offset:3px}
.heatmap-payment:focus-visible,.renewal-detail button:focus-visible,.renewal-detail a:focus-visible{outline:2px solid var(--indigo-8);outline-offset:3px}
.renewal-detail-summary{padding:10px 13px;border-radius:9px;background:var(--mk-wash)}
.renewal-detail-summary strong,.renewal-detail a{color:var(--mk-accent)}
.renewal-detail a{text-decoration:underline;text-underline-offset:3px}
.renewal-detail-table,.renewal-scroll{overflow:auto;border-radius:10px;border:1px solid var(--mk-line)}
.heatmap-scroll{overflow:auto}
.insight-panel :is(.heatmap-scroll,.renewal-detail-table,.renewal-scroll) table{border-collapse:separate;border-spacing:0;white-space:nowrap;width:100%;font-size:14px;font-variant-numeric:tabular-nums}
.insight-panel :is(.heatmap-scroll,.renewal-detail-table,.renewal-scroll) :is(th,td){padding:11px 12px;border-bottom:1px solid var(--mk-line);text-align:right}
.insight-panel :is(th,td):first-child{text-align:left}
.insight-panel thead th{font-size:13px;background:var(--mk-wash);color:var(--mk-muted);font-weight:600}
.heatmap-scroll th:first-child{position:sticky;left:0}
.heatmap-scroll td{border-right:2px solid var(--mk-paper)}
.heatmap-scroll small{display:block}
.renewal-kpis{display:grid;grid-template-columns:repeat(4,minmax(0,1fr));gap:12px;margin:16px 0}
.insight-panel .renewal-kpis article{padding:16px;background:var(--mk-wash);border-radius:10px;box-shadow:none}
.renewal-kpis span{font-size:13px;color:var(--mk-muted)}
.renewal-kpis strong{display:block;font-size:clamp(19px,2cqi,27px);margin-top:7px;color:var(--mk-ink)}
.renewal-kpis article[data-metric] strong{color:var(--metric-ink)}
.renewal-layout{display:grid;gap:16px}
.insight-error{background:var(--night-danger-soft,#fff0f1);color:var(--night-danger,#a2374a)!important;padding:12px}
/* Long-term returns */
.insight-panel>header{flex-wrap:wrap;gap:12px}
.insight-panel>header p,.insight-panel>div>p:not(.insight-error){margin:5px 0 0;font-size:13px;color:var(--slate-11)}
.insight-panel>header nav{flex-wrap:wrap;gap:4px;background:var(--slate-3);border-radius:10px;padding:4px}
.insight-panel>header nav button{font-size:14px;background:transparent;color:var(--slate-11);border:0;padding:8px 12px}
.insight-panel>header nav button[aria-expanded=true]{color:var(--indigo-11);background:var(--night-surface,#fff);box-shadow:0 1px 4px #18274420;font-weight:600}
.batch-basis{display:flex;align-items:center;flex-wrap:wrap;gap:8px 16px;margin-top:16px;font-size:13px;color:var(--slate-11)}
.batch-basis select{margin-left:6px;background:var(--night-surface,#fff);color:var(--slate-12);border:1px solid var(--slate-7);border-radius:7px;padding:7px 10px}
.heatmap-scroll .heat-rate small{display:block;white-space:nowrap}
.heatmap-scroll .heat-rate small{color:inherit}
.heat-scale{display:flex;align-items:center;gap:8px;color:var(--mk-muted)}
.heat-scale{font-size:12px}
.heat-scale i{width:72px;height:8px;border-radius:2px;background:linear-gradient(90deg,var(--night-raised,#f4faf8),var(--night-success-soft,#9bd5c4))}
.heatmap-scroll{margin-top:10px;border:1px solid var(--slate-6);border-radius:10px;isolation:isolate}
.heatmap-scroll table{font-size:14px;line-height:1.4}
.heatmap-scroll :is(td,th){box-sizing:border-box;min-width:96px;padding:9px 12px;border-bottom:1px solid var(--slate-5);vertical-align:middle}
.heatmap-scroll thead th{position:sticky;top:0;z-index:2;background:var(--slate-3);font-size:13px;font-weight:600;color:var(--slate-11);height:42px}
.heatmap-scroll th:first-child{background:var(--slate-2);z-index:1;box-shadow:1px 0 var(--slate-5);min-width:114px}
.heatmap-scroll thead th:first-child{z-index:3;background:var(--slate-3)}
.heatmap-scroll tbody tr:hover :is(td,th){box-shadow:inset 0 0 0 100px #3e63dd0a}
.heatmap-scroll tbody td{height:56px}
.heatmap-scroll .heat-total{font-weight:600}
.heatmap-scroll .heat-rate{min-width:114px;color:var(--indigo-11);background:var(--indigo-2)}
.heatmap-scroll thead .heat-rate{background:var(--indigo-3)}
.heat-rate.covered{color:var(--night-success,#096446);background:var(--night-subtle,#e7f8f1)}
.heat-rate strong{font-weight:650}
.heat-track{margin:5px 0 0 auto;width:100%;height:4px;border-radius:5px;background:#23366418;overflow:hidden}
.heat-track i{display:block;height:100%;background:var(--indigo-9);border-radius:inherit}
.covered .heat-track i{background:#13956d}
.heatmap-scroll .future,.heat-none{color:var(--mk-muted);font-size:13px}
.heatmap-scroll .future{background:var(--slate-2);text-align:center}
.heatmap-scroll .heatmap-payment{font:inherit;color:var(--indigo-11);text-decoration-color:#4254ae55}
.heatmap-scroll .heatmap-payment[data-metric]{color:var(--metric-ink);text-decoration-color:currentColor}
.heatmap-scroll .heatmap-payment:hover{color:var(--indigo-12);text-decoration-color:currentColor}
.heatmap-scroll td[style] .heatmap-payment{color:var(--night-success,#135647);text-decoration-color:#13564755}
.heatmap-scroll small{font-size:11px;margin-top:2px;color:var(--night-warning,#725426)}
.renewal-layout{grid-template-columns:repeat(2,minmax(0,1fr))}
.renewal-scroll{min-width:0;overflow-x:auto}
.renewal-scroll table{width:100%}
.renewal-kpis article{min-width:0}
.renewal-kpis strong{overflow-wrap:anywhere;font-variant-numeric:tabular-nums}
@media(max-width:1100px){
 .renewal-layout{grid-template-columns:minmax(0,1fr);gap:14px}
 .renewal-kpis{grid-template-columns:repeat(2,minmax(0,1fr));gap:8px}
 .insight-panel .renewal-kpis article{padding:10px}
 .renewal-kpis strong{font-size:19px}
}
@media(max-width:700px){
 .insight-panel{padding:12px}
 .insight-panel>header nav button{padding:7px 8px;font-size:13px;flex:1;white-space:nowrap}
 .insight-panel>header nav{width:100%}
 .heatmap-scroll :is(th,td){padding:8px;min-width:86px;font-size:13px}
 .heatmap-scroll th:first-child{min-width:96px}
 .heatmap-scroll .heat-rate{min-width:90px}
}
.daily-receipts table{width:100%;min-width:0}
.insight-panel .insight-dialog{--dialog-width:1580px}
.insight-panel .insight-views{display:flex;flex-wrap:wrap;gap:6px}
.insight-views button[aria-pressed=true]{background:var(--ui-tint);border-color:var(--indigo-6);color:var(--ui-accent);font-weight:600}
.renewal-detail-table th{position:sticky;top:0;z-index:1}
.insight-toolbar{display:flex;align-items:center;flex-wrap:wrap;gap:8px 16px;margin-bottom:12px}
.insight-panel .insight-toolbar .batch-basis{margin:0}
.insight-toolbar .insight-help{margin-left:auto;padding:6px 8px;font-size:13px;color:var(--ui-accent);background:transparent;border:0}
.insight-toolbar .insight-help:hover{text-decoration:underline}
.insight-toolbar~.heatmap-scroll{margin-top:0}
@media(max-width:760px){
 .insight-toolbar{gap:6px 8px;margin-bottom:8px}
 .insight-toolbar .heat-scale{display:none}
 .insight-panel .insight-views{width:100%}
 .insight-panel .insight-views button{flex:1;white-space:nowrap;padding-inline:4px}
}
.insight-views button{font-size:14px}
@media(max-width:580px){
 .insight-panel .insight-views button{padding:7px;font-size:13px}
 .insight-panel .renewal-detail-table td{font-size:13px;padding:8px}
}
</style>
