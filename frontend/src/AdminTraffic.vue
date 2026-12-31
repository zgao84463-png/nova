<script setup>
import StudioTableFocus from './StudioTableFocus.vue'
import StudioDialog from './StudioDialog.vue'
import DeliveryHealth from './DeliveryHealth.vue'
import { useAdminConfirm } from './admin-confirm.js'
const askAdmin = useAdminConfirm()
import { useDramaTitle } from './catalog-titles.js'
const displayDramaTitle = useDramaTitle()

import AdminDateRange from './AdminDateRange.vue'
import { adminDate, adminDay } from './admin-time.js'
import SearchableSelect from './SearchableSelect.vue'
import AdminTrafficAnalytics from './AdminTrafficAnalytics.vue'
import AdminPagination from './AdminPagination.vue'
import { usePagination } from './use-pagination.js'
import { computed, inject, nextTick, onMounted, ref, watch } from 'vue'
import { useTrafficDraft } from './traffic-draft.js'
import { downloadCsv } from './admin-csv.js'
import { deliveryStatus, needsNewLink, linkIdentity, parameterHint, similarLink, linkExport } from './traffic-link.js'
import { assignmentMessage } from './operator-assignment.js'
import { Info } from '@lucide/vue'
import AdminIcon from './AdminIcon.vue'
import { useOperatorPermission } from './operator-permissions.js'
const can=useOperatorPermission()
const site = inject('adminSite', ref(''))
const incoming = ref(useTrafficDraft()?.take())
const receipt = ref(null), created = ref(null), reloadFailure = ref(''), originalLink = ref(null), copying = ref(false)
const createInstead = computed(() => kind.value === 'link' && needsNewLink(originalLink.value, form.value || {}))
let requestKey
const props=defineProps({api:Function,dramas:Array,operator:Boolean,qualityLink:Object})
const monitor=ref(!props.operator && props.qualityLink?.site===site.value ? props.qualityLink : null)
const trafficBase=props.operator?'/api/admin/operator/traffic/':'/api/admin/traffic/'
const ownDramas=ref([]),dramas=computed(()=>props.operator?ownDramas.value:props.dramas||[])
const trafficTabs=computed(()=>props.operator?[{id:'links',name:'投流链接'},{id:'pixels',name:'产品与像素'}]:[{id:'overview',name:'详细数据分析'},{id:'links',name:'投流链接'},{id:'pixels',name:'产品与像素'},{id:'logs',name:'归因与回传日志'}])
const manageable=item=>!props.operator||!!item.canManage
const editableProducts=computed(()=>products.value.filter(manageable))
const tab=ref(props.operator||incoming.value||monitor.value?'links':'overview'),links=ref([]),products=ref([]),operators=ref([]),pixels=ref([]),logs=ref([]),total=ref(0),page=ref(1)
const linkPage=ref(1),linkSize=ref(20),linkTotal=ref(0),logSize=ref(20)
const configQuery=ref(''),configEnabled=ref(''),pixelPlatform=ref(''),pixelProduct=ref(''),pixelSecret=ref('')
const filteredProducts=computed(()=>products.value.filter(p=>(!configQuery.value||[p.id,p.name].join(' ').toLowerCase().includes(configQuery.value.trim().toLowerCase()))&&(!configEnabled.value||Boolean(p.enabled)===(configEnabled.value==='yes'))))
const filteredPixels=computed(()=>pixels.value.filter(p=>(!configQuery.value||[p.name,p.pixel_code,products.value.find(x=>x.id===p.product_id)?.name].join(' ').toLowerCase().includes(configQuery.value.trim().toLowerCase()))&&(!configEnabled.value||Boolean(p.enabled)===(configEnabled.value==='yes'))&&(!pixelPlatform.value||p.platform===pixelPlatform.value)&&(!pixelProduct.value||String(p.product_id)===String(pixelProduct.value))&&(!pixelSecret.value||Boolean(p.hasSecret)===(pixelSecret.value==='yes'))))
const productPager=usePagination(filteredProducts),pixelPager=usePagination(filteredPixels)
const testingPixel=ref(null),pixelTest=ref(null)
watch([configQuery,configEnabled,pixelPlatform,pixelProduct,pixelSecret],()=>{productPager.page.value=1;pixelPager.page.value=1})
function resetConfigs(){configQuery.value='';configEnabled.value='';pixelPlatform.value='';pixelProduct.value='';pixelSecret.value=''}
const linkOperator=ref(''),linkAccount=ref(''),linkProduct=ref(''),linkDrama=ref(''),linkEnabled=ref(''),linkPixel=ref('')
const linkFilters=()=>({
  ...(monitor.value?{linkId:monitor.value.linkId,windowEnd:monitor.value.windowEnd,minutes:monitor.value.minutes}:{}),
  from:from.value,to:to.value,platform:platform.value,q:query.value,operator:linkOperator.value,account:linkAccount.value,productId:linkProduct.value,dramaId:linkDrama.value,enabled:linkEnabled.value,pixelId:linkPixel.value})
const appliedLinks=ref(null)
const changedFilters=computed(()=>!!appliedLinks.value && JSON.stringify(appliedLinks.value)!==JSON.stringify(linkFilters()))
const appliedText=computed(()=>Object.entries(appliedLinks.value||{}).filter(([key,v])=>v!=='' && !['windowEnd','minutes'].includes(key)).map(([key,v])=>{
  const labels={linkId:'指定链接',from:'从',to:'至',q:'关键词',platform:'平台',operator:'投手',account:'账户',productId:'产品',dramaId:'剧号',enabled:'状态',pixelId:'像素'}
  return labels[key]+' '+(key==='platform'?pname(v):key==='enabled'?(v==='yes'?'已启用':'已暂停'):v)
}).join(' · '))
const recent=ref([])
const accessPlatform=ref('facebook'),validationHint=ref('')
const assignmentRequest=computed(()=> '请为我在 '+site.value+' 分配一条关联共享产品和 '+pname(form.value?.platform||accessPlatform.value)+' 匹配像素的投流链接。只需建链所需的权限，无需开放产品或像素管理。')
async function copyRequest(){
  try{await navigator.clipboard.writeText(assignmentRequest.value);message.value='已复制配置申请说明'}
  catch{error.value='无法复制，请手动复制申请说明'}
}
let initialForm=''
async function closeForm(){
  if (busy.value) return
  if (kind.value==='link' && form.value && JSON.stringify(form.value)!==initialForm &&
    !await askAdmin('已填写的链接信息尚未保存。确定放弃这份草稿吗？','放弃草稿',true))return
  form.value=null;error.value='';validationHint.value=''
}
function showInvalid(event) {
  const first=event.target.form?.querySelector(':invalid')
  if (first && first!==event.target)return
  const name=event.target.closest('label')?.firstChild?.textContent?.trim() || '必填项'
  validationHint.value='请检查'+name
}
async function usePrevious(){
  const previous=created.value
  if(!previous || !can('traffic.links.manage') || busy.value || reloadFailure.value)return
  await run(async()=>{
    const options=await props.api(trafficBase+'options')
    if (!props.operator) refreshedDramas.value=await props.api('/api/admin/dramas?compact=true')
    const values=similarLink(previous,{...options,dramas:props.operator?options.dramas:refreshedDramas.value,operators:props.operator?null:options.operators})
    if(!values || !can('traffic.links.manage'))throw new Error('上条链接的配置或权限已变化，请刷新后重新选择')
    applyOptions(options)
    edit('link')
    form.value=values
    initialForm=JSON.stringify(values)
  })
}
function exportBatch() {
  if(can('traffic.links.manage') && recent.value.length) downloadCsv(linkExport(recent.value),'投流链接-'+site.value+'-'+adminDay()+'.csv')
}
function applyOptions(o){
  products.value=o.products;operators.value=o.operators||[];pixels.value=o.pixels
  if(props.operator)ownDramas.value=o.dramas||[]
  deliveryEnabled.value=!!o.deliveryEnabled;mockConversionsEnabled.value=!!o.mockConversionsEnabled
}
async function refreshOptions(){
  await run(async()=>{ applyOptions(await props.api(trafficBase+'options')) })
  if(form.value?.pixelId && !availablePixels.value.some(p=>p.id===Number(form.value.pixelId)))form.value.pixelId=''
}

