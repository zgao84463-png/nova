<script setup>
import { useOperatorPermission } from './operator-permissions.js'
import { usePaymentAccess } from './staff-access.js'
const can = useOperatorPermission()
const { isAdmin, canViewPayment } = usePaymentAccess()
import StudioMetricLegend from './StudioMetricLegend.vue'
import { metricTone, metricCategory } from './admin-metrics.js'
import StudioTableFocus from './StudioTableFocus.vue'
import CheckoutTimings from './CheckoutTimings.vue'
import { Wallet, ChartPie, ChartColumn, Users, SlidersHorizontal, RefreshCw, Download } from '@lucide/vue'
import { adminBase } from './admin-routing.js'
import AdminOrderDetail from './AdminOrderDetail.vue'
import AdminCopy from './AdminCopy.vue'
import AdminDateRange from './AdminDateRange.vue'
import AdminPaymentFailures from './AdminPaymentFailures.vue'
import { ADMIN_TIME_ZONE, ADMIN_TIME_LABEL, adminDate, adminExportValue, adminRange } from './admin-time.js'
import { computed, onMounted, onUnmounted, reactive, ref } from 'vue'
import { changedFilters, emptyPage } from './system-query.js'
import AdminPagination from './AdminPagination.vue'
import SearchableSelect from './SearchableSelect.vue'
const props=defineProps({api:Function, sourceOrder:Object})
const dateInZone=(value,zone=ADMIN_TIME_ZONE)=>{const parts=Object.fromEntries(new Intl.DateTimeFormat('en',{timeZone:zone,year:'numeric',month:'2-digit',day:'2-digit'}).formatToParts(value).map(p=>[p.type,p.value]));return `${parts.year}-${parts.month}-${parts.day}`}
const defaults=()=>({from:dateInZone(new Date()),to:dateInZone(new Date()),timezone:ADMIN_TIME_ZONE,currency:'USD',mode:'all',dateField:'created',orderId:'',subject:'',email:'',registeredFrom:'',registeredTo:'',operator:'',platform:'',kind:'',productId:'',purchaseType:'',registrationTiming:''})
const filters=reactive(defaults()),applied=ref({...filters}),report=ref(null),orders=ref(emptyPage())
const options=ref({operators:[]}),status=ref(''),busy=ref(false),listBusy=ref(false),error=ref(''),selected=ref(null),metric=ref('revenueMinor')
const summary=computed(()=>report.value?.summary||{}),lifetime=computed(()=>report.value?.lifetime||{})
const num=v=>Number(v||0).toLocaleString('zh-CN')
const money=(v,currency=applied.value.currency)=>new Intl.NumberFormat('en-US',{style:'currency',currency}).format(Number(v||0)/100)
const rate=computed(()=>Number(summary.value.cardSubmittedOrders)?(Number(summary.value.cardSubmittedPaidOrders)/Number(summary.value.cardSubmittedOrders)*100).toFixed(2)+'%':'—')
const dates=adminDate
const states={PAID:'已支付',PENDING:'待支付',CANCELLED:'已取消',EXPIRED:'已过期'}
const platformNames={manual:'人工归属',facebook:'Facebook',google:'Google',tiktok:'TikTok'}
const types={COINS:'金币充值',SUBSCRIPTION:'首订',RENEWAL:'续订'}
const purchaseLabel = row => Number(row.auto_renewal) ? '自动续订' : row.purchase_type==='RENEWAL' ? '主动续购' : types[row.purchase_type]
const operatorOptions=computed(()=>[{value:'',label:'全部投手'},...options.value.operators.map(p=>({value:p.name,label:p.name}))])
const comparisons=computed(()=>['revenueMinor','newUsers'].map(key=>{const today=Number(report.value?.comparison?.[0]?.[key]||0),yesterday=Number(report.value?.comparison?.[1]?.[key]||0);return {key,title:key==='newUsers'?'今日 / 昨日新增用户':'今日 / 昨日充值金额',today,yesterday,total:today+yesterday,share:today+yesterday?today/(today+yesterday)*100:0}}))
const trend=computed(()=>{if(!report.value)return [];const byDay=new Map((report.value.trend||[]).map(r=>[String(r.day).slice(0,10),r]));const rows=[];for(let t=Date.parse(applied.value.from+'T00:00:00Z'),end=Date.parse(applied.value.to+'T00:00:00Z');t<=end;t+=86400000){const day=new Date(t).toISOString().slice(0,10);rows.push({day,value:Number(byDay.get(day)?.[metric.value]||0)})}return rows})
const chart=computed(()=>{const max=Math.max(0,...trend.value.map(v=>v.value));return {max,points:trend.value.map((v,i)=>({x:50+i*900/Math.max(1,trend.value.length-1),y:180-v.value/(max||1)*140,...v}))}})
const quickActive=computed(()=>{const today=dateInZone(new Date(),filters.timezone);const yesterday=adminRange(1,1).from;if(filters.from===yesterday&&filters.to===yesterday)return -1;if(filters.to!==today)return 0;return Math.round((Date.parse(today)-Date.parse(filters.from))/86400000)+1})
const queryForm=ref(null)
const dirty=computed(()=>changedFilters(filters, applied.value))
const paidOnly = computed(() => filters.dateField === 'paid' || filters.purchaseType === 'ACTIVE')
const incompatibleStatus = value => paidOnly.value && value !== '' && value !== 'PAID'
const blocked=computed(()=>busy.value || listBusy.value || dirty.value || !!error.value || !report.value)
function focusQuery(){
  queryForm.value?.scrollIntoView({block:'start'})
  queryForm.value?.focus({preventScroll:true})
}
let request, failed, optionsReady = false
function params(values,extra={}){return new URLSearchParams({...values,...extra})}
function valid(){if(!filters.from||!filters.to||filters.to<filters.from||(Date.parse(filters.to)-Date.parse(filters.from))/86400000>365){error.value='请选择 1–366 天的有效日期范围';return false}if(filters.registeredFrom&&filters.registeredTo&&filters.registeredTo<filters.registeredFrom){error.value='注册结束日期不能早于开始日期';return false}return true}
// Commit the tab, filters and rows together. A failed read may only retry its
// own page while the operator has not edited the filters again.
async function readOrders(nextStatus, page, size, refresh) {
  if (request || !valid()) return
  if (incompatibleStatus(nextStatus)) nextStatus = 'PAID'
  const snapshot = { ...filters }
  request = new AbortController()
  const { signal } = request
  busy.value = refresh
  listBusy.value = !refresh
  error.value = ''
  selected.value = null
  failed = null
  try {
    if (!optionsReady) {
      const choices = await props.api('/api/admin/orders/options', { signal })
      if (signal.aborted) return
      if (!Array.isArray(choices?.operators)) throw new Error('投手选项加载失败')
      options.value = choices
      optionsReady = true
    }
    const [stats, list] = await Promise.all([
      refresh ? props.api('/api/admin/orders/report?' + params(snapshot), { signal }) : report.value,
      props.api('/api/admin/orders?' + params(snapshot, { status: nextStatus, page, size }), { signal })
    ])
    if (signal.aborted) return
    if (!stats || !Array.isArray(list?.items)) throw new Error('订单数据不完整')
    report.value = stats
    orders.value = { ...list, items: list.items.filter(canViewPayment) }
    applied.value = snapshot
    status.value = nextStatus
  } catch (e) {
    if (signal.aborted) return
    request.abort()
    if (e.status === 401 || e.status === 403) {
      report.value = null
      orders.value = emptyPage()
      options.value = { operators: [] }
      optionsReady = false
    } else {
      failed = { snapshot, nextStatus, page, size, refresh }
    }
    error.value = e.message + (report.value ? '；仍显示上次查询的结果，请重试。' : '')
  } finally {
    request = null
    busy.value = listBusy.value = false
  }
}
function query() { return readOrders(status.value, 1, orders.value.size, true) }
function retry() {
  if (!failed || changedFilters(filters, failed.snapshot)) return query()
  return readOrders(failed.nextStatus, failed.page, failed.size, failed.refresh)
}
function loadOrders(page, size = orders.value.size) {
  if (!blocked.value) return readOrders(status.value, page, size, false)
}
function quick(days,ago=0){Object.assign(filters,adminRange(days,ago));query()}
function reconcile(){
  Object.assign(filters,{mode:'live',dateField:'paid',purchaseType:'ACTIVE',registrationTiming:''})
  void readOrders('PAID', 1, orders.value.size, true)
}
function reset(){Object.assign(filters,defaults());return readOrders('',1,orders.value.size,true)}
function changeStatus(value){return readOrders(value,1,orders.value.size,dirty.value || !report.value)}
function exportPage(){
  if (blocked.value || !orders.value.items.length) return
  const keys=[['id','订单编号'],['subject','用户ID'],['email','用户邮箱'],['registered_at','注册时间（UTC−7）'],['title','套餐'],['purchase_type','购买类型'],['price_minor','金额（最小货币单位）'],['currency','币种'],['status','状态'],['mode','模式'],['operator_name','投手'],['created_at','创建时间（UTC−7）'],['paid_at','支付时间（UTC−7）']];const cell=v=>'"'+String(v??'').replace(/^[=+@\-\t\r]/,"'$&").replaceAll('"','""')+'"';const csv='\uFEFF'+[keys.map(k=>k[1]),...orders.value.items.map(r=>keys.map(k=>k[0]==='purchase_type'?purchaseLabel(r):adminExportValue(k[0],r[k[0]])))].map(row=>row.map(cell).join(',')).join('\r\n');const url=URL.createObjectURL(new Blob([csv],{type:'text/csv;charset=utf-8'})),a=document.createElement('a');a.href=url;a.download=`支付订单-${applied.value.from}-${applied.value.to}-第${orders.value.page}页.csv`;a.click();setTimeout(()=>URL.revokeObjectURL(url),1000)}
