<script setup>
import StudioMetricLegend from './StudioMetricLegend.vue'
import { metricTone, roiTone, metricCategory } from './admin-metrics.js'
import StudioTableFocus from './StudioTableFocus.vue'
import StudioDialog from './StudioDialog.vue'
import { Wallet, CreditCard, ReceiptText, CircleDollarSign, ChartNoAxesColumn, Download, RefreshCw, SlidersHorizontal, Plus, Users } from '@lucide/vue'
import AdminOrderDetail from './AdminOrderDetail.vue'
import MarketingExports from './MarketingExports.vue'
import { useDramaTitle } from './catalog-titles.js'
const displayDramaTitle = useDramaTitle()

import { computed, inject, onBeforeUnmount, onMounted, ref, shallowRef } from 'vue'
import AdminDateRange from './AdminDateRange.vue'
import AdminPagination from './AdminPagination.vue'
import SearchableSelect from './SearchableSelect.vue'
import MarketingChart from './MarketingChart.vue'
import AdminReportTable from './AdminReportTable.vue'
import MarketingComparison from './MarketingComparison.vue'
import MarketingInsights from './MarketingInsights.vue'
import MarketingSpendEntry from './MarketingSpendEntry.vue'
import MarketingRoiSummary from './MarketingRoiSummary.vue'
import { adminRange, adminDate, adminDay } from './admin-time.js'

import { useOperatorPermission } from './operator-permissions.js'
import { usePaymentAccess } from './staff-access.js'
const can = useOperatorPermission()
const { isAdmin, canViewPayment } = usePaymentAccess()
const props = defineProps({ api: Function, operator: Boolean })
const options = ref({ operators: [], accounts: [], dramas: [], currencies: ['USD'] })
const filter = ref({ ...adminRange(1), dimension: 'OPERATOR', operatorId: '', dramaId: '', accountId: '', currency: 'USD', sort: 'day' })
const page = ref(1), size = ref(20), data = ref(null), loading = ref(false), saving = ref(false), message = ref(''), error = ref('')
const showEntry = ref(false), ruleDraft = ref(null), curve = ref(null), selectedBatch = ref(null), curvePage = ref(1), curveMode = ref('cumulativeMinor')
const payments = ref(null), paymentPage = ref(1), showDaily = ref(false), trendMode = ref('firstRoi'), applied = ref(null)
const rules = ref({ profitRoi: 1, watchBand: .1, lowRoi: .2, zeroRevenue: 100, highSpend: 1000 })
const entryInitial = ref(null)
const rulesReady = ref(false), rulesFailed = ref(false)
const daily = shallowRef(null), failed = shallowRef(null), optionsFailed = ref(false)
const outdated = computed(() => !!data.value && !!failed.value)
const differs = values => !!values && Object.keys(filter.value).some(k =>
  String(filter.value[k] ?? '') !== String(values[k] ?? ''))
const unconfirmed = computed(() => differs(applied.value))
const changedSinceFailure = computed(() => differs(failed.value?.filters))
const readOnly = computed(() => loading.value || !!error.value || !!failed.value || unconfirmed.value)
const optionsLoading = ref(false)
const entryDisabled = computed(() => readOnly.value || optionsFailed.value || optionsLoading.value)
const lifetime = new AbortController()
let controller, disposed = false
function describeFailure(e) {
  if (e.name === 'TimeoutError') return '报表查询超时，请重试或缩短日期范围。'
  return !e.status && /fetch|network|load failed|offline|timeout/i.test(e.message)
    ? '网络暂时不可用，请稍后重试。' : (e.message || '暂时无法读取报表。')
}
function useRules(value) {
  if (value?.profitRoi == null) return false
  rules.value = { ...value, zeroRevenue: Number(value.zeroRevenueMinor) / 100, highSpend: Number(value.highSpendMinor) / 100 }
  rulesReady.value = true
  rulesFailed.value = false
  return true
}
async function loadRules() {
  rulesFailed.value = false
  try {
    const value = await props.api('/api/admin/marketing/settings')
    if (!disposed && !rulesReady.value) rulesFailed.value = !useRules(value)
  } catch { if (!disposed && !rulesReady.value) rulesFailed.value = true }
}
const scope = inject('adminPreferenceScope', ref(props.operator?'operator':'admin'))
const stateKey = 'nova-marketing-state-' + scope.value
const visibleColumns = ref([])
const columns = computed(() => [
  {key:'day',label:'批次日期',pinned:true,group:'批次归属'},
  ...(!props.operator?[{key:'operatorName',label:'投手',group:'批次归属'}]:[]),
  {key:'label',label:'资源',group:'批次归属'},
  {key:'spendMinor',label:'每日消耗',numeric:true,group:'手工消耗',format:(v,r)=>r.spendRecorded?money(v):'—'},
  {key:'cumulativeSpendMinor',label:'累计消耗',numeric:true,group:'手工消耗',format:v=>money(v)},
  {key:'spendChange',label:'消耗环比',numeric:true,group:'手工消耗',format:v=>change(v)},
  {key:'spendUpdatedAt',label:'消耗更新时间',default:false,group:'手工消耗',format:v=>adminDate(v)},
  {key:'customers',label:'新增客户（人）',numeric:true,group:'当日充值'},
  {key:'firstRevenueMinor',label:'当日充值',numeric:true,group:'当日充值',format:v=>money(v)},
  {key:'firstRoi',label:'当日 ROI',numeric:true,group:'当日充值',format:v=>roi(v)},
  {key:'return365Minor',label:'下单日起 365 天回款',numeric:true,group:'长期回款',format:v=>money(v)},
  ...(isAdmin.value?[{key:'totalRoi',numeric:true,label:'总充 ROI',group:'管理员专属',format:v=>roi(v)},{key:'retainedCustomers',numeric:true,label:'持续扣款客户（人）',group:'管理员专属'}]:[]),
  {key:'health',label:'状态 / 异常',group:'诊断',format:v=>health(v)},
  {key:'actions',label:'操作',group:'诊断',export:false,sortable:false}
].map(col => ({ ...col, metric:metricCategory(col.key) })))
function persistState() { try { sessionStorage.setItem(stateKey,JSON.stringify({filter:filter.value,applied:applied.value,page:page.value,size:size.value})) } catch {} }
function restoreState() {
  try {
    const state = JSON.parse(sessionStorage.getItem(stateKey) || 'null')
    if (!state?.applied) return false
    filter.value = { ...filter.value, ...state.filter }
    applied.value = { ...state.applied }
    for (const values of [filter.value, applied.value]) {
      if (!isAdmin.value && values.sort === 'totalRoi') values.sort = 'day'
    }
    page.value = state.page || 1
    size.value = state.size || 20
    return true
  } catch { return false }
}
const resource=ref(null),resourcePage=ref(null),resourceBusy=ref(false),resourceError=ref('')
let resourceVersion = 0, resourceTarget
const resourceSize = computed(() => resourcePage.value?.pageSize || resourcePage.value?.size || 20)
const denied = error => error.status === 401 || error.status === 403