function resetLinks(search=''){monitor.value=null;from.value=adminDay(Date.now()-29*86400000);to.value=adminDay();platform.value='';query.value=search;linkOperator.value='';linkAccount.value='';linkProduct.value='';linkDrama.value='';linkEnabled.value='';linkPixel.value='';refresh()}
const rulesOpen=ref(false)
const deliveryEnabled=ref(false),mockConversionsEnabled=ref(false)
const busy=ref(false),error=ref(''),message=ref(''),form=ref(null),kind=ref('link'),logStatus=ref(''),logTraffic=ref('')
const logIndex=ref(-1),payloadPreview=ref('')
const chosenLog=computed(()=>logs.value[logIndex.value])
const linkedLog=ref(null), previewError=ref(''), previewLoading=ref(false)
let previewVersion=0
function selectLog(index){
  previewVersion++
  logIndex.value=index
  payloadPreview.value=''
  previewError.value=''
  previewLoading.value=false
}
const today=new Date(),from=ref(adminDay(today.getTime()-29*86400000)),to=ref(adminDay(today)),platform=ref(''),query=ref('')
const platforms=[{id:'facebook',name:'Facebook / Meta'},{id:'tiktok',name:'TikTok'},{id:'google',name:'Google · GA4'}]
const states={PENDING:'待处理',SENDING:'发送中',READY:'回传已暂停',RETRY:'等待重试',FAILED:'失败',SKIPPED:'已停止',SENT:'已接收',TEST:'模拟支付',INTERNAL:'仅站内记录'}
const eventNames={PageView:'页面浏览',ViewContent:'剧集播放',PaywallView:'套餐弹窗展示（站内）',CompleteRegistration:'正式注册成功',InitiateCheckout:'点击购买进入支付',Purchase:'支付成功',Subscribe:'时间订阅成功（历史）'}
const canRetry=l=>['FAILED','RETRY','READY'].includes(l.status) && (
  ['CompleteRegistration','InitiateCheckout','Purchase'].includes(l.event_name) ||
  (['tiktok','google'].includes(l.platform) && ['PageView','ViewContent'].includes(l.event_name))
)
const request=(method,body)=>({method,headers:{'Content-Type':'application/json'},body:JSON.stringify(body)})
const availablePixels=computed(()=>pixels.value.filter(p=>p.product_id===Number(form.value?.productId)&&p.platform===form.value?.platform))
const delivery = l => deliveryStatus(l, products.value, pixels.value, deliveryEnabled.value)
const formStatus = computed(() => delivery({ enabled:form.value?.enabled, platform:form.value?.platform, product_id:Number(form.value?.productId), pixel_id:Number(form.value?.pixelId) }))
const dramaOptions = computed(() => (refreshedDramas.value || dramas.value).map(d => ({
  value: d.id, label: [...new Set([displayDramaTitle(d), d.en || d.title].filter(Boolean))].join(' · ') + ' · #' + d.id + (d.published===false?' · 本站已下架':''),
  keywords: [d.title, d.en, d.id].join(' ')
})))
const refreshedDramas=ref(null)
const selectedDrama = computed(()=> (refreshedDramas.value || dramas.value).find(d=>Number(d.id)===Number(form.value?.dramaId)))
const episodeInput=ref(null)
const episodeError=computed(()=>{
  if(kind.value!=='link'||!form.value) return ''
  const drama=selectedDrama.value
  if(!drama) return '请选择当前站点可用的短剧'
  if(drama.published===false)return '本站已下架，无法建链。重新上架后请刷新剧集，已填内容将保留。'
  const numbers=drama.episodeNumbers ?? drama.episodes?.map(ep=>ep.number)
  if(numbers && !numbers.includes(Number(form.value.episode)))return '第 '+form.value.episode+' 集不可用，请按实际分集重新选择'
  return ''
})
async function refreshEpisodes() {
  await run(async()=>{
    const updated = props.operator ? (await props.api(trafficBase+'options')).dramas : await props.api('/api/admin/dramas?compact=true')
    if(!Array.isArray(updated))throw new Error('无法刷新剧集，请稍后重试')
    if(props.operator) ownDramas.value=updated
    else refreshedDramas.value=updated
  })
}
const dramaName = id => dramaOptions.value.find(d => Number(d.value) === Number(id))?.label || '短剧 #' + id
const format=value=>new Intl.NumberFormat('en-US',{style:'currency',currency:'USD'}).format(Number(value||0)/100)
const date=adminDate
const pname=value=>platforms.find(p=>p.id===value)?.name||value
async function run(work,success=''){if(busy.value)return;busy.value=true;error.value='';message.value='';try{await work();message.value=success}catch(e){error.value=e.message}finally{busy.value=false}}
async function load(next=linkPage.value,size=linkSize.value,filters=appliedLinks.value||linkFilters()) {
  const [l,o] = await Promise.all([
    props.api((props.operator ? trafficBase+'links' : '/api/admin/search/links')+'?'+new URLSearchParams({...filters,page:next,size})),
    props.api(trafficBase+'options')
  ])
  links.value=l.items;linkTotal.value=l.total;linkPage.value=l.page;linkSize.value=l.size
  applyOptions(o)
  appliedLinks.value={...filters}
  reloadFailure.value=''
  if (created.value) created.value=links.value.find(row=>row.id===created.value.id)||created.value
  if (incoming.value && can('traffic.links.manage')) {
    const draft = incoming.value
    incoming.value = null
    if (!dramas.value.some(d=>d.id===draft.dramaId)) { error.value='该短剧暂不可用于投放，请返回片库核对'; return }
    edit('link')
    Object.assign(form.value, draft)
    initialForm=JSON.stringify(form.value)
  }
}
async function refresh(){if(busy.value)return;await run(()=>load(1,linkSize.value,linkFilters()))}
function linkValue(l){return {id:l.id,name:l.name,platform:l.platform,account:l.account,operator:l.operator_name,operatorId:l.operator_id||0,expectedOperatorId:l.operator_id||0,productId:l.product_id,pixelId:l.pixel_id||0,dramaId:l.drama_id,episode:l.episode,remark:l.remark,enabled:!!l.enabled}}
function edit(type,item){
  if (type==='link' && item && changedFilters.value)return
  if (type==='link' ? !can('traffic.links.manage') : item&&!manageable(item)) return
  originalLink.value=type==='link'?item:null
  requestKey=null
  kind.value=type
  error.value=''
  message.value=''
  if (type==='link') {
    form.value=item ? linkValue(item) : {
      name:'', platform:'facebook', account:'', operator:'', operatorId:0,
      productId:products.value.find(p=>p.enabled)?.id||'', pixelId:'',
      dramaId:dramas.value.find(d=>d.published!==false)?.id||'', episode:1, remark:'', enabled:true
    }
    if (!form.value.pixelId) form.value.pixelId=''
    initialForm=JSON.stringify(form.value);validationHint.value=''
  } else if (type==='product') {
    form.value=item ? {...item,enabled:!!item.enabled} : {name:'',enabled:true}
  } else {
    form.value=item ? {
      id:item.id, productId:item.product_id, name:item.name, platform:item.platform, pixelCode:item.pixel_code,
      secret:'', testCode:item.test_code, enabled:!!item.enabled, hasSecret:item.hasSecret
    } : {productId:editableProducts.value[0]?.id||'',name:'',platform:'facebook',pixelCode:'',secret:'',testCode:'',enabled:true}
  }
}
async function save() {
  if (busy.value || !form.value) return
  const f = { ...form.value }
  const type = kind.value
  const fork = createInstead.value
  if (type === 'link') {
    if (!can('traffic.links.manage')) return
    if (episodeError.value) { error.value=episodeError.value;episodeInput.value?.focus();return }
    if (!Number(f.pixelId)) { error.value = '请选择具体像素'; return }
    if (fork) {
      if (!await askAdmin('将保留原链接及其统计，另建投流 ID。请在广告平台替换网址和广告参数。', '保留原链并新建')) return
      delete f.id
      delete f.expectedOperatorId
    } else if (!props.operator && f.id && Number(f.operatorId)!==Number(f.expectedOperatorId)) {
      if (!await askAdmin(assignmentMessage({site:site.value, link:originalLink.value, accounts:operators.value, ownerId:f.operatorId}), '确认改派')) return
    }
    if (!f.id) {
      requestKey ||= crypto.randomUUID()
      f.requestKey = requestKey
    }
  }
  const resource = {link:'links',product:'products',pixel:'pixels'}[type]
  const creating = type==='link' && !f.id
  await run(async()=>{
    const result = await props.api(trafficBase+resource+(f.id?'/'+f.id:''),request(f.id?'PUT':'POST',f))
    // A successful write ends this edit, even if a subsequent read fails.
    form.value=null
    if(type==='pixel' && pixelTest.value?.id===f.id)pixelTest.value=null
    created.value=creating && result?.traffic_id ? result : null
    if (created.value) {
      recent.value=[...recent.value.filter(item=>item.id!==result.id),{...result}]
      nextTick(() => receipt.value?.scrollIntoView({block:'nearest'}))
    } else if (type==='link') recent.value=recent.value.filter(item=>item.id!==f.id)
    try { await load() } catch {
      links.value=[]
      reloadFailure.value=(creating?'已创建':'已保存')+'，列表刷新失败，请重新加载列表。'
    }
  },fork?'已另建链接，请在广告平台替换网址和广告参数':creating?'已创建链接':'已保存')
}
async function copyLink(link, parameters=false) {
  if (copying.value) return
  const value=parameters?link.urlParameters:link.landingUrl
  if (!value) return
  if (!link.enabled && !await askAdmin('「'+link.name+'」已暂停，本次点击不会归因。仅用于排查。','仍然复制')) return
  copying.value=true
  try {
    await navigator.clipboard.writeText(value)
    message.value='已复制'+(parameters?'广告参数':'链接')+' · '+linkIdentity(link)
  } catch { error.value='复制失败，请检查剪贴板权限后重试' }
  finally { copying.value=false }
}
async function remove(type,item){if(type==='links' && changedFilters.value)return;if(type!=='links'&&!manageable(item))return;if(!(await askAdmin(type==='links'?'删除这个投流链接？历史统计和订单归因将保留。':'确认删除？使用中的配置会受到保护。', '确认删除', true)))return;await run(async()=>{await props.api(trafficBase+type+'/'+item.id,{method:'DELETE'});if(type==='links'){if(created.value?.id===item.id)created.value=null;recent.value=recent.value.filter(l=>l.id!==item.id)}await load()},'已删除')}
async function toggle(item){if(changedFilters.value)return;await run(async()=>{await props.api(trafficBase+'links/'+item.id,request('PUT',{...linkValue(item),enabled:!item.enabled}));if(created.value?.id===item.id)created.value=null;recent.value=recent.value.filter(l=>l.id!==item.id);await load()},item.enabled?'链接已暂停':'链接已启用')}
async function toggleConfig(type,item){if(!manageable(item))return;const body=type==='products'?{name:item.name,enabled:!item.enabled}:{productId:item.product_id,name:item.name,platform:item.platform,pixelCode:item.pixel_code,secret:'',testCode:item.test_code||'',enabled:!item.enabled};await run(async()=>{await props.api(trafficBase+type+'/'+item.id,request('PUT',body));await load()},item.enabled?'已停用':'已启用')}
async function testPixel(pixel){
  if(busy.value||testingPixel.value!==null||!manageable(pixel)||!can('traffic.pixels.manage'))return
  testingPixel.value=pixel.id
  pixelTest.value=null
  try {
    const result=await props.api(trafficBase+'pixels/'+pixel.id+'/test',request('POST',{}))
    pixelTest.value={...result,id:pixel.id}
  } catch(error) {
    pixelTest.value={id:pixel.id,status:'failed',message:error.message}
  } finally {
    testingPixel.value=null
  }
}
async function loadLogs(next=1,size=logSize.value){const data=await props.api('/api/admin/traffic/logs?'+new URLSearchParams({page:next,size,trafficId:logTraffic.value,status:logStatus.value}));logs.value=data.items;total.value=data.total;page.value=data.page;logSize.value=data.size;logIndex.value=-1;payloadPreview.value=''}
async function preview(){
  const deliveryId=chosenLog.value?.deliveryId
  if(!deliveryId || props.operator)return
  const request=++previewVersion
  previewError.value='';previewLoading.value=true
  try{
    const data=await props.api('/api/admin/traffic/logs/'+deliveryId+'/preview')
    if(request===previewVersion)payloadPreview.value=JSON.stringify(data,null,2)
  }catch(e){if(request===previewVersion)previewError.value=e.message}
  finally{if(request===previewVersion)previewLoading.value=false}
}
async function changeTab(value){if(busy.value||!trafficTabs.value.some(t=>t.id===value))return;tab.value=value;form.value=null;error.value='';message.value='';if(value==='links'||value==='pixels')await run(()=>load());if(value==='logs')await run(()=>loadLogs())}
async function retry(item){await run(async()=>{await props.api('/api/admin/traffic/logs/'+item.deliveryId+'/retry',request('POST',{}));await loadLogs(page.value)},'已加入回传队列，发送前会重新核查授权和订单')}
let previousLogQuery
function closeLinkLogs(){
  if(busy.value)return
  linkedLog.value=null
  selectLog(-1)
  error.value=''
  if(previousLogQuery){
    logTraffic.value=previousLogQuery.traffic
    logStatus.value=previousLogQuery.status
    logSize.value=previousLogQuery.size
    previousLogQuery=null
  }
}
function viewLogs(link){
  if(props.operator || busy.value)return
  previousLogQuery={traffic:logTraffic.value,status:logStatus.value,size:logSize.value}
  logTraffic.value=link.traffic_id;logStatus.value=''
  logs.value=[];total.value=0;page.value=1
  linkedLog.value=link
  run(()=>loadLogs())
}
onMounted(()=>{
  if (monitor.value) {
    const {windowEnd,minutes}=monitor.value
    from.value=adminDay((windowEnd-minutes*60)*1000)
    to.value=adminDay((windowEnd-1)*1000)
  }
  void refresh()
})
</script>