onMounted(() => {
  if (props.sourceOrder) Object.assign(filters, props.sourceOrder, { dateField:'paid', mode:'live' })
  return query()
})
onUnmounted(()=>request?.abort())
</script>

<template>
  <div class="order-management" :aria-busy="busy"><p v-if="sourceOrder"><a class="admin-secondary" :href="adminBase + '/marketing'">← 返回消耗与 ROI（保留筛选与页码）</a></p>
    <p v-if="error" class="orders-error" role="alert">{{ error }} <button type="button" :disabled="busy||listBusy" @click="retry">重新查询</button></p>
    <form class="orders-period-form" aria-label="支付订单数据" @submit.prevent="query">
      <AdminDateRange calendar-only v-model:from="filters.from" v-model:to="filters.to" label="日期范围" :disabled="busy||listBusy" :max-days="366" @change="query" />
      <div class="orders-quick" role="group" aria-label="快捷日期">
        <button v-for="[days,label] in [[1,'今天'],[-1,'昨天'],[7,'近7天'],[30,'近30天']]" :key="days" type="button"
          :aria-pressed="quickActive===days" :class="{active:quickActive===days}" :disabled="busy||listBusy"
          @click="quick(days===-1?1:days,days===-1?1:0)">{{ label }}</button>
      </div>
      <span class="zone" title="统计时区固定为 UTC−7">UTC−7</span>
      <CheckoutTimings :api="api" />
      <div class="period-buttons">
        <button type="button" class="admin-secondary" aria-controls="order-query" @click="focusQuery"><SlidersHorizontal :size="15" />定位筛选</button>
        <button class="admin-secondary" :disabled="busy||listBusy"><RefreshCw :size="15"/>{{ busy?'查询中…':'查询数据' }}</button>
      </div>
    </form>
    <p class="orders-scope">{{ report?`${report.from} 至 ${report.to} · ${report.timezone===ADMIN_TIME_ZONE ? ADMIN_TIME_LABEL : report.timezone} · ${applied.currency}`:error?'统计暂不可用':'正在加载统计…' }} · {{ applied.mode==='all'?'包含测试及正式订单':applied.mode==='mock'?'仅测试订单':'仅正式订单' }}<span v-if="report">更新于 {{ dates(report.generatedAt) }}</span></p>
    <StudioMetricLegend :items="['orders', 'people', 'income', 'rate']" />
    <div class="orders-dashboard">

        <section class="admin-card orders-summary" :class="{loading:busy}">
          <h2><Wallet :size="18"/>支付订单数据 <small>{{ applied.currency }}</small></h2>
          <div class="orders-metrics-group metric-tiles">
            <article :data-metric="metricTone('orders', summary.paidOrders)"><span>成功订单数</span><strong>{{ report?num(summary.paidOrders):'—' }}</strong><small>按支付时间</small></article>
            <article :data-metric="metricTone('income', summary.revenueMinor)"><span>{{ isAdmin ? '充值总金额' : '主动付款金额' }}</span><strong>{{ report?money(summary.revenueMinor):'—' }}</strong><small>{{ num(summary.paidUsers) }} 位付费用户</small></article>
            <article :data-metric="metricTone('rate', summary.cardSubmittedOrders ? summary.cardSubmittedPaidOrders : null)"><span>支付成功率 <abbr :title="'按下单日期统计，支付成功笔数除以已提交支付的主动购买笔数。仅此卡片排除未提交支付就会话过期的订单，其他订单统计和明细保留这些记录。'+(isAdmin?'自动续订不计入。':'')+'已提交支付后失败再过期的订单仍计入，同一订单多次重试只算一笔。'">ⓘ</abbr></span><strong>{{ rate }}</strong><small>{{ num(summary.cardSubmittedPaidOrders) }} / {{ num(summary.cardSubmittedOrders) }} 笔 · 已排除仅会话过期的订单<template v-if="isAdmin">和自动续订</template></small></article>
            <article :data-metric="metricTone('income',report?.comparison?.[1]?.revenueMinor)"><span>{{ isAdmin ? '昨日充值总金额' : '昨日主动付款金额' }}</span><strong>{{ report?money(report.comparison?.[1]?.revenueMinor):'—' }}</strong><small>昨日支付，同一业务筛选</small></article>
          </div>
          <div class="orders-metrics-group" :class="isAdmin ? 'detailed' : 'metric-tiles'">
            <article :data-metric="metricTone('orders',summary.firstDayPaidOrders)"><span>首日成功总订单</span><strong>{{ report?num(summary.firstDayPaidOrders):'—' }}</strong><small>注册当天下单，区间内支付成功</small></article>
            <article :data-metric="metricTone('people',summary.firstDayPaidUsers)"><span>首日成功用户数</span><strong>{{ report?num(summary.firstDayPaidUsers):'—' }}</strong><small>注册当天下单，区间内支付成功，按用户去重</small></article>
            <article :data-metric="metricTone('income', summary.dailyRechargeRevenueMinor)"><span>当日充值总金额</span><strong>{{ report?money(summary.dailyRechargeRevenueMinor):'—' }}</strong><small>{{ num(summary.dailyRechargeOrders) }} 笔 · {{ num(summary.dailyRechargeUsers) }} 位付款用户 · {{ isAdmin ? '含主动复购，不含自动续订' : '仅统计主动付款' }}</small><small v-if="applied.mode!=='live'">{{ applied.mode==='mock' ? '当前仅统计测试订单' : '当前含测试订单' }}</small></article>
            <article v-if="isAdmin" :data-metric="metricTone('orders',summary.renewalOrders)"><span>订阅续购订单</span><strong>{{ report?num(summary.renewalOrders):'—' }}</strong><small>已有订阅支付记录的再次购买</small></article>
            <article v-if="isAdmin" :data-metric="metricTone('income', summary.renewalRevenueMinor)"><span>订阅续购金额</span><strong>{{ report?money(summary.renewalRevenueMinor):'—' }}</strong></article>
            <article :data-metric="metricTone('income', summary.coinsRevenueMinor)"><span>普通金币充值</span><strong>{{ report?money(summary.coinsRevenueMinor):'—' }}</strong><small v-if="isAdmin">不含自动续订</small></article>
          </div>
        </section>
        <section class="admin-card orders-lifetime"><div class="section-head"><h2><Users :size="18"/>全站累计概览</h2><span>当前币种及支付模式 · 不限日期与用户 / 投手筛选</span></div><div class="lifetime-strip"><article :data-metric="metricTone('people', lifetime.users)"><span>注册用户数</span><strong>{{ report?num(lifetime.users):'—' }}</strong><small>含已进入结账的游客，按用户去重</small></article><article :data-metric="metricTone('orders',lifetime.paidOrders)"><span>累计成功订单</span><strong>{{ report?num(lifetime.paidOrders):'—' }}</strong><small>服务器已确认支付</small></article><article :data-metric="metricTone('income', lifetime.revenueMinor)"><span>{{ isAdmin ? '累计充值金额' : '累计主动付款金额' }}</span><strong>{{ report?money(lifetime.revenueMinor):'—' }}</strong><small>{{ applied.currency }} · {{ applied.mode==='all'?'含测试订单':applied.mode==='mock'?'测试订单':'正式订单' }}</small></article></div></section>
      <aside class="admin-card orders-comparisons"><h2><ChartPie :size="18"/>今昨对比</h2><section v-for="c in comparisons" :key="c.key"><h3>{{ c.key==='newUsers'?'新增用户':'充值金额' }}</h3><div class="orders-donut" :class="{empty:!c.total}" :style="{'--share':c.share+'%'}" role="img" :aria-label="`今日 ${c.key==='newUsers'?num(c.today):money(c.today)}，昨日 ${c.key==='newUsers'?num(c.yesterday):money(c.yesterday)}`"><div><strong :data-metric="metricTone('rate',c.total ? c.share : null)">{{ report?(c.total?Math.round(c.share)+'%':'—'):'—' }}</strong><span>{{ c.total?'今日占比':'暂无数据' }}</span></div></div><dl><div><dt><i></i>今日</dt><dd :data-metric="metricTone(c.key==='newUsers'?'people':'income',c.today)">{{ report?(c.key==='newUsers'?num(c.today):money(c.today)):'—' }}</dd></div><div><dt><i class="yesterday"></i>昨日</dt><dd :data-metric="metricTone(c.key==='newUsers'?'people':'income',c.yesterday)">{{ report?(c.key==='newUsers'?num(c.yesterday):money(c.yesterday)):'—' }}</dd></div></dl><p v-if="c.key==='newUsers'">全站新增注册，含首次进入结账的游客</p></section></aside>
    </div>
    <section class="admin-card orders-trend"><div class="section-head"><div><h2><ChartColumn :size="18"/>支付趋势</h2><p class="admin-hint">按支付日期统计，空白日期补零。</p></div><div class="orders-quick"><button :class="{active:metric==='revenueMinor'}" @click="metric='revenueMinor'">充值金额</button><button :class="{active:metric==='paidOrders'}" @click="metric='paidOrders'">成功订单</button></div></div><div v-if="chart.points.length===1" class="orders-single">
        <span>{{ applied.from }}</span><strong :data-metric="metricTone(metricCategory(metric),chart.points[0].value)">{{ metric==='revenueMinor'?money(chart.points[0].value):num(chart.points[0].value)+' 笔' }}</strong><span>选择多天可查看变化趋势</span>
      </div><svg v-else-if="chart.points.length" :data-metric="metricCategory(metric)" viewBox="0 0 1000 225" role="img" :aria-label="`${applied.from}至${applied.to}的${metric==='revenueMinor'?'充值金额':'成功订单'}趋势`"><line x1="50" y1="180" x2="950" y2="180" stroke="var(--ui-line)" /><line x1="50" y1="40" x2="950" y2="40" stroke="var(--ui-line)" stroke-dasharray="5 5" /><text x="50" y="25">{{ metric==='revenueMinor'?money(chart.max):num(chart.max) }}</text><polyline :points="chart.points.map(p=>`${p.x},${p.y}`).join(' ')" fill="none" stroke="var(--metric-ink)" stroke-width="3" stroke-linecap="round" stroke-linejoin="round" /><circle v-for="p in chart.points" :key="p.day" :cx="p.x" :cy="p.y" r="3.5" fill="var(--metric-ink)"><title>{{ p.day }}：{{ metric==='revenueMinor'?money(p.value):num(p.value) }}</title></circle><text x="50" y="211">{{ applied.from }}</text><text x="950" y="211" text-anchor="end">{{ applied.to }}</text></svg></section>
    <form id="order-query" ref="queryForm" class="admin-card orders-query" tabindex="-1" aria-label="订单查询" @submit.prevent="query">
      <h2><SlidersHorizontal :size="18"/>订单查询</h2>
      <fieldset :disabled="busy||listBusy">
        <div class="orders-fields">
          <AdminDateRange v-model:from="filters.from" v-model:to="filters.to" label="订单日期" :disabled="busy||listBusy" :max-days="366" />
          <AdminDateRange v-model:from="filters.registeredFrom" v-model:to="filters.registeredTo" label="注册日期" :disabled="busy||listBusy" optional />
          <label>订单编号<input v-model.trim="filters.orderId" maxlength="64" placeholder="输入订单编号" /></label>
          <label>用户 ID<input v-model.trim="filters.subject" maxlength="255" placeholder="输入用户ID" /></label>
          <label>用户邮箱<input v-model.trim="filters.email" maxlength="320" placeholder="支持部分匹配" /></label>
          <label>投手<SearchableSelect v-model="filters.operator" :options="operatorOptions" aria-label="筛选投手" /></label>
          <label>归因来源<select v-model="filters.platform"><option value="">全部来源</option><option value="organic">自然流量 / 未归因</option><option v-for="(label,value) in platformNames" :key="value" :value="value">{{ label }}</option></select></label>
          <label>订单类型<select v-model="filters.purchaseType"><option value="">全部订单类型</option><option value="ACTIVE">主动付款（已到账）</option><option v-if="isAdmin" value="AUTOMATIC">自动续订</option><option value="SUBSCRIPTION">{{ types.SUBSCRIPTION }}</option><option v-if="isAdmin" value="RENEWAL">全部续购（含自动续订）</option></select></label>
          <label>列表日期依据<select v-model="filters.dateField"><option value="created">订单创建时间</option><option value="paid">支付时间（已支付）</option></select></label>
          <label>下单与注册日期<select v-model="filters.registrationTiming"><option value="">不限</option><option value="FIRST_DAY">注册当日下单</option><option value="AFTER_FIRST_DAY">非注册当日下单</option></select></label>
        </div>
        <div class="orders-filter-actions">
          <span v-if="dirty && !busy" role="status">筛选已修改，请查询后再翻页或导出。</span>
          <span v-else>核对投手面板时，请选择相同投手和日期。</span>
          <button type="button" class="admin-secondary" @click="reconcile">核对正式主动付款</button>
          <button type="button" class="admin-secondary" @click="reset">重置筛选</button>
          <button type="submit" class="admin-primary">{{ busy?'查询中…':'查询订单' }}</button>
        </div>
      </fieldset>
      <p v-if="error" class="orders-error">{{ error }}</p>
    </form>
    <section class="admin-card orders-list" :aria-busy="listBusy||busy">
      <div class="section-head"><nav class="orders-tabs" aria-label="订单状态"><button v-for="[value,label] in [['','全部订单'],['PAID','已支付订单'],['UNPAID','未支付订单'],['PENDING','待支付'],['EXPIRED','已过期'],['CANCELLED','已取消']]" :key="value" :class="{active:status===value}" :disabled="busy || listBusy || incompatibleStatus(value)" @click="changeStatus(value)">{{ label }}</button></nav><div class="order-table-tools">
        <button class="admin-secondary" :disabled="blocked||!orders.items.length" v-if="can('orders.export')" @click="exportPage"><Download :size="15"/>导出当前页</button></div></div>
      <p v-if="paidOnly" class="admin-hint" role="status">按支付时间或主动付款筛选时，只能查询已支付订单。查看未支付订单请改用创建时间并取消主动付款筛选。</p>
      <StudioTableFocus title="订单列表" :subtitle="applied.from+' 至 '+applied.to+' · UTC−7 · '+applied.currency" :page="orders.page" :error="error">
      <template #heading><p class="admin-hint"><strong v-if="applied.purchaseType==='ACTIVE'">当前列表仅含主动付款，请对照上方「当日充值总金额」。</strong>下单与注册日期、订单类型和支付状态用于筛选列表。游客按首次进入结账的时间注册。注册日按 UTC−7 比较，非注册当日下单只含注册日之后创建的订单。未支付包括待支付、已取消、已过期。列表按{{ applied.dateField==='created'?'创建':'支付' }}时间筛选。</p></template>
      <div class="table-wrap studio-order-scroll" tabindex="0" role="region" aria-label="订单列表"><table><thead><tr><th>订单 / 用户</th><th>套餐 / 类型</th><th class="studio-money" data-metric="income">金额</th><th>状态</th><th>支付模式</th><th>投手 / 来源</th><th>创建 / 支付时间</th><th>操作</th></tr></thead><tbody>
        <tr v-for="o in orders.items" :key="o.id"><td class="orders-identity"><strong>{{ o.email||o.display_name||'历史账户' }}<AdminCopy :value="o.email" label="邮箱"/></strong><small>{{ o.id }}<AdminCopy :value="o.id" label="订单编号"/></small><small>用户 {{ o.subject }}</small></td><td>{{ o.title }}<small>{{ purchaseLabel(o) }}</small></td><td class="orders-amount" data-category="income" :data-metric="o.status==='PAID' ? metricTone('income',o.price_minor) : undefined">{{ money(o.price_minor,o.currency) }}</td><td><span class="orders-status" :class="o.status.toLowerCase()">{{ states[o.status]||o.status }}</span></td><td><span :class="{'orders-mock':['mock','stripe_test'].includes(o.mode)}">{{ ['mock','stripe_test'].includes(o.mode)?'测试支付':o.mode }}</span></td><td>{{ o.operator_name||'未设置投手' }}<small>{{ platformNames[o.platform]||'自然 / 未归因' }}</small></td><td>{{ dates(o.created_at) }}<small>{{ o.paid_at?dates(o.paid_at):o.status==='PAID'?'支付时间未记录':'未支付' }}</small></td><td><button class="admin-secondary" :disabled="blocked" aria-haspopup="dialog" @click="selected=o">详情</button></td></tr>
        <tr v-if="!orders.items.length"><td colspan="8" class="orders-empty">{{ busy||listBusy?'正在查询订单…':error?'订单暂不可用':'没有匹配的订单，请调整日期或筛选条件。' }}</td></tr>
      </tbody></table></div><AdminPagination :page="orders.page" :size="orders.size" :total="orders.total" :busy="blocked" @update:page="loadOrders($event)" @update:size="loadOrders(1,$event)" />
      </StudioTableFocus>
      <AdminOrderDetail v-if="selected" :order="selected" :diagnostics-api="can('stripe-monitor.view') ? api : undefined" @close="selected=null" />
    </section>
    <details class="orders-definitions"><summary>统计口径说明</summary><p>金额以订单快照和服务器已确认支付为准，按支付时间统计；创建订单及成功率按所选区间创建的同批订单计算，因此成功订单数可能与成功率分子不同。游客首次进入结账时计为注册，仅浏览不计入。账户合并后按最早的注册时间统计，同一账户只计一人。首日指用户注册当天下单，首日成功数和金额按区间内支付统计。<template v-if="isAdmin">订阅续购指同一账户已有更早的已支付时间订阅，不代表自动续费。</template>所有金额按单一币种汇总，不做汇率换算。默认包含测试订单，测试部分不能作为实际到账收入；本次测试金额 {{ money(summary.mockRevenueMinor) }}，正式订单金额 {{ money(summary.liveRevenueMinor) }}。今日 / 昨日固定按统计时区，不随顶部区间移动；新增用户和全站累计按对应标注统计。投手按归因链接当前配置显示，历史删除链接保留归因，无法关联账户的历史订单仍保留。详情及 CSV 只包含当前页数据。</p></details>
    <AdminPaymentFailures v-if="isAdmin && can('billing.view')" :api="api" />
  </div>
