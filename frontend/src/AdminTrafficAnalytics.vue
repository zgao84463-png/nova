<script setup>
import StudioMetricLegend from './StudioMetricLegend.vue'
import { linkIdentity } from './traffic-link.js'
import { downloadCsv } from './admin-csv.js'
import { useReportPage } from './report-page.js'
import { createSystemRead } from './system-query.js'
import { metricTone, deliveryTone, metricCategory, fieldTone } from './admin-metrics.js'
import StudioTableFocus from './StudioTableFocus.vue'
import StudioDialog from './StudioDialog.vue'
import { useDramaTitle } from './catalog-titles.js'
const displayDramaTitle = useDramaTitle()

import { ChartColumn, RefreshCw, X } from '@lucide/vue'
import AdminTrafficSummary from './AdminTrafficSummary.vue'
import AdminRenewalBreakdown from './AdminRenewalBreakdown.vue'
import AdminOrderDialog from './AdminOrderDialog.vue'
import AdminDateRange from './AdminDateRange.vue'
import { adminDate, adminDay, adminExportValue, adminRange } from './admin-time.js'
import { computed, inject, nextTick, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import SearchableSelect from './SearchableSelect.vue'
import AdminPagination from './AdminPagination.vue'
import AdminReportTable from './AdminReportTable.vue'
import { useOperatorPermission } from './operator-permissions.js'
import { usePaymentAccess } from './staff-access.js'
const can=useOperatorPermission()
const { isAdmin } = usePaymentAccess()
const props=defineProps({api:Function,dramas:Array,products:Array,fixedFilters:{type:Object,default:()=>({})},operatorName:String,staff:Boolean,restricted:Boolean,detailScope:Object,initialOptions:Object})
const may = key => props.staff ? can('traffic.'+key) : !props.restricted || can('my-traffic.'+key)
const initialPaymentsOnly = computed(() => !isAdmin.value || props.restricted || props.fixedFilters.initialPaymentsOnly === 'true')
const shortcuts=[['今天',1,0],['昨天',1,1],['近 7 天',7,0],['近 30 天',30,0]]
function isCurrentRange(days,ago){
  const range=adminRange(days,ago)
  return applied.value.from===range.from && applied.value.to===range.to
}
function resetFilters(){
  Object.assign(filters,defaults())
  return query()
}
const activeFilters=computed(()=>{
  const a=applied.value
  const find=(items,id)=>items?.find(o=>String(o.id)===String(id))
  const platform={facebook:'Facebook / Meta',tiktok:'TikTok',google:'Google',manual:'人工归属'}
  return [
    ['platform','平台',platform[a.platform]],['operator','投手'],['account','广告账户'],
    ['linkId','投流链接',linkIdentity(find(options.value.links,a.linkId))],
    ['productId','产品',find(props.products,a.productId)?.name],
    ['dramaId','推广短剧',a.dramaId && displayDramaTitle(find(props.dramas,a.dramaId)||{id:a.dramaId,title:a.dramaId})],
    ['campaign_id','Campaign'],['adset_id','Ad set'],['ad_id','Ad'],['q','关键词']
  ].filter(([key])=>a[key]).map(([key,label,name])=>({key,label,value:name||a[key]}))
})
function removeFilter(key){
  Object.assign(filters,applied.value,{[key]:''})
  return query()
}
const defaults=()=>({from:adminDay(),to:adminDay(),platform:'',linkId:'',productId:'',dramaId:'',operator:'',account:'',campaign_id:'',adset_id:'',ad_id:'',q:'',currency:'USD'})
const filters=reactive(defaults()),applied=ref({...filters})
const optionRead = createSystemRead(props.api, () => '/api/admin/traffic/analytics/options',
  props.initialOptions || { links: [], operators: [], accounts: [], currencies: [] })
const options = computed(() => optionRead.data)
const report=ref(null)
const groupPage = useReportPage(props.api, '/api/admin/traffic/analytics/groups')
const detailPage = useReportPage(props.api, '/api/admin/traffic/analytics/details')
const {result:groups, busy:groupBusy, error:groupError, blocked:groupBlocked} = groupPage
const {result:details, busy:detailBusy, error:detailError, blocked:detailBlocked} = detailPage
const review = inject('trafficReview', null)
const personal = props.restricted && !props.detailScope && !props.fixedFilters.operatorId
const dimension=ref('link'),sort=ref('visits'),detailType=ref('events'),event=ref(''),status=ref(''),detailId=ref(''),metric=ref('visits')
const busy=ref(false),refreshing=ref(false),error=ref(''),selected=ref(null)
const queriedAt=ref(null),historyStack=ref([]),groupColumns=ref([]),scope=inject('adminPreferenceScope',ref('admin'))
const orderDetailsDialog=ref(null),orderError=ref(''),paidDetail=ref(false)
const drilldown=ref(null)
const orderId=ref(''), orderStatus=ref(''), orderBusy=ref(false)
const orderRows=ref({items:[],total:0,page:1,size:20})
let orderVersion=0

const groupDimension=computed(()=>groupPage.query?.dimension ?? dimension.value)
const showDramaRoi=computed(()=>['link','drama'].includes(groupDimension.value) && (!props.restricted || can('marketing.view')))
const dramaScope=computed(()=>props.restricted?'本人':props.fixedFilters.operatorId?'该投手':'全站')
const newDramaLabel=row=>['当日新剧','昨日新剧','前日新剧'][row.newDramaDays] || ''
const roiNumber=new Intl.NumberFormat('en-US',{minimumFractionDigits:2,maximumFractionDigits:2,useGrouping:false})
const roiValue=v=>v==null?'—':roiNumber.format(v)
function dramaRoiHint(row) {
  const state={TODAY:'今日消耗待录入',MISSING:'未录入剧集消耗',ZERO:'剧集消耗为零',PARTIAL:'仅计已核对部分'}[row.dramaRoiState]
  const basis=row.dramaSpendMinor==null?'':`主动回收 ${money(row.dramaRevenueMinor)} ÷ 剧集消耗 ${money(row.dramaSpendMinor)}`
  return [dramaScope.value+'同剧全部链接',basis,state].filter(Boolean).join(' · ')
}
const columns=computed(()=>[
  {key:'label',label:'名称 / ID',pinned:true,group:'维度'},
  ...(showDramaRoi.value?[{key:'dramaRoi',label:'剧集 ROI',group:'维度',numeric:true,metric:'rate',after:'label',export:!props.restricted||can('marketing.export')}]:[]),
  ...[['visits','访问（次）'],['visitors','去重访客（人）'],['views','播放（次）'],['registrations','正式注册（人）'],['paywalls','套餐弹窗（次）']].map(([key,label])=>({key,label,group:'访问与行为',numeric:true,metric:metricCategory(key),format:num})),
  ...[['orders','提交订单（笔）'],['paidOrders','成交（笔）'],['paidUsers','付费用户（人）']].map(([key,label])=>({key,label,group:'订单转化',numeric:true,metric:metricCategory(key),format:num})),
  {key:'revenueMinor',metric:'income',label:'业务成交',numeric:true,group:'金额（USD）',format:v=>money(v)},
  {key:'sent',label:'平台接收（条）',group:'像素投递',numeric:true,format:num},
  {key:'failed',label:'失败（条）',group:'像素投递',numeric:true,format:num},
  {key:'actions',label:'操作',group:'下钻',export:false,sortable:false}
])
function saveDrill(){historyStack.value.push({applied:{...applied.value},dimension:dimension.value,sort:sort.value,groups:{page:groups.value.page,size:groups.value.size},details:{page:details.value.page,size:details.value.size}})}
async function backDrill(){const previous=historyStack.value.pop();if(!previous)return;applied.value=previous.applied;Object.assign(filters,previous.applied);dimension.value=previous.dimension;sort.value=previous.sort;await loadResults(false, previous)}
let generation=0
const dimensions=[['link','投流链接'],['operator','投手'],['account','广告账户'],['platform','平台'],['campaign','Campaign'],['adset','Ad set'],['ad','Ad'],['drama','短剧']]
const events={PageView:'页面浏览',ViewContent:'播放',PaywallView:'套餐弹窗（站内）',CompleteRegistration:'正式注册成功',InitiateCheckout:'点击购买进入支付',Purchase:'支付成功',Subscribe:'订阅成功（历史）'}
// The detail endpoint accepts a smaller set of filters than the events it returns.
const eventLabels={...events,LoginPopupView:'登录/注册弹窗（站内）'}
const deliveryStates={PENDING:'待处理',SENDING:'发送中',READY:'已暂停',RETRY:'重试中',FAILED:'失败',SKIPPED:'已停止',SENT:'平台已接收'}
const states={...deliveryStates,PAID:'已付款',CANCELLED:'已取消',EXPIRED:'已过期',SUCCESS:'成功'}
const summary=computed(()=>report.value?.summary||{})
const money=(value,currency=applied.value.currency)=>new Intl.NumberFormat('en-US',{style:'currency',currency}).format(Number(value||0)/100)
const num=v=>Number(v||0).toLocaleString('zh-CN')
const ratio=(a,b)=>b?(Number(a||0)/Number(b)*100).toFixed(2)+'%':'—'
const renewals=computed(()=>summary.value.renewalOrders)
const periodLabel=computed(()=>applied.value.from===applied.value.to?'当日':'本期')
const breakdown=computed(()=>summary.value.renewalBreakdown)
const meter=(paid,total)=>Number(total)>0 ? Math.max(0,Math.min(100,100*Number(paid||0)/total))+'%' : '0%'
const showForecast=ref(false)
const payback=computed(()=>summary.value.paybackForecast)
const paybackLabels={
  INITIAL_PAYBACK:'首充收入已覆盖消耗',
  NO_SPEND:'暂无已录入的消耗',
  NO_SUBSCRIPTION_ORDERS:'暂无可用于测算的订阅首单',
  INSUFFICIENT_HISTORY:'历史首单样本不足'
}
const paybackLabel=computed(()=>{
  const forecast=payback.value
  if(forecast.status==='ESTIMATED')return forecast.days===0?'预计首日回本':`预计 ${forecast.days} 天回本`
  if(forecast.status==='EXTRAPOLATED')return `预计 ${num(forecast.days)} 天回本（外推）`
  if(forecast.status==='NO_RECENT_RENEWAL')return '近期样本无续费回款，暂无预计回本天数'
  return paybackLabels[forecast.status]
})
const date=adminDate
const selectOptions=(items,key='id',label='name')=>[{value:'',label:'全部'},...(items||[]).map(v=>({value:String(v[key]),label:v[label],keywords:v.traffic_id||''}))]
const kpis=computed(()=>[['访问次数','visits'],['去重访客','visitors'],['播放次数','views'],['正式注册人数','registrations'],['套餐弹窗','paywalls'],['提交订单','orders'],['成交订单','paidOrders'],['付费用户','paidUsers']])
const funnel=computed(()=>[['到访访客',summary.value.visitors],['播放访客',summary.value.viewers],['弹窗访客',summary.value.paywallUsers],['下单账号',summary.value.checkoutUsers],['成交账号',summary.value.paidUsers]])
const deliveries=computed(()=>{const rows=report.value?.delivery||[];const total=rows.reduce((s,r)=>s+Number(r.total),0),sent=Number(rows.find(r=>r.status==='SENT')?.total||0);return {rows,total,sent}})
const trend=computed(()=>{const rows=report.value?.trend||[],byDay=new Map(rows.map(r=>[String(r.day).slice(0,10),r]));const result=[];for(let t=Date.parse(applied.value.from+'T00:00:00Z'),end=Date.parse(applied.value.to+'T00:00:00Z');t<=end;t+=86400000){const d=new Date(t).toISOString().slice(0,10);result.push({day:d,value:Number(byDay.get(d)?.[metric.value]||0)})}return result})
const trendValue = value => metric.value === 'revenueMinor' ? money(value) : num(value)
const chart = computed(() => {
  const values=trend.value
  const max=Math.max(0,...values.map(r=>r.value))
  const points=values.map(({day,value},i)=>({
    day,value,x:100*i/Math.max(1,values.length-1),y:100-96*value/(max||1)
  }))
  return {max,points,line:points.map(({x,y})=>x+','+y).join(' ')}
})
function params(extra={}){return new URLSearchParams({...applied.value,...extra,...props.fixedFilters})}
function loadGroups(page=1,size=groups.value.size,clear=false) {
  if (!may('groups')) return
  return groupPage.load(params({dimension:dimension.value,sort:sort.value,page,size}),clear).then(()=>{
    if(personal && review?.last?.scope===scope.value && !groupBlocked.value){
      review.last.dimension=groupPage.query.dimension
      review.last.sort=groupPage.query.sort
    }
  })
}
function loadDetails(page=1,size=details.value.size,clear=false) {
  if (!may('details')) return
  selected.value = null
  return detailPage.load(params({type:detailType.value,event:event.value,status:status.value,id:detailId.value,page,size}),clear)
}
const followToday=ref(false), businessDay=ref(adminDay())
let clockTimer, reportController
function updateDay() {
  businessDay.value=adminDay()
  if(!followToday.value || busy.value || businessDay.value===applied.value.to)return false
  if(filters.from!==applied.value.from || filters.to!==applied.value.to || applied.value.from!==applied.value.to){
    followToday.value=false
    return false
  }
  filters.from=filters.to=businessDay.value
  applied.value={...applied.value,from:businessDay.value,to:businessDay.value}
  void loadResults()
  return true
}
function follow(value) {
  followToday.value=value
  if(value)updateDay()
}
async function loadResults(refresh=false, restore=null){
  const g=++generation
  reportController?.abort()
  reportController=new AbortController()
  busy.value=true;refreshing.value=refresh;error.value=''
  if(!refresh) report.value=null
  if (personal && review) {
    const {from,to,dramaId}=applied.value
    review.last={scope:scope.value,filters:{...applied.value},dimension:dimension.value,sort:sort.value}
    review.watch={from,to,dramaId}
  }
  const cursor = refresh ? {groups:groups.value,details:details.value} : restore
  // Each paged reader owns cancellation, its error and its export readiness.
  void loadGroups(cursor?.groups?.page,cursor?.groups?.size,!refresh)
  void loadDetails(cursor?.details?.page,cursor?.details?.size,!refresh)
  try {
    const result=await props.api('/api/admin/traffic/analytics/report?'+params(),{signal:reportController.signal})
    if(g===generation){ report.value=result;queriedAt.value=new Date().toISOString() }
  } catch(e) {
    if(g===generation){report.value=null;error.value=e.message}
  } finally {if(g===generation){busy.value=false;refreshing.value=false}}
}
function query(){
  businessDay.value=adminDay()
  if(filters.from!==businessDay.value || filters.to!==businessDay.value)followToday.value=false
  applied.value={...filters};return loadResults()
}
function refresh(){if(busy.value||updateDay())return;return loadResults(true)}
function quick(days,ago=0){Object.assign(filters,adminRange(days,ago));query()}
function drill(row){
  if (groupBlocked.value || !may('groups') || !groups.value.items.includes(row)) return
  const keys={link:'linkId',operator:'operator',account:'account',platform:'platform',drama:'dramaId',campaign:'campaign_id',adset:'adset_id',ad:'ad_id'}
  const scope={...applied.value,[keys[groupPage.query.dimension]]:row.dimensionId}
  if(!may('details'))return applyDrill(scope)
  drilldown.value={label:groupLabel(row),scope}
}
function applyDrill(scope){
  saveDrill()
  drilldown.value=null
  Object.assign(filters,scope)
  return query()
}
function typeChanged(e){
  const next=e.target.value
  if(next==='orders'){
    e.target.value=detailType.value
    return openOrderDetails()
  }
  detailType.value=next
  status.value='';event.value='';detailId.value=''
  return loadDetails()
}
// Orders are a separate cursor: opening a KPI must not erase the activity page under it.
async function openOrderDetails(paid=false){
  if(!may('details'))return
  paidDetail.value=paid
  orderStatus.value='';orderId.value=''
  orderRows.value={items:[],total:0,page:1,size:orderRows.value.size}
  await nextTick()
  if(!orderDetailsDialog.value)return
  if(!orderDetailsDialog.value.open)orderDetailsDialog.value.showModal()
  await loadOrders()
}
async function loadOrders(page=1,size=orderRows.value.size){
  if(!may('details'))return
  const request=++orderVersion
  orderBusy.value=true;orderError.value=''
  try{
    const result=await props.api('/api/admin/traffic/analytics/details?'+params({
      type:'orders',...(paidDetail.value?{dateField:'paid'}:{}),event:'',status:orderStatus.value,id:orderId.value,page,size
    }))
    if(request===orderVersion)orderRows.value=result
  }catch(e){
    if(request!==orderVersion)return
    orderError.value=e.message
    orderRows.value={items:[],total:0,page:1,size}
  }finally{if(request===orderVersion)orderBusy.value=false}
}
function closeOrderDetails(){
  orderVersion++
  orderBusy.value=false
  orderDetailsDialog.value?.close()
  paidDetail.value=false
}
const groupLabel = row => groupPage.query?.dimension === 'drama' ? displayDramaTitle({ id: row.dimensionId, title: props.dramas?.find(d=>String(d.id)===String(row.dimensionId))?.title || row.label }) : row.label
function exportPage(rows,name){
  if (!may('export') || !rows.length || (rows === groups.value.items && groupBlocked.value) ||
      (rows === details.value.items && detailBlocked.value)) return
  const grouped=rows===groups.value.items
  const keys=grouped?['dimensionId',...groupColumns.value]:Object.keys(rows[0])
  if(grouped && groupDimension.value==='link' && keys.includes('label'))
    keys.splice(keys.indexOf('label')+1,0,'linkCreatedDay','newDrama')
  const values=rows.map(r=>keys.map(k=>{
    if(grouped && k==='label')return groupLabel(r)
    if(grouped && k==='newDrama')return newDramaLabel(r)||(r.linkCreatedDay?'老剧':'')
    if(grouped && k==='dramaRoi')return roiValue(r.dramaRoi)
    return adminExportValue(k,r[k])
  }))
  downloadCsv([keys,...values], '投流-'+name+'-'+applied.value.from+'-'+applied.value.to+'.csv')
}
onMounted(async()=>{
  if(props.detailScope){
    applied.value={...props.detailScope}
    await loadDetails()
    return
  }
  clockTimer=setInterval(updateDay,15000)
  document.addEventListener('visibilitychange',updateDay)
  if (personal && review?.last?.scope === scope.value) {
    Object.assign(filters,review.last.filters)
    dimension.value=review.last.dimension
    sort.value=review.last.sort
  }
  applied.value={...filters}
  await loadOptions()
})
async function loadOptions() {
  if (!props.initialOptions && !await optionRead.run()) return
  // Late options (including retries) must not submit drafts or supersede a manual report.
  if (generation === 0) await loadResults()
}
onBeforeUnmount(()=>{
  generation++;orderVersion++;reportController?.abort();optionRead.clear()
  clearInterval(clockTimer)
  document.removeEventListener('visibilitychange',updateDay)
})
</script>
<template>
  <div class="traffic-analytics">
    <template v-if="!detailScope">
    <form class="analytics-filter" aria-label="投流数据筛选" @submit.prevent="query">
      <div class="toolbar">
        <AdminDateRange v-model:from="filters.from" v-model:to="filters.to" label="日期范围" :disabled="busy" :max-days="366" @change="query" />
        <div class="period-switch" role="group" aria-label="快捷日期">
          <button v-for="[label,days,ago] in shortcuts" :key="label" type="button"
            :aria-pressed="isCurrentRange(days,ago)" :disabled="busy" @click="quick(days,ago)">{{ label }}</button>
        </div>
        <span class="zone">业务日 {{businessDay}} · UTC−7</span>
        <label class="follow-today" title="仅单日今天可开启，选择历史日期后自动关闭">
          <input type="checkbox" :checked="followToday" :disabled="busy || (!followToday && (applied.from!==businessDay || applied.to!==businessDay))" @change="follow($event.target.checked)">跟随今天
        </label>
        <div class="tool-actions">
          <button type="button" class="control" :disabled="busy" :aria-busy="refreshing" :title="queriedAt ? '上次查询 '+date(queriedAt)+' UTC−7' : '刷新数据'" @click="refresh">
            <RefreshCw :size="15" :class="{spinning:refreshing}" />{{ refreshing?'刷新中…':'刷新数据' }}
          </button>
        </div>
      </div>
      <div class="analytics-criteria">
        <div class="analytics-fields">
        <label>平台<select v-model="filters.platform"><option value="">全部平台</option><option value="facebook">Facebook / Meta</option><option value="tiktok">TikTok</option><option value="google">Google</option><option value="manual">人工归属</option></select></label>
        <label v-if="!restricted&&!fixedFilters.operatorId">投手<SearchableSelect v-model="filters.operator" :options="selectOptions(options.operators,'name')" search-placeholder="搜索投手…" /></label><label v-else>当前投手<strong>{{ operatorName||options.operators[0]?.name||'我的账号' }}</strong></label>
        <label>投流链接<SearchableSelect v-model="filters.linkId" :options="selectOptions(options.links.map(l=>({...l,name:linkIdentity(l)+(l.deleted?'（已删除）':'')})))" search-placeholder="搜索链接或投流 ID…" /></label>
        <label>广告账户<SearchableSelect v-model="filters.account" :options="selectOptions(options.accounts,'name')" search-placeholder="搜索账户…" /></label>
        <label v-if="!restricted && !staff">产品<SearchableSelect v-model="filters.productId" :options="selectOptions(products)" search-placeholder="搜索产品…" /></label>
        <label>推广短剧<SearchableSelect drama v-model="filters.dramaId" :options="selectOptions((dramas||[]).map(d=>({...d,name:d.title})))" search-placeholder="搜索短剧…" /></label>

        <label>关键词<input v-model.trim="filters.q" maxlength="100" placeholder="链接、投流 ID、账户、投手" /></label>
        </div>
        <div class="analytics-actions">
          <button type="submit" class="admin-primary" :disabled="busy">{{ busy?'查询中…':'应用筛选' }}</button>
          <button type="button" class="admin-secondary" :disabled="busy" @click="resetFilters">重置</button>
          <span>可查询历史链接，日期范围最多 366 天</span>
        </div>
      </div>
      <div v-if="activeFilters.length" class="active-filters">
        <button v-for="item in activeFilters" :key="item.key" type="button" :disabled="busy" :title="'移除'+item.label+'筛选'" @click="removeFilter(item.key)">
          <span>{{ item.label }} · {{ item.value }}</span><X :size="13"/>
        </button>
      </div>
    </form>
    <p v-if="optionRead.error" class="traffic-error" role="alert">
      筛选选项加载失败，{{ optionRead.error }}
      <button v-if="optionRead.failed" type="button" class="admin-secondary" @click="loadOptions">重试选项</button>
    </p>
    <p v-if="error" class="traffic-error" role="alert">{{ error }}</p>
    <StudioMetricLegend :items="['volume', 'people', 'orders', 'income', 'rate']" />
    <AdminTrafficSummary :summary="report?.summary" :currency="applied.currency" :period-label="periodLabel"
      :initial-payments-only="initialPaymentsOnly" :can-inspect="may('details')" @inspect="openOrderDetails" />
    <section class="charges" :class="{scoped:initialPaymentsOnly}">
      <header v-if="!initialPaymentsOnly" class="rate-heading">
        <h2><ChartColumn :size="18" />全站扣款分析</h2>
        <span>{{ applied.currency }} · 仅按日期和币种统计，不受投流筛选影响</span>
      </header>
      <div class="analytics-rates">
        <article>
          <span>首单充值成功率</span>
          <strong :data-metric="metricTone('rate',summary.firstChargeAttempts ? summary.firstChargePaid : null)">{{ report ? ratio(summary.firstChargePaid,summary.firstChargeAttempts) : '—' }}</strong>
          <div class="meter" aria-hidden="true"><i :style="{width:meter(summary.firstChargePaid,summary.firstChargeAttempts)}" /></div>
          <small v-if="summary.firstChargeAttempts">支付成功 {{ num(summary.firstChargePaid) }} / 主动订单 {{ num(summary.firstChargeAttempts) }} 笔（含会话过期）</small>
          <small v-else>{{ report ? '暂无主动支付订单' : '—' }}</small>
        </article>
        <template v-if="!initialPaymentsOnly">
          <article>
            <span>{{ periodLabel }}发起的续订成功率</span>
            <strong :data-metric="metricTone('rate',renewals?.attempts ? renewals.paid : null)">{{ ratio(renewals?.paid,renewals?.attempts) }}</strong>
            <div class="meter" aria-hidden="true"><i :style="{width:meter(renewals?.paid,renewals?.attempts)}" /></div>
            <small v-if="renewals?.attempts">到账 {{ num(renewals.paid) }} / 发起 {{ num(renewals.attempts) }} 笔</small>
            <small v-else>{{ report ? '暂无发起记录' : '—' }}</small>
          </article>
          <article>
            <span>全站续订到账</span>
            <strong :data-metric="metricTone('orders',breakdown ? renewals.paid + breakdown.priorPaid : null)">{{ breakdown ? num(renewals.paid + breakdown.priorPaid) : '—' }} <small>笔</small></strong>
            <small v-if="breakdown">{{ periodLabel }}发起 {{ num(renewals.paid) }} · 往期发起 {{ num(breakdown.priorPaid) }}</small>
          </article>
          <article>
            <span>续订成功原单数</span>
            <strong :data-metric="metricTone('orders',summary.renewalSuccess?.[0]?.paid)">{{ summary.renewalSuccess?.length ? num(summary.renewalSuccess[0].paid) : '—' }} <small>单</small></strong>
            <small>仅含{{ periodLabel }}发起，按原单去重</small>
          </article>
        </template>
      </div>
      <span v-if="initialPaymentsOnly" class="operator-scope">{{ staff ? '按全站日期和币种统计主动订单，不受投流筛选影响' : '仅统计当前投手及筛选条件下的首单' }} · UTC−7</span>
      <AdminRenewalBreakdown v-else-if="renewals" :summary="summary" />
    </section>
    <section v-if="!initialPaymentsOnly && payback" class="admin-card traffic-payback">
        <div class="section-head"><h2>投放回本测算</h2><strong data-category="forecast" :data-metric="payback.status==='INITIAL_PAYBACK' ? 'income' : payback.days != null ? 'rate' : 'muted'">{{ paybackLabel }}</strong></div>
        <dl>
          <div><dt>已录入账户消耗</dt><dd :data-metric="metricTone('spend',payback.spendMinor)">{{ money(payback.spendMinor) }}</dd></div>
          <div><dt>未含续费 ROI</dt><dd :data-metric="metricTone('rate',payback.spendMinor)">{{ ratio(payback.initialRevenueMinor,payback.spendMinor) }}</dd></div>
          <div v-if="payback.projectedRoi!=null"><dt>第 {{ payback.horizonDays }} 天预计累计 ROI</dt><dd :data-metric="metricTone('rate',payback.projectedRoi)">{{ ratio(payback.projectedRoi,1) }}</dd></div>
          <div v-if="payback.sampleOrders"><dt>历史订阅首单样本</dt><dd>{{ num(payback.sampleOrders) }} 笔</dd></div>
        </dl>
        <details class="payback-note"><summary>测算说明</summary>
        <p class="admin-hint">按全站已录入广告账户消耗的 {{ num(payback.spendDays) }} 天计算，收入来自这些日期内有投流归因的订单。用历史订阅首单之后的续费成功笔数和到账金额估算回款，累计 ROI 达到 100% 时为预计回本。仅测算投放消耗。</p>
        <p v-if="payback.status==='EXTRAPOLATED'" class="admin-hint">第 {{ payback.horizonDays }} 天之后，假设历史样本末段 {{ payback.extrapolationWindowDays }} 天的日均续费回款维持在 {{ money(payback.extrapolatedDailyRevenueMinor) }}。</p>
        </details>
        <button v-if="payback.curve?.length" type="button" class="admin-secondary forecast-open"
          aria-haspopup="dialog" @click="showForecast=true">回款测算明细</button>
        <StudioDialog v-if="showForecast && payback.curve?.length" title="回款测算明细" size="wide" stable
          :subtitle="paybackLabel+' · '+applied.from+' 至 '+applied.to+' · UTC−7'" @close="showForecast=false">
          <div class="traffic-payback-scroll studio-table-viewport" tabindex="0"><table>
            <thead><tr><th scope="col">首单后</th><th scope="col">每百笔首单累计成功续费</th><th scope="col">预计累计 ROI</th></tr></thead>
            <tbody><tr v-for="point in payback.curve" :key="point.days"><td>{{ point.days===0?'当日':num(point.days)+' 天' }}{{ point.extrapolated?'（外推）':'' }}</td><td>{{ (point.paidOrdersPerInitialOrder*100).toFixed(1) }} 笔</td><td>{{ ratio(point.roi,1) }}</td></tr></tbody>
          </table></div>
        </StudioDialog>
      </section>
    <div v-if="report" class="analytics-results">
      <div class="analytics-scope">
        <h2>投流转化与回传</h2>
        <span>{{ applied.from }}<template v-if="applied.from!==applied.to"> 至 {{ applied.to }}</template> · UTC−7 · {{ applied.currency }}</span>
        <span>更新于 {{ date(queriedAt).slice(-8) }}</span>
      </div>
      <div class="analytics-panels"><section class="admin-card"><h2>转化漏斗</h2><div v-for="([label,value],i) in funnel" :key="label" class="analytics-funnel"><div><span>{{ label }}</span><b :data-metric="metricTone('people',value)">{{ num(value) }}</b><small>{{ i ? '较上一步 '+ratio(value,funnel[i-1][1]) : '全局去重' }}</small></div><i><em :style="{width:meter(value,summary.visitors)}" /></i></div><p class="admin-hint">窗口内运营指标，非同批访客漏斗。账号与浏览器访客身份不同，跨日成交可使比例超过 100%。</p></section>
        <section class="admin-card"><h2>回传健康度</h2><strong class="analytics-rate" :data-metric="metricTone('rate',deliveries.total ? deliveries.sent : null)">{{ ratio(deliveries.sent,deliveries.total) }}</strong><p class="admin-hint">平台接收率 · {{ num(deliveries.sent) }} / {{ num(deliveries.total) }} 条像素投递</p><div class="analytics-statuses"><span v-for="r in deliveries.rows" :key="r.status" class="metric-tag" data-category="delivery" :data-metric="deliveryTone(r.status,r.total)">{{ states[r.status]||r.status }} <b>{{ num(r.total) }}</b></span></div><p class="admin-hint">按业务事件发生日筛选，每像素一条投递。SENT 代表平台接收，不等同广告归因成功。未配置像素的事件不计投递总量。</p><p>金币充值 {{ num(summary.coinOrders) }} 笔 · 时间订阅 {{ num(summary.timeOrders) }} 笔</p></section></div>
      <section class="admin-card analytics-trend">
        <div class="section-head">
          <h2>按日趋势</h2>
          <div class="analytics-actions">
            <select v-model="metric" aria-label="趋势指标">
              <option value="visits">访问次数</option><option value="visitors">去重访客</option>
              <option value="views">播放次数</option><option value="registrations">正式注册人数</option>
              <option value="orders">下单</option><option value="paidOrders">成交订单</option>
              <option value="revenueMinor">成交金额（{{ applied.currency }}）</option>
            </select>
            <button v-if="may('export')" @click="exportPage(report.trend,'完整日趋势')">导出日趋势</button>
          </div>
        </div>
        <div v-if="chart.points.length===1" class="trend-single">
          <span>{{ applied.from }}</span><strong :data-metric="fieldTone(metric,chart.points[0].value)">{{ trendValue(chart.points[0].value) }}</strong><span>选择多天可查看变化趋势</span>
        </div>
        <template v-else-if="chart.points.length">
          <div class="trend-axis">最高 {{ trendValue(chart.max) }}</div>
          <div class="trend-plot" :data-metric="metricCategory(metric)">
            <svg viewBox="0 0 100 100" preserveAspectRatio="none" role="img" :aria-label="'按日趋势，最高值 '+trendValue(chart.max)">
              <polygon :points="'0,100 '+chart.line+' 100,100'" fill="var(--current)" fill-opacity=".08" />
              <polyline :points="chart.line" fill="none" stroke="var(--current)" stroke-width="2.5" stroke-linejoin="round" vector-effect="non-scaling-stroke"/>
            </svg>
            <div v-for="p in chart.points" :key="p.day" class="trend-point"
              :class="{dense:chart.points.length>35}" :style="{left:p.x+'%',top:p.y+'%'}"
              :title="p.day+' · '+trendValue(p.value)"></div>
          </div>
          <div class="trend-axis"><span>{{ applied.from }}</span><span>{{ applied.to }}</span></div>
          <p class="admin-hint">缺失日期补零。提交订单按创建日统计，含会话过期订单。成交与收入按到账日统计。</p>
        </template>
      </section>
    </div>
    <section v-if="may('groups')" class="admin-card">
      <StudioTableFocus title="分维度表现" :subtitle="applied.from+' 至 '+applied.to+' · UTC−7'" :page="groups.page" :error="error">
      <template #heading><div class="section-head"><div><h2>分维度表现</h2><p class="admin-hint">{{may('details')?'可在明细中按该维度筛选整张报表。':'使用「按此筛选」查看分组汇总。如需逐笔核对，请联系管理员申请明细权限。'}}各行去重人数不可相加为整体人数。</p></div><button v-if="may('export')" class="admin-secondary" :disabled="busy||groupBlocked||!groups.items.length" @click="exportPage(groups.items,'分组当前页')">导出当前页</button></div><div class="analytics-actions"><button v-if="historyStack.length" @click="backDrill">返回上级报表</button><label>维度 <select v-model="dimension" :disabled="busy" @change="loadGroups()"><option v-for="[value,label] in dimensions" :key="value" :value="value">{{ label }}</option></select></label><label>排序 <select v-model="sort" :disabled="busy" @change="loadGroups()"><option v-for="[label,key] in [...kpis,['成交金额','revenueMinor']]" :key="key" :value="key">{{ label }} ↓</option></select></label><span v-if="groupBusy">正在加载…</span></div></template>
      <p v-if="groupError" class="traffic-error" role="alert">
        分组读取失败，{{ groupError }}
        <template v-if="groupPage.query">以下为上次结果（{{ dimensions.find(d=>d[0]===groupPage.query.dimension)?.[1] }}，第 {{ groups.page }} 页），暂不可下钻或导出。</template>
        <button v-if="groupPage.canRetry" class="admin-secondary" type="button" @click="groupPage.retry">重试分组</button>
      </p>
      <p v-if="showDramaRoi || groupDimension==='link'" class="admin-hint drama-roi-note">
        <template v-if="showDramaRoi">剧集 ROI 按{{ dramaScope }}同剧全部链接汇总，用已核对的主动回收除以剧集消耗。<template v-if="applied.to>=businessDay">今日消耗待录入，暂不计入。</template></template>
        <template v-if="groupDimension==='link'">报表结束日及前两天创建的投流链接标为新剧（UTC−7）。</template>
      </p>
      <AdminReportTable :columns="columns" :rows="groups.items" :empty="groupError ? '分组暂不可用' : undefined" :preference-key="'nova-traffic-columns-'+scope" :row-key="r=>r.dimensionId" :busy="groupBusy" @columns="groupColumns=$event">
        <template #cell-failed="{row}"><span class="metric-tag" :data-metric="metricTone('danger',row.failed)">{{ num(row.failed) }}</span></template>
        <template #cell-label="{row:r}">
          <div :class="{'drama-label':groupDimension==='link'||groupDimension==='drama'}">
            <strong>{{ groupLabel(r) }}</strong><span v-if="newDramaLabel(r)" class="new-drama">{{ newDramaLabel(r) }}</span>
          </div>
          <small class="group-id">{{ r.dimensionId }}<template v-if="r.linkCreatedDay"> · {{ r.linkCreatedDay }} 创建</template></small>
        </template>
        <template #cell-dramaRoi="{row}">
          <span class="drama-roi" :title="dramaRoiHint(row)" :aria-label="roiValue(row.dramaRoi)+'，'+dramaRoiHint(row)">{{ roiValue(row.dramaRoi) }}</span>
          <small v-if="row.dramaRoiState==='PARTIAL'" class="group-id">部分已核对</small>
        </template>
        <template #cell-actions="{row}"><button class="admin-secondary" :disabled="busy||groupBlocked" :aria-haspopup="may('details')?'dialog':undefined" @click="drill(row)">{{ may('details')?'查看明细':'按此筛选' }}</button></template>
      </AdminReportTable>
      <AdminPagination :page="groups.page" :size="groups.size" :total="groups.total" :busy="busy||groupBlocked" @update:page="loadGroups($event)" @update:size="loadGroups(1,$event)" />
      </StudioTableFocus>
    </section>
      <StudioDialog v-if="drilldown && may('details')" :title="(drilldown.label || '该分组')+' · 投流明细'"
        size="full" stable :subtitle="applied.from+' 至 '+applied.to+' · UTC−7'" @close="drilldown=null">
        <AdminTrafficAnalytics :api="api" :dramas="dramas" :products="products" :restricted="restricted" :staff="staff"
          :fixed-filters="fixedFilters" :detail-scope="drilldown.scope" />
        <template #footer>
          <button type="button" class="admin-secondary" @click="drilldown=null">返回分组</button>
          <button type="button" class="admin-primary" @click="applyDrill(drilldown.scope)">应用到整张报表</button>
        </template>
      </StudioDialog>
    </template>
    <p v-if="detailScope && error" role="alert" class="traffic-error">{{ error }}</p>
    <section v-if="may('details')" class="admin-card">
      <StudioTableFocus title="行为与订单明细" :subtitle="applied.from+' 至 '+applied.to+' · UTC−7'" :page="details.page" :error="error">
      <template #heading><div class="section-head"><div><h2>行为与订单明细</h2><p class="admin-hint">沿用上方已应用筛选。行为和投递按事件时间。国家为归因访问时的 IP 所属地；未识别显示“未知”。<a href="https://db-ip.com/" target="_blank" rel="noopener noreferrer">IP Geolocation by DB-IP</a></p></div><button v-if="may('export')" class="admin-secondary" :disabled="busy||detailBlocked||!details.items.length" @click="exportPage(details.items,'明细当前页')">导出当前页</button></div>
      <form class="analytics-actions" @submit.prevent="loadDetails()"><select :value="detailType" aria-label="明细类型" :disabled="busy||detailBusy" @change="typeChanged"><option value="events">业务行为（事件去重）</option><option value="visits">访问触点</option><option value="orders">归因订单</option><option value="deliveries">像素回传</option></select><select v-if="['events','deliveries'].includes(detailType)" v-model="event"><option value="">全部事件</option><option v-for="(label,value) in events" :key="value" :value="value">{{ label }}</option></select><select v-if="detailType==='deliveries'" v-model="status"><option value="">全部结果</option><option v-for="(s,key) in deliveryStates" :key="key" :value="key">{{ s }}</option></select><input v-model.trim="detailId" maxlength="100" :placeholder="detailType==='visits'?'搜索访客编号':'搜索事件编号'" /><button class="admin-secondary" :disabled="busy||detailBusy">查询明细</button></form></template>
      <p v-if="detailError" class="traffic-error" role="alert">
        明细读取失败，{{ detailError }} <span v-if="detailPage.query">以下为上次结果，暂不可操作。</span>
        <button v-if="detailPage.canRetry" class="admin-secondary" type="button" @click="detailPage.retry">重试明细</button>
      </p>
      <div class="table-wrap"><table><thead><tr><th>事件 / 内容</th><th>链接 / 投手</th><th>身份 / 编号</th><th>国家</th><th>广告路径</th><th>状态 / 金额</th><th>发生时间</th><th></th></tr></thead><tbody><tr v-for="r in details.items" :key="r.deliveryId||r.id"><td>{{ eventLabels[r.event_name]||r.event_name||r.title||'访问触点' }}<small>{{ r.content_id||r.pixel_name||r.kind }}</small></td><td>{{ r.link_name }}<small>{{ r.operator_name||'未设置投手' }} · {{ r.account||'未设置账户' }}</small><small v-if="r.deleted">历史已删除链接</small></td><td class="analytics-code">{{ r.subject||r.visitor_id||'匿名行为' }}<small>{{ r.id }}</small></td><td>{{ r.country || '未知' }}</td><td>{{ r.campaignName }}<small>{{ r.campaignId }} / {{ r.adsetId }} / {{ r.adId }}</small></td><td><span v-if="r.status" class="metric-tag" data-category="delivery" :data-metric="deliveryTone(r.status,1)">{{ states[r.status]||r.status }}</span><template v-else>已记录</template><small v-if="r.currency"><b :data-metric="metricTone('income',r.price_minor??r.value_minor)">{{ money(r.price_minor??r.value_minor,r.currency) }}</b></small></td><td>{{ date(r.created_at) }}</td><td><button class="admin-secondary" :disabled="detailBlocked" aria-haspopup="dialog" @click="selected=r">详情</button></td></tr><tr v-if="!details.items.length"><td colspan="8" class="analytics-empty">{{ detailBusy?'查询中…':detailError?'明细暂不可用':'暂无符合条件的数据' }}</td></tr></tbody></table></div>
      <AdminPagination :page="details.page" :size="details.size" :total="details.total" :busy="busy||detailBlocked" @update:page="loadDetails($event)" @update:size="loadDetails(1,$event)" />
      </StudioTableFocus>
      <StudioDialog v-if="selected" size="wide" title="归因明细" :subtitle="selected.id || selected.deliveryId" @close="selected=null">
        <dl class="studio-pairs">
          <template v-for="(value,key) in selected" :key="key"><dt>{{ key }}</dt><dd>{{ value ?? '—' }}</dd></template>
        </dl>
      </StudioDialog>
    </section>
    <AdminOrderDialog v-if="may('details')" ref="orderDetailsDialog" v-model:status="orderStatus" v-model:order-id="orderId"
      :details="orderRows" :paid="paidDetail" :busy="orderBusy" :error="orderError" :allow-export="may('export')" :diagnostics-api="isAdmin && !restricted ? api : undefined"
      @load="loadOrders" @close="closeOrderDetails" @export="may('export') && exportPage(orderRows.items,paidDetail?'成交订单明细':'提交订单明细')" />
    <details v-if="!detailScope" class="report-note"><summary>归因、成交与导出说明</summary><p class="admin-hint">币种仅筛选订单，访问行为保留。正式注册按建号时的有效点击归属。提交订单按下单日，成交、付费用户和金额按到账日统计（UTC−7）。投手与账户按链接当前配置汇总；广告 ID / 名称来自进入网站时保存的参数。此报表的访问与成交漏斗仅包含投流归因数据，不包含自然流量。剧集 ROI 仅计同币种、同投手、同剧、同日已录入消耗的真实主动回款<template v-if="!initialPaymentsOnly">，不含自动续订</template>。今日待录、未录或合计零消耗显示「—」。同剧多条链接共用一个比值，不可相加。CSV 明细和分组仅导出当前页；分组按当前可见列导出。回传接收是技术投递状态，不代表真实收入。</p></details>
  </div>
</template>
<style scoped>
.drama-label{max-width:min(50vw,280px);white-space:normal;overflow-wrap:anywhere}
.new-drama{display:inline-block;margin-left:6px;padding:1px 6px;border:1px solid var(--green-6,#a9dfbe);border-radius:5px;background:var(--green-3,#e6f7ec);color:var(--green-11,#16653d);font-size:12px;font-weight:600;line-height:1.5;white-space:nowrap;vertical-align:middle}
.group-id{display:block;margin-top:4px;font-size:12px;color:var(--slate-11);font-variant-numeric:tabular-nums}
.drama-roi{font-weight:600;font-variant-numeric:tabular-nums}
.drama-roi-note{font-size:13px;line-height:1.6;margin:4px 0;color:var(--slate-11)}
.traffic-analytics{
  --ink:var(--ui-ink);--muted:var(--ui-muted);--line:var(--ui-line);
  --paper:var(--ui-paper);--wash:var(--ui-wash);--track:var(--ui-track);
  --accent:var(--ui-accent);--current:var(--night-accent,#5065dd);--prior:var(--night-success,#07977f);
  display:grid;grid-template-columns:minmax(0,1fr);gap:16px;min-width:0;color:var(--ink);font-variant-numeric:tabular-nums;
  container:traffic / inline-size
}
.traffic-analytics .admin-card{padding:22px;min-width:0;border-color:var(--line)}
.traffic-analytics h2{font-size:17px;margin:0;line-height:1.4;letter-spacing:0}
.traffic-analytics .admin-hint,.analytics-scope,.report-note{color:var(--muted);font-size:13px;line-height:1.7}
.traffic-analytics .admin-hint{margin:6px 0 0}
.analytics-scope{display:flex;align-items:baseline;gap:5px 14px;flex-wrap:wrap;margin:5px 0 13px}
.analytics-scope h2{color:var(--ink)}
.analytics-scope span:last-child{margin-left:auto}
.traffic-analytics summary{cursor:pointer}
.toolbar,.tool-actions,.control,.period-switch,.active-filters,.active-filters button,.analytics-actions,.rate-heading,.rate-heading h2{display:flex;align-items:center}
.toolbar{gap:12px;flex-wrap:wrap}
.analytics-filter :deep(.admin-date-label){display:none}
.analytics-filter :deep(.admin-date-range .admin-date-trigger){border-color:var(--line);border-radius:10px;min-height:38px;padding:8px 12px;color:var(--ink)}
.period-switch{gap:2px;border-radius:10px;padding:3px;background:var(--track)}
.period-switch button,.tool-actions button,.active-filters button{border:0;background:transparent;color:var(--muted);font-size:14px;font-weight:500}
.period-switch button{padding:0 13px;height:32px;white-space:nowrap;border-radius:8px}
.period-switch button:hover{color:var(--accent)}
.period-switch button[aria-pressed=true]{background:var(--paper);box-shadow:0 1px 4px #1b31521a;color:var(--accent);font-weight:600}
.tool-actions{margin-left:auto;gap:8px}
.tool-actions .control{gap:7px;border:1px solid var(--line);border-radius:10px;background:var(--paper);min-height:38px;padding:8px 12px;color:var(--ink)}
.tool-actions .control:hover:not(:disabled){border-color:var(--indigo-7);color:var(--accent);background:var(--indigo-2)}
.zone,.operator-scope{font-size:13px;color:var(--muted)}
.active-filters{gap:7px;flex-wrap:wrap;margin-top:10px}
.active-filters button{max-width:100%;background:var(--indigo-3);color:var(--accent);border-radius:7px;font-size:13px;gap:6px;padding:6px 9px}
.active-filters span{text-overflow:ellipsis;overflow:hidden;white-space:nowrap}
.active-filters svg{flex-shrink:0}
.analytics-criteria,.charges{background:var(--paper);border:1px solid var(--line);border-radius:16px;box-shadow:0 2px 5px #15234c04}
.analytics-criteria{padding:18px 20px;margin-top:12px}
.analytics-fields{display:grid;grid-template-columns:repeat(4,minmax(0,1fr));gap:15px;margin-bottom:16px}
.analytics-fields :deep(.searchable-select){margin-top:0}
.analytics-fields label{display:flex;flex-direction:column;gap:7px;font-size:14px;color:var(--muted);min-width:0}
.analytics-fields input,.analytics-fields select,.analytics-actions input,.analytics-actions select{border:1px solid var(--slate-7);border-radius:9px;background:var(--paper);padding:9px 10px;color:var(--ink);font:inherit;min-width:0;width:100%;margin:0}
.analytics-actions{gap:10px;flex-wrap:wrap;font-size:14px}
.analytics-actions>span{color:var(--muted);font-size:13px}
.analytics-actions input{width:210px;max-width:100%}
.analytics-actions select{width:auto;max-width:min(230px,100%)}
.analytics-actions button{padding:9px 13px;border:1px solid var(--slate-7);border-radius:9px;background:var(--paper);color:var(--accent);cursor:pointer;font:inherit}
.analytics-actions .admin-primary{background:var(--indigo-9);color:#fff;border-color:transparent}
.spinning{animation:report-spin 1.5s linear infinite}
@keyframes report-spin{to{transform:rotate(360deg)}}
@media (prefers-reduced-motion:reduce){.spinning{animation:none}}
.charges{padding:20px clamp(18px,2cqi,28px) 18px}
.rate-heading{gap:8px 16px;flex-wrap:wrap;margin-bottom:20px}
.rate-heading h2{gap:8px;font-size:17px}
.rate-heading svg{color:var(--accent)}
.rate-heading span,.analytics-rates small{font-size:13px;color:var(--muted);font-weight:400;letter-spacing:0}
.analytics-rates{display:grid;grid-template-columns:repeat(4,minmax(0,1fr))}
.analytics-rates article{display:flex;flex-direction:column;align-items:flex-start;gap:8px;padding-inline:clamp(16px,2.4cqi,40px);overflow-wrap:anywhere}
.analytics-rates article+article{border-left:1px solid var(--line)}
.analytics-rates article:first-child{padding-left:0}
.analytics-rates article:last-child{padding-right:0}
.analytics-rates article>span{font-size:14px;font-weight:500;color:var(--muted)}
.analytics-rates strong{font-size:clamp(25px,2.15cqi,32px);line-height:1.18;letter-spacing:-.025em;font-weight:660}
.analytics-rates article>small{margin-top:auto;line-height:1.5}
.meter{width:100%;height:6px;background:var(--track);border-radius:4px;overflow:hidden}
.meter i{display:block;height:100%;border-radius:inherit;background:var(--current)}
.analytics-rates article>strong[data-metric]{color:var(--metric-ink)}
.analytics-rates .meter i{background:var(--night-accent,var(--violet-9))}
.charges.scoped{display:flex;align-items:center;flex-wrap:wrap;gap:10px 28px}
.scoped .analytics-rates{grid-template-columns:1fr;flex:1 1 48%}
.scoped .analytics-rates article{display:flex;flex-direction:row;align-items:center;flex-wrap:wrap;gap:10px 16px}
.scoped .analytics-rates article>small{margin:0}
.scoped .meter{width:100%;order:1}
.traffic-payback .section-head{margin-bottom:14px;flex-wrap:wrap}
.traffic-payback .section-head>strong{color:var(--metric-ink);font-size:17px}
.traffic-payback dl{display:flex;flex-wrap:wrap;gap:16px 42px;margin:16px 0}
.traffic-payback dt{color:var(--muted);font-size:14px}
.traffic-payback dd{margin:5px 0 0;font-size:21px;font-weight:650}
.traffic-payback summary{width:fit-content;color:var(--accent);font-size:14px;margin-top:8px}
.traffic-payback-scroll{overflow:auto}
.traffic-payback .forecast-open{margin-top:12px}
.traffic-payback table{width:100%;border-collapse:collapse;text-align:right}
.traffic-payback th,.traffic-payback td{padding:8px 12px;border-bottom:1px solid var(--line)}
.traffic-payback th:first-child,.traffic-payback td:first-child{text-align:left}
.traffic-payback th{position:sticky;top:0;background:var(--wash)}
.analytics-panels{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:16px;margin-bottom:16px}
.analytics-funnel{margin:16px 0}
.analytics-funnel div{display:flex;gap:12px;align-items:center;font-size:14px;color:var(--muted)}
.analytics-funnel b{margin-left:auto;color:var(--metric-ink,var(--ink))}
.analytics-funnel small{font-size:13px}
.analytics-funnel i{height:7px;background:var(--track);border-radius:5px;display:block;margin-top:9px;overflow:hidden}
.analytics-funnel em{display:block;height:100%;background:var(--current);border-radius:5px}
.analytics-rate{display:block;font-size:35px;color:var(--metric-ink);margin:16px 0 4px}
.analytics-statuses{display:flex;gap:8px;flex-wrap:wrap;margin:16px 0}
.analytics-statuses span{padding:8px 10px;background:var(--wash);border-radius:8px;font-size:14px;color:var(--muted)}
.trend-single,.trend-axis{display:flex;flex-wrap:wrap;align-items:center;gap:5px 15px;font-size:13px;color:var(--muted)}
.trend-single{background:var(--wash);padding:12px 15px;border-radius:10px}
.trend-single strong{font-size:20px;color:var(--metric-ink,var(--ink))}
.trend-axis{justify-content:space-between;margin:8px 0}
.trend-plot{--current:var(--metric-ink);position:relative;margin:0 6px;height:clamp(140px,18cqi,220px);background:repeating-linear-gradient(to top,var(--line) 0px 1px,transparent 1px 25%)}
.trend-plot svg{width:100%;height:100%;display:block}
.trend-point{position:absolute;transform:translate(-50%,-50%);width:9px;height:9px;border-radius:50%;background:var(--current);border:2px solid var(--paper)}
.trend-point.dense:not(:hover){opacity:0}
.trend-point:hover{box-shadow:0 0 0 4px var(--indigo-4)}
.analytics-results{min-width:0}
.traffic-analytics table td{font-size:14px}
.traffic-analytics table small{display:block;color:var(--muted);font-size:13px;margin-top:6px;max-width:240px;overflow-wrap:anywhere}
.analytics-code{max-width:220px;overflow-wrap:anywhere}
.analytics-empty{padding:32px!important;text-align:center;color:var(--muted)}
.traffic-error{background:var(--night-danger-soft,#fff0f1);color:var(--night-danger,#b15f72);padding:12px;border-radius:8px}
@container traffic (min-width:1450px){
 .rate-heading h2{font-size:19px}
 .analytics-rates article>span{font-size:16px}
 .analytics-rates article>small,.rate-heading span{font-size:14px}
}
@container traffic (max-width:960px){
 .analytics-fields{grid-template-columns:repeat(3,minmax(0,1fr))}
 .analytics-rates article{padding-inline:14px}
 .analytics-rates small{font-size:12px}
 .toolbar{gap:8px}
 .period-switch button{padding-inline:10px}
}
@container traffic (max-width:843px){
 .analytics-rates{grid-template-columns:repeat(2,minmax(0,1fr));gap:20px 0}
 .analytics-rates article:nth-child(odd){padding-left:0;border-left:0}
 .analytics-rates article:nth-child(even){padding-right:0}
 .zone{display:none}
 .analytics-panels{grid-template-columns:1fr}
 .analytics-fields{grid-template-columns:repeat(2,minmax(0,1fr))}
 .tool-actions .control{padding:8px 10px}
 .analytics-filter :deep(.admin-date-range){min-width:0}
}
@container traffic (max-width:730px){
 .zone{display:block;margin-right:auto}
 .period-switch{order:3;width:100%;justify-content:stretch}
 .period-switch button{flex:1}
 .toolbar{gap:9px}
 .traffic-analytics .admin-card{padding:16px}
 .section-head{flex-wrap:wrap}
}
@container traffic (max-width:480px){
 .toolbar{display:grid;grid-template-columns:minmax(0,1fr) auto}
 .zone{display:block;margin-right:0;text-align:right;font-size:12px}
 .toolbar :deep(.admin-date-range),.toolbar .period-switch,.tool-actions{grid-column:1/-1}
 .toolbar .zone{text-align:left}
 .tool-actions{order:4;margin:0;justify-content:space-between}
 .tool-actions .control{flex:1;justify-content:center;min-height:34px;padding:6px 8px;font-size:13px}
 .toolbar .period-switch button{padding:0 6px;font-size:13px}
 .analytics-filter :deep(.admin-date-range .admin-date-trigger){font-size:13px;padding:8px;gap:6px}
 .charges,.analytics-criteria{padding:15px}
 .rate-heading{gap:4px;margin-bottom:15px}
 .rate-heading span{font-size:12px}
 .analytics-rates article{gap:6px;padding-inline:10px}
 .analytics-rates article>span{font-size:13px}
 .analytics-rates strong{font-size:22px}
 .analytics-rates article>small{margin:0}
 .analytics-rates article:nth-child(n+3)>small{margin-top:auto}
 .analytics-fields{grid-template-columns:1fr}
 .analytics-actions{gap:8px}
}
.analytics-filter .toolbar .follow-today{display:inline-flex;flex-direction:row;align-items:center;gap:5px;white-space:nowrap;font-size:13px}
.analytics-filter .toolbar .follow-today input{min-width:16px;width:16px;height:16px;min-height:16px;accent-color:var(--indigo-9)}
</style>