<template>
  <div class="traffic-page">

    <p v-if="operator" class="traffic-note">管理自己的投流链接、产品与像素。共享配置仅供查看；需要调整时请联系管理员。统计日期按 UTC−7。</p>
    <div class="traffic-nav">
      <nav class="traffic-tabs" aria-label="投流管理">
        <button v-for="t in trafficTabs" :key="t.id" :class="{active:tab===t.id}" :aria-current="tab===t.id?'page':undefined" @click="changeTab(t.id)">{{ t.name }}</button>
      </nav>
      <button v-if="!operator" class="traffic-rule" :aria-expanded="rulesOpen" @click="rulesOpen=!rulesOpen">
        <span :class="{paused:!deliveryEnabled}">{{ deliveryEnabled?'平台回传已开启':'平台回传已暂停' }}</span><Info :size="15" />归因规则
      </button>
    </div>
    <p v-if="!operator && rulesOpen" class="traffic-note">按最近 7 天的有效广告点击分别归属注册与订单，自然回访不延长归因期。统计日期按 UTC−7。{{ deliveryEnabled ? 'Facebook 只回传正式注册、发起结账和购买。每个账号每天每条链接回传一次发起结账，主动付款每天仅回传首笔。' : '平台回传已暂停，可检查全局队列与发送配置。' }}</p>
    <p v-if="error && !form && !linkedLog" role="alert" class="traffic-error">{{ error }}</p><p v-if="message && !linkedLog" role="status" class="traffic-success">{{ message }}</p>
    <div v-if="reloadFailure && tab!=='links'" role="alert" class="traffic-error">
      {{ reloadFailure }} <button type="button" class="admin-secondary" :disabled="busy" @click="run(()=>load())">重新加载列表</button>
    </div>
    <p v-if="monitor && tab==='links'" class="traffic-note" role="status">
      来自 {{site}} 播放监控 · {{monitor.name}} #{{monitor.linkId}} · {{monitor.from}} 至 {{monitor.to}} UTC−7 · {{monitor.visits}} 次到访、{{monitor.plays}} 次开播。
      下表为该链接同一时间窗的全量投流数据。
      <button class="admin-secondary" :disabled="busy" @click="resetLinks()">退出定位</button>
    </p>
    <form v-if="tab==='links'" class="traffic-filters" @submit.prevent="refresh"><AdminDateRange v-model:from="from" v-model:to="to" label="日期范围" :disabled="busy" :max-days="366" @change="monitor=null;refresh()" /><label>平台<select v-model="platform"><option value="">全部平台</option><option v-for="p in platforms" :key="p.id" :value="p.id">{{ p.name }}</option></select></label><label class="traffic-query">名称 / 投流 ID<input v-model="query" maxlength="100" placeholder="搜索投流链接" /></label><label v-if="!operator">投手<input v-model="linkOperator" maxlength="80" placeholder="投手名称" /></label><label>广告账户<input v-model="linkAccount" maxlength="100" placeholder="账户名称或编号" /></label><label>产品<SearchableSelect v-model="linkProduct" :options="[{value:'',label:'全部产品'},...products.map(p=>({value:p.id,label:p.name}))]" /></label><label>短剧<SearchableSelect v-model="linkDrama" :options="[{value:'',label:'全部短剧'},...dramaOptions]" /></label><label>指定像素<SearchableSelect v-model="linkPixel" :options="[{value:'',label:'全部像素'},...pixels.map(p=>({value:p.id,label:p.name,keywords:p.pixel_code}))]" /></label><label>状态<select v-model="linkEnabled"><option value="">全部状态</option><option value="yes">已启用</option><option value="no">已暂停</option></select></label><button class="admin-secondary" :disabled="busy">查询</button><button type="button" class="admin-secondary" :disabled="busy" @click="resetLinks()">重置</button></form>
    <AdminTrafficAnalytics v-if="tab==='overview'" :api="api" :dramas="dramas" :products="products" />
    <section v-if="tab==='links'" class="admin-card">
      <div class="section-head"><div><h2>投流链接</h2><p class="admin-hint">网站网址使用「复制链接」。Meta 和 GA4 的参数另行复制，TikTok 暂无参数模板。</p></div><button class="admin-primary" :disabled="busy||!!reloadFailure||!products.length||!dramas.length||!can('traffic.links.manage')" @click="edit('link')">＋ 新建链接</button></div>
      <p class="admin-hint" v-if="appliedLinks">已应用 · {{ appliedText }}</p>
      <p v-if="changedFilters" class="traffic-note" role="status">筛选已修改，查询后从第 1 页开始。下方仍是上次结果，操作已暂停。<button type="button" class="admin-secondary" :disabled="busy" @click="refresh">应用筛选</button></p>
      <div v-if="!busy && !reloadFailure && (!products.length || !pixels.length)" class="traffic-note" role="status">
        <template v-if="!can('traffic.links.manage')">当前仅可查看，请联系管理员申请建链权限。</template>
        <template v-else-if="(!products.length && can('traffic.products.manage')) || (editableProducts.length && can('traffic.pixels.manage'))">
          <button class="admin-secondary" @click="changeTab('pixels')">前往产品与像素</button> 先配置应用产品及对应平台的像素，再新建链接。
        </template>
        <template v-else>
          <label>申请平台 <select v-model="accessPlatform"><option v-for="p in platforms" :key="p.id" :value="p.id">{{p.name}}</option></select></label>
          <p>请联系管理员。{{assignmentRequest}}</p>
          <button type="button" class="admin-secondary" @click="copyRequest">复制申请说明</button>
          <button type="button" class="admin-secondary" @click="refresh">分配后刷新</button>
        </template>
      </div>
      <button v-if="recent.length && can('traffic.links.manage')" type="button" class="admin-secondary" @click="exportBatch">导出本批链接（{{recent.length}}）</button>
      <StudioTableFocus adaptive title="投流链接" :page="linkPage" :total="linkTotal" :error="error">
      <div v-if="reloadFailure" role="alert" class="traffic-error">
        {{ reloadFailure }} <button type="button" class="admin-secondary" :disabled="busy" @click="run(()=>load())">重新加载列表</button>
      </div>
      <section v-if="created" ref="receipt" class="created-link" aria-label="已创建的链接">
        <div>
          <strong>已创建 · {{ created.name }}</strong>
          <p>{{ site }} · {{ created.account || '未填广告账户' }} · {{ dramaName(created.drama_id) }} · 第 {{ created.episode }} 集</p>
          <code>{{ created.traffic_id }}</code>
          <p>{{ parameterHint(created) }}</p>
          <p>{{ created.enabled?'链接已启用 · ':'' }}{{ delivery(created) }}</p>
        </div>
        <div class="traffic-actions">
          <button :disabled="copying" @click="copyLink(created)">复制链接</button>
          <button v-if="created.urlParameters" :disabled="copying" @click="copyLink(created,true)">复制广告参数</button>
          <button v-if="can('traffic.links.manage')" :disabled="busy||!!reloadFailure" @click="usePrevious">沿用本条设置</button>
          <button :disabled="busy" @click="resetLinks(created.traffic_id)">定位新链接</button>
          <button v-if="can('traffic.links.manage')" :disabled="busy||!!reloadFailure" @click="edit('link')">另建一条</button>
          <button @click="created=null">收起</button>
        </div>
      </section>
      <div class="table-wrap traffic-link-list" :aria-busy="busy">
        <table>
          <thead><tr><th>名称 / 投流 ID</th><th>推广内容</th><th>平台 / 账户</th><th>所选像素</th><th>链接 / 回传条件</th><th>数据</th><th>操作</th></tr></thead>
          <tbody>
            <tr v-for="l in links" :key="l.id">
              <td class="link-identity">
                <strong>{{ l.name }}</strong> <code class="link-suffix">…{{ l.traffic_id.slice(-6) }}</code>
                <small class="traffic-code">{{ l.traffic_id }}</small><small>{{ l.operator_name || '未设置投手' }}</small>
              </td>
              <td class="link-drama">{{ dramaName(l.drama_id) }}<small>第 {{ l.episode }} 集 · {{ l.product_name }}</small></td>
              <td>{{ pname(l.platform) }}<small>{{ l.account || '未填广告账户' }}</small></td>
              <td>{{ pixels.find(p=>p.id===l.pixel_id)?.name || (l.pixel_id?'已删除像素 #'+l.pixel_id:'历史配置：全部启用像素') }}
                <small>{{ pixels.find(p=>p.id===l.pixel_id)?.pixel_code || '' }}</small>
              </td>
              <td class="link-status"><span class="traffic-badge" :class="{on:l.enabled}">{{ l.enabled?'已启用':'已暂停' }}</span><small>{{ delivery(l) }}</small></td>
              <td>{{ l.visits }} 次访问<small>{{ l.registrations }} 正式注册 / {{ l.orders }} 提交订单</small></td>
              <td class="link-actions"><div class="traffic-actions">
                <button :disabled="busy || changedFilters" @click="copyLink(l)">复制链接</button>
                <button v-if="l.urlParameters" :disabled="busy || changedFilters" @click="copyLink(l,true)">复制广告参数</button>
                <button v-if="can('traffic.links.manage')" :disabled="busy || changedFilters" @click="edit('link',l)">编辑</button>
                <button v-if="can('traffic.links.manage')" @click="toggle(l)" :disabled="busy || changedFilters">{{ l.enabled?'暂停':'启用' }}</button>
                <button v-if="!operator" aria-haspopup="dialog" :disabled="busy || changedFilters" @click="viewLogs(l)">日志</button>
                <button v-if="can('traffic.links.manage')" class="danger" :disabled="busy || changedFilters" @click="remove('links',l)">删除</button>
              </div></td>
            </tr>
            <tr v-if="!links.length"><td colspan="7" class="traffic-empty">{{ reloadFailure ? '等待重新加载' : '没有匹配的链接' }}</td></tr>
          </tbody>
        </table>
      </div>
      <AdminPagination :page="linkPage" :size="linkSize" :total="linkTotal" :busy="busy || changedFilters" @update:page="run(()=>load($event))" @update:size="run(()=>load(1,$event))" />
      </StudioTableFocus>
    </section>
    <template v-if="tab==='pixels'">
      <div class="admin-filter-grid"><label>名称 / 像素编号<input v-model="configQuery" placeholder="搜索产品或像素" /></label><label>启用状态<select v-model="configEnabled"><option value="">全部状态</option><option value="yes">已启用</option><option value="no">已停用</option></select></label><label>像素平台<select v-model="pixelPlatform"><option value="">全部平台</option><option v-for="p in platforms" :key="p.id" :value="p.id">{{p.name}}</option></select></label><label>像素所属产品<SearchableSelect v-model="pixelProduct" :options="[{value:'',label:'全部产品'},...products.map(p=>({value:p.id,label:p.name}))]" /></label><label>像素密钥<select v-model="pixelSecret"><option value="">全部配置</option><option value="yes">已配置</option><option value="no">未配置</option></select></label><button class="admin-secondary" @click="resetConfigs">重置</button></div>
      <section class="admin-card"><div class="section-head"><div><h2>应用产品</h2><p class="admin-hint">一个产品可配置多个像素；链接可指定产品下的单个像素。</p></div><button class="admin-primary" :disabled="busy||!can('traffic.products.manage')" @click="edit('product')">＋ 新建产品</button></div><div class="traffic-products"><article v-for="p in productPager.items.value" :key="p.id"><AdminIcon name="folder" /><div><strong>{{ p.name }}</strong><small>{{ pixels.filter(px=>px.product_id===p.id).length }} 个像素 · {{ p.enabled?'已启用':'已停用' }}</small></div><div class="traffic-actions"><span v-if="!manageable(p)">共享配置 · 只读，请联系管理员</span><template v-else><button :disabled="busy||!manageable(p)||!can('traffic.products.manage')" @click="edit('product',p)">编辑</button><button :disabled="busy||!manageable(p)||!can('traffic.products.manage')" @click="toggleConfig('products',p)">{{ p.enabled?'停用':'启用' }}</button><button class="danger" :disabled="busy||!manageable(p)||!can('traffic.products.manage')" @click="remove('products',p)">删除</button></template></div></article><p v-if="!filteredProducts.length" class="traffic-empty">{{can('traffic.products.manage')?'请创建应用产品或调整筛选条件。':'请联系管理员为当前站点分配共享配置。'}}</p></div><AdminPagination v-model:page="productPager.page.value" v-model:size="productPager.size.value" :total="filteredProducts.length" /></section>
      <section class="admin-card">
        <div class="section-head"><div><h2>平台像素</h2><p class="admin-hint">服务端密钥只写不读。Google 使用 GA4 测量 ID + API Secret，不等于 Google Ads 离线转化 API。</p></div><button class="admin-primary" :disabled="busy||!editableProducts.length||!can('traffic.pixels.manage')" @click="edit('pixel')">＋ 新建像素</button></div>
        <div class="table-wrap"><table>
          <thead><tr><th>名称 / 产品</th><th>平台</th><th>像素 / 测量 ID</th><th>密钥</th><th>状态</th><th>操作</th></tr></thead>
          <tbody>
            <tr v-for="p in pixelPager.items.value" :key="p.id">
              <td>{{ p.name }}<small>{{ products.find(x=>x.id===p.product_id)?.name }}</small></td>
              <td>{{ pname(p.platform) }}</td>
              <td class="traffic-code">{{ p.pixel_code }}</td>
              <td>{{ p.hasSecret?'已配置':'未配置' }}</td>
              <td><span class="traffic-badge" :class="{on:p.enabled}">{{ p.enabled?'已启用':'已停用' }}</span></td>
              <td>
                <div class="traffic-actions">
                  <span v-if="!manageable(p)">共享配置 · 只读，请联系管理员</span><template v-else>
                  <button type="button" :disabled="busy||testingPixel!==null||!manageable(p)||!can('traffic.pixels.manage')" :aria-busy="testingPixel===p.id" @click="testPixel(p)">{{ testingPixel===p.id?'测试中…':'测试像素' }}</button>
                  <button :disabled="busy||testingPixel===p.id||!manageable(p)||!can('traffic.pixels.manage')" @click="edit('pixel',p)">编辑</button>
                  <button :disabled="busy||testingPixel===p.id||!manageable(p)||!can('traffic.pixels.manage')" @click="toggleConfig('pixels',p)">{{ p.enabled?'停用':'启用' }}</button>
                  <button class="danger" :disabled="busy||testingPixel===p.id||!manageable(p)||!can('traffic.pixels.manage')" @click="remove('pixels',p)">删除</button></template>
                </div>
                <small v-if="pixelTest?.id===p.id" class="traffic-pixel-test" :class="pixelTest.status" role="status">
                  {{ pixelTest.message }}
                </small>
              </td>
            </tr>
            <tr v-if="!filteredPixels.length"><td colspan="6" class="traffic-empty">暂无匹配像素。旧链接仍可保留站内统计，新建链接必须选择平台匹配的像素。</td></tr>
          </tbody>
        </table></div>
        <AdminPagination v-model:page="pixelPager.page.value" v-model:size="pixelPager.size.value" :total="filteredPixels.length" />
      </section>
    </template>
    <component v-if="!operator && (tab==='logs' || linkedLog)" :is="linkedLog ? StudioDialog : 'section'" :class="{'admin-card':!linkedLog}"
      v-bind="linkedLog ? {title:'投流链接日志', size:'full', stable:true, error, locked:busy} : {}" @close="closeLinkLogs">
      <p v-if="linkedLog && message" role="status">{{ message }}</p>
      <DeliveryHealth v-if="!linkedLog" :api="props.api" :events="eventNames" />
      <div class="section-head"><div><h2>归因与回传日志</h2><p class="admin-hint">Facebook 只回传正式注册、发起结账和购买，页面浏览和剧集播放仅在站内记录。正式注册每账号一次。发起结账按账号和链接每日一次，成交按账号每日首笔主动付款，按 UTC−7 统计。SENT 表示平台已接收，READY 表示发送已暂停。</p></div></div><form class="traffic-filters" @submit.prevent="run(()=>loadLogs())"><label>投流 ID<input v-model="logTraffic" maxlength="40" placeholder="全部链接" /></label><label>状态<SearchableSelect v-model="logStatus" :options="[{ value: '', label: '全部状态' }, ...Object.entries(states).map(([value, label]) => ({ value, label }))]" placeholder="全部状态" search-placeholder="搜索回传状态…" aria-label="状态" /></label><button class="admin-secondary" :disabled="busy">查询</button></form>
      <StudioTableFocus adaptive title="归因与回传日志" :page="page" :total="total" :error="error">
      <div class="table-wrap"><table><thead><tr><th>事件 / 链接</th><th>像素</th><th>金额 / 模式</th><th>状态</th><th>结果</th><th>时间 / 操作</th></tr></thead><tbody><tr v-for="(l,i) in logs" :key="l.eventId+'-'+i"><td><strong>{{ eventNames[l.event_name] || l.event_name }}</strong><small>{{ l.event_name }}</small><small>{{ l.link_name }}</small><small class="traffic-code">{{ l.eventId }}</small><small v-if="l.content_id">{{ l.content_id }}</small></td><td>{{ l.pixel_name||'站内归因' }}<small>{{ l.platform?pname(l.platform):'—' }}</small></td><td>{{ format(l.value_minor) }}<small>{{ l.mode==='mock'?'模拟支付':l.mode==='mock_live'?'模拟成交 · 完整回传':l.mode==='intent_mock'?'模拟结账意向（非成交）':'站内事件' }}</small></td><td><span class="traffic-badge" :class="{on:l.status==='SENT',test:l.status==='TEST'}">{{ states[l.status]||l.status }}</span></td><td>{{ l.message || (l.status==='TEST'?'模拟成交不外发':l.status==='INTERNAL'?'仅站内统计，未创建投递任务':'—') }}<small v-if="l.deliveryId">处理次数 {{ l.attempts }}</small></td><td><small>{{ date(l.created_at) }}</small><button class="admin-secondary" aria-haspopup="dialog" :disabled="busy" @click="selectLog(i)">详情</button><button v-if="canRetry(l)" class="admin-secondary" :disabled="busy" @click="retry(l)">{{ l.status==='READY'?'加入发送':'重新回传' }}</button></td></tr><tr v-if="!logs.length"><td colspan="6" class="traffic-empty">暂无符合条件的事件。</td></tr></tbody></table></div><AdminPagination :page="page" :size="logSize" :total="total" :busy="busy" @update:page="run(()=>loadLogs($event))" @update:size="run(()=>loadLogs(1,$event))" />
      </StudioTableFocus>
      <StudioDialog v-if="chosenLog" class="traffic-event-detail" title="广告路径与协议预览" size="wide" stable
        :subtitle="(eventNames[chosenLog.event_name]||chosenLog.event_name)+' · '+chosenLog.link_name" :error="previewError" @close="selectLog(-1)">
      <label>选择当前页事件 <SearchableSelect :model-value="logIndex" @update:model-value="selectLog" :options="[...logs.map((l, i) => ({ value: i, label: (eventNames[l.event_name] || l.event_name) + ' · ' + l.link_name + ' · ' + (l.pixel_name || '站内') + ' · ' + l.eventId.slice(-8), keywords: l.event_name + ' ' + l.eventId + ' ' + (l.order_id || '') }))]" placeholder="请选择事件" search-placeholder="搜索事件、链接或编号…" aria-label="选择当前页事件" /></label>
      <div v-if="chosenLog" class="traffic-event-fields"><span>Campaign <b>{{ chosenLog.campaignId||'—' }}</b></span><span>Ad set <b>{{ chosenLog.adsetId||'—' }}</b></span><span>Ad <b>{{ chosenLog.adId||'—' }}</b></span><span>订单 <b>{{ chosenLog.order_id||'—' }}</b></span></div>
      <button v-if="chosenLog?.deliveryId" class="admin-secondary" :disabled="previewLoading" @click="preview">{{ previewLoading?'正在读取…':'查看脱敏协议' }}</button>
      <pre v-if="payloadPreview" class="traffic-payload">{{ payloadPreview }}</pre>
      </StudioDialog>
    </component>
    <StudioDialog v-if="form" :title="(form.id?'编辑':'新建')+{link:'投流链接',product:'应用产品',pixel:'平台像素'}[kind]"
      :size="kind==='product'?'small':'wide'" :locked="busy" :error="error" @close="closeForm">
      <form class="traffic-form" @submit.prevent="save" @invalid.capture="showInvalid" @input="validationHint=''" @change="validationHint=''">
      <p v-if="kind==='link'" class="wide traffic-note">投放站点 {{ site }} · {{ dramaName(form.dramaId) }} · 第 {{ form.episode }} 集</p>
      <label class="wide">名称<input v-model="form.name" :maxlength="kind==='link'?100:80" required autofocus /></label>
      <template v-if="kind!=='product'"><label>广告平台<select v-model="form.platform" @change="form.pixelId=''"><option v-for="p in platforms" :key="p.id" :value="p.id">{{ p.name }}</option></select></label><label>应用产品<SearchableSelect v-model.number="form.productId" required @change="form.pixelId=''" :options="(kind==='pixel'?editableProducts:products).map(p => ({ value: p.id, label: p.name + ' · #' + p.id + (p.enabled?'':' · 已停用') }))" placeholder="请选择产品" search-placeholder="搜索产品名称或编号…" aria-label="应用产品" /></label></template>
      <template v-if="kind==='link'"><label>广告账户 ID<input v-model.trim="form.account" maxlength="100" placeholder="选填" /><small v-if="!form.account">选填，留空也会计入投手的回款。</small></label><label v-if="!operator">归属投手<SearchableSelect v-model.number="form.operatorId" :options="[{value:0,label:'未分配'},...operators.map(o=>({value:o.id,label:o.name+' · '+o.username+(o.enabled?'':'（已停用）')}))]" placeholder="选择投手子账户" search-placeholder="搜索投手…" /></label><label v-if="!operator&&!form.operatorId">历史投手标记<input v-model="form.operator" maxlength="80" /></label><label>推广短剧<SearchableSelect v-model.number="form.dramaId" required :options="dramaOptions" placeholder="选择短剧" search-placeholder="搜索短剧名称或编号…" aria-label="推广短剧" /></label><label>起始集数<input ref="episodeInput" :aria-invalid="!!episodeError" type="number" min="1" max="10000" step="1" v-model.number="form.episode" required /></label><p v-if="episodeError" role="alert" class="admin-error wide">{{episodeError}} <button type="button" :disabled="busy" @click="refreshEpisodes">刷新剧集</button></p><label class="wide">指定像素<SearchableSelect required v-model.number="form.pixelId" :options="availablePixels.map(p => ({ value: p.id, label: p.name + ' · ' + p.pixel_code + (p.enabled ? (p.hasSecret ? ' · 已启用' : ' · 缺少密钥') : ' · 已停用，仅站内统计') }))" placeholder="请选择像素" search-placeholder="搜索像素名称或 ID…" aria-label="指定像素" /></label><p v-if="form.pixelId" class="wide traffic-note">{{ formStatus }}</p>
        <div v-else-if="!availablePixels.length" class="wide traffic-note" role="status">
          {{pname(form.platform)}} 暂无匹配像素，无法新建链接。旧链接的站内统计不受影响。
          <span v-if="can('traffic.pixels.manage') && editableProducts.some(p=>p.id===Number(form.productId))">请在「产品与像素」中为本产品配置对应平台像素，完成后回到本页刷新。</span>
          <template v-else>请联系管理员分配。<button type="button" class="admin-secondary" @click="copyRequest">复制申请说明</button></template>
          <button type="button" :disabled="busy" class="admin-secondary" @click="refreshOptions">刷新配置</button>
        </div>
        <p v-if="createInstead" role="status" class="wide traffic-note">已更换短剧、集数或平台。将保留原链接和历史统计，另建投流 ID。请在广告平台更新网址和广告参数。</p>
        <label class="wide">备注<textarea v-model="form.remark" rows="3" maxlength="500"></textarea></label></template>
      <template v-if="kind==='pixel'"><label class="wide">{{ form.platform==='google'?'GA4 测量 ID':'像素 ID' }}<input v-model="form.pixelCode" maxlength="100" :placeholder="form.platform==='google'?'G-XXXXXXXXXX':''" required /></label><label class="wide">{{ form.platform==='google'?'API Secret':'Access Token' }}<input type="password" v-model="form.secret" autocomplete="new-password" maxlength="4000" :placeholder="form.hasSecret?'已配置；留空保留原密钥':'仅保存在服务器，不返回浏览器'" /></label><label v-if="form.platform!=='google'" class="wide">测试事件代码（可选）<input v-model="form.testCode" maxlength="100" /></label><p class="admin-hint wide">启用后将通过服务端发送已允许统计的事件。Facebook 测试像素只检查访问权限，不发送测试事件。配置 Meta/TikTok 测试事件代码可在平台测试界面查看符合条件的事件。按当前模拟联调开关决定购买回传，事件会保留模拟来源标记。</p></template>
      <label class="traffic-checkbox wide"><input type="checkbox" v-model="form.enabled" />{{ kind==='pixel'?'启用平台回传':'启用' }}</label><div class="traffic-form-actions wide"><small v-if="validationHint" role="alert" class="traffic-error">{{validationHint}}</small><button class="admin-primary" :disabled="busy">{{ busy?'正在保存…':createInstead?'保留原链并新建':'保存' }}</button><button type="button" class="admin-secondary" :disabled="busy" @click="closeForm">取消</button></div>
      </form>
    </StudioDialog>
  </div>