</template>

<style scoped>
.order-management{
  display:grid;grid-template-columns:minmax(0,1fr);gap:16px;min-width:0;container:orders / inline-size;
  color:var(--ui-ink);font-variant-numeric:tabular-nums;
  --today:var(--night-accent,#5065dd);--yesterday:var(--night-success,#07977f)
}
.order-management .admin-card{padding:clamp(16px,2cqi,25px);min-width:0}
.order-management h2{font-size:17px;margin:0;display:flex;align-items:center;gap:8px}
.order-management h2 svg{color:var(--ui-accent);flex-shrink:0}
.order-management h2 small,.orders-lifetime .section-head span,.zone{font-size:13px;color:var(--ui-muted);font-weight:400}
.orders-period-form,.period-buttons,.orders-scope,.orders-filter-actions,.orders-single{display:flex;align-items:center;gap:10px;flex-wrap:wrap}
.orders-period-form :deep(.admin-date-label){display:none}
.orders-period-form :deep(.admin-date-range .admin-date-trigger){min-height:38px;font-size:14px;padding:8px 12px;border-color:var(--ui-line)}
.period-buttons{margin-left:auto}
.order-management .period-buttons button,.orders-list .admin-secondary{display:inline-flex;align-items:center;justify-content:center;gap:7px;min-height:38px;border:1px solid var(--ui-line);color:var(--ui-ink);background:var(--ui-paper);font-size:14px;padding:8px 12px;white-space:nowrap}
.orders-scope{margin:-2px 0 0;color:var(--ui-muted);font-size:13px;line-height:1.5;row-gap:2px}
.orders-scope span{margin-left:auto}
.orders-dashboard{display:grid;grid-template-columns:minmax(0,2fr) minmax(300px,1fr);gap:16px;align-items:stretch}
.orders-summary{display:flex;flex-direction:column;gap:18px}
.orders-metrics-group,.lifetime-strip{display:grid;grid-template-columns:repeat(4,minmax(0,1fr))}
.orders-metrics-group.detailed,.lifetime-strip{grid-template-columns:repeat(3,minmax(0,1fr));row-gap:20px}
.orders-metrics-group.detailed{border-top:1px solid var(--ui-line);padding-top:18px}
.orders-metrics-group article,.lifetime-strip article{display:grid;align-content:start;gap:7px;min-width:0}
.orders-metrics-group.detailed article,.lifetime-strip article{padding-inline:clamp(12px,1.4cqi,28px);border-left:1px solid var(--ui-line)}
.detailed article:nth-child(3n+1),.lifetime-strip article:first-child{border-left:none;padding-left:0}
.detailed article:nth-child(3n),.lifetime-strip article:last-child{padding-right:0}
.orders-metrics-group span,.lifetime-strip span{font-size:14px;color:var(--ui-muted)}
.orders-metrics-group strong,.lifetime-strip strong{font-size:clamp(23px,2cqi,32px);font-weight:650;line-height:1.2;overflow-wrap:anywhere;letter-spacing:-.025em}
.orders-metrics-group.detailed strong{font-size:clamp(20px,1.7cqi,26px)}
.orders-summary .metric-tiles{gap:10px}
.orders-summary .metric-tiles article[data-metric]{padding:clamp(10px,1.1cqi,18px);border-radius:11px}
.orders-summary .metric-tiles strong{font-size:clamp(19px,1.8cqi,30px)}
.orders-summary .metric-tiles article>small{font-size:12px}
.orders-metrics-group abbr{cursor:help;text-decoration:none}
.orders-metrics-group small,.lifetime-strip small,.orders-comparisons p{font-size:13px;line-height:1.55;color:var(--ui-muted)}
.orders-lifetime{grid-column:1/-1;grid-row:2}
.orders-lifetime .section-head{margin:0 0 16px;justify-content:flex-start;align-items:baseline;gap:6px 16px;flex-wrap:wrap}
.orders-comparisons{grid-column:2;grid-row:1;display:grid;align-content:space-between;gap:16px}
.orders-comparisons section{display:grid;grid-template-columns:clamp(80px,8cqi,115px) minmax(0,1fr);align-items:center;gap:10px 18px}
.orders-comparisons section+section{border-top:1px solid var(--ui-line);padding-top:18px}
.orders-comparisons h3{font-size:15px;font-weight:600;align-self:end;margin:0;grid-column:2}
.orders-donut{grid-row:1/3;grid-column:1;aspect-ratio:1;border-radius:50%;padding:9%;background:conic-gradient(var(--today) var(--share),var(--yesterday) 0)}
.orders-donut.empty{background:var(--ui-line)}
.orders-donut>div{border-radius:50%;width:100%;height:100%;display:grid;justify-items:center;align-content:center;gap:2px;background:var(--ui-paper)}
.orders-donut strong{font-size:clamp(17px,1.6cqi,23px)}
.orders-donut span{font-size:12px;color:var(--ui-muted)}
.orders-comparisons dl{display:grid;gap:8px;align-self:start;margin:0}
.orders-comparisons dl>div{display:flex;align-items:baseline;justify-content:space-between;gap:6px;font-size:14px;flex-wrap:wrap}
.orders-comparisons dt{display:flex;align-items:center;gap:6px;color:var(--ui-muted)}
.orders-comparisons dd{margin:0;font-weight:600;overflow-wrap:anywhere}
.orders-comparisons i{width:8px;height:8px;border-radius:50%;background:var(--today)}
.orders-comparisons i.yesterday{background:var(--yesterday)}
.orders-comparisons p{grid-column:1/-1;margin:0}
.orders-trend>svg{display:block;width:100%;max-height:230px}
.orders-trend>svg text{font-size:15px;fill:var(--ui-muted)}
.orders-trend .section-head,.orders-list .section-head{margin-bottom:16px;flex-wrap:wrap}
.orders-single{font-size:13px;padding:12px 16px;background:var(--ui-wash);border-radius:10px;color:var(--ui-muted)}
.orders-single strong{color:var(--metric-ink,var(--ui-ink));font-size:20px}
.orders-query{scroll-margin-top:90px}
.orders-query h2{margin-bottom:14px}
.orders-query .orders-error{margin-top:12px}
.orders-fields{display:grid;grid-template-columns:repeat(4,minmax(0,1fr));align-items:end;gap:12px 14px}
.orders-fields :deep(.admin-date-range){min-width:0}
.orders-fields :deep(.searchable-select){margin-top:0}
.orders-fields :deep(.admin-date-trigger){min-height:40px}
.orders-fields label{display:flex;flex-direction:column;font-size:14px;gap:6px;color:var(--ui-muted);min-width:0}
.orders-fields input,.orders-fields select{width:100%;font:inherit;min-width:0;margin:0;color:var(--ui-ink);min-height:40px;background:var(--ui-paper);border:1px solid var(--ui-line);border-radius:9px;padding:9px 11px}
.orders-query fieldset{padding:0;margin:0;border:none;min-inline-size:0}
.orders-filter-actions{gap:8px 12px;margin-top:12px}
.orders-filter-actions span{font-size:13px;color:var(--ui-muted);margin-right:auto}
.orders-list table{min-width:1000px}
.orders-list td small{display:block;color:var(--ui-muted);font-size:13px;line-height:1.6;margin-top:4px;overflow-wrap:anywhere}
.orders-identity{max-width:235px;overflow-wrap:anywhere}
.orders-identity strong{font-weight:550}
.orders-amount{font-weight:650;white-space:nowrap}
.orders-status{display:inline-block;border-radius:6px;padding:4px 8px;background:var(--ui-wash);color:var(--ui-muted);white-space:nowrap;font-size:13px}
.orders-status.paid{background:var(--night-success-soft,#e7f8f2);color:var(--night-success,#087663)}
.orders-status.pending{background:var(--night-warning-soft,#fff6df);color:var(--night-warning,#8c5915)}
.orders-status.cancelled{background:var(--night-danger-soft,#fff0f1);color:var(--night-danger,#b63349)}
.orders-mock{color:var(--night-warning,#86500a)}
.orders-empty{text-align:center;color:var(--ui-muted)}
.order-table-tools{display:flex;gap:8px;flex-wrap:wrap}
.orders-definitions{color:var(--ui-muted)}
.orders-definitions{font-size:13px;line-height:1.7}
.orders-definitions summary{cursor:pointer;color:var(--ui-accent)}
.orders-error{display:flex;justify-content:space-between;flex-wrap:wrap;gap:12px;align-items:center;margin:0;padding:12px 16px;border-radius:10px;background:var(--night-danger-soft,#fff0f2);color:var(--night-danger,#ac3043);font-size:14px}
.orders-error button{border:0;background:transparent;color:inherit;text-decoration:underline;cursor:pointer}
.loading{opacity:.65}
@container orders (max-width:1130px){
 .orders-fields{grid-template-columns:repeat(3,minmax(0,1fr))}
 .orders-dashboard{grid-template-columns:minmax(0,1fr)}
 .orders-lifetime,.orders-comparisons{grid-column:1;grid-row:auto}
 .orders-comparisons{grid-template-columns:repeat(2,minmax(0,1fr))}
 .orders-comparisons h2{grid-column:1/-1}
 .orders-comparisons section+section{border-top:0;padding:0 0 0 16px;border-left:1px solid var(--ui-line)}
 .orders-comparisons section{align-content:start}
}
@container orders (max-width:850px){
 .orders-fields{grid-template-columns:repeat(2,minmax(0,1fr))}
 .orders-period-form>.orders-quick{order:3;width:100%;justify-content:stretch}
 .orders-period-form>.orders-quick button{flex:1;white-space:nowrap;font-size:13px}
 .orders-metrics-group small,.lifetime-strip small{font-size:12px}
}
@container orders (max-width:670px){
 .orders-metrics-group,.orders-metrics-group.detailed{grid-template-columns:repeat(2,minmax(0,1fr));row-gap:16px}
 .orders-metrics-group.detailed article:nth-child(odd){border:0;padding:0 10px 0 0}
 .orders-metrics-group.detailed article:nth-child(even){border-left:1px solid var(--ui-line);padding:0 0 0 12px}
 .orders-metrics-group article span{font-size:13px}
 .orders-metrics-group strong,.lifetime-strip strong{font-size:20px}
 .orders-comparisons{grid-template-columns:1fr}
 .orders-comparisons section+section{border:0;border-top:1px solid var(--ui-line);padding:16px 0 0}
 .orders-lifetime .section-head{flex-direction:column}
 .orders-lifetime .section-head>span{font-size:12px}
 .orders-scope span{margin-left:0}

 .orders-fields :deep(.admin-date-range){grid-column:1/-1}
 .orders-filter-actions span{width:100%}
 .orders-filter-actions button{flex:1 0 auto;white-space:nowrap}
}
@container orders (max-width:525px){
 .orders-fields{gap:10px}
 .orders-fields input,.orders-fields select{padding-inline:7px;font-size:13px}
 .orders-fields :deep(.searchable-select-trigger){padding-inline:7px;font-size:13px}
 .orders-period-form{gap:8px}
 .orders-period-form :deep(.admin-date-range){min-width:0;flex:1 1 0}
 .orders-period-form :deep(.admin-date-range .admin-date-trigger){font-size:13px;gap:5px;padding:8px}
 .period-buttons{width:100%;order:4}
 .period-buttons button{flex:1}
 .lifetime-strip{grid-template-columns:minmax(0,1fr);gap:0}
 .lifetime-strip article{grid-template-columns:minmax(0,1fr) auto;border:0;padding:12px 0;gap:5px;align-items:center}
 .lifetime-strip article+article{border-top:1px solid var(--ui-line)}
 .lifetime-strip article:last-child{padding-bottom:0}
 .lifetime-strip small{grid-column:1/-1}
 .orders-trend .section-head{gap:8px}
}
@container orders (max-width:406px){
 .orders-period-form :deep(.admin-date-range){flex-basis:100%}
 .orders-scope{ text-wrap:pretty }
}
@container orders (max-width:339px){
 .orders-fields{grid-template-columns:minmax(0,1fr)}
}
@container orders (min-width:1360px){
 .orders-fields{grid-template-columns:repeat(5,minmax(0,1fr))}
}
</style>