// The server may return the requested page unchanged even when an expired
// snapshot or saved selection now has fewer rows. Reuse its new snapshot.
async function reportPage(query, next, limit, token, signal, current) {
  for (let attempt = 0; attempt < 3; attempt++) {
    const result = await props.api('/api/admin/marketing/report?' + params({
      ...query, page: next, size: limit, snapshot: token,
      hasDaily: query.dashboard && token && token === data.value?.snapshot && daily.value ? 1 : undefined
    }), { signal })
    if (!current() || result.page <= 1 || !Number.isFinite(result.total)) return result
    if (!result.total) return { ...result, page: 1 }
    const last = Math.ceil(result.total / limit)
    if (result.page <= last) return result
    // If rows shrink again during the correction, page one is always valid.
    next = attempt === 0 ? last : 1
    token = result.snapshot
  }
  throw new Error('批次数量已变化，请刷新报表。')
}
function focusResource(row) {
  const filters={...applied.value}
  if(!props.operator) filters.operatorId=String(row.operatorId)
  if(data.value.dimension==='DRAMA') filters.dramaId=String(row.resourceId)
  if(data.value.dimension==='ACCOUNT') filters.accountId=row.resourceId
  resource.value={row,filters}
  resourcePage.value=null
  void loadResource()
}
async function loadResource(next = 1, limit = resourceSize.value) {
  const current = ++resourceVersion
  resourceTarget = { next, limit }
  resourceBusy.value = true
  resourceError.value = ''
  try {
    const result = await reportPage(resource.value.filters, next, limit, resourcePage.value?.snapshot,
      lifetime.signal, () => current === resourceVersion)
    if (current === resourceVersion) resourcePage.value = result
  } catch (e) {
    if (current !== resourceVersion) return
    if (denied(e)) resourcePage.value = null
    resourceError.value = describeFailure(e)
  } finally {
    if (current === resourceVersion) resourceBusy.value = false
  }
}
function closeResource(){
  resourceVersion++
  resource.value=null
  resourcePage.value=null
}
function filterResource(){
  Object.assign(filter.value,resource.value.filters)
  closeResource()
  void load()
}
const batchError=ref(''), rulesError=ref(''), paymentError=ref('')
const showPayments=ref(false), paymentBusy=ref(false), order=ref(null)
let paymentVersion = 0, paymentTarget = 1
function closePayments(){
  paymentVersion++
  order.value=null
  payments.value=null
  paymentError.value=''
  showPayments.value=false
  paymentBusy.value=false
}
function closeBatch(){
  batchVersion++
  closePayments()
  selectedBatch.value=null
  curve.value=null
  batchError.value=''
}
function openRules(){
  if (!rulesReady.value) return
  rulesError.value=''
  ruleDraft.value={...rules.value}
}
onBeforeUnmount(()=>{disposed=true;lifetime.abort();controller?.abort();persistState();version++;batchVersion++;paymentVersion++;resourceVersion++})
const resourceLabel = row => data.value?.dimension === 'DRAMA' ? displayDramaTitle({ id: row.resourceId, title: row.label }) : row.label
const summary = computed(() => data.value?.summary || {})
// The two cards span all accounts. Do not use current-page sums or filtered batch totals.
const receiptCards = computed(() => {
  const overview = data.value?.overview || {}
  // Legacy responses contain active receipts only. Never label those as including renewals.
  const allPayments = isAdmin.value && overview.totalRechargeMinor != null && overview.monthRechargeMinor != null
  return [
    { key:'total', icon:ReceiptText, label:allPayments ? '总充值' : '总回收',
      amount:allPayments ? overview.totalRechargeMinor : overview.totalRecoveryMinor,
      users:overview.totalPaidUsers, orders:overview.totalPaidOrders,
      note:allPayments ? '累计到账 · 含自动续订' : '累计到账 · 仅主动充值' },
    { key:'month', icon:CircleDollarSign, label:allPayments ? '本月总充值' : '本月回收',
      amount:allPayments ? overview.monthRechargeMinor : overview.monthRecoveryMinor,
      users:overview.monthPaidUsers, orders:overview.monthPaidOrders,
      note:allPayments ? 'UTC−7 本月到账 · 含自动续订' : 'UTC−7 本月到账 · 仅主动充值' },
  ]
})
const countFormat = new Intl.NumberFormat('zh-CN')
const summaryFilter = ref(null)
const dramaView = computed(() => data.value?.dimension === 'DRAMA' || !!applied.value?.dramaId)
const moneyFormat = computed(() => new Intl.NumberFormat('en-US', {
  style: 'currency', currency: data.value?.currency || filter.value.currency
}))
const money = value => moneyFormat.value.format(Number(value || 0) / 100)
const percent = new Intl.NumberFormat('zh-CN', { style: 'percent', maximumFractionDigits: 2 })
const roi = value => value == null ? '—' : percent.format(value)
const health = value => ({ PROFIT: '超过目标', WATCH: '接近目标', LOSS: '低于目标区间', NO_SPEND: '暂无可核对数据', TODAY: '今日统计中', FUTURE: '未到期', NO_ACTIVITY: '无当日投放数据', MISSING: '历史消耗未录全', ZERO: '已确认零消耗', NOT_APPLICABLE: '仅对账' }[value] || '—')
const change = value => value == null ? '—' : `${value > 0 ? '+' : ''}${(value * 100).toFixed(1)}%`
function performance(row) {
  if(!row || !['PROFIT','WATCH','LOSS'].includes(row.health) || row.firstRoi==null || row.missingSpendBatches || !rulesReady.value) return ''
  const rate=Number(row.firstRoi)
  const gap=Math.round((Number(rules.value.profitRoi)-rate)*10000)/100
  return (rate>=1?'已覆盖广告费':'尚未覆盖广告费')+' · '+(gap===0?'已达目标':(gap>0?'距目标 ':'超过目标 ')+Math.abs(gap)+' 个百分点')
}
const accountOptions = computed(() => [{ value: '', label: '全部账户' }, ...options.value.accounts])
const dramaOptions = computed(() => [{ value: '', label: '全部剧集' }, ...options.value.dramas])
const operatorOptions = computed(() => [{ value: '', label: '全部投手' }, { value: 0, label: '未分配' }, ...options.value.operators])
const json = (method, body) => ({ method, headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) })
const params = value => new URLSearchParams(Object.entries(value).filter(([, v]) => v !== '' && v != null))
let version = 0, batchVersion = 0
async function load(next = 1, apply = true, paginate = false, live = false, limit = size.value) {
  const filters = { ...(apply || !applied.value ? filter.value : applied.value) }
  if (apply) { closeBatch(); closeResource() }
  const history = paginate ? summaryFilter.value?.history : live ? undefined : 'daily'
  const snapshot = paginate ? data.value?.snapshot : undefined
  await requestReport({ filters, history, next, limit, snapshot })
}
async function requestReport(request) {
  const { filters, history, next, limit, snapshot } = request
  const current = ++version
  controller?.abort()
  controller = new AbortController()
  loading.value = true
  error.value = ''
  try {
    const query = { ...filters, history }
    const result = await reportPage({ ...query, dashboard: 1 }, next, limit, snapshot,
      controller.signal, () => current === version)
    if (current !== version) return
    const sameSnapshot = snapshot && snapshot === result.snapshot && snapshot === data.value?.snapshot
    applied.value = filters
    data.value = result
    failed.value = null
    if (!sameSnapshot) {
      daily.value = result.roiDaily || null
      summaryFilter.value = query
    }
    if (!useRules(result.thresholds) && !rulesReady.value) void loadRules()
    if (dramaView.value && trendMode.value === 'firstRoi') trendMode.value = 'firstRevenueMinor'
    page.value = result.page
    size.value = limit
    persistState()
  } catch (e) {
    if (current !== version || e.name === 'AbortError') return
    if (denied(e)) {
      data.value = daily.value = summaryFilter.value = applied.value = null
      failed.value = null
      closeBatch()
      closeResource()
      rulesReady.value = false
    } else {
      failed.value = request
    }
    error.value = describeFailure(e)
  } finally {
    if (current === version) loading.value = false
  }
}
function refresh() {
  if (loading.value) return
  if (optionsFailed.value) {
    if (!applied.value && !failed.value) return queryOptions()
    void queryOptions()
  }
  // Keep the failed page only while it still represents the visible filters.
  if (failed.value) {
    if (changedSinceFailure.value) return load(1, true, false, true)
    return requestReport({ ...failed.value, history: undefined, snapshot: undefined })
  }
  return load(1, unconfirmed.value, false, true)
}
async function queryOptions() {
  if (optionsLoading.value) return
  optionsLoading.value = true
  optionsFailed.value = false
  try {
    const result = await props.api('/api/admin/marketing/options', { signal: lifetime.signal })
    if (disposed) return
    options.value = result
    if (applied.value || loading.value || failed.value) return
    Object.assign(filter.value, { from: options.value.defaultFrom, to: options.value.defaultTo })
    void load()
  } catch { if (!disposed) optionsFailed.value = true }
  finally { optionsLoading.value = false }
}
const presets = [['今天',1,0],['昨天',1,1],['近 7 天',7,0],['近 30 天',30,0]]
function matchesRange(days, ago) {
  const range = adminRange(days, ago)
  return range.from === filter.value.from && range.to === filter.value.to
}
function quick(days, ago = 0) { Object.assign(filter.value, adminRange(days, ago)); void load() }
function dimensionChanged() { if (filter.value.dimension === 'ACCOUNT') filter.value.dramaId = ''; void load() }
function openEntry() {
  if (entryDisabled.value) return
  const operatorId = applied.value?.operatorId
  entryInitial.value = Number(operatorId) > 0 ? { operatorId } : null
  showEntry.value = true
}
async function entrySaved(result) {
  message.value = `${result.message}；账户消耗 ${money(result.accountSpendMinor)}，剧集合计 ${money(result.dramaSpendMinor)}，差额 ${money(result.differenceMinor)}`
  await Promise.all([queryOptions(), load(page.value,false,false,true)])
}
function edit(row) { if (entryDisabled.value || row.day >= adminDay()) return; entryInitial.value = { operatorId: row.operatorId, day: row.day }; showEntry.value = true }
function openBatch(row, filters=applied.value) {
  closeBatch()
  const q = { ...filters, from: row.day, to: row.day, operatorId: row.operatorId, exactResource: '1', resourceId: row.resourceId, accountId: data.value.dimension === 'ACCOUNT' ? row.resourceId : filters.accountId, dramaId: data.value.dimension === 'DRAMA' ? row.resourceId : filters.dramaId }
  selectedBatch.value = { label: resourceLabel(row), ...q }
  curvePage.value=1
  showDaily.value=false
  void loadBatch()
}
async function loadBatch(){
  const current=++batchVersion
  batchError.value=''
  const {label,...q}=selectedBatch.value
  try {
    const result=await props.api('/api/admin/marketing/returns?'+params(q))
    if (current===batchVersion) curve.value=result
  } catch (e) { if (current===batchVersion) batchError.value=e.message }
}
async function loadPayments(next = 1) {
  if (props.operator || !selectedBatch.value) return
  const current=++paymentVersion
  paymentTarget = next
  showPayments.value=true
  paymentBusy.value=true
  paymentError.value=''
  try {
    const result=await props.api('/api/admin/marketing/payments?'+params({...selectedBatch.value,page:next,size:20}))
    if (current!==paymentVersion) return
    payments.value={ ...result, items: result.items.filter(canViewPayment) }
    paymentPage.value=result.page || next
  } catch (e) {
    if (current !== paymentVersion) return
    if (denied(e)) { payments.value = null; order.value = null }
    paymentError.value = describeFailure(e)
  }
  finally { if(current===paymentVersion) paymentBusy.value=false }
}
async function saveRules() {
  if (saving.value || props.operator || !ruleDraft.value) return
  saving.value = true; rulesError.value = ''
  try {
    await props.api('/api/admin/marketing/settings', json('PUT',ruleDraft.value))
    rules.value=ruleDraft.value
    ruleDraft.value=null
    message.value='阈值已保存'
    await load(page.value,false,false,true)
  } catch (e) { rulesError.value=e.message } finally { saving.value=false }
}
const exportsPanel = ref(null)
function exportCsv() {
  if (readOnly.value || !data.value) return
  exportsPanel.value?.submit('report', { ...applied.value, columns: visibleColumns.value.join(',') })
}
onMounted(() => {
  // A saved query is already scoped to this site and role; refresh the pickers alongside it.
  if (restoreState()) void load(page.value, false)
  void queryOptions()
})
</script>