</template>

<style scoped>
.traffic-event-detail>label{font-size:15px;color:var(--night-muted,#8c7a9d)}.traffic-event-detail select{padding:10px;border:1px solid var(--night-line,#e4dcea);border-radius:8px;max-width:100%;background:var(--night-surface,white);color:var(--night-text,#513f60)}.traffic-event-fields{display:flex;gap:24px;flex-wrap:wrap;margin:20px 0;font-size:14px;color:var(--night-muted,#9984a9)}.traffic-event-fields b{display:block;color:var(--night-accent,#674a7e);margin-top:8px;overflow-wrap:anywhere;max-width:230px}.traffic-payload{white-space:pre-wrap;overflow-wrap:anywhere;background:var(--night-raised,#f7f3fc);border:1px solid var(--night-line,#e9dff2);border-radius:10px;padding:20px;font-size:14px;color:var(--night-text,#6e537f);max-height:400px;overflow:auto}.traffic-page{display:grid;gap:20px}.traffic-hero{display:flex;align-items:center;justify-content:space-between;padding:32px 36px;background:linear-gradient(115deg,#25283e,#514875 75%,#786194);border-radius:18px;color:#fff;overflow:hidden}.traffic-hero span{font-size:13px;letter-spacing:2px;color:var(--night-muted,#d2c4ef)}.traffic-hero h2{font-size:27px;margin:15px 0 12px}.traffic-hero p{font-size:15px;color:var(--night-muted,#d2c8df);margin:0}.traffic-orbit{display:grid;place-items:center;border:1px solid #ffffff28;border-radius:50%;height:100px;width:100px;color:var(--night-warning,#ead0a3);box-shadow:0 0 0 20px #ffffff05,0 0 0 42px #ffffff04}.traffic-note{background:var(--night-subtle,#f2edf8);color:var(--night-muted,#827091);padding:13px 17px;border-radius:10px;font-size:14px;line-height:1.8;margin:0}.traffic-tabs{display:flex;gap:8px;flex-wrap:wrap}.traffic-tabs button{padding:12px 20px;font-size:15px;background:var(--night-surface,white);border:1px solid var(--night-line,#e5dced);border-radius:9px;color:var(--night-muted,#8c7b9d);cursor:pointer}.traffic-tabs .active{color:#fff;background:#6a4b8a;border-color:#6a4b8a}.traffic-filters{display:flex;flex-wrap:wrap;gap:12px;align-items:end}.traffic-filters label,.traffic-form label{display:flex;flex-direction:column;gap:8px;font-size:14px;color:var(--night-muted,#82718e)}.traffic-filters input,.traffic-filters select,.traffic-form input,.traffic-form select,.traffic-form textarea{border:1px solid var(--night-line,#e4dcea);border-radius:8px;background:var(--night-surface,white);color:var(--night-text,#513f60);padding:11px;font:inherit;min-width:0}.traffic-query{flex:1}.traffic-filters button{height:38px}.traffic-page td small,.traffic-products small{display:block;font-size:13px;color:var(--night-muted,#a18fb0);line-height:1.8}.traffic-page .admin-card{padding:26px;min-width:0}.traffic-page .section-head{gap:12px}.traffic-page h2{font-size:19px}.traffic-page td{font-size:15px}.traffic-code{font-family:Consolas,monospace;overflow-wrap:anywhere;max-width:230px}.traffic-actions{display:flex;gap:5px;flex-wrap:wrap;min-width:130px}.traffic-actions button,.traffic-text-button{border:0;background:var(--night-subtle,#f3edf8);border-radius:5px;padding:6px 9px;font-size:13px;color:var(--night-accent,#7c5999);cursor:pointer}.traffic-actions .danger{color:var(--night-danger,#b06878);background:var(--night-raised,#fff2f4)}.traffic-badge{display:inline-block;white-space:nowrap;background:var(--night-subtle,#f1edf6);color:var(--night-muted,#9a86a7);border-radius:6px;padding:5px 8px;font-size:13px}.traffic-badge.on{background:var(--night-subtle,#ecf7f1);color:var(--night-success,#4c9276)}.traffic-badge.test{background:var(--night-warning-soft,#fff3e6);color:var(--night-warning,#b88a52)}.traffic-empty{text-align:center;padding:36px!important;color:var(--night-muted,#a28daf);font-size:15px}.traffic-products{display:grid;gap:10px;margin-top:18px}.traffic-products article{display:flex;gap:15px;align-items:center;padding:17px;background:var(--night-raised,#faf7fd);border:1px solid var(--night-line,#eee6f5);border-radius:10px;color:var(--night-accent,#87629e)}.traffic-products article>div:nth-child(2){flex:1}.traffic-products strong{font-size:16px}.traffic-error,.traffic-success{margin:0;border-radius:8px;padding:12px 15px;font-size:15px;line-height:1.8}.traffic-error{background:var(--night-raised,#fff0f2);color:var(--night-danger,#bb6375)}.traffic-success{background:var(--night-subtle,#edf8f1);color:var(--night-success,#4d946f)}.traffic-overlay{position:fixed;inset:0;background:#21142e65;backdrop-filter:blur(5px);display:grid;place-items:center;z-index:100;padding:24px}.traffic-dialog{background:var(--night-surface,#fff);border-radius:17px;width:min(640px,100%);max-height:90vh;overflow:auto;box-shadow:0 24px 90px #1b112a44;padding:28px}.traffic-close{border:1px solid var(--night-line,#e8e0ef);border-radius:8px;background:var(--night-raised,#faf7fd);color:var(--night-muted,#8b739d);display:grid;place-items:center;padding:6px;cursor:pointer}.traffic-form{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:19px;margin-top:22px}.traffic-form .wide{grid-column:1/-1}.traffic-form .traffic-checkbox{flex-direction:row;align-items:center;gap:8px}.traffic-checkbox input{width:auto}.traffic-form-actions{display:flex;gap:10px}.traffic-form textarea{resize:vertical}.traffic-page button:disabled{opacity:.5;cursor:default}.traffic-page .pagination{margin-top:18px}.traffic-page .table-wrap{margin-top:16px}
@media(max-width:900px){.traffic-orbit{display:none}}@media(max-width:600px){.traffic-hero{padding:25px 20px}.traffic-hero h2{font-size:22px}.traffic-tabs{gap:6px}.traffic-tabs button{padding:10px 12px;flex:1;white-space:nowrap}.traffic-filters label{flex:1;min-width:130px}.traffic-filters input,.traffic-filters select{width:100%}.traffic-page .admin-card{padding:18px}.traffic-dialog{padding:20px}.traffic-form{grid-template-columns:1fr}.traffic-products article{flex-wrap:wrap}}
  .traffic-pixel-test { display: block; max-width: 23rem; white-space: normal; line-height: 1.45; margin-top: 5px; }
  .traffic-pixel-test.success { color: var(--night-success,#137055); }
  .traffic-pixel-test.failed { color: var(--night-danger,#a6334a); }
.traffic-page{min-width:0;grid-template-columns:minmax(0,1fr);gap:16px}
.traffic-nav,.traffic-page .traffic-nav .traffic-tabs,.traffic-nav .traffic-rule,.traffic-rule span{display:flex;align-items:center}
.traffic-nav{gap:6px 12px;flex-wrap:wrap;justify-content:space-between;min-width:0;border-bottom:1px solid var(--slate-6)}
.traffic-page .traffic-nav .traffic-tabs{border:0;background:none;padding:0;gap:22px;flex-wrap:nowrap;overflow:auto;scrollbar-width:thin;border-radius:0}
.traffic-page .traffic-nav .traffic-tabs>button,.traffic-page .traffic-nav .traffic-tabs>button.active{background:none;border:0;border-radius:0;box-shadow:none;color:var(--slate-11);padding:3px 2px 13px;white-space:nowrap;position:relative;flex:none;min-height:38px}
.traffic-page .traffic-nav .traffic-tabs>button.active,.traffic-page .traffic-nav .traffic-tabs>button:hover:not(:disabled){color:var(--indigo-11);background:transparent}
.traffic-page .traffic-nav .traffic-tabs>button.active:after{content:'';position:absolute;inset:auto 0 0;height:3px;background:var(--indigo-9);border-radius:3px 3px 0 0}
.traffic-page .traffic-nav .traffic-tabs>button:focus-visible{outline-offset:-2px}
.traffic-nav .traffic-rule{background:none;border:0;gap:6px;font-size:13px;color:var(--slate-11);padding:0 0 11px}
.traffic-rule span{gap:6px;margin-right:11px}
.traffic-rule span:before{content:'';height:7px;width:7px;border-radius:50%;background:var(--night-success,#139677)}
.traffic-rule .paused:before{background:var(--night-warning,#d69428)}
.traffic-rule:hover,.traffic-rule[aria-expanded=true]{color:var(--indigo-11)}
.traffic-page .traffic-note{background:var(--slate-3);color:var(--slate-11);font-size:13px}
@media(max-width:925px){
 .traffic-nav .traffic-rule{flex-basis:100%;padding:4px 0 10px}
 .traffic-nav{gap:0}
 .traffic-page .traffic-nav .traffic-tabs{width:100%;gap:14px}
 .traffic-page .traffic-nav .traffic-tabs>button,.traffic-page .traffic-nav .traffic-tabs>button.active{padding:2px 1px 8px;min-height:34px}
}
@media(max-width:450px){
 .traffic-page .traffic-nav .traffic-tabs{gap:5px;justify-content:space-between}
 .traffic-page .traffic-nav .traffic-tabs>button{font-size:12px}
 .traffic-nav .traffic-rule{font-size:12px;padding:8px 0}
}
.traffic-page .traffic-form{margin:0}
.traffic-page .traffic-form-actions{justify-content:flex-end;flex-wrap:wrap}
.traffic-event-detail .traffic-payload{white-space:pre-wrap;overflow-wrap:anywhere}
.created-link{scroll-margin-top:88px;display:flex;flex-wrap:wrap;justify-content:space-between;align-items:center;gap:12px;padding:16px;background:var(--indigo-2);border:1px solid var(--indigo-5);border-radius:12px;overflow-wrap:anywhere;line-height:1.6;font-size:14px}
.created-link p{margin:4px 0;color:var(--ui-muted)}
.traffic-link-list .link-drama,.traffic-link-list .link-identity{white-space:normal;overflow-wrap:anywhere;min-width:145px;max-width:260px}
.link-suffix{display:none}
.traffic-page>.admin-card{container:linkPanel / inline-size}
@container linkPanel (max-width:1180px){
 .traffic-page .traffic-link-list,.traffic-link-list table,.traffic-link-list tbody{display:block;width:100%;min-width:0;max-height:none;overflow:visible}
 .traffic-link-list thead,.traffic-link-list .traffic-code{display:none!important}
 .traffic-link-list tr{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));align-items:start;gap:10px 12px;padding:15px 12px}
 .traffic-link-list tr+tr{border-top:1px solid var(--ui-line)}
 .traffic-page .traffic-link-list tr td{display:block;min-width:0;max-width:none;white-space:normal;overflow-wrap:anywhere;padding:0;border:0;font-size:13px}
 .traffic-link-list td:is(.link-identity,.link-drama,.link-actions,[colspan]){grid-column:1/-1}
 .traffic-link-list .link-identity strong{font-size:15px}
 .traffic-link-list .link-status small{text-wrap:balance}
 .traffic-link-list .link-suffix{display:inline;color:var(--ui-muted)}
 .traffic-link-list .traffic-actions{gap:8px}
 .traffic-link-list .traffic-actions button,.created-link .traffic-actions button{min-height:40px}
}
@media(max-width:550px){
 .traffic-link-list .traffic-actions{display:grid;grid-template-columns:repeat(6,minmax(0,1fr))}
 .traffic-link-list .traffic-actions button{grid-column:span 2}
 .traffic-link-list .traffic-actions button:nth-child(-n+2){grid-column:span 3}
}
</style>
