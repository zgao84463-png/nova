<script setup>
import { metricTone } from './admin-metrics.js'
import StudioTableFocus from './StudioTableFocus.vue'
import StudioDialog from './StudioDialog.vue'
import CheckoutTimings from './CheckoutTimings.vue'
import { Wallet, ChartPie, ChartColumn, Users, SlidersHorizontal, RefreshCw, Download } from '@lucide/vue'
import { adminBase } from './admin-routing.js'
import AdminOrderDetail from './AdminOrderDetail.vue'
import AdminCopy from './AdminCopy.vue'
import AdminDateRange from './AdminDateRange.vue'
import AdminPaymentFailures from './AdminPaymentFailures.vue'
import { ADMIN_TIME_ZONE, ADMIN_TIME_LABEL, adminDate, adminExportValue, adminRange } from './admin-time.js'
import { computed, onMounted, onUnmounted, reactive, ref } from 'vue'
import AdminPagination from './AdminPagination.vue'
import SearchableSelect from './SearchableSelect.vue'
const props=defineProps({api:Function})
const dateInZone=(value,zone=ADMIN_TIME_ZONE)=>{const parts=Object.fromEntries(new Intl.DateTimeFormat('en',{timeZone:zone,year:'numeric',month:'2-digit',day:'2-digit'}).formatToParts(value).map(p=>[p.type,p.value]));return `${parts.year}-${parts.month}-${parts.day}`}
const defaults=()=>({from:dateInZone(new Date()),to:dateInZone(new Date()),timezone:ADMIN_TIME_ZONE,currency:'USD',mode:'all',dateField:'created',orderId:'',subject:'',email:'',registeredFrom:'',registeredTo:'',operator:'',platform:'',kind:'',productId:'',purchaseType:'',registrationTiming:''})
const drillQuery=new URLSearchParams(location.search)
const drillOrder=drillQuery.get('source')==='marketing'&&/^[a-zA-Z0-9_-]{1,100}$/.test(drillQuery.get('orderId')||'')?drillQuery.get('orderId'):''
const filters=reactive(defaults()),applied=ref(defaults()),report=ref(null),orders=ref({items:[],total:0,page:1,size:20})
const options=ref({products:[],operators:[],currencies:[]}),status=ref(''),busy=ref(false),listBusy=ref(false),error=ref(''),selected=ref(null),metric=ref('revenueMinor')
const summary=computed(()=>report.value?.summary||{}),lifetime=computed(()=>report.value?.lifetime||{})
const num=v=>Number(v||0).toLocaleString('zh-CN')
const money=(v,currency=applied.value.currency)=>new Intl.NumberFormat('en-US',{style:'currency',currency}).format(Number(v||0)/100)
const rate=computed(()=>Number(summary.value.cardSubmittedOrders)?(Number(summary.value.cardSubmittedPaidOrders)/Number(summary.value.cardSubmittedOrders)*100).toFixed(2)+'%':'—')
const dates=adminDate
const states={PAID:'已支付',PENDING:'待支付',CANCELLED:'已取消',EXPIRED:'已过期'}
const platformNames={manual:'人工归属',facebook:'Facebook',google:'Google',tiktok:'TikTok'}
const types={COINS:'金币充值',SUBSCRIPTION:'首订',RENEWAL:'续订'}
const purchaseLabel = row => Number(row.auto_renewal) ? '自动续订' : row.purchase_type==='RENEWAL' ? '主动续购' : types[row.purchase_type]
const productOptions=computed(()=>[{value:'',label:'全部套餐'},...options.value.products.map(p=>({value:p.id,label:p.title,keywords:p.id}))])
const operatorOptions=computed(()=>[{value:'',label:'全部投手'},...options.value.operators.map(p=>({value:p.name,label:p.name}))])
const comparisons=computed(()=>['revenueMinor','newUsers'].map(key=>{const today=Number(report.value?.comparison?.[0]?.[key]||0),yesterday=Number(report.value?.comparison?.[1]?.[key]||0);return {key,title:key==='newUsers'?'今日 / 昨日新增用户':'今日 / 昨日充值金额',today,yesterday,total:today+yesterday,share:today+yesterday?today/(today+yesterday)*100:0}}))
const trend=computed(()=>{if(!report.value)return [];const byDay=new Map((report.value.trend||[]).map(r=>[String(r.day).slice(0,10),r]));const rows=[];for(let t=Date.parse(applied.value.from+'T00:00:00Z'),end=Date.parse(applied.value.to+'T00:00:00Z');t<=end;t+=86400000){const day=new Date(t).toISOString().slice(0,10);rows.push({day,value:Number(byDay.get(day)?.[metric.value]||0)})}return rows})
const chart=computed(()=>{const max=Math.max(0,...trend.value.map(v=>v.value));return {max,points:trend.value.map((v,i)=>({x:50+i*900/Math.max(1,trend.value.length-1),y:180-v.value/(max||1)*140,...v}))}})
const quickActive=computed(()=>{const today=dateInZone(new Date(),filters.timezone);const yesterday=adminRange(1,1).from;if(filters.from===yesterday&&filters.to===yesterday)return -1;if(filters.to!==today)return 0;return Math.round((Date.parse(today)-Date.parse(filters.from))/86400000)+1})
const extraCount=computed(()=>[filters.registeredFrom||filters.registeredTo,filters.platform,filters.productId,filters.kind,filters.purchaseType,filters.mode!=='all',filters.currency!=='USD',filters.dateField!=='created',filters.registrationTiming].filter(Boolean).length)
const advanced=ref(!!drillOrder)
const filterOpen=ref(false), previousStatus=ref('')
function focusQuery(){
  if (busy.value || listBusy.value) return
  error.value=''
  Object.assign(filters,applied.value)
  previousStatus.value=status.value
  filterOpen.value=true
}
function dismissQuery(){
  status.value=previousStatus.value
  Object.assign(filters,applied.value)
  error.value=''
  filterOpen.value=false
}
let generation=0,listVersion=0
function params(values,extra={}){return new URLSearchParams({...values,...extra})}
function valid(){if(!filters.from||!filters.to||filters.to<filters.from||(Date.parse(filters.to)-Date.parse(filters.from))/86400000>365){error.value='请选择 1–366 天的有效日期范围';return false}if(filters.registeredFrom&&filters.registeredTo&&filters.registeredTo<filters.registeredFrom){error.value='注册结束日期不能早于开始日期';return false}return true}
async function query(){
  if(busy.value||!valid())return
  const version=++generation;++listVersion;busy.value=true;listBusy.value=false;error.value='';selected.value=null
  const snapshot={...filters}
  try{const [stats,list]=await Promise.all([props.api('/api/admin/orders/report?'+params(snapshot)),props.api('/api/admin/orders?'+params(snapshot,{status:status.value,page:1,size:orders.value.size}))]);if(version===generation){report.value=stats;orders.value=list;applied.value=snapshot;filterOpen.value=false}}
  catch(e){if(version===generation)error.value=e.message+(report.value?'；以下仍为上次成功查询的结果':'')}
  finally{if(version===generation)busy.value=false}
}
async function loadOrders(page=1,size=orders.value.size){
  if(busy.value)return
  const version=++listVersion;listBusy.value=true;error.value='';selected.value=null
  try{const list=await props.api('/api/admin/orders?'+params(applied.value,{status:status.value,page,size}));if(version===listVersion)orders.value=list}
  catch(e){if(version===listVersion)error.value=e.message+'；列表未更新'}finally{if(version===listVersion)listBusy.value=false}
}
function quick(days,ago=0){Object.assign(filters,adminRange(days,ago));query()}
function reconcile(){
  Object.assign(filters,{mode:'live',dateField:'paid',purchaseType:'ACTIVE',registrationTiming:''})
  advanced.value=true
  status.value='PAID'
  void query()
}
function reset(){Object.assign(filters,defaults());status.value='';query()}
function changeStatus(value){status.value=value;loadOrders()}
function exportPage(){const keys=[['id','订单编号'],['subject','用户ID'],['email','用户邮箱'],['registered_at','注册时间（UTC−7）'],['title','套餐'],['purchase_type','购买类型'],['price_minor','金额（最小货币单位）'],['currency','币种'],['status','状态'],['mode','模式'],['operator_name','投手'],['created_at','创建时间（UTC−7）'],['paid_at','支付时间（UTC−7）']];const cell=v=>'"'+String(v??'').replace(/^[=+@\-\t\r]/,"'$&").replaceAll('"','""')+'"';const csv='\uFEFF'+[keys.map(k=>k[1]),...orders.value.items.map(r=>keys.map(k=>k[0]==='purchase_type'?purchaseLabel(r):adminExportValue(k[0],r[k[0]])))].map(row=>row.map(cell).join(',')).join('\r\n');const url=URL.createObjectURL(new Blob([csv],{type:'text/csv;charset=utf-8'})),a=document.createElement('a');a.href=url;a.download=`支付订单-${applied.value.from}-${applied.value.to}-第${orders.value.page}页.csv`;a.click();setTimeout(()=>URL.revokeObjectURL(url),1000)}
onMounted(async()=>{try{options.value=await props.api('/api/admin/orders/options');if(drillOrder){filters.orderId=drillOrder;filters.dateField='paid';filters.mode='live';const currency=drillQuery.get('currency');if(/^[A-Z]{3}$/.test(currency||''))filters.currency=currency;for(const k of ['from','to'])if(/^\d{4}-\d{2}-\d{2}$/.test(drillQuery.get(k)||''))filters[k]=drillQuery.get(k)}await query()}catch(e){error.value=e.message}})
onUnmounted(()=>{++generation;++listVersion})
</script>