<template>
  <section class="marketing-workspace" :aria-busy="loading">
    <div class="marketing-toolbar">
      <div class="marketing-period">
        <AdminDateRange v-model:from="filter.from" v-model:to="filter.to" :max-days="366" :disabled="loading" @change="load()" />
        <div class="marketing-quick" role="group" aria-label="快捷日期">
          <button v-for="[label,days,ago] in presets" :key="label" type="button" :aria-pressed="matchesRange(days,ago)" :disabled="loading" @click="quick(days,ago)">{{ label }}</button>
        </div>
        <span>UTC−7</span>
      </div>
      <div class="marketing-actions">
        <button v-if="!operator && can('marketing.settings')" :disabled="!rulesReady" aria-haspopup="dialog" @click="openRules"><SlidersHorizontal :size="15" />指标阈值</button>
        <button :disabled="loading || (optionsLoading && !data && !failed)" @click="refresh"><RefreshCw :size="15" />{{ loading ? '查询中…' : '刷新数据' }}</button>
        <button v-if="can('marketing.export')" :disabled="!data || readOnly || exportsPanel?.busy('report')" @click="exportCsv"><Download :size="15" />{{ exportsPanel?.busy('report') ? '生成中…' : '导出表格' }}</button>
        <button v-if="can('marketing.entry')" class="marketing-primary" :disabled="entryDisabled" @click="openEntry"><Plus :size="16" />录入消耗</button>
      </div>
    </div>
    <StudioMetricLegend :items="['spend', 'income', 'people', 'orders', 'rate']" />
    <MarketingExports v-if="can('marketing.export')" ref="exportsPanel" :api="api" />
    <form class="marketing-card marketing-filter" @submit.prevent="load()">
      <div class="marketing-fields"><label>统计维度<select v-model="filter.dimension" @change="dimensionChanged"><option value="OPERATOR">投手（账户汇总）</option><option value="DRAMA">剧集</option><option value="ACCOUNT">广告账户</option></select></label><label v-if="!operator">投手<SearchableSelect v-model="filter.operatorId" :options="operatorOptions" /></label><label v-if="filter.dimension !== 'ACCOUNT'">剧集<SearchableSelect drama v-model="filter.dramaId" :options="dramaOptions" /></label><label>广告账户<SearchableSelect v-model="filter.accountId" :options="accountOptions" /></label><label>排序<select v-model="filter.sort"><option value="day">日期从新到旧</option><option value="firstRoi">当日 ROI 从高到低</option><option value="spend">消耗从高到低</option><option v-if="isAdmin" value="totalRoi">总充 ROI 从高到低</option></select></label><button class="marketing-primary" :disabled="loading">查询</button></div>
      <p class="marketing-note">ROI 按投放消耗计算。剧集消耗仅供对账，筛选剧集时不计算分剧 ROI。</p>
    </form>
    <p v-if="message" class="marketing-success" role="status">{{ message }}</p><div v-if="error" class="marketing-error report-notice" role="alert">
      <div><strong>{{ error }}</strong>
        <div v-if="outdated">保留上次成功结果 · {{ data.from }} 至 {{ data.to }} · {{ data.currency }} · {{ adminDate(data.generatedAt) }} UTC−7。重新查询后可恢复编辑和导出。</div>
      </div>
      <button v-if="failed" type="button" :disabled="loading" @click="refresh">{{ changedSinceFailure ? '按当前筛选查询' : '重试' }}</button>
    </div>
    <div v-else-if="unconfirmed && !loading && data" class="marketing-note" role="status">筛选尚未应用，当前显示上次查询结果。</div>
    <p v-if="loading && !data" class="marketing-note" role="status">正在查询消耗与 ROI…</p>
    <div v-else-if="optionsLoading && !data" class="marketing-note" role="status">正在加载筛选选项…</div>
    <div v-if="optionsFailed" class="marketing-error report-notice" role="alert">筛选选项暂时无法加载。<button @click="queryOptions">重新加载选项</button></div>
    <div v-if="rulesFailed" class="marketing-error report-notice" role="alert">阈值暂时无法加载。<button @click="loadRules">重新加载阈值</button></div>

    <MarketingSpendEntry v-if="showEntry" :api="api" :operator="operator" :options="options" :initial="entryInitial" @close="showEntry = false" @saved="entrySaved" />
    <section v-if="operator && data && summary.periodPaidUsers != null && summary.periodPaidOrders != null"
      class="marketing-card period-receipts" aria-label="所选日期充值统计">
      <div>
        <h3>所选日期到账 <small>{{ data.from }}<template v-if="data.from !== data.to"> 至 {{ data.to }}</template> · UTC−7</small></h3>
        <p>{{ applied?.accountId ? '广告账户 ' + applied.accountId : '全部广告账户' }} · {{ applied?.dramaId ? '剧集 ' + applied.dramaId : '全部剧集' }} · {{ data.currency }} · 仅主动充值</p>
      </div>
      <dl>
        <div>
          <dt><Users :size="16" aria-hidden="true" />充值人数</dt>
          <dd data-category="people" :data-metric="metricTone('people', summary.periodPaidUsers)">{{ countFormat.format(summary.periodPaidUsers) }} 人</dd>
          <dd class="period-note">同一账号只计一次</dd>
        </div>
        <div>
          <dt><ReceiptText :size="16" aria-hidden="true" />订单数</dt>
          <dd data-category="orders" :data-metric="metricTone('orders', summary.periodPaidOrders)">{{ countFormat.format(summary.periodPaidOrders) }} 笔</dd>
          <dd class="period-note">仅成交订单，含主动复购</dd>
        </div>
      </dl>
    </section>
    <p v-if="data" class="marketing-note"><strong>投手全量 · 全部广告账户</strong>　以下累计和本月数据不随单个广告账户筛选变化。</p>
    <div v-if="data" class="marketing-overview metric-tiles">
      <article :data-metric="metricTone('spend', data.overview?.totalSpendMinor)"><span><Wallet :size="17" aria-hidden="true" />投手总消耗</span><strong>{{ money(data.overview?.totalSpendMinor) }}</strong><small>历次录入消耗之和</small></article>
      <article :data-metric="metricTone('spend', data.overview?.monthSpendMinor)"><span><CreditCard :size="17" aria-hidden="true" />本月总消耗</span><strong>{{ money(data.overview?.monthSpendMinor) }}</strong><small>UTC−7 自然月</small></article>
      <article v-for="card in receiptCards" :key="card.key" class="receipt-card" :aria-label="card.label"
        :data-metric="metricTone('income',card.amount)">
        <span><component :is="card.icon" :size="17" aria-hidden="true" />{{ card.label }}</span>
        <strong>{{ card.amount == null ? '—' : money(card.amount) }}</strong>
        <small>{{ card.note }}</small>
        <dl v-if="card.users != null && card.orders != null" class="receipt-counts">
          <div title="同一账号在此期间内多次付款只计一人">
            <dt>{{ operator ? '充值人数' : '付费人数' }}</dt>
            <dd data-category="people" :data-metric="metricTone('people',card.users)">{{ countFormat.format(card.users) }} 人</dd>
          </div>
          <div title="仅统计实际支付成功的订单">
            <dt>{{ operator ? '订单数' : '订单数量' }}</dt>
            <dd data-category="orders" :data-metric="metricTone('orders',card.orders)">{{ countFormat.format(card.orders) }} 笔</dd>
          </div>
        </dl>
      </article>
      <article :data-metric="roiTone(data.overview?.monthRoi)">
        <span><ChartNoAxesColumn :size="17" aria-hidden="true" />本月 ROI（全部账户）</span>
        <strong>{{ roi(data.overview?.monthRoi) }}</strong>
        <small :title="!isAdmin ? '按投手和到账日期核对，仅计主动充值' : '按投手和到账日期核对，不含自动续订'">已核对主动充值 ÷ 已核对消耗<br />
          {{ money(data.overview?.monthCheckedRevenueMinor) }} ÷ {{ money(data.overview?.monthCheckedSpendMinor) }}
        </small>
      </article>
    </div>

    <StudioDialog v-if="!operator && ruleDraft" title="盈利与异常预警阈值" :locked="saving" :error="rulesError" @close="ruleDraft=null">
      <form class="studio-form" @submit.prevent="saveRules">
        <div class="rule-fields"><label>盈利 ROI 阈值<input v-model="ruleDraft.profitRoi" type="number" min="0" step="0.0001" required /></label><label>观望区间（阈值下方）<input v-model="ruleDraft.watchBand" type="number" min="0" step="0.0001" required /></label><label>零消耗回款预警金额<input v-model="ruleDraft.zeroRevenue" type="number" min="0" step="0.01" required /></label><label>高消耗预警金额<input v-model="ruleDraft.highSpend" type="number" min="0" step="0.01" required /></label><label>异常偏低 ROI<input v-model="ruleDraft.lowRoi" type="number" min="0" step="0.0001" required /></label></div>
        <p class="marketing-note">金额按当前报表币种的数值比较，不进行汇率换算。按已核对批次计算。目标下方的观望区间表示接近目标。广告费覆盖线固定为 100%，目标变化不影响实收金额。</p>
        <div class="studio-form-actions">
          <button type="button" class="admin-secondary" :disabled="saving" @click="ruleDraft=null">取消</button>
          <button class="admin-primary" :disabled="saving">保存阈值</button>
        </div>
      </form>
    </StudioDialog>

    <template v-if="data">
      <div class="marketing-freshness"><span>报表生成 {{ adminDate(data.generatedAt) }}（UTC−7）<template v-if="data.snapshot"> · 1 分钟内翻页沿用本次结果</template></span><span v-if="data.historyAsOf">历史到账汇总于 {{ adminDate(data.historyAsOf) }} · 今日实时 · 刷新可查最新明细</span><span>手工消耗更新 {{ adminDate(data.freshness?.lastSpendUpdatedAt) }}</span><strong v-if="data.freshness?.missingSpendBatches">{{ data.freshness.missingSpendBatches }} 个已有批次待补录消耗</strong></div>
      <section class="marketing-card selected-metrics">
        <div class="marketing-section-head"><h3>所选批次概览 · {{applied?.accountId ? '当前广告账户 '+applied.accountId : '全部账户'}}</h3><span>{{ data.from }}<template v-if="data.to!==data.from"> 至 {{ data.to }}</template> · {{ data.currency }} · UTC−7</span></div>
        <div class="marketing-kpis" :class="{ compact: !isAdmin }">
          <article :data-metric="metricTone('spend', summary.spendMinor)"><span>所选批次消耗</span><strong>{{ money(summary.spendMinor) }}</strong><small>{{ dramaView ? '剧集对账' : '账户账本' }} · {{ data.currency }}</small></article>
          <article :data-metric="metricTone('people', summary.customers)"><span>批次新增客户</span><strong>{{ summary.customers?.toLocaleString() }}</strong><small>含首次结账游客，同一客户只计一次</small></article>
          <article :data-metric="metricTone('income', summary.firstRevenueMinor)"><span>主动充值到账</span><strong>{{ money(summary.firstRevenueMinor) }}</strong><small>{{ !isAdmin ? '按到账日期 · 仅主动付款' : '按到账日期 · 不含自动续订' }}</small></article>
          <article data-category="rate" :data-metric="roiTone(summary.firstRoi, summary.health)"><span>{{ dramaView ? '当日充值 ROI' : '已核对 ROI' }}</span><strong>{{ roi(summary.firstRoi) }}</strong><small class="metric-tag" data-category="verdict" :data-metric="roiTone(summary.firstRoi,summary.health)">{{ performance(summary) || health(summary.health) }}</small></article>
          <article :data-metric="metricTone('income', summary.periodRevenueMinor)"><span>期间实际充值</span><strong>{{ money(summary.periodRevenueMinor) }}</strong><small>含历史批次在期间的到账</small></article>
          <article :data-metric="metricTone('income',summary.return365Minor)"><span>下单日起 365 天回款</span><strong>{{ money(summary.return365Minor) }}</strong><small>{{ !isAdmin ? '仅主动付款' : '含本批订单付款及关联续订' }}</small></article>
          <article v-if="isAdmin" :data-metric="roiTone(summary.totalRoi)"><span>总充 ROI</span><strong>{{ roi(summary.totalRoi) }}</strong><small>已核对批次全生命周期回款</small></article>
          <article v-if="isAdmin" :data-metric="metricTone('people',summary.retainedCustomers)"><span>持续扣款留存客户</span><strong>{{ summary.retainedCustomers?.toLocaleString() }}</strong><small>有效自动续费且未取消</small></article>
        </div>
        <p v-if="!dramaView && performance(summary)" class="marketing-note">广告费覆盖线为 100%，当前目标 {{ roi(rules.profitRoi) }}。尚未扣除退款、拒付和手续费，不能用作净利润。</p>
        <div v-if="!dramaView && summary.checkedDays != null" class="roi-check" role="status">
          <span v-if="data.dimension === 'OPERATOR'">按投手和日期核对。同一天只录了部分账户时，请切到广告账户维度逐笔核对。</span>
          <span v-else>按投手、广告账户和日期核对。</span>
          <span>已核对 {{ summary.checkedDays }} 天 · 到账 {{ money(summary.checkedRevenueMinor) }} ÷ 消耗 {{ money(summary.checkedSpendMinor) }}</span>
          <span v-if="data.from <= adminDay() && data.to >= adminDay()">今日到账 {{ money(summary.todayRevenueMinor) }}，统计中，明日可录消耗</span>
          <strong v-if="summary.missingSpendBatches">历史 {{ summary.missingSpendBatches }} 个批次未录消耗，到账 {{ money(summary.missingRevenueMinor) }} 暂不计入 ROI</strong>
        </div>
      </section>
      <MarketingInsights v-if="summaryFilter && can('marketing.returns')" :api="api" :query="summaryFilter" :operator="operator" />
      <MarketingRoiSummary v-if="summaryFilter && !dramaView" :api="api" :query="summaryFilter"
        :daily="daily" :read-only="readOnly" :entry-disabled="entryDisabled" :exporting="exportsPanel?.busy('roi-summary')" @export="exportsPanel?.submit('roi-summary',summaryFilter)" @edit="edit({...$event,operatorId:applied?.operatorId})" />

      <div class="marketing-card"><div class="marketing-section-head"><h3>充值回报与消耗趋势 <small>{{ data.from }} — {{ data.to }}</small></h3><div class="marketing-actions"><button v-if="!dramaView" :class="{ selected: trendMode === 'firstRoi' }" @click="trendMode = 'firstRoi'">当日 ROI</button><button :class="{ selected: trendMode === 'spendMinor' }" @click="trendMode = 'spendMinor'">每日消耗</button><button :class="{ selected: trendMode === 'firstRevenueMinor' }" @click="trendMode = 'firstRevenueMinor'">每日充值</button></div></div><MarketingChart :rows="data.trend" :field="trendMode" :label="'投放批次趋势 ' + trendMode" :currency="data.currency" :ratio="trendMode === 'firstRoi'" /></div>

      <MarketingComparison v-if="!dramaView && rulesReady" :rows="data.comparison" :resource-label="resourceLabel" :currency="data.currency" :threshold="Number(rules.profitRoi)" @select="focusResource" />
      <StudioDialog v-if="resource" :title="resourceLabel(resource.row)+' · 资源批次'" stable size="wide"
        :subtitle="resource.filters.from+' 至 '+resource.filters.to+' · '+resource.filters.currency+' · UTC−7'"
        :error="resourceError" @close="closeResource">
        <div class="marketing-section-head">
          <strong>已核对消耗 {{ money(resource.row.checkedSpendMinor) }} · ROI {{ roi(resource.row.firstRoi) }}</strong>
          <button class="admin-secondary" type="button" @click="filterResource">应用到整张报表</button>
        </div>
        <button v-if="resourceError" class="admin-secondary" @click="loadResource(resourceTarget.next, resourceTarget.limit)">重试</button>
        <p v-if="resourceBusy && !resourcePage" class="studio-status" role="status">正在读取资源批次…</p>
        <template v-if="resourcePage">
          <div class="marketing-table-scroll studio-table-viewport" tabindex="0"><table>
            <thead><tr><th>批次日期</th><th>每日消耗</th><th>新增客户</th><th>当日充值</th><th>当日 ROI</th><th v-if="can('marketing.returns')">操作</th></tr></thead>
            <tbody><tr v-for="row in resourcePage.items" :key="row.day+'-'+row.operatorId+'-'+row.resourceId">
              <td>{{ row.day }}</td><td :data-metric="metricTone('spend',row.spendRecorded ? row.spendMinor : null)">{{ row.spendRecorded ? money(row.spendMinor) : '—' }}</td>
              <td :data-metric="metricTone('people',row.customers)">{{ row.customers ?? 0 }}</td><td :data-metric="metricTone('income',row.firstRevenueMinor)">{{ money(row.firstRevenueMinor) }}</td><td data-category="rate" :data-metric="roiTone(row.firstRoi,row.health)">{{ roi(row.firstRoi) }}</td>
              <td v-if="can('marketing.returns')"><button class="admin-secondary" aria-haspopup="dialog" @click="openBatch(row,resource.filters)">365 天回报</button></td>
            </tr><tr v-if="!resourcePage.items.length"><td :colspan="can('marketing.returns')?6:5">当前资源暂无批次</td></tr></tbody>
          </table></div>
          <AdminPagination :page="resourcePage.page" :size="resourceSize" :total="resourcePage.total" :busy="resourceBusy" @update:page="loadResource($event)" @update:size="loadResource(1,$event)" />
        </template>
      </StudioDialog>
      <div id="marketing-batches" class="marketing-card">
        <StudioTableFocus title="每日批次对比" :subtitle="data.from+' 至 '+data.to+' · UTC−7 · '+data.currency" :page="page">
        <template #status>
          <div v-if="error" class="marketing-error report-notice batch-status" role="alert">
            <span>{{ error }} 当前仍为第 {{ page }} 页。</span>
            <button v-if="failed" type="button" @click="refresh">{{ changedSinceFailure ? '按当前筛选查询' : '重试' }}</button>
          </div>
          <div v-else-if="loading" class="marketing-note batch-status" role="status">正在查询批次…</div>
        </template>
        <template #heading><div class="marketing-section-head"><h3>每日批次对比 <small>{{ data.total }} 个批次</small></h3><span class="marketing-note">消耗环比为相同资源与前一日比较</span></div></template>
        <AdminReportTable :columns="columns" :rows="data.items" :preference-key="'nova-marketing-columns-'+scope" :row-key="r=>r.operatorId+'-'+r.day+'-'+r.resourceId" :busy="loading" @columns="visibleColumns=$event">
          <template #cell-label="{row}"><div class="marketing-resource"><strong>{{ resourceLabel(row) }}</strong><small>{{ row.resourceId }}</small></div></template>
          <template #cell-firstRoi="{row}">
            <b :class="['marketing-badge',(row.health || 'NO_SPEND').toLowerCase()]" :title="health(row.health)">
              {{ roi(row.firstRoi) }}
            </b>
          </template>
          <template #cell-health="{row}"><span :class="['marketing-badge',(row.health || 'NO_SPEND').toLowerCase()]">{{ performance(row) || health(row.health) }}</span><small v-for="alert in row.alerts" :key="alert" class="marketing-warning">{{ alert }}</small></template>
          <template #cell-actions="{row}"><div class="marketing-row-actions"><button v-if="can('marketing.returns')" aria-haspopup="dialog" @click="openBatch(row)">365 天回报</button></div></template>
        </AdminReportTable>
        <AdminPagination :page="page" :size="size" :total="data.total" :busy="readOnly" @update:page="load($event,false,true)" @update:size="load(1,false,true,false,$event)" />
        </StudioTableFocus>
      </div>

      <StudioDialog v-if="selectedBatch" :title="selectedBatch.label+' · 365 天回报'" size="full" stable
        :subtitle="selectedBatch.from+' 创建的订单 · 第 0–364 天 · UTC−7'" :error="batchError" @close="closeBatch">
        <button v-if="batchError" class="admin-secondary" type="button" @click="loadBatch">重试</button>
        <p v-else-if="!curve" class="studio-status" role="status">正在读取回款数据…</p>
        <section v-else class="batch-curve" id="marketing-returns">
          <div class="marketing-section-head">
            <div><h3>累计回款 {{ money(curve.return365Minor) }}</h3><p v-if="isAdmin" class="marketing-note">当日获客中持续扣款 {{ curve.retainedCustomers }} 人</p></div>
            <div class="marketing-actions">
              <button :class="{selected:!showDaily && curveMode==='cumulativeMinor'}" @click="showDaily=false;curveMode='cumulativeMinor'">累计回款</button>
              <button :class="{selected:!showDaily && curveMode==='revenueMinor'}" @click="showDaily=false;curveMode='revenueMinor'">每日回款</button>
              <button :class="{selected:showDaily}" @click="showDaily=!showDaily">{{ showDaily ? '收起每日表格' : '每日表格' }}</button>
              <button v-if="!operator" aria-haspopup="dialog" @click="loadPayments()">充值明细</button>
            </div>
          </div>
          <MarketingChart v-if="!showDaily" data-metric="income" :rows="curve.items" :field="curveMode" label="365 天批次回款曲线" :currency="curve.currency" color="var(--metric-ink)" />
          <template v-else><div class="marketing-table-scroll studio-table-viewport" tabindex="0"><table><thead><tr><th>天数</th><th>日期（UTC−7）</th><th>每日回款</th><th>累计回款</th></tr></thead><tbody><tr v-for="row in curve.items.slice((curvePage - 1) * 20, curvePage * 20)" :key="row.day"><td>第 {{ row.dayIndex }} 天</td><td>{{ row.day }}{{ row.future ? '（尚未发生）' : '' }}</td><td :data-metric="row.future ? undefined : metricTone('income',row.revenueMinor)">{{ row.future ? '未到期' : money(row.revenueMinor) }}</td><td :data-metric="row.future ? undefined : metricTone('income',row.cumulativeMinor)">{{ row.future ? '—' : money(row.cumulativeMinor) }}</td></tr></tbody></table></div><AdminPagination :page="curvePage" :size="20" :total="365" @update:page="curvePage = $event" /></template>
        </section>
      </StudioDialog>

      <StudioDialog v-if="!operator && showPayments && selectedBatch" title="批次客户充值明细"
        :subtitle="selectedBatch.label+' · '+selectedBatch.from+' · UTC−7'" size="full" stable :error="paymentError" @close="closePayments">
        <button v-if="paymentError" type="button" class="admin-secondary" @click="loadPayments(paymentTarget)">重试</button>
        <p v-if="paymentBusy && !payments" class="studio-status" role="status">正在读取充值明细…</p>
        <template v-if="payments"><div class="marketing-table-scroll studio-table-viewport" tabindex="0"><table><thead><tr><th>订单</th><th>客户</th><th>金额</th><th>类型</th><th>到账时间（UTC−7）</th><th>广告账户</th></tr></thead><tbody><tr v-for="p in payments.items" :key="p.id"><td><button v-if="can('orders.view')" type="button" class="batch-order-link" aria-haspopup="dialog" @click="order=p">{{ p.id }}</button><span v-else>{{p.id}}</span></td><td>{{ p.subject }}</td><td :data-metric="metricTone('income',p.price_minor)">{{ money(p.price_minor) }}</td><td>{{ !isAdmin ? '主动付款' : p.charge_type === 'RENEWAL' ? '续费' : '首单 / 复购' }}</td><td>{{ adminDate(p.paid_at) }}</td><td>{{ p.account_id }}</td></tr><tr v-if="!payments.items.length"><td colspan="6" class="marketing-empty">该批次暂无真实支付</td></tr></tbody></table></div><AdminPagination :page="paymentPage" :size="20" :total="payments.total" :busy="paymentBusy" @update:page="loadPayments($event)" /></template>
        <AdminOrderDetail v-if="order" :order="order" :api="api" :diagnostics-api="can('stripe-monitor.view') ? api : undefined" @close="order=null"/>
      </StudioDialog>
      <footer class="marketing-note marketing-footnote"><p>{{ data.note }}</p><p>{{ data.ledgerNote }} 未关联投流链接的订单计入未分配。新增客户按正式注册来源统计，先以游客结账的客户保留首次结账批次。<template v-if="can('marketing.returns')">正式注册人数和实际到账请查看「每日对账」。</template><template v-else>如需核对逐日回款，请联系管理员申请回款查看权限。</template></p></footer>
    </template>
  </section>