<template>
  <div class="order-management" :aria-busy="busy"><p v-if="drillOrder"><a class="admin-secondary" :href="adminBase + '/marketing'">← 返回消耗与 ROI（保留筛选与页码）</a></p>
    <p v-if="error && !filterOpen" class="orders-error" role="alert">{{ error }} <button :disabled="busy" @click="query">重新查询</button></p>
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
        <button type="button" class="admin-secondary" aria-haspopup="dialog" :disabled="busy||listBusy" @click="focusQuery"><SlidersHorizontal :size="15" />筛选</button>
        <button class="admin-secondary" :disabled="busy||listBusy"><RefreshCw :size="15"/>{{ busy?'查询中…':'查询数据' }}</button>
      </div>
    </form>
    <p class="orders-scope">{{ report?`${report.from} 至 ${report.to} · ${report.timezone===ADMIN_TIME_ZONE ? ADMIN_TIME_LABEL : report.timezone} · ${applied.currency}`:'正在加载统计…' }} · {{ applied.mode==='all'?'包含测试及正式订单':applied.mode==='mock'?'仅测试订单':'仅正式订单' }}<span v-if="report">更新于 {{ dates(report.generatedAt) }}</span></p>
    <div class="orders-dashboard">
      
        <section class="admin-card orders-summary" :class="{loading:busy}">
          <h2><Wallet :size="18"/>支付订单数据 <small>{{ applied.currency }}</small></h2>
          <div class="orders-metrics-group metric-tiles">
            <article :data-metric="metricTone('volume', summary.paidOrders)"><span>成功订单数</span><strong>{{ report?num(summary.paidOrders):'—' }}</strong><small>按支付时间</small></article>
            <article :data-metric="metricTone('income', summary.revenueMinor)"><span>充值总金额</span><strong>{{ report?money(summary.revenueMinor):'—' }}</strong><small>{{ num(summary.paidUsers) }} 位付费用户</small></article>
            <article :data-metric="metricTone('rate', summary.cardSubmittedOrders ? summary.cardSubmittedPaidOrders : null)"><span>支付成功率 <abbr title="按订单创建日期统计已提交银行卡的主动购买订单，成功和失败均计入分母，不含自动续订。同一订单多次重试只计一笔。">ⓘ</abbr></span><strong>{{ rate }}</strong><small>{{ num(summary.cardSubmittedPaidOrders) }} / {{ num(summary.cardSubmittedOrders) }} 笔 · 不含自动续订</small></article>
            <article data-metric="muted"><span>昨日充值总金额</span><strong>{{ report?money(report.comparison?.[1]?.revenueMinor):'—' }}</strong><small>昨日支付，同一业务筛选</small></article>
          </div>
          <div class="orders-metrics-group detailed">
            <article><span>首日成功总订单</span><strong>{{ report?num(summary.firstDayPaidOrders):'—' }}</strong><small>注册当天下单，区间内支付成功</small></article>
            <article><span>首日成功用户数</span><strong>{{ report?num(summary.firstDayPaidUsers):'—' }}</strong><small>注册当天下单，区间内支付成功，按用户去重</small></article>
            <article :data-metric="metricTone('income', summary.dailyRechargeRevenueMinor)"><span>当日充值总金额</span><strong>{{ report?money(summary.dailyRechargeRevenueMinor):'—' }}</strong><small>{{ num(summary.dailyRechargeOrders) }} 笔 · {{ num(summary.dailyRechargeUsers) }} 位付款用户 · 含主动复购，不含自动续订</small><small v-if="applied.mode!=='live'">{{ applied.mode==='mock' ? '当前仅统计测试订单' : '当前含测试订单' }}</small></article>
            <article><span>订阅续购订单</span><strong>{{ report?num(summary.renewalOrders):'—' }}</strong><small>已有订阅支付记录的再次购买</small></article>
            <article :data-metric="metricTone('income', summary.renewalRevenueMinor)"><span>订阅续购金额</span><strong>{{ report?money(summary.renewalRevenueMinor):'—' }}</strong></article>
            <article :data-metric="metricTone('income', summary.coinsRevenueMinor)"><span>普通金币充值</span><strong>{{ report?money(summary.coinsRevenueMinor):'—' }}</strong><small>不含自动续订</small></article>
          </div>
        </section>
        <section class="admin-card orders-lifetime"><div class="section-head"><h2><Users :size="18"/>全站累计概览</h2><span>当前币种及支付模式 · 不限日期与用户 / 投手筛选</span></div><div class="lifetime-strip"><article :data-metric="metricTone('volume', lifetime.users)"><span>注册用户数</span><strong>{{ report?num(lifetime.users):'—' }}</strong><small>含已进入结账的游客，按用户去重</small></article><article><span>累计成功订单</span><strong>{{ report?num(lifetime.paidOrders):'—' }}</strong><small>服务器已确认支付</small></article><article :data-metric="metricTone('income', lifetime.revenueMinor)"><span>累计充值金额</span><strong>{{ report?money(lifetime.revenueMinor):'—' }}</strong><small>{{ applied.currency }} · {{ applied.mode==='all'?'含测试订单':applied.mode==='mock'?'测试订单':'正式订单' }}</small></article></div></section>
      <aside class="admin-card orders-comparisons"><h2><ChartPie :size="18"/>今昨对比</h2><section v-for="c in comparisons" :key="c.key"><h3>{{ c.key==='newUsers'?'新增用户':'充值金额' }}</h3><div class="orders-donut" :class="{empty:!c.total}" :style="{'--share':c.share+'%'}" role="img" :aria-label="`今日 ${c.key==='newUsers'?num(c.today):money(c.today)}，昨日 ${c.key==='newUsers'?num(c.yesterday):money(c.yesterday)}`"><div><strong>{{ report?(c.total?Math.round(c.share)+'%':'—'):'—' }}</strong><span>{{ c.total?'今日占比':'暂无数据' }}</span></div></div><dl><div><dt><i></i>今日</dt><dd>{{ report?(c.key==='newUsers'?num(c.today):money(c.today)):'—' }}</dd></div><div><dt><i class="yesterday"></i>昨日</dt><dd>{{ report?(c.key==='newUsers'?num(c.yesterday):money(c.yesterday)):'—' }}</dd></div></dl><p v-if="c.key==='newUsers'">全站新增注册，含首次进入结账的游客</p></section></aside>
    </div>
    <section class="admin-card orders-trend"><div class="section-head"><div><h2><ChartColumn :size="18"/>支付趋势</h2><p class="admin-hint">按支付日期统计，空白日期补零。</p></div><div class="orders-quick"><button :class="{active:metric==='revenueMinor'}" @click="metric='revenueMinor'">充值金额</button><button :class="{active:metric==='paidOrders'}" @click="metric='paidOrders'">成功订单</button></div></div><div v-if="chart.points.length===1" class="orders-single">
        <span>{{ applied.from }}</span><strong :data-metric="metricTone(metric==='revenueMinor'?'income':'volume',chart.points[0].value)">{{ metric==='revenueMinor'?money(chart.points[0].value):num(chart.points[0].value)+' 笔' }}</strong><span>选择多天可查看变化趋势</span>
      </div><svg v-else-if="chart.points.length" viewBox="0 0 1000 225" role="img" :aria-label="`${applied.from}至${applied.to}的${metric==='revenueMinor'?'充值金额':'成功订单'}趋势`"><line x1="50" y1="180" x2="950" y2="180" stroke="var(--ui-line)" /><line x1="50" y1="40" x2="950" y2="40" stroke="var(--ui-line)" stroke-dasharray="5 5" /><text x="50" y="25">{{ metric==='revenueMinor'?money(chart.max):num(chart.max) }}</text><polyline :points="chart.points.map(p=>`${p.x},${p.y}`).join(' ')" fill="none" stroke="var(--ui-accent)" stroke-width="3" stroke-linecap="round" stroke-linejoin="round" /><circle v-for="p in chart.points" :key="p.day" :cx="p.x" :cy="p.y" r="3.5" fill="var(--ui-accent)"><title>{{ p.day }}：{{ metric==='revenueMinor'?money(p.value):num(p.value) }}</title></circle><text x="50" y="211">{{ applied.from }}</text><text x="950" y="211" text-anchor="end">{{ applied.to }}</text></svg></section>
    <StudioDialog v-if="filterOpen" class="orders-query" title="订单查询" size="wide"
      :subtitle="filters.from+' 至 '+filters.to+' · UTC−7'" :locked="busy" :error="error" @close="dismissQuery">
      <div class="section-head"><span class="studio-dialog-note">输入一个或多个查询条件</span><button class="admin-secondary" :disabled="busy||listBusy" @click="reset">重置筛选</button></div>
      <form @submit.prevent="query"><fieldset :disabled="busy||listBusy"><div class="orders-fields">
        <label>订单编号<input v-model.trim="filters.orderId" maxlength="64" placeholder="输入订单编号" /></label><label>用户 ID<input v-model.trim="filters.subject" maxlength="255" placeholder="输入用户ID" /></label><label>用户邮箱<input v-model.trim="filters.email" maxlength="320" placeholder="输入邮箱，支持部分匹配" /></label>
        <label>投手<SearchableSelect v-model="filters.operator" :options="operatorOptions" aria-label="筛选投手" /></label>
        </div>
        <button type="button" class="studio-expand" :aria-expanded="advanced" aria-controls="order-extra" @click="advanced=!advanced">{{ advanced?'收起筛选':'高级筛选' }}{{ extraCount?' · '+extraCount+' 项已选':'' }} <span aria-hidden="true">{{advanced?'⌃':'⌄'}}</span></button>
        <div id="order-extra" v-show="advanced" class="orders-fields">
        <AdminDateRange v-model:from="filters.registeredFrom" v-model:to="filters.registeredTo" label="注册日期" :disabled="busy||listBusy" optional />
        <label>归因来源<select v-model="filters.platform"><option value="">全部来源</option><option value="organic">自然流量 / 未归因</option><option v-for="(label,value) in platformNames" :key="value" :value="value">{{ label }}</option></select></label>
        <label>套餐<SearchableSelect v-model="filters.productId" :options="productOptions" aria-label="筛选套餐" /></label>
        <label>权益类型<select v-model="filters.kind"><option value="">全部类型</option><option value="COINS">金币充值</option><option value="TIME">时间订阅</option></select></label>
        <label>订单类型<select v-model="filters.purchaseType"><option value="">全部订单类型</option><option value="ACTIVE">主动付款（已到账）</option><option value="AUTOMATIC">自动续订</option><option value="SUBSCRIPTION">{{ types.SUBSCRIPTION }}</option><option value="RENEWAL">全部续购（含自动续订）</option></select></label>
        <label>币种<select v-model="filters.currency"><option v-for="code in [...new Set(['USD',filters.currency,...(options.currencies||[]).map(c=>c.currency||c)])]" :key="code" :value="code">{{ code }}</option></select></label>
        <label>支付模式<select v-model="filters.mode"><option value="all">全部（含测试）</option><option value="live">正式订单</option><option value="mock">测试订单</option></select></label>
        
        <label>列表日期依据<select v-model="filters.dateField"><option value="created">订单创建时间</option><option value="paid">支付时间（已支付）</option></select></label>
        <label>下单与注册日期<select v-model="filters.registrationTiming"><option value="">不限</option><option value="FIRST_DAY">注册当日下单</option><option value="AFTER_FIRST_DAY">非注册当日下单</option></select></label>
      </div><div class="orders-filter-actions"><span>核对投手面板时，请选择相同投手、日期和币种。</span><button type="button" class="admin-secondary" @click="reconcile">核对正式主动付款</button><button class="admin-primary">查询订单</button></div></fieldset></form>
    </StudioDialog>
    <section class="admin-card orders-list" :aria-busy="listBusy||busy">
      <div class="section-head"><nav class="orders-tabs" aria-label="订单状态"><button v-for="[value,label] in [['','全部订单'],['PAID','已支付订单'],['UNPAID','未支付订单'],['PENDING','待支付'],['EXPIRED','已过期'],['CANCELLED','已取消']]" :key="value" :class="{active:status===value}" :disabled="busy||listBusy" @click="changeStatus(value)">{{ label }}</button></nav><div class="order-table-tools">
        <button type="button" class="admin-secondary" aria-haspopup="dialog" :disabled="busy||listBusy" @click="focusQuery"><SlidersHorizontal :size="15"/>订单查询</button>
        <button class="admin-secondary" :disabled="busy||listBusy||!orders.items.length" @click="exportPage"><Download :size="15"/>导出当前页</button></div></div>
      <StudioTableFocus title="订单列表" :subtitle="applied.from+' 至 '+applied.to+' · UTC−7 · '+applied.currency" :page="orders.page" :error="error">
      <template #heading><p class="admin-hint"><strong v-if="applied.purchaseType==='ACTIVE'">当前列表仅含主动付款，请对照上方「当日充值总金额」。</strong>下单与注册日期、订单类型和支付状态用于筛选列表。游客按首次进入结账的时间注册。注册日按 UTC−7 比较，非注册当日下单只含注册日之后创建的订单。未支付包括待支付、已取消、已过期。列表按{{ applied.dateField==='created'?'创建':'支付' }}时间筛选。</p></template>
      <div class="table-wrap studio-order-scroll" tabindex="0" role="region" aria-label="订单列表"><table><thead><tr><th>订单 / 用户</th><th>套餐 / 类型</th><th class="studio-money">金额</th><th>状态</th><th>支付模式</th><th>投手 / 来源</th><th>创建 / 支付时间</th><th>操作</th></tr></thead><tbody>
        <tr v-for="o in orders.items" :key="o.id"><td class="orders-identity"><strong>{{ o.email||o.display_name||'历史账户' }}<AdminCopy :value="o.email" label="邮箱"/></strong><small>{{ o.id }}<AdminCopy :value="o.id" label="订单编号"/></small><small>用户 {{ o.subject }}</small></td><td>{{ o.title }}<small>{{ purchaseLabel(o) }}</small></td><td class="orders-amount" :data-metric="o.status==='PAID' ? metricTone('income',o.price_minor) : undefined">{{ money(o.price_minor,o.currency) }}</td><td><span class="orders-status" :class="o.status.toLowerCase()">{{ states[o.status]||o.status }}</span></td><td><span :class="{'orders-mock':['mock','stripe_test'].includes(o.mode)}">{{ ['mock','stripe_test'].includes(o.mode)?'测试支付':o.mode }}</span></td><td>{{ o.operator_name||'未设置投手' }}<small>{{ platformNames[o.platform]||'自然 / 未归因' }}</small></td><td>{{ dates(o.created_at) }}<small>{{ o.paid_at?dates(o.paid_at):o.status==='PAID'?'支付时间未记录':'未支付' }}</small></td><td><button class="admin-secondary" aria-haspopup="dialog" @click="selected=o">详情</button></td></tr>
        <tr v-if="!orders.items.length"><td colspan="8" class="orders-empty">{{ busy||listBusy?'正在查询订单…':'没有匹配的订单，请调整日期或筛选条件。' }}</td></tr>
      </tbody></table></div><AdminPagination :page="orders.page" :size="orders.size" :total="orders.total" :busy="busy||listBusy" @update:page="loadOrders($event)" @update:size="loadOrders(1,$event)" />
      </StudioTableFocus>
      <AdminOrderDetail v-if="selected" :order="selected" :diagnostics-api="api" @close="selected=null" />
    </section>
    <details class="orders-definitions"><summary>统计口径说明</summary><p>金额以订单快照和服务器已确认支付为准，按支付时间统计；创建订单及成功率按所选区间创建的同批订单计算，因此成功订单数可能与成功率分子不同。游客首次进入结账时计为注册，仅浏览不计入。账户合并后按最早的注册时间统计，同一账户只计一人。首日指用户注册当天下单，首日成功数和金额按区间内支付统计。订阅续购指同一账户已有更早的已支付时间订阅，不代表自动续费。所有金额按单一币种汇总，不做汇率换算。默认包含测试订单，测试部分不能作为实际到账收入；本次测试金额 {{ money(summary.mockRevenueMinor) }}，正式订单金额 {{ money(summary.liveRevenueMinor) }}。今日 / 昨日固定按统计时区，不随顶部区间移动；新增用户和全站累计按对应标注统计。投手按归因链接当前配置显示，历史删除链接保留归因，无法关联账户的历史订单仍保留。详情及 CSV 只包含当前页数据。</p></details>
    <AdminPaymentFailures :api="api" />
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
.orders-trend .section-head,.orders-list .section-head,.orders-query .section-head{margin-bottom:16px;flex-wrap:wrap}
.orders-single{font-size:13px;padding:12px 16px;background:var(--ui-wash);border-radius:10px;color:var(--ui-muted)}
.orders-single strong{color:var(--metric-ink,var(--ui-ink));font-size:20px}
.orders-fields{display:grid;grid-template-columns:repeat(4,minmax(0,1fr));gap:14px}
.orders-fields label{display:flex;flex-direction:column;gap:7px;color:var(--ui-muted);min-width:0}
.orders-fields input,.orders-fields select{width:100%;font:inherit;min-width:0;margin:0;color:var(--ui-ink);min-height:40px;background:var(--ui-paper);border:1px solid var(--ui-line);border-radius:9px;padding:9px 11px}
.orders-query .section-head{display:flex;align-items:center;justify-content:space-between;gap:8px}
.orders-query fieldset{padding:0;margin:0;border:none;min-width:0}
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

 .orders-fields{grid-template-columns:minmax(0,1fr)}
 .orders-filter-actions span{width:100%}
 .orders-filter-actions button{flex:1}
}
@container orders (max-width:525px){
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
@media(min-width:881px){
 .orders-query .orders-fields{grid-template-columns:repeat(3,minmax(0,1fr))}
 .orders-query .orders-fields:first-child{grid-template-columns:repeat(4,minmax(0,1fr))}
}
@media(min-width:601px) and (max-width:880px){.orders-query .orders-fields{grid-template-columns:repeat(2,minmax(0,1fr))}}
@media(max-width:600px){.orders-query .orders-fields{grid-template-columns:minmax(0,1fr)}}
</style>