</template>

<style scoped>
.marketing-workspace{
 --mk-line:var(--ui-line,var(--slate-6));--mk-ink:var(--ui-ink,var(--slate-12));--mk-muted:var(--ui-muted,var(--slate-11));
 --mk-paper:var(--ui-paper,var(--night-surface,#fff));--mk-wash:var(--ui-wash,var(--slate-3));--mk-accent:var(--ui-accent,var(--indigo-11));
 --mk-teal:var(--ui-teal,var(--night-success,#097666));--mk-pad:clamp(16px,2vw,24px);
 display:grid;grid-template-columns:minmax(0,1fr);gap:16px;min-width:0;color:var(--mk-ink);font-size:14px;font-variant-numeric:tabular-nums;container:marketing/inline-size
}
.marketing-toolbar,.marketing-section-head,.marketing-actions,.marketing-period,.marketing-quick,.marketing-freshness{display:flex;align-items:center;flex-wrap:wrap;gap:9px}
.marketing-toolbar,.marketing-section-head{justify-content:space-between;gap:12px}
.marketing-period{gap:10px;color:var(--mk-muted);font-size:13px}
.marketing-period :deep(.admin-date-label){display:none}
.marketing-period :deep(.admin-date-range .admin-date-trigger){border-color:var(--mk-line);border-radius:10px;min-height:38px;padding:8px 12px}
.marketing-workspace button{display:inline-flex;align-items:center;justify-content:center;gap:6px;font:inherit;font-size:14px;min-height:38px;padding:8px 12px;border:1px solid var(--mk-line);border-radius:9px;background:var(--mk-paper);color:var(--mk-ink);cursor:pointer;white-space:nowrap}
.marketing-workspace button:hover:not(:disabled),.marketing-workspace button[aria-expanded=true]{background:var(--indigo-2);border-color:var(--indigo-7);color:var(--mk-accent)}
.marketing-workspace button:disabled{opacity:.5;cursor:wait}
.marketing-workspace button.marketing-primary{background:var(--indigo-9);color:white;border-color:transparent}
.marketing-workspace button.marketing-primary:hover:not(:disabled){background:var(--indigo-10);color:#fff}
.marketing-quick{gap:2px;padding:3px;background:var(--mk-wash);border-radius:10px}
.marketing-quick button{background:none;min-height:32px;border:0;padding:5px 12px;color:var(--mk-muted);border-radius:8px}
.marketing-quick button[aria-pressed=true],.marketing-workspace button.selected{color:var(--mk-accent);font-weight:600;box-shadow:0 1px 4px #1b31521a}
.marketing-quick button[aria-pressed=true]{background:var(--mk-paper)}
.marketing-workspace button.selected{background:var(--indigo-3);border-color:transparent;box-shadow:none}
.marketing-card{padding:var(--mk-pad);min-width:0;border-radius:16px;background:var(--mk-paper);border:1px solid var(--mk-line);box-shadow:0 2px 5px #15234c04}
.marketing-card h3{font-size:17px;margin:0 0 16px;line-height:1.45}
.marketing-section-head h3{margin:0}
.marketing-section-head{margin-bottom:16px}
.marketing-section-head>span,.marketing-card h3 small,.marketing-note,.marketing-freshness{font-size:13px;font-weight:400;line-height:1.6;color:var(--mk-muted)}
.marketing-card h3 small{display:inline-block;margin-left:8px}
.marketing-filter{padding-block:16px}
.marketing-filter .marketing-note{margin:10px 0 0}
.marketing-fields{display:grid;grid-template-columns:repeat(auto-fit,minmax(145px,1fr));gap:12px;align-items:end}
.marketing-fields>label{display:grid;gap:7px;min-width:0;font-size:14px;color:var(--mk-muted)}
.marketing-fields :deep(.searchable-select){min-width:0}
.marketing-fields :deep(.searchable-select-trigger),.marketing-workspace input,.marketing-workspace select{min-width:0;box-sizing:border-box;width:100%;min-height:40px;border:1px solid var(--slate-7);border-radius:9px;background:var(--mk-paper);padding:9px 10px;font:inherit;font-size:14px;color:var(--mk-ink);margin:0}
.marketing-fields button.marketing-primary{min-height:40px}
.period-receipts{display:grid;grid-template-columns:minmax(0,1fr) minmax(430px,54%);align-items:center;gap:16px;padding-block:16px}
.period-receipts h3{margin:0}
.period-receipts p,.period-receipts dl{margin:0}
.period-receipts p,.period-receipts .period-note{color:var(--mk-muted);font-size:13px;line-height:1.5}
.period-receipts p{margin-top:6px;overflow-wrap:anywhere}
.period-receipts dl{display:grid;grid-template-columns:repeat(2,minmax(0,1fr))}
.period-receipts dl>div{display:flex;align-items:center;flex-wrap:wrap;gap:4px 14px;border-left:1px solid var(--mk-line);padding-left:var(--mk-pad)}
.period-receipts dt{display:flex;align-items:center;gap:6px;font-weight:600}
.period-receipts dd{margin:0;overflow-wrap:anywhere}
.period-receipts dd[data-metric]{font-size:clamp(20px,2cqi,28px);font-weight:700;line-height:1.25;color:var(--metric-ink)}
.period-receipts .period-note{width:100%}
@container marketing (max-width:820px){
 .period-receipts{grid-template-columns:1fr;gap:12px}
 .period-receipts dl{border-top:1px solid var(--mk-line);padding-top:12px}
 .period-receipts dl>div:first-child{padding:0 10px 0 0;border:0}
 .period-receipts dl>div{align-content:start;padding-left:12px}
}
.marketing-overview,.marketing-kpis{display:grid;grid-template-columns:repeat(5,minmax(0,1fr));min-width:0}
.receipt-card{display:flex;flex-direction:column}
.receipt-card>small{flex:1}
.receipt-counts{
  display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:10px;
  margin:12px 0 0;padding-top:10px;border-top:1px solid var(--metric-edge);
  font-variant-numeric:tabular-nums
}
.receipt-counts dt{font-size:13px;color:var(--mk-muted)}
.receipt-counts dd{margin:4px 0 0;width:fit-content;max-width:100%;overflow-wrap:anywhere;font-size:16px;font-weight:650}
@container marketing (max-width:1230px) {
 .receipt-counts{grid-template-columns:1fr;gap:7px}
 .receipt-counts>div{display:flex;align-items:baseline;justify-content:space-between;flex-wrap:wrap;gap:3px}
 .receipt-counts dd{font-size:14px;margin:0}
}
@container marketing (max-width:365px) {
 .marketing-overview .receipt-card{grid-column:1/-1}
 .receipt-counts{grid-template-columns:repeat(2,minmax(0,1fr))}
 .receipt-counts>div{display:block}
}
.marketing-workspace .marketing-kpis article{min-width:0;padding-inline:clamp(12px,1.6cqi,34px);border-radius:0;box-shadow:none}
.marketing-kpis article+article{border-left:1px solid var(--mk-line)}
.marketing-kpis:not(.compact) article:nth-child(4n+1),.marketing-kpis.compact article:nth-child(3n+1){padding-left:0;border-left:0}
.marketing-kpis:not(.compact) article:nth-child(4n),.marketing-kpis.compact article:nth-child(3n){padding-right:0}
.marketing-overview span,.marketing-kpis span{display:flex;align-items:center;gap:7px;font-size:14px;color:var(--mk-muted)}

.marketing-overview strong,.marketing-kpis strong{display:block;font-size:clamp(20px,2.1cqi,32px);line-height:1.24;font-weight:650;letter-spacing:-.025em;margin:10px 0 6px;overflow-wrap:anywhere}

.marketing-overview small,.marketing-kpis small{color:var(--mk-muted);font-size:13px;line-height:1.55}
.roi-check{display:flex;flex-wrap:wrap;gap:6px 22px;line-height:1.65;margin-top:16px;padding-top:12px;border-top:1px solid var(--mk-line);font-size:13px;color:var(--mk-muted)}
.roi-check strong{font-weight:550;color:var(--amber-11,var(--mk-ink))}
.marketing-kpis{grid-template-columns:repeat(4,minmax(0,1fr));gap:18px 0}
.marketing-kpis.compact{grid-template-columns:repeat(3,minmax(0,1fr))}
.marketing-kpis strong{font-size:clamp(20px,1.9cqi,28px);margin:6px 0 4px}
.marketing-freshness{gap:4px 18px}
.marketing-freshness strong{color:var(--night-warning,#8d5315);font-weight:500}
.marketing-table-scroll{overflow:auto;max-width:100%;border:1px solid var(--mk-line);border-radius:10px}
.marketing-workspace table{border-collapse:collapse;width:100%;font-size:14px;text-align:left;white-space:nowrap}
.marketing-workspace th,.marketing-workspace td{padding:11px 12px;border-bottom:1px solid var(--mk-line)}
.marketing-workspace th{background:var(--mk-wash);color:var(--mk-muted);font-size:13px;font-weight:600}
.marketing-workspace tbody tr:hover{background:var(--indigo-2)}
.marketing-workspace a{color:var(--mk-accent)}
.marketing-resource{min-width:140px;max-width:260px;white-space:normal;line-height:1.5}
.marketing-resource strong{font-weight:600}
.marketing-resource small{display:block;color:var(--mk-muted);font-size:12px;overflow-wrap:anywhere}
.marketing-badge{display:inline-flex;padding:4px 8px;border-radius:6px;font-size:13px;font-weight:600;background:var(--mk-wash);color:var(--mk-muted)}
.marketing-badge.profit,.marketing-success{color:var(--night-success,#076956);background:var(--night-success-soft,#e7f7f2)}
.marketing-badge.loss,.marketing-error{color:var(--night-danger,#a2374a);background:var(--night-danger-soft,#fff0f1)}
.marketing-badge.watch{color:var(--night-warning,#8d5315);background:var(--night-warning-soft,#fff7e8)}
.marketing-warning{display:block;white-space:normal;color:var(--night-danger,#aa374b);font-size:13px;max-width:190px;line-height:1.5;margin-top:5px}
.marketing-row-actions button{min-height:32px;padding:6px 10px;font-size:13px;color:var(--mk-accent)}
.marketing-workspace td.marketing-empty{text-align:center;padding:30px;color:var(--mk-muted)}
.marketing-workspace .batch-status{flex:none;gap:6px;margin:0 0 10px}
.batch-status span{flex:1 1 160px;min-width:0;overflow-wrap:anywhere}
.report-notice{display:flex;align-items:center;gap:10px;flex-wrap:wrap;justify-content:space-between;overflow-wrap:anywhere}
.report-notice button{background:var(--mk-paper);color:inherit;border:1px solid currentColor;border-radius:8px;padding:6px 10px;cursor:pointer}
.marketing-success,.marketing-error{padding:11px 14px;margin:0;border-radius:10px;font-size:14px}
.marketing-footnote p{margin:4px 0}
@container marketing (min-width:980px){
 .marketing-filter .marketing-fields{grid-template-columns:repeat(5,minmax(0,1fr)) auto}
 .marketing-filter .marketing-fields:has(>label:nth-last-child(5):first-child){grid-template-columns:repeat(4,minmax(0,1fr)) auto}
 .marketing-filter .marketing-fields:has(>label:nth-last-child(4):first-child){grid-template-columns:repeat(3,minmax(0,1fr)) auto}
}
@container marketing (max-width:979px){
 .marketing-overview{grid-template-columns:repeat(6,minmax(0,1fr))}
 .marketing-overview article{grid-column:span 2}
 .marketing-overview article:nth-child(-n+2){grid-column:span 3}

 .marketing-kpis:not(.compact){grid-template-columns:repeat(2,minmax(0,1fr))}
 .marketing-kpis:not(.compact) article:nth-child(odd){padding-left:0;border-left:0}
 .marketing-kpis:not(.compact) article:nth-child(even){padding-right:0}
 .marketing-fields{grid-template-columns:repeat(3,minmax(0,1fr))}
}
@container marketing (max-width:620px){
 .marketing-toolbar,.marketing-period{align-items:stretch;width:100%}
 .marketing-period :deep(.admin-date-range){flex:1;min-width:0}
 .marketing-period>span{align-self:center}
 .marketing-quick{order:3;width:100%}
 .marketing-quick button{flex:1;padding-inline:5px;font-size:13px}
 .marketing-actions{width:100%;gap:7px}
 .marketing-actions button{font-size:13px;flex:1;padding-inline:7px}
 .marketing-fields,.marketing-kpis.compact{grid-template-columns:repeat(2,minmax(0,1fr))}
 .metric-key{grid-row:2}
 .marketing-overview{grid-row:3}
 .period-receipts{grid-row:3}
 .period-receipts~.marketing-overview{grid-row:4}
 .marketing-overview article{grid-column:span 3}
 .marketing-workspace .marketing-kpis article{padding-inline:10px 0}
 .marketing-kpis article:nth-child(odd){padding-left:0;border-left:0}
 .marketing-workspace .marketing-kpis article:nth-child(even){padding-left:10px;border-left:1px solid var(--mk-line)}
 .marketing-overview article:last-child{grid-column:1/-1;display:flex;align-items:baseline;flex-wrap:wrap;gap:5px 12px}
 .marketing-overview article:last-child strong{margin:0}
 .marketing-overview small,.marketing-kpis small{font-size:12px}
 .marketing-overview strong,.marketing-kpis strong{font-size:clamp(17px,4.8cqi,22px)}
 .marketing-card h3 small{margin:4px 0 0;display:block}
 .marketing-section-head{gap:8px}
}
@container marketing (max-width:365px){
 .marketing-fields{grid-template-columns:minmax(0,1fr)}
 .marketing-toolbar .marketing-actions{display:grid;grid-template-columns:repeat(2,minmax(0,1fr))}
 .marketing-overview span,.marketing-kpis span{font-size:13px}
 .marketing-period :deep(.admin-date-range .admin-date-trigger){font-size:13px;padding-inline:6px;gap:4px}
}
.studio-dialog .rule-fields{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:14px}
.studio-dialog .batch-order-link{border:0;background:transparent;color:var(--ui-accent);padding:2px;text-decoration:underline;text-underline-offset:3px}
.studio-dialog .batch-curve{min-width:0}
.studio-dialog .batch-curve:has(>.marketing-table-scroll){display:contents}
@media(max-width:630px){.studio-dialog .rule-fields{grid-template-columns:1fr}}
</style>
