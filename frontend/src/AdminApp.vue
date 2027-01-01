<script setup>
import { allowedPanels } from './staff-access.js'
import { matchesCatalog, matchesEpisode, normalizeSearch, searchWords } from './catalog-search.js'
import { metricTone } from './admin-metrics.js'
import StudioTableFocus from './StudioTableFocus.vue'
import StudioDialog from './StudioDialog.vue'
import StudioInspector from './StudioInspector.vue'
import AdminCopy from './AdminCopy.vue'
import { useTitle } from '@vueuse/core'
import StudioThemePicker from './StudioThemePicker.vue'
import StudioLogin from './StudioLogin.vue'
import { restoreStudioTheme, saveStudioTheme, setStudioTheme } from './admin-theme.js'
import { useAdminConfirm } from './admin-confirm.js'
const askAdmin = useAdminConfirm()
import { adminBase, adminApiPath, isDemoAdmin } from './admin-routing.js'
import { orderContext, receiveOrder, sourceExpired } from './marketing-order.js'
import { provideTrafficDraft } from './traffic-draft.js'
import { adminReadTimeout, fetchAdminJson } from './admin-read.js'
import AdminDateRange from './AdminDateRange.vue'
import { adminDate } from './admin-time.js'
import { changedFilters, createSystemRead } from './system-query.js'
import SystemReadNotice from './SystemReadNotice.vue'
import AdminPagination from './AdminPagination.vue'
import { usePagination } from './use-pagination.js'
import SearchableSelect from './SearchableSelect.vue'
import { computed, defineAsyncComponent, onMounted, onUnmounted, provide, ref, watch } from 'vue'
import AdminPanelFinder from './AdminPanelFinder.vue'
import AdminConfirm from './AdminConfirm.vue'
import { Activity, Clapperboard, ListVideo, Search, LayoutGrid, Film, Tags, CloudUpload, FolderOpen, Users, CreditCard, ShieldCheck, ReceiptText, Megaphone, ChartNoAxesCombined, MessageSquareText, MonitorPlay, Settings2, ScrollText, LogOut, ArrowUpRight, PanelLeftClose, PanelLeftOpen } from '@lucide/vue'
import AdminIcon from './AdminIcon.vue'
import AdminSiteSwitcher from './AdminSiteSwitcher.vue'
import ImagePicker from './ImagePicker.vue'
import AdminLibraryPreview from './AdminLibraryPreview.vue'
import AdminAttribution from './AdminAttribution.vue'
import AdminUserActivity from './AdminUserActivity.vue'
import { imageUrl } from './image-url.js'
import { setCatalogTitles } from './catalog-titles.js'

import AdminPanelStatus from './AdminPanelStatus.vue'

// Only the selected workspace needs its feature code and scoped styles.
function panel(loader) {
  return defineAsyncComponent({
    loader, loadingComponent: AdminPanelStatus, errorComponent: AdminPanelStatus, delay: 150
  })
}
const MediaWorkspace = panel(() => import('./MediaWorkspace.vue'))
const SeriesStorage = panel(() => import('./SeriesStorage.vue'))
const AdminLogs = panel(() => import('./AdminLogs.vue'))
const AdminPlaybackQuality = panel(() => import('./AdminPlaybackQuality.vue'))
const AdminBotTraffic = panel(() => import('./AdminBotTraffic.vue'))
const AdminBilling = panel(() => import('./AdminBilling.vue'))
const AdminOrders = panel(() => import('./AdminOrders.vue'))
const AdminStripeMonitor = panel(() => import('./AdminStripeMonitor.vue'))
const AdminComments = panel(() => import('./AdminComments.vue'))
const AdminWatchAnalytics = panel(() => import('./AdminWatchAnalytics.vue'))
const loadMarketing = () => import('./MarketingAnalytics.vue')
const MarketingAnalytics = panel(loadMarketing)
const AdminTraffic = panel(() => import('./AdminTraffic.vue'))
const AdminAccess = panel(() => import('./AdminAccess.vue'))
const AdminTrafficAnalytics = panel(() => import('./AdminTrafficAnalytics.vue'))
const AdminOperators = panel(() => import('./AdminOperators.vue'))
const OperatorDashboard = panel(() => import('./OperatorDashboard.vue'))
const OperatorTraffic = panel(() => import('./OperatorTraffic.vue'))
const OperatorLibrary = panel(() => import('./OperatorLibrary.vue'))
const OperatorWatchAnalytics = panel(() => import('./OperatorWatchAnalytics.vue'))
const OperatorManagerAnalytics = panel(() => import('./OperatorManagerAnalytics.vue'))
const AdminHome = panel(() => import('./AdminHome.vue'))
const DisputeReview = panel(() => import('./DisputeReview.vue'))

const API_BASE = (import.meta.env.VITE_API_BASE || '').replace(/\/$/, '')
const workspaceKey='nova-admin-site'
const selectedSite=ref(sessionStorage.getItem(workspaceKey)||location.hostname.replace(/^www\./,''))
const siteOptions=ref([]),siteWorkspacesEnabled=ref(false)
const workspace=computed(()=>siteOptions.value.find(s=>s.key===selectedSite.value)||{key:selectedSite.value,name:'NOVA'})
const loginBrand = computed(() => selectedSite.value === 'glowsshort.com' ? 'GLOWS' :
  selectedSite.value === 'novadramasshort.com' ? 'NOVA' : import.meta.env.VITE_SITE_NAME || 'NOVA')
const homepage = computed(() => {
  const site = siteWorkspacesEnabled.value && siteOptions.value.find(s => s.key === selectedSite.value)
  return site && site.key !== location.hostname.replace(/^www\./, '') ? 'https://' + site.key + '/' : '/'
})
provide('adminSite',selectedSite)
function switchSite(value){
  if(busy.value||value===selectedSite.value||!siteOptions.value.some(s=>s.key===value))return
  sessionStorage.setItem(workspaceKey,value);location.reload()
}
const user = ref(null)
const booting = ref(true)
const bootFailure = ref('')
const catalogReady = ref(false)
const catalogLoading = ref(false)
const catalogError = ref('')
const allowed = ref(false)
const role = ref('')
const preferenceScope = ref('admin')
provide('adminPreferenceScope', preferenceScope)
const accessRole = access => access.role || (access.admin ? 'ADMIN' : '')
const isAdmin = computed(() => !!user.value && role.value === 'ADMIN')
provide('isAdmin', isAdmin)
const isOperator = computed(()=>role.value==='OPERATOR')
provide('catalogChineseFirst', isOperator)
const permissions = ref([])
const isStaff = computed(()=>role.value==='STAFF')
const can = key => isAdmin.value || permissions.value.includes(key) && permissions.value.includes(key.split('.')[0]+'.view')
provide('operatorPermission', can)
provideTrafficDraft(selectedSite, can, selectPanel, user)
const sourceOrder = ref(null)
const trafficReview = { last: null, watch: null }
provide('trafficReview', trafficReview)
const overview = ref({ dramaCount: 0, episodeCount: 0, activeJobs: 0 })
const dramas = ref([])
const jobs = ref([])
const activityUser = ref(null)
const tags = ref({ genres: [], tags: [] })
const taxonomyItems = ref([])
const taxonomyNames = ref({ GENRE: '', TAG: '' })
const queryPanel = new URLSearchParams(location.search).get('panel')
const extraPanels = ['taxonomy', 'upload', 'users', ...(isDemoAdmin()?[]:['access'])]
const routedPanels = ['marketing','watch','comments','orders','logs','home','traffic','storage','billing','operators']
function initialPanel() {
  if (extraPanels.includes(queryPanel) || queryPanel==='manager-analysis') return queryPanel
  if (!isDemoAdmin() && ['quality','bot-traffic','stripe-monitor'].includes(queryPanel)) return queryPanel
  if (!isDemoAdmin() && location.pathname==='/admin/disputes') return 'disputes'
  return routedPanels.find(name=>location.pathname.startsWith(adminBase+'/'+name)) || 'library'
}
const activePanel = ref(initialPanel())
const needsCatalog = computed(()=>!isOperator.value && !!activePanel.value && !['access','orders','stripe-monitor','quality','logs','bot-traffic','disputes','marketing','users','traffic','watch','comments','operators'].includes(activePanel.value))
const waitingForCatalog = computed(()=>needsCatalog.value && !catalogReady.value)
const libraryPreview = ref(null)
const selectedDrama = ref(null)
const editingDramaId = ref(null)
const editingEpisodeNumber = ref(null)
const blankDrama = () => ({ title: '', en: '', genre: '', description: '', image: '', rating: '0', status: '新剧', color: '#e7b67d', views: 0, likeBase: 0, favoriteBase: 0, tags: '' })
const blankEpisode = number => ({ number, title: '', videoUrl: '', sample: false })
const dramaForm = ref(blankDrama())
const episodeForm = ref(blankEpisode(1))
const catalogPane = ref(null), editor = ref(null)
function openEditor(kind, draft = {}) {
  error.value=''
  editor.value={kind,draft:{...draft},originalName:draft.display_name ?? ''}
}
let originalDrama, originalEpisode
async function dismissEditor(){
  if (busy.value || imageBusy.value) return
  const dirty = editor.value?.kind === 'drama' ? JSON.stringify(dramaPayload()) !== originalDrama :
    editor.value?.kind === 'episode' && JSON.stringify(episodeForm.value) !== originalEpisode
  if (dirty &&
      !await askAdmin('尚有未保存的修改，确定放弃吗？', '放弃修改', true)) return
  editor.value=null
  error.value=''
}
function editDrama(create=false) {
  if (create) dramaForm.value=blankDrama()
  else {
    const { episodes, episodeNumbers, ...fields }=currentDrama.value
    dramaForm.value={...blankDrama(),...fields,originalViews:fields.views,tags:parseTags(fields.tags).join(', ')}
  }
  originalDrama = JSON.stringify(dramaPayload())
  openEditor('drama',{id:create ? null : editingDramaId.value})
}
function openEpisode(ep) {
  if (ep) editEpisode(ep)
  else newEpisode()
  originalEpisode = JSON.stringify(episodeForm.value)
  openEditor('episode', { dramaId:editingDramaId.value, episodeId:ep?.id })
}
const dramaQuery = ref('')
const episodeQuery=ref(''),episodeSource=ref(''),episodeSample=ref(''),taxonomyQuery=ref(''),taxonomyUsage=ref('')
const userQuery = ref('')
const userStatusFilter = ref('')
const assignmentUser=ref(null),userAttribution=ref('')
const userKind=ref(''),userPaid=ref(''),userFrom=ref(''),userTo=ref('')
const missingAttribution = computed(() => userAttribution.value === 'missing')
const userFilters=()=>({q:userQuery.value.trim(),status:userStatusFilter.value,accountKind:userKind.value,paid:missingAttribution.value ? '' : userPaid.value,attribution:userAttribution.value,from:userFrom.value,to:userTo.value})
function queryUsers(){return searchUsers(1, userSize.value, userFilters())}
function clearUserFilters(){userQuery.value='';userStatusFilter.value='';userKind.value='';userPaid.value='';userAttribution.value='';userFrom.value='';userTo.value=''}
function resetUsers(){clearUserFilters();return queryUsers()}
const dramaGenre=ref(''),dramaTag=ref(''),dramaStatus=ref(''),dramaEpisodes=ref(''),dramaSort=ref('default')
const dramaStatuses=computed(()=>[...new Set(dramas.value.map(d=>d.status).filter(Boolean))])
function resetDramas(){dramaQuery.value='';dramaGenre.value='';dramaTag.value='';dramaStatus.value='';dramaEpisodes.value='';dramaSort.value='default'}
const busy = ref(false)
const userRead = createSystemRead(async (url, options) => {
  const result = await api(url, options)
  // A deletion may remove the last page. Resolve the fallback before displaying it.
  if (!options.signal.aborted && !result.items.length && result.total > 0 && result.page > 1) {
    const params = new URLSearchParams(url.split('?')[1])
    params.set('page', Math.ceil(result.total / result.pageSize))
    return api('/api/admin/search/users?' + params, options)
  }
  return result
}, args => '/api/admin/search/users?' + new URLSearchParams(args), { items: [], page: 1, pageSize: 20, total: 0 })
const users = computed(() => userRead.data.items)
const userSize = computed(() => userRead.data.pageSize)
const userPage = computed(() => userRead.data.page)
const userTotal = computed(() => userRead.data.total)
const appliedUsers = computed(() => userRead.applied || {})
const userFiltersChanged = computed(() => changedFilters(userFilters(), userRead.applied))
const userActionsBlocked = computed(() => busy.value || userRead.busy || userFiltersChanged.value || !!userRead.error)
watch(activePanel, panel => {
  if (panel !== 'users') userRead.clear()
}, { flush: 'sync' })
const usersLoading = computed(() => userRead.busy)
const imageBusy = ref(false)
const message = ref('')
const error = ref('')
const adminUsername = ref('')
const adminPassword = ref('')
const loginBusy = ref(false)
const adminPanels = [
  ...(isDemoAdmin()?[]:[{id:'access',name:'权限管理',icon:'shield',subtitle:'员工账号、角色和站点权限',eyebrow:'ACCESS CONTROL'}]),
  ...(isDemoAdmin()?[]:[{id:'quality',name:'播放质量监控',icon:'play',subtitle:'推广首集开播、首帧与卡顿表现',eyebrow:'PLAYBACK QUALITY'}]),
  {id:'marketing',name:'消耗与 ROI',icon:'target',subtitle:'录入投放消耗，分析首充 ROI、长期回款与批次表现。',eyebrow:'SPEND & RETURN ON INVESTMENT'},
  {id:'operators',name:'投手管理',icon:'users',subtitle:'管理投手子账户、分配推广链接，并查询每位投手的数据。',eyebrow:'MEDIA BUYERS & PERFORMANCE'},
  { id:'watch',name:'观看数据分析',icon:'play',subtitle:'查看短剧与分集的观看表现、用户观看时长和离开位置。',eyebrow:'AUDIENCE & PLAYBACK'},
  { id:'comments',name:'评论审核',icon:'comments',subtitle:'审核观众评论，只有通过审核的评论才公开展示。',eyebrow:'COMMENTS & MODERATION' },
  { id:'logs',name:'系统日志',icon:'clock',subtitle:'查询接口、任务与前端异常，管理日志和加密归档。',eyebrow:'SYSTEM LOGS & DIAGNOSTICS' },
  ...(isDemoAdmin()?[]:[{ id:'bot-traffic',name:'机器人拦截',icon:'shield',subtitle:'查看 Meta 机器人的拦截与放行记录：AI 抓取、冒充爬虫与真爬虫。',eyebrow:'BOT TRAFFIC & BLOCKING' }]),
  { id: 'home', name: '首页配置', icon: 'film', subtitle: '配置首页大图、推荐短剧、版块样式与展示顺序。', eyebrow: 'HOMEPAGE & RECOMMENDATIONS' },
  { id: 'traffic', name: '投流与归因', icon: 'target', subtitle: '管理推广链接与平台像素，追踪从访问到成交的每一步。', eyebrow: 'CAMPAIGNS & ATTRIBUTION' },
  { id: 'library', name: '片库管理', icon: 'film', subtitle: '管理每一部好故事，让精彩从这里开始。', eyebrow: 'CONTENT LIBRARY' },
  { id: 'taxonomy', name: '类型与标签', icon: 'tag', subtitle: '为故事整理类型与标签，让每一部短剧更容易被发现。', eyebrow: 'CATEGORIES & TAGS' },
  { id: 'upload', name: '上传与转码', icon: 'upload', subtitle: '上传你的下一部作品，查看视频处理进度。', eyebrow: 'MEDIA WORKSPACE' },
  { id: 'storage', name: '对象存储', icon: 'folder', subtitle: '按整部短剧整理云端视频，上传、绑定和生成剧集一处完成。', eyebrow: 'SERIES CLOUD LIBRARY' },
  { id: 'users', name: '用户管理', icon: 'users', subtitle: '查看观众资料，在这里管理用户与账户状态。', eyebrow: 'AUDIENCE' },
  ...(isDemoAdmin()?[]:[
    {id:'stripe-monitor',name:'Stripe 监控',icon:'card',subtitle:'查看账户余额、交易风险、回调和本站收款趋势。',eyebrow:'STRIPE MONITOR'},
    {id:'disputes',name:'Stripe 争议',icon:'shield',subtitle:'管理只读审核账号，查看争议处理说明与证据要求。',eyebrow:'DISPUTE REVIEW'}
  ]),
  { id: 'orders', name: '订单管理', icon: 'receipt', subtitle: '查询支付订单、分析充值与订阅数据，追踪每一笔成交。', eyebrow: 'ORDERS & REVENUE' },
  { id: 'billing', name: '套餐与付费规则', icon: 'clock', subtitle: '管理金币充值、时间订阅套餐与短剧付费规则。', eyebrow: 'PRODUCTS & MEMBERSHIP' },
]
const panels = computed(()=>isOperator.value?[
  {id:'my-traffic',name:'我的投流数据',icon:'target',subtitle:'查看自己的投放表现与成交数据。',eyebrow:'MY CAMPAIGNS & PERFORMANCE'},
  {id:'marketing',name:'消耗与 ROI',icon:'target',subtitle:'录入自己的投放消耗，查看首充 ROI 与 365 天回款。',eyebrow:'MY SPEND & RETURNS'},
  {id:'watch',name:'观看数据分析',icon:'play',subtitle:'查看全站短剧与分集的观看表现、观看时长和离开位置。',eyebrow:'AUDIENCE & PLAYBACK'},
  {id:'traffic',name:'投流与归因',icon:'target',subtitle:'管理自己的投流链接、产品与像素，查看共享配置。',eyebrow:'CAMPAIGNS & ATTRIBUTION'},
  {id:'library',name:'片库管理',icon:'film',subtitle:'查看短剧资料与分集信息。',eyebrow:'CONTENT LIBRARY'},
  {id:'manager-analysis',name:'管理者数据分析',icon:'users',subtitle:'集中查看管理员已分配的数据与功能。',eyebrow:'MANAGER ANALYTICS'}
].filter(p=>can(p.id+'.view')):isStaff.value ? allowedPanels(adminPanels,permissions.value) : adminPanels)
const theme = ref(restoreStudioTheme())
function selectTheme(value) {
  theme.value = value
  saveStudioTheme(value)
}
const compact = ref(false)
try { compact.value=localStorage.getItem('studio.compact')==='1' } catch {}
watch(compact, v => { try { localStorage.setItem('studio.compact',v?'1':'0') } catch {} })
const icons = {access:ShieldCheck,home:LayoutGrid, library:Film, taxonomy:Tags, upload:CloudUpload, storage:FolderOpen, users:Users, operators:Users, orders:ReceiptText, 'stripe-monitor':Activity, billing:CreditCard, disputes:ShieldCheck, traffic:Megaphone, marketing:ChartNoAxesCombined, comments:MessageSquareText, watch:MonitorPlay, quality:MonitorPlay, logs:ScrollText, 'bot-traffic':ShieldCheck, 'manager-analysis':ChartNoAxesCombined, 'my-traffic':ChartNoAxesCombined}
const groups = computed(() => {
  const sections = [
    ['内容管理', ['library','home','taxonomy','upload','storage','comments']],
    ['投放与分析', ['my-traffic','marketing','traffic','watch','quality','manager-analysis','operators']],
    ['交易与用户', ['orders','stripe-monitor','billing','disputes','users']],
    ['系统', ['access','logs','bot-traffic']]
  ]
  const remaining = new Map(panels.value.map(panel => [panel.id, panel]))
  const list = sections.map(([label, ids]) => ({ label, items: ids.map(id => {
    const panel = remaining.get(id)
    remaining.delete(id)
    return panel
  }).filter(Boolean) }))
  if (remaining.size) list.push({label:'其他',items:[...remaining.values()]})
  return list.filter(group => group.items.length)
})
const currentGroup = computed(()=>groups.value.find(group=>group.items.some(p=>p.id===activePanel.value))?.label)
const currentPanel = computed(() => panels.value.find(panel => panel.id === activePanel.value) || panels.value[0] || {name:'暂无可用菜单',subtitle:'请联系管理员分配工作台权限。'})
useTitle(() => loginBrand.value + ' Studio · ' + (user.value ? currentPanel.value.name : '后台登录'))
watch([activePanel,user,panels], () => {
  const nav = document.querySelector('.studio-nav')
  const current = nav?.querySelector('[aria-current="page"]')
  if (!current) return
  if (nav.scrollWidth > nav.clientWidth) nav.scrollLeft += current.getBoundingClientRect().left - nav.getBoundingClientRect().left - 12
  if (nav.scrollHeight > nav.clientHeight) {
    const delta = current.getBoundingClientRect().top - nav.getBoundingClientRect().top
    if (delta < 0 || delta + current.offsetHeight > nav.clientHeight) nav.scrollTop += delta - 30
  }
}, { flush:'post' })
const qualityLink = ref(null)
function locateQualityLink(record) {
  if (isOperator.value || activePanel.value!=='quality')return
  qualityLink.value={...record,site:selectedSite.value}
  selectPanel('traffic')
}
const uploadDramaId = ref(null)
function uploadForDrama() {
  if (!currentDrama.value) return
  const id = currentDrama.value.id
  selectPanel('upload')
  uploadDramaId.value = id
}
function selectPanel(id) {
  if(!panels.value.some(p=>p.id===id))return
  if (activePanel.value === 'my-traffic' && ['watch','manager-analysis'].includes(id) && trafficReview.last?.scope === preferenceScope.value) {
    const { from, to, dramaId } = trafficReview.last.filters
    trafficReview.watch = { from, to, dramaId }
  } else if (!['watch','manager-analysis'].includes(id)) trafficReview.watch = null
  if (id !== 'traffic') qualityLink.value = null
  if (id !== 'orders') sourceOrder.value = null
  if (id !== 'upload' || activePanel.value !== id) uploadDramaId.value = null
  if (activePanel.value !== id) window.scrollTo({top:0,behavior:'instant'})
  if (activePanel.value !== id) { editor.value=null; activityUser.value=null; assignmentUser.value=null }
  activePanel.value = id; message.value = ''; error.value = ''
  const paths={quality:adminBase+'?panel=quality',disputes:'/admin/disputes','manager-analysis':(adminBase + '?panel=manager-analysis'),'bot-traffic':(adminBase + '?panel=bot-traffic'),marketing:(adminBase + '/marketing'),watch:(adminBase + '/watch'),operators:(adminBase + '/operators'),'my-traffic':(adminBase + '/my-traffic'),comments:(adminBase + '/comments'),orders:(adminBase + '/orders'),billing:(adminBase + '/billing'),home:(adminBase + '/home'),traffic:(adminBase + '/traffic'),storage:(adminBase + '/storage'),logs:(adminBase + '/logs')}
  if(extraPanels.includes(id) || id==='stripe-monitor') history.replaceState({},'',adminBase+'?panel='+id)
  else if(paths[id]) history.replaceState({},'',paths[id])
  else if(id==='library') history.replaceState({},'',isOperator.value?(adminBase + '?panel=library'):adminBase)
  else if(['/admin/disputes',(adminBase + '/orders'),(adminBase + '/comments')].includes(location.pathname)) history.replaceState({},'',adminBase)
  if (id === 'users') queryUsers()
}
function posterFailed(event) { event.target.style.display = 'none' }
let csrfToken = null
let pollTimer
let polling = false

async function api(path, options = {}) {
  const method = options.method || 'GET'
  if (method !== 'GET' && !csrfToken) csrfToken = (await api('/api/auth/csrf')).token
  const useWorkspace = !isDemoAdmin() && path.startsWith('/api/admin/') && path !== '/api/admin/me'
  const headers = { ...(useWorkspace ? { 'X-Nova-Site': selectedSite.value } : {}), ...(isDemoAdmin() ? { 'X-Nova-Demo-Admin': '1' } : {}), ...(method !== 'GET' ? { 'X-XSRF-TOKEN': csrfToken } : {}), ...(options.headers || {}) }
  const { response, payload } = await fetchAdminJson(API_BASE + adminApiPath(path),
    { ...options, credentials: 'include', headers }, adminReadTimeout(path, method))
  if (!response.ok || payload.code !== 0) {
    if (response.status === 403) csrfToken = null
    const failure = new Error(payload.msg || payload.message || '请求失败 (' + response.status + ')')
    if(payload.traceId)failure.message+='（追踪编号：'+payload.traceId+'）'
    failure.status = response.status
    if ((response.status === 401 || (response.status === 403 && /会话已失效|请重新登录|需要管理员登录|Sign in to select a website/.test(payload.msg || payload.message || ''))) && allowed.value) {
      allowed.value = false; user.value = null; csrfToken = null
      failure.message = '后台会话已失效，请重新登录'
    }
    if (response.status === 403 && path !== '/api/admin/operator/permissions' && path !== '/api/admin/me') {
      void refreshPermissions(true)
    }
    throw failure
  }
  return payload.data
}
const jsonRequest = (method, value) => ({ method, headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(value) })
function parseTags(value) {
  if (Array.isArray(value)) return value
  try { const parsed = JSON.parse(value || '[]'); return Array.isArray(parsed) ? parsed : [] } catch { return [] }
}
function dramaPayload() {
  return { ...dramaForm.value, views: Number(dramaForm.value.views || 0), likeBase: Number(dramaForm.value.likeBase || 0), favoriteBase: Number(dramaForm.value.favoriteBase || 0), tags: [...new Set(dramaForm.value.tags.split(/[,，\n]/).map(v => v.trim()).filter(Boolean))] }
}
// The marketing search also matches translated names; this small index is
// sufficient there. Refresh it along with the catalog after a catalog mutation.
let titleRequest
function loadTitles() {
  if (!titleRequest) {
    const request = api('/api/admin/catalog-titles')
    titleRequest = request
    request.catch(()=>{ if (titleRequest===request) titleRequest=null })
  }
  return titleRequest
}
watch([user,activePanel], async ([owner,panel])=>{
  if (!owner) { titleRequest=null; return }
  if (isOperator.value || panel!=='marketing' || catalogReady.value) return
  try {
    const titles = await loadTitles()
    if (user.value===owner && !catalogReady.value) setCatalogTitles(titles)
  } catch (e) {
    if (user.value===owner && activePanel.value==='marketing') error.value=e.message
  }
})
// Report selectors need only compact dramas and translated titles. Jobs, library
// statistics and editing dictionaries must not block the reports themselves.
const needsDramaOptions = computed(() => !isOperator.value && (
  ['traffic','watch','comments','operators'].includes(activePanel.value) ||
  (activePanel.value === 'users' && !!assignmentUser.value)
))
const optionsError = ref('')
let optionsRequest
async function ensureDramaOptions() {
  const owner = user.value
  if (!owner || catalogReady.value || !needsDramaOptions.value) return
  optionsError.value = ''
  if (!optionsRequest) {
    optionsRequest = Promise.all([api(isStaff.value ? '/api/admin/drama-options' : '/api/admin/dramas?compact=true'), loadTitles()])
  }
  const request = optionsRequest
  try {
    const [catalog, translations] = await request
    if (user.value !== owner || optionsRequest !== request || catalogReady.value) return
    setCatalogTitles(translations)
    dramas.value = catalog.map(d => ({...d, chineseTitle: translations[d.id] || ''}))
  } catch (e) {
    if (owner !== user.value || request !== optionsRequest) return
    optionsRequest = null
    optionsError.value = '剧目选项暂未加载，其他数据仍可查看。'
  }
}
watch([user, needsDramaOptions], () => { void ensureDramaOptions() })

let catalogVersion = 0
async function loadCatalog(hydrate = false, initial = false) {
  const owner = user.value
  const version = ++catalogVersion
  const current = () => owner && owner === user.value && version === catalogVersion
  // A poll can finish after a publication change or a newer editor refresh.
  // Do not commit part of a response while the selected episodes are still pending.
  try {
    const [catalog, options, dictionary, stats, translations, initialJobs] = await Promise.all([
      api('/api/admin/dramas?compact=true'), api('/api/admin/tags'), api('/api/admin/taxonomy'), api('/api/admin/overview'),
      initial ? loadTitles() : api('/api/admin/catalog-titles'), initial && !isStaff.value ? api('/api/admin/jobs') : []
    ])
    if (!current()) return
    if (!initial && activePanel.value === 'library' && currentDrama.value?.episodes) {
      const row = catalog.find(d => d.id === editingDramaId.value)
      if (row && !Array.isArray(row.episodes)) {
        row.episodes = await api('/api/admin/dramas/' + row.id + '/episodes')
        if (!current()) return
        row.episodeNumbers = row.episodes.map(ep => ep.number)
      }
    }
    if (initial) jobs.value = initialJobs
    if (dramaTag.value && !dictionary.some(t=>t.kind==='TAG' && t.id===dramaTag.value)) dramaTag.value=''
    if (dramaGenre.value && !dictionary.some(t=>t.kind==='GENRE' && t.id===dramaGenre.value)) dramaGenre.value=''
    optionsError.value = ''
    setCatalogTitles(translations)
    dramas.value = catalog.map(d => ({ ...d, chineseTitle: translations[d.id] || '' }))
    tags.value = options
    taxonomyItems.value = dictionary
    overview.value = stats
    if (!catalog.some(d => d.id === selectedDrama.value)) selectedDrama.value = catalog[0]?.id ?? null
    if (editingDramaId.value && !catalog.some(d => d.id === editingDramaId.value)) startNewDrama()
    if (hydrate) chooseDrama(catalog.find(d => d.id === editingDramaId.value) || catalog[0])
  } catch (e) {
    if (current()) throw e
  }
}
// Allow direct entry into reports without fetching the entire drama list, jobs
// and taxonomy. Keep a single initial request for catalog consumers in this session.
async function ensureCatalog() {
  const owner = user.value
  if (!owner || !needsCatalog.value || catalogReady.value || catalogLoading.value) return
  catalogLoading.value = true
  catalogError.value = ''
  try {
    await loadCatalog(true,true)
    if (owner !== user.value) return
    catalogReady.value = true
  } catch (e) {
    if (owner === user.value) catalogError.value = e.message || '片库加载失败'
  } finally {
    if (owner === user.value) catalogLoading.value = false
  }
}
watch([user,needsCatalog], ([current]) => {
  if (current) { ensureCatalog(); return }
  trafficReview.last = trafficReview.watch = null
  uploadDramaId.value = null
  qualityLink.value = null
  sourceOrder.value = null
  permissionCheck = null
  permissions.value = []
  optionsRequest = null
  optionsError.value = ''
  catalogVersion++
  publicationUnknown.value = null
  titleRequest = null
  catalogReady.value = false
  catalogLoading.value = false
  catalogError.value = ''
  jobs.value = []
  dramas.value = []
  userRead.clear()
  clearUserFilters()
  activityUser.value = null
  assignmentUser.value = null
  editor.value = null
  setCatalogTitles({})
})

let permissionCheck
const permissionRevision = ref(0)
async function refreshPermissions(denied = false) {
  if (!user.value || booting.value) return
  if (permissionCheck?.user === user.value) {
    permissionCheck.denied ||= denied
    return
  }
  const check = { user: user.value, denied }
  permissionCheck = check
  try {
    if (!isOperator.value) {
      const access = await api('/api/admin/me')
      if (check.user !== user.value) return
      if (accessRole(access) !== role.value || (isStaff.value && JSON.stringify(access.staff) !== check.user.snapshot)) {
        user.value = null
        await load()
        if (user.value) message.value = '管理员已调整权限，工作台已更新。'
      }
      return
    }
    const [access, config] = await Promise.all([api('/api/admin/me'), api('/api/admin/operator/permissions')])
    if (check.user !== user.value) return
    if (access.role !== 'OPERATOR' || access.operator?.id !== check.user.operatorId) {
      user.value = null
      await load()
      return
    }
    const granted = config.granted
    if (granted.length === permissions.value.length && granted.every(key => permissions.value.includes(key))) return
    const reduced = permissions.value.some(key => !granted.includes(key))
    const affected = key => key.startsWith(activePanel.value + '.')
    const currentChanged = granted.some(key => affected(key) && !permissions.value.includes(key)) ||
      permissions.value.some(key => affected(key) && !granted.includes(key))
    permissions.value = granted
    if (reduced) trafficReview.last = trafficReview.watch = null
    if (currentChanged || activePanel.value === 'manager-analysis') permissionRevision.value++
    if (!panels.value.some(p => p.id === activePanel.value)) {
      if (panels.value.length) selectPanel(panels.value[0].id)
      else activePanel.value = ''
    }
    message.value = '管理员已调整权限，菜单和可用操作已更新。'
  } catch {
    if (check.user !== user.value) return
    if (check.denied) {
      if (isStaff.value) user.value.snapshot = ''
      permissions.value = []
      activePanel.value = ''
      trafficReview.last = trafficReview.watch = null
    }
    error.value = '暂时无法核实权限，请刷新工作台重试。'
  } finally {
    if (permissionCheck === check) permissionCheck = null
  }
}
function verifyOnReturn() {
  if (!document.hidden) void refreshPermissions()
}

async function load() {
  booting.value = true
  bootFailure.value = ''
  error.value = ''
  try {
    const access = await api('/api/admin/me')
    role.value = accessRole(access)
    preferenceScope.value=(isDemoAdmin()?'demo-':'')+(isStaff.value?'staff-'+access.staff.id:role.value==='OPERATOR'?'operator-'+access.operator.id:'admin')
    allowed.value = !!access.admin||role.value==='OPERATOR'||isStaff.value
    if (!allowed.value) { user.value = null; return }
    const linked = activePanel.value === 'orders' && new URLSearchParams(location.search).get('source') === 'marketing'
    const source = linked && (access.admin || isStaff.value) ? await receiveOrder(location.hash.slice(1)) : null
    if (linked && (!source?.site || !/^[a-z0-9.-]+$/i.test(source.site) || isOperator.value)) {
      bootFailure.value = sourceExpired
      return
    }
    if (!isDemoAdmin()) {
      const scope = await api('/api/admin/sites', source ? { headers: { 'X-Nova-Site': source.site } } : {})
      siteOptions.value = scope.items
      siteWorkspacesEnabled.value = scope.enabled
      if (source && (scope.enabled
          ? scope.current !== source.site || !scope.items.some(s => s.key === source.site)
          : selectedSite.value !== source.site)) {
        bootFailure.value = sourceExpired
        return
      }
      if (scope.enabled) {
        selectedSite.value = scope.current
        sessionStorage.setItem(workspaceKey, scope.current)
        preferenceScope.value += '-' + scope.current
      }
    }
    if (linked) {
      const context = orderContext(source, preferenceScope.value)
      if (!context || source.site !== selectedSite.value) {
        bootFailure.value = sourceExpired
        return
      }
      sessionStorage.setItem('nova-marketing-state-' + preferenceScope.value, JSON.stringify(context.state))
      sourceOrder.value = context.order
      history.replaceState({}, '', adminBase + '/orders')
    }
    if (isStaff.value) {
      const staff = access.staff
      const site = siteWorkspacesEnabled.value ? selectedSite.value : Object.keys(staff.permissions)[0]
      permissions.value = staff.permissions[site] || []
      const destination = panels.value.find(p => p.id===activePanel.value) ||
        panels.value.find(p => p.id==='library') || panels.value[0]
      if (!destination) activePanel.value=''
      user.value = {name:staff.name, roles:staff.roles[site]?.join(' · ') || '员工', snapshot:JSON.stringify(staff)}
      if (destination) selectPanel(destination.id)
      return
    }
    if(isOperator.value){const [p,t]=await Promise.all([api('/api/admin/operator/permissions'),api('/api/admin/catalog-titles')]);permissions.value=p.granted;setCatalogTitles(t)}
    // Defer panel mounting until the selected site and operator permissions are known.
    user.value = { operatorId: access.operator?.id, name: isOperator.value?access.operator.name:'管理员账户' }
    if(isOperator.value){dramas.value=[];jobs.value=[];userRead.clear();selectPanel(new URLSearchParams(location.search).get('panel')==='library'?'library':['traffic','watch','marketing','manager-analysis'].includes(activePanel.value)?activePanel.value:'my-traffic');if(!panels.value.some(p=>p.id===activePanel.value))activePanel.value=panels.value[0]?.id||'';return}
    if(!panels.value.some(p=>p.id===activePanel.value)) selectPanel('library')
    else if(activePanel.value==='users') queryUsers()
  } catch (e) {
    if (activePanel.value === 'orders' && new URLSearchParams(location.search).get('source') === 'marketing') {
      bootFailure.value = sourceExpired
    } else if (!e.status || e.status >= 500 || e.status === 429) {
      bootFailure.value = '工作台暂时无法加载，请检查网络后重试。'
    } else error.value = e.message
  } finally { booting.value = false }
}
async function login() {
  if (loginBusy.value) return
  if (!adminUsername.value.trim() || !adminPassword.value) { error.value = '请输入后台账号和密码'; return }
  loginBusy.value = true; error.value = ''; csrfToken = null
  try {
    await api('/api/admin/login', jsonRequest('POST', { username: adminUsername.value.trim(), password: adminPassword.value }))
    adminPassword.value = ''; await load()
  } catch (e) { error.value = e.message } finally { loginBusy.value = false }
}
async function action(work, success) {
  if (busy.value) return
  busy.value = true; error.value = ''; message.value = ''
  try { await work(); message.value = success } catch (e) { error.value = e.message } finally { busy.value = false }
}
function chooseDrama(drama) {
  if (imageBusy.value) return
  if (!drama) { startNewDrama(); return }
  selectedDrama.value = drama.id; editingDramaId.value = drama.id
  const { episodes, episodeNumbers, ...fields } = drama
  dramaForm.value = { ...blankDrama(), ...fields, tags: parseTags(drama.tags).join(', ') }
  newEpisode()
}
function startNewDrama() {
  if (imageBusy.value) return
  editingDramaId.value = null; dramaForm.value = blankDrama(); episodeForm.value = blankEpisode(1); editingEpisodeNumber.value = null
}
function appendTag(name) {
  const values = dramaPayload().tags
  if (!values.includes(name)) values.push(name)
  dramaForm.value.tags = values.join(', ')
}
async function saveDrama() {
  if (imageBusy.value) return
  if (!dramaForm.value.title.trim()) { error.value = '短剧标题不能为空'; return }
  const id = editor.value.draft.id
  await action(async () => {
    const result = await api(id ? '/api/admin/dramas/' + id : '/api/admin/dramas', jsonRequest(id ? 'PUT' : 'POST', dramaPayload()))
    editor.value=null
    editingDramaId.value = id || result.id
    await loadCatalog(true)
  }, id ? '短剧资料已更新' : '短剧已创建')
}
const publicationUnknown = ref(null)
async function changePublication(published, checkbox) {
  const row = currentDrama.value
  if (checkbox) checkbox.checked = row?.published !== false
  if (!row || busy.value || publicationUnknown.value === row.id) return
  const verb = published ? '上架' : '下架'
  if (!await askAdmin('确定在 ' + workspace.value.name + ' ' + verb + '《' + row.title + '》(#' + row.id + ') 吗？其他站点和共享片源不变。', '本站' + verb, !published)) return
  if (row.id !== currentDrama.value?.id) return
  await action(async () => {
    try {
      await api('/api/admin/dramas/' + row.id + '/publication', jsonRequest('PUT', { published }))
      row.published = published
    } catch (e) {
      try { await loadCatalog(false) } catch {
        publicationUnknown.value = row.id
        throw new Error('上架状态尚未确认，请重新读取后再操作。')
      }
      const actual = dramas.value.find(d=>d.id===row.id)
      throw new Error(e.message + '。已重读本站状态，' + (!actual ? '剧目不存在' : actual.published === false ? '当前已下架' : '当前已上架'))
    }
    await loadCatalog(false)
  }, '已在当前网站' + verb)
}
async function removeDrama(drama) {
  if (overview.value.sharedCatalog) return changePublication(false)
  if (busy.value || !drama || !(await askAdmin('确定删除《' + drama.title + '》及其剧集、收藏和观看进度吗？', '删除短剧', true))) return
  await action(async () => { await api('/api/admin/dramas/' + drama.id, { method: 'DELETE' }); startNewDrama(); await loadCatalog(true) }, '短剧已删除')
}
function newEpisode() {
  editingEpisodeNumber.value = null
  episodeForm.value = blankEpisode(Math.max(0, ...numbersFor(currentDrama.value)) + 1)
}
function editEpisode(ep) {
  editingEpisodeNumber.value = ep.number
  episodeForm.value = { episodeId: ep.id, number: ep.number, title: ep.title || '', videoUrl: ep.videoUrl || '', sample: !!ep.sample }
}
async function saveEpisode() {
  const id = editor.value?.draft?.dramaId
  if (currentDrama.value?.id !== id || (editingEpisodeNumber.value !== null && !episodeForm.value.episodeId)) {
    error.value = '当前剧集已变化，请重新选择'; return
  }
  if (!id || !Number.isInteger(episodeForm.value.number) || episodeForm.value.number < 1 || !episodeForm.value.title.trim() || !episodeForm.value.videoUrl.trim()) { error.value = '请填写正整数集数、剧集标题和视频地址'; return }
  if (editingEpisodeNumber.value === null && currentDrama.value.episodes.some(e => e.number === episodeForm.value.number)) { error.value = '该集数已经存在，请点击对应剧集的编辑按钮'; return }
  await action(async () => { await api('/api/admin/dramas/' + id + '/episodes/' + episodeForm.value.number, jsonRequest('PUT', episodeForm.value)); editor.value=null; await loadCatalog(); newEpisode() }, '剧集资料已保存')
}
async function removeEpisode(ep) {
  const row = currentDrama.value
  if (busy.value || !row || !ep.id) return
  const shared = !!overview.value.sharedCatalog
  const scope = shared ? (siteOptions.value.length > 1 ? siteOptions.value.map(s=>s.name).join('、') : 'NOVA、GLOWS') : workspace.value.name
  const note = shared ? '两站旧进度按原分集编号归档，重建同集从头播放。评论、观看会话、已购权益及原始媒体保留。仅想在本站隐藏时请改用本站下架。' : '本集观看进度及已结束的任务会一并移除，原始媒体保留。'
  if (!(await askAdmin('确定从 ' + scope + ' 删除《' + row.title + '》(#' + row.id + ') 第 ' + ep.number + ' 集「' + ep.title + '」吗？' + note, shared ? '删除共享剧集' : '删除剧集', true))) return
  if (currentDrama.value?.id !== row.id) return
  const query = new URLSearchParams({ episodeId:ep.id, shared })
  await action(async () => { await api('/api/admin/dramas/' + row.id + '/episodes/' + ep.number + '?' + query, { method: 'DELETE' }); await loadCatalog(); newEpisode() }, '剧集已删除')
}
async function addTaxonomy(kind) {
  await action(async () => { await api('/api/admin/taxonomy', jsonRequest('POST', { kind, name: taxonomyNames.value[kind] })); taxonomyNames.value[kind] = ''; await loadCatalog() }, '已添加')
}
async function saveTaxonomy(item) {
  await action(async () => { await api('/api/admin/taxonomy/' + item.id, jsonRequest('PUT', { name: item.name })); editor.value=null; await loadCatalog(true) }, '名称和短剧关联已更新')
}
async function removeTaxonomy(item) {
  if (busy.value || !(await askAdmin('确定删除「' + item.name + '」？短剧中的对应类型或标签会同步移除。', '删除分类', true))) return
  await action(async () => { await api('/api/admin/taxonomy/' + item.id, { method: 'DELETE' }); await loadCatalog(true) }, '已删除并移除关联')
}
function searchUsers(page = 1, size = userSize.value, filters = appliedUsers.value) {
  if (!user.value || activePanel.value !== 'users' || isOperator.value) return
  error.value = ''
  return userRead.run({ ...filters, size, page })
}
async function saveUser(item) {
  const expectedDisplayName = editor.value.originalName
  if (item.display_name === expectedDisplayName) { editor.value=null; return }
  await action(async () => {
    await api('/api/admin/users/' + encodeURIComponent(item.subject), jsonRequest('PUT', { displayName:item.display_name, expectedDisplayName }))
    editor.value=null
    await searchUsers(userPage.value)
  }, '昵称已保存，账号状态保持不变')
}
async function toggleUser(item) {
  const status = item.status === 'ACTIVE' ? 'DISABLED' : 'ACTIVE'
  const label = status === 'ACTIVE' ? '重新启用' : '禁用'
  if (busy.value || !await askAdmin('确认' + label + '观众「' + (item.display_name || '未设置昵称') + '」的账号？用户编号 ' + item.subject + '。本操作仅修改账号状态。',label+'账号',true)) return
  await action(async () => {
    await api('/api/admin/users/' + encodeURIComponent(item.subject), jsonRequest('PUT',{status,expectedStatus:item.status}))
    await searchUsers(userPage.value)
  }, '观众账号已'+label)
}
async function removeUser(item) {
  if (busy.value || !(await askAdmin('确定删除用户「' + item.display_name + '」及其收藏、观看进度？有财务记录的账户请使用禁用。', '删除用户', true))) return
  await action(async () => { await api('/api/admin/users/' + encodeURIComponent(item.subject), { method: 'DELETE' }); await searchUsers(userPage.value) }, '用户及其关联数据已删除')
}
function formatDate(value) {
  if (!value) return '—'
  return adminDate(value)
}
async function refreshJobs(refreshCatalog = true) {
  if (!allowed.value || isOperator.value || loginBusy.value || busy.value || polling) return
  polling = true
  const owner = user.value
  const version = catalogVersion
  try {
    const [newJobs, stats] = await Promise.all([api('/api/admin/jobs'), api('/api/admin/overview')])
    if (!allowed.value || loginBusy.value || busy.value || user.value !== owner || version !== catalogVersion) return
    const finished = newJobs.some(j => j.status === 'COMPLETED' && jobs.value.find(old => old.id === j.id)?.status !== 'COMPLETED')
    jobs.value = newJobs; overview.value = stats
    if (finished && refreshCatalog) await loadCatalog()
  } catch (e) { if (user.value === owner) error.value = e.message } finally { polling = false }
}
async function refreshStorage() { await Promise.all([loadCatalog(), refreshJobs(false)]) }
async function logout() {
  await action(async () => { await api('/api/admin/logout', { method: 'POST' }); user.value = null; allowed.value = false; csrfToken = null }, '已退出登录')
}
const activeJobs = computed(() => jobs.value.filter(j => ['UPLOADING', 'QUEUED', 'PROCESSING', 'DELETING'].includes(j.status)))
const currentDrama = computed(() => filteredDramas.value.find(d => d.id === editingDramaId.value))
const numbersFor = drama => drama?.episodeNumbers ?? drama?.episodes?.map(ep => ep.number) ?? []
const episodeLoadError = ref('')
let episodeRequest = 0
async function loadSelectedEpisodes() {
  const version = ++episodeRequest
  const drama = currentDrama.value
  episodeLoadError.value = ''
  if (!drama || activePanel.value !== 'library' || isOperator.value || Array.isArray(drama.episodes)) return
  try {
    const episodes = await api('/api/admin/dramas/' + drama.id + '/episodes')
    if (version !== episodeRequest || currentDrama.value !== drama) return
    drama.episodes = episodes
    drama.episodeNumbers = episodes.map(ep => ep.number)
    if (editingEpisodeNumber.value === null && editor.value?.kind!=='episode') newEpisode()
  } catch (e) {
    if (version === episodeRequest) episodeLoadError.value = e.message || '分集加载失败'
  }
}

const dramaIndex = computed(() => dramas.value.map(drama => {
  const tags = parseTags(drama.tags)
  const search = normalizeSearch([drama.id,drama.title,drama.chineseTitle,drama.en,drama.genre,...tags].join(' '))
  return { drama, tags, search }
}))
const filteredDramas = computed(() => {
  const words = searchWords(dramaQuery.value)
  const genre = taxonomyItems.value.find(t=>t.kind==='GENRE' && t.id===dramaGenre.value)?.name
  const tag = taxonomyItems.value.find(t=>t.kind==='TAG' && t.id===dramaTag.value)?.name
  const rows = dramaIndex.value.filter(({drama:d,tags,search}) =>
    matchesCatalog(search,words,d.id) && (!genre || d.genre===genre) &&
    (!tag || tags.includes(tag)) && (!dramaStatus.value || d.status===dramaStatus.value) &&
    (!dramaEpisodes.value || !!numbersFor(d).length === (dramaEpisodes.value==='yes'))
  ).map(item=>item.drama)
  return dramaSort.value==='new'?rows.sort((a,b)=>b.id-a.id):dramaSort.value==='views'?rows.sort((a,b)=>(b.views||0)-(a.views||0)):dramaSort.value==='title'?rows.sort((a,b)=>a.title.localeCompare(b.title)):rows
})
watch([currentDrama, activePanel], loadSelectedEpisodes)
const filteredEpisodes=computed(()=>(currentDrama.value?.episodes||[]).filter(e=>matchesEpisode(e,episodeQuery.value)&&(!episodeSource.value||Boolean(e.videoUrl)===(episodeSource.value==='yes'))&&(!episodeSample.value||Boolean(e.sample)===(episodeSample.value==='yes'))))
const dramaPager=usePagination(filteredDramas),episodePager=usePagination(filteredEpisodes)
const filteredTaxonomy=computed(()=>taxonomyItems.value.filter(t=>(!taxonomyQuery.value||t.name.toLowerCase().includes(taxonomyQuery.value.trim().toLowerCase()))&&(!taxonomyUsage.value||Boolean(t.usageCount)===(taxonomyUsage.value==='yes'))))
watch([episodeQuery,episodeSource,episodeSample],()=>episodePager.page.value=1)
watch([taxonomyQuery,taxonomyUsage],()=>{genrePager.page.value=1;tagPager.page.value=1})
const genrePager=usePagination(computed(()=>filteredTaxonomy.value.filter(v=>v.kind==='GENRE'))),tagPager=usePagination(computed(()=>filteredTaxonomy.value.filter(v=>v.kind==='TAG')))
const taxonomyPager=kind=>kind==='GENRE'?genrePager:tagPager
watch([dramaQuery,dramaGenre,dramaTag,dramaStatus,dramaEpisodes,dramaSort],()=>dramaPager.page.value=1)
watch(editingDramaId,()=>{episodePager.page.value=1;episodeQuery.value='';episodeSource.value='';episodeSample.value=''})
let pollingDisposed = false
function watchJobsHere() {
  return !isStaff.value && !pollingDisposed && !document.hidden && user.value && catalogReady.value &&
    (activeJobs.value.length > 0 || ['library', 'upload', 'storage'].includes(activePanel.value))
}
function scheduleJobCheck() {
  clearTimeout(pollTimer)
  if (watchJobsHere()) pollTimer = setTimeout(refreshOnReturn, activeJobs.value.length ? 5000 : 30000)
}
function refreshOnReturn() {
  clearTimeout(pollTimer)
  if (watchJobsHere()) void refreshJobs().finally(scheduleJobCheck)
}
watch(activePanel, refreshOnReturn)
watch([catalogReady, user, () => activeJobs.value.length > 0], scheduleJobCheck)
onMounted(() => {
  document.addEventListener('visibilitychange', refreshOnReturn)
  document.addEventListener('visibilitychange', verifyOnReturn)
  window.addEventListener('focus', verifyOnReturn)
  load()
  // Only warm the component. Its data requests still require an authorized mount.
  if (activePanel.value === 'marketing' && !navigator.connection?.saveData) {
    void loadMarketing().catch(() => {})
  }
})
onUnmounted(() => {
  userRead.clear()
  document.removeEventListener('visibilitychange', refreshOnReturn)
  document.removeEventListener('visibilitychange', verifyOnReturn)
  window.removeEventListener('focus', verifyOnReturn)
  setStudioTheme('day')
  pollingDisposed = true
  clearTimeout(pollTimer)
})
</script>


<template>
  <AdminConfirm />
  <AdminLibraryPreview ref="libraryPreview" :api="api" />
  <div class="admin-shell" lang="zh-CN" translate="no" :class="{ 'is-login': !user, 'dark-theme': theme !== 'day', 'studio-compact': compact && user, 'has-series-workspace': activePanel === 'storage' }">
    <aside v-if="user" class="studio-sidebar">
      <a :href="adminBase" class="studio-brand"><img src="/favicon.svg" alt="" /><div><b>{{ workspace.name }}<span> STUDIO</span></b><small>短剧内容管理平台</small></div></a>
      <AdminSiteSwitcher v-if="siteWorkspacesEnabled" :model-value="selectedSite" :sites="siteOptions" :disabled="busy" @update:model-value="switchSite" />
      <AdminPanelFinder :groups="groups" :active="activePanel" :icons="icons" @select="selectPanel" />
      <nav class="studio-nav" aria-label="后台导航">
        <section v-for="group in groups" :key="group.label" :aria-label="group.label">
          <div class="sidebar-label">{{ group.label }}</div>
          <button v-for="panel in group.items" :key="panel.id" type="button" :class="{ active: activePanel === panel.id }" :aria-current="activePanel === panel.id ? 'page' : undefined" :aria-label="panel.name" :title="panel.name" @click="selectPanel(panel.id)">
            <component :is="icons[panel.id] || Settings2" :size="18" :stroke-width="1.8" /><span>{{ panel.name }}</span>
          </button>
        </section>
      </nav>
      <div class="sidebar-bottom"><div class="sidebar-account"><span class="account-avatar">{{ (user.name || 'A').slice(0,1) }}</span><div><b>{{ user.name }}</b><small>{{ isOperator?'投手子账户':isStaff?user.roles:'超级管理员' }}</small></div><button aria-label="退出登录" title="退出登录" @click="logout"><LogOut :size="17" /></button></div></div>
    </aside>
    <main :key="preferenceScope" class="admin-workspace" :data-view="user ? activePanel : 'login'">
<header v-if="user || bootFailure || !booting || loginBusy" class="admin-header">
  <div v-if="user" class="studio-title">
    <button class="rail-toggle" type="button" :aria-label="compact?'展开导航':'收起导航'" :title="compact?'展开导航':'收起导航'" @click="compact=!compact"><component :is="compact ? PanelLeftOpen : PanelLeftClose" :size="19" /></button>
    <div class="studio-heading">
      <span v-if="currentGroup" class="studio-section">{{ currentGroup }}</span>
      <h1>{{ currentPanel.name }}</h1>
    </div>
  </div>
  <div v-else class="studio-login-brand"><img src="/favicon.svg" alt="" width="32" /> {{ loginBrand }} Studio</div>
  <div class="admin-actions">
    <StudioThemePicker :model-value="theme" @update:model-value="selectTheme" />
    <a :href="homepage" aria-label="返回前台" title="返回前台"><span>返回前台</span><ArrowUpRight :size="15" /></a><button v-if="user" class="mobile-logout" aria-label="退出登录" @click="logout"><LogOut :size="18" /></button></div>
</header>
<StudioLogin v-if="!user && !bootFailure && (!booting || loginBusy)"
  v-model:username="adminUsername" v-model:password="adminPassword"
  :busy="loginBusy" :error="error" @login="login" />
<AdminPanelStatus v-else-if="booting" message="正在打开工作台…" />
<AdminPanelStatus v-else-if="bootFailure && !user" :error="bootFailure" retryable @retry="load" />
    <template v-else>
      <div v-if="!isOperator && activePanel === 'library' && catalogReady" class="admin-stats metric-tiles">
        <div :data-metric="metricTone('volume', overview.dramaCount)"><span class="stat-icon"><AdminIcon name="film" :size="22" /></span><div><span>短剧作品</span><strong>{{ overview.dramaCount }}<small>部</small></strong></div></div>
        <div :data-metric="metricTone('income', overview.episodeCount)"><span class="stat-icon"><AdminIcon name="play" :size="22" /></span><div><span>已发布剧集</span><strong>{{ overview.episodeCount }}<small>集</small></strong></div></div>
        <div v-if="!isStaff" :data-metric="metricTone('warning', activeJobs.length)"><span class="stat-icon"><AdminIcon name="clock" :size="22" /></span><div><span>进行中任务</span><strong>{{ activeJobs.length }}<small>个</small></strong></div></div>
      </div>
<div class="studio-context" v-if="activePanel==='library' && isOperator">只读片库</div>
      <p v-if="message" class="admin-success global-message" role="status"><AdminIcon name="check" :size="18" />{{ message }}<button aria-label="关闭提示" @click="message=''">×</button></p><p v-if="error && !editor" class="admin-error global-message" role="alert"><AdminIcon name="alert" :size="18" />{{ error }}<button aria-label="关闭提示" @click="error=''">×</button></p>
      <div v-if="needsDramaOptions && optionsError && !catalogReady" class="admin-error" role="alert">
        {{ optionsError }} <button type="button" class="admin-secondary" @click="ensureDramaOptions">重新加载剧目</button>
      </div>
      <AdminPanelStatus v-if="waitingForCatalog" :error="catalogError" retryable message="正在加载片库…" @retry="ensureCatalog" />
      <p v-else-if="isStaff && !panels.some(p=>p.id===activePanel)" class="admin-alert">暂无可用菜单，请联系管理员核对站点与角色授权。</p>
      <AdminAccess v-else-if="activePanel==='access' && isAdmin && !isDemoAdmin()" :api="api" @operators="selectPanel('operators')" />
      <AdminTrafficAnalytics v-else-if="isStaff && activePanel==='traffic'" :api="api" :dramas="dramas" :products="[]" staff />
      <OperatorManagerAnalytics :key="'OperatorManagerAnalytics-' + permissionRevision" v-else-if="isOperator&&activePanel==='manager-analysis'&&can('manager-analysis.view')" :api="api" /><MarketingAnalytics :key="'MarketingAnalytics-' + permissionRevision" v-else-if="activePanel==='marketing'" :api="api" :operator="isOperator" /><OperatorWatchAnalytics :key="'OperatorWatchAnalytics-' + permissionRevision" v-else-if="isOperator&&activePanel==='watch'" :api="api" /><OperatorLibrary :key="'OperatorLibrary-' + permissionRevision" v-else-if="isOperator&&activePanel==='library'" :api="api" /><OperatorTraffic :key="'OperatorTraffic-' + permissionRevision" v-else-if="isOperator&&activePanel==='traffic'" :api="api" /><OperatorDashboard :key="'OperatorDashboard-' + permissionRevision" v-else-if="isOperator&&activePanel==='my-traffic'&&can('my-traffic.view')" :api="api" /><p v-else-if="isOperator" class="admin-alert">暂无可用数据模块，请联系管理员分配权限。</p><AdminOperators :site="workspace.name" v-else-if="activePanel==='operators'" :api="api" :dramas="dramas" /><section v-else-if="activePanel==='library'" class="library-layout">
        <aside class="admin-card drama-list"><div class="section-head"><h2 class="studio-panel-title"><Film :size="18" aria-hidden="true" />短剧目录</h2><button class="admin-secondary compact-button" aria-haspopup="dialog" :disabled="busy" v-if="can('library.create')" @click="editDrama(true)"><AdminIcon name="plus" :size="16" />新建</button></div><div class="catalog-search"><AdminIcon name="search" :size="17" /><input v-model="dramaQuery" aria-label="搜索短剧" placeholder="搜索短剧、类型、标签" /></div><div class="admin-filter-grid compact-filters"><label>类型<SearchableSelect v-model="dramaGenre" :options="[{value:'',label:'全部类型'},...taxonomyItems.filter(t=>t.kind==='GENRE').map(t=>({value:t.id,label:t.name}))]" /></label><label>标签<SearchableSelect v-model="dramaTag" :options="[{value:'',label:'全部标签'},...taxonomyItems.filter(t=>t.kind==='TAG').map(t=>({value:t.id,label:t.name}))]" /></label><label>剧集状态<SearchableSelect v-model="dramaStatus" :options="[{value:'',label:'全部状态'},...dramaStatuses.map(v=>({value:v,label:v}))]" /></label><label>片源<select v-model="dramaEpisodes"><option value="">全部片源</option><option value="yes">已有分集</option><option value="no">暂无分集</option></select></label><label>排序<select v-model="dramaSort"><option value="default">默认顺序</option><option value="new">最新添加</option><option value="views">播放量从高到低</option><option value="title">名称顺序</option></select></label><button class="admin-secondary" @click="resetDramas">重置</button></div><button v-for="drama in dramaPager.items.value" :key="drama.id" class="drama-item" :class="{selected:drama.id===editingDramaId}" @click="catalogPane?.reveal();chooseDrama(drama)"><span class="drama-thumbnail"><AdminIcon name="film" :size="19" /><img v-if="drama.image" :src="imageUrl(drama.image)" alt="" loading="lazy" referrerpolicy="no-referrer" @error="posterFailed" /></span><span class="drama-list-copy"><span>{{ drama.title }}<template v-if="drama.chineseTitle && drama.chineseTitle !== drama.title">（{{ drama.chineseTitle }}）</template></span><small>{{ drama.genre || '未分类' }} · {{ numbersFor(drama).length }} 集</small></span><span class="selection-dot" aria-hidden="true"></span></button><p v-if="!filteredDramas.length" class="admin-hint">没有匹配的短剧</p><AdminPagination v-model:page="dramaPager.page.value" v-model:size="dramaPager.size.value" :total="filteredDramas.length" /></aside>
        <StudioInspector ref="catalogPane" :title="currentDrama?.title || '短剧详情'">
        <div class="library-main">
          <section v-if="currentDrama" class="admin-card drama-summary">
            <div class="section-head">
              <h2 class="studio-panel-title"><Clapperboard :size="18" aria-hidden="true" />短剧资料</h2>
              <div class="catalog-actions">
                <button type="button" class="admin-secondary" :disabled="busy" aria-haspopup="dialog" v-if="can('library.edit')" @click="editDrama()"><AdminIcon name="edit" :size="15" />编辑短剧</button>
                <button type="button" class="admin-secondary" :disabled="busy" v-if="!isStaff" @click="uploadForDrama">为本剧上传</button>
                <button v-if="!isStaff && (!overview.sharedCatalog || currentDrama.published !== false)" type="button" class="danger-link" :disabled="busy || publicationUnknown===currentDrama.id" @click="removeDrama(currentDrama)"><AdminIcon name="trash" :size="15" />{{ overview.sharedCatalog ? '本站下架' : '删除短剧' }}</button>
              </div>
            </div>
            <div v-if="overview.sharedCatalog" class="publication-scope"><span>两站共用剧目资料、视频和互动数量。播放量与上架状态按本站统计。</span><button v-if="publicationUnknown===currentDrama.id" class="admin-secondary" :disabled="busy" @click="action(async()=>{await loadCatalog(false);publicationUnknown=null},'已刷新上架状态')">状态待确认，重新读取</button><label v-else-if="editingDramaId && can('library.publish')">本站上架 <input type="checkbox" :checked="currentDrama?.published !== false" :disabled="busy" @change="changePublication($event.target.checked, $event.target)" /></label><span v-else>{{currentDrama.published===false?'本站已下架':'本站已上架'}}</span></div>
            <div class="drama-preview"><span class="preview-poster"><AdminIcon name="film" :size="28" /><img v-if="currentDrama.image" :key="currentDrama.image" :src="imageUrl(currentDrama.image)" alt="短剧海报预览" referrerpolicy="no-referrer" @error="posterFailed" /></span><div><span class="preview-label">作品资料</span><h3>{{ currentDrama.title || '你的下一部好故事' }}</h3><p>{{ currentDrama.en || '暂无英文标题' }}</p><span class="preview-badge">{{ currentDrama.genre || '未分类' }}</span><span class="preview-episodes">{{ numbersFor(currentDrama).length }} 集</span></div></div>
            <dl class="catalog-facts">
              <div v-for="[name,value] in [['短剧编号',currentDrama.id],['展示角标',currentDrama.status],['评分',currentDrama.rating],['播放量',currentDrama.views],['点赞展示基数',currentDrama.likeBase],['收藏展示基数',currentDrama.favoriteBase]]" :key="name">
                <dt>{{ name }}</dt><dd>{{ value ?? '—' }}</dd>
              </div>
            </dl>
            <p class="admin-hint">{{ parseTags(currentDrama.tags).join(' · ') || '暂无标签' }}</p>
            <p class="catalog-description">{{ currentDrama.description || '暂无简介' }}</p>
          </section>
          <section v-else-if="dramas.length" class="admin-card"><p class="admin-hint" role="status">{{filteredDramas.length ? '请从当前筛选结果重新选择短剧。' : '没有匹配的短剧，请调整筛选条件。'}}</p></section>
          <section v-else class="admin-card"><p class="admin-hint">暂无短剧资料</p><button class="admin-primary" v-if="can('library.create')" @click="editDrama(true)">新增短剧</button></section>
          <StudioDialog v-if="editor?.kind==='drama'" :title="editor.draft.id ? '编辑短剧' : '新增短剧'"
            size="wide" stable :locked="busy || imageBusy" :error="error" @close="dismissEditor">
            <form class="admin-card drama-edit-card" @submit.prevent="saveDrama">
              <div class="drama-preview"><span class="preview-poster"><AdminIcon name="film" :size="28" /><img v-if="dramaForm.image" :key="dramaForm.image" :src="imageUrl(dramaForm.image)" alt="短剧海报预览" referrerpolicy="no-referrer" @error="posterFailed" /></span><div><span class="preview-label">作品预览</span><h3>{{ dramaForm.title || '你的下一部好故事' }}</h3><p>{{ dramaForm.en || '完善作品资料，开启新的精彩。' }}</p><span class="preview-badge">{{ dramaForm.genre || '未分类' }}</span><span class="preview-episodes">{{ editor.draft.id ? numbersFor(currentDrama).length : 0 }} 集</span></div></div><div class="form-grid"><label>中文标题<input v-model="dramaForm.title" maxlength="120" required /></label><label>英文标题<input v-model="dramaForm.en" maxlength="160" /></label><label>类型/题材<SearchableSelect v-model="dramaForm.genre" :options="[{ value: '', label: '未分类' }, ...tags.genres.map(v => ({ value: v, label: v }))]" placeholder="未分类" search-placeholder="搜索类型…" aria-label="类型/题材" /></label><label>展示角标<input v-model="dramaForm.status" placeholder="新剧 / 精选" maxlength="30" /></label><label>评分<input v-model="dramaForm.rating" type="number" min="0" max="10" step="0.1" /></label><label>播放量<input v-model.number="dramaForm.views" type="number" min="0" step="1" /></label><label>点赞展示基数<input v-model.number="dramaForm.likeBase" type="number" min="0" max="1000000000000" step="1" /></label><label>收藏展示基数<input v-model.number="dramaForm.favoriteBase" type="number" min="0" max="1000000000000" step="1" /></label><p class="wide">前台数量 = 展示基数 + 真实账号互动数量。修改基数不会清除用户点赞或收藏。</p><ImagePicker v-model="dramaForm.image" class="wide" :api="api" :disabled="busy" @busy="imageBusy = $event" /><label class="wide">标签（逗号分隔）<input v-model="dramaForm.tags" placeholder="高甜，反转，救赎" /></label><div class="wide tag-chips"><button v-for="v in tags.tags" :key="v" type="button" :class="{ active: dramaPayload().tags.includes(v) }" :aria-pressed="dramaPayload().tags.includes(v)" @click="appendTag(v)">{{ v }}</button></div><label>主题色<input v-model="dramaForm.color" type="color" /></label><label class="wide">简介<textarea v-model="dramaForm.description" rows="3" /></label></div><div class="form-footer"><span>{{ editor.draft.id ? "仅更新当前短剧资料" : "保存后可继续添加剧集" }}</span><button class="admin-primary" :disabled="busy || imageBusy"><AdminIcon name="save" :size="17" />{{ busy ? '保存中…' : '保存短剧' }}</button></div>
            </form>
          </StudioDialog>
          <section v-if="editingDramaId && currentDrama && !currentDrama.episodes" class="admin-card" aria-live="polite">
            <p v-if="episodeLoadError" class="admin-error">{{ episodeLoadError }} <button type="button" class="admin-secondary" @click="loadSelectedEpisodes">重试</button></p>
            <p v-else class="admin-hint">正在加载分集…</p>
          </section>
          <section v-else-if="editingDramaId && currentDrama" class="admin-card"><div class="section-head"><div><h2 class="studio-panel-title"><ListVideo :size="18" aria-hidden="true" />剧集管理 <span class="count-pill">{{ currentDrama.episodes.length }}</span></h2></div><button class="admin-secondary" aria-haspopup="dialog" :disabled="busy" v-if="!isStaff" @click="openEpisode()"><AdminIcon name="plus" :size="16" /> 新增剧集</button></div><div class="admin-filter-grid"><label>集数 / 标题<input v-model="episodeQuery" placeholder="搜索分集" /></label><label v-if="!isStaff">片源<select v-model="episodeSource"><option value="">全部片源</option><option value="yes">已配置</option><option value="no">未配置</option></select></label><label>试看标记<select v-model="episodeSample"><option value="">全部分集</option><option value="yes">试看</option><option value="no">非试看</option></select></label><button class="admin-secondary" @click="episodeQuery='';episodeSource='';episodeSample=''">重置</button></div><p v-if="currentDrama.episodes.length&&!filteredEpisodes.length" class="admin-hint">没有符合条件的分集</p><p v-if="!currentDrama.episodes?.length" class="admin-hint">{{ isStaff?'暂无剧集。':'暂无剧集，上传视频或新增剧集即可开始。' }}</p><div v-for="ep in episodePager.items.value" :key="ep.number" class="episode-row"><div class="episode-info"><span class="episode-index">{{ String(ep.number).padStart(2, '0') }}</span><div><b>第 {{ ep.number }} 集</b><span>{{ ep.title }}</span></div></div><div><button v-if="can('library.preview')" @click="libraryPreview?.open(currentDrama, ep.number)">后台观看</button><button :disabled="busy" aria-haspopup="dialog" v-if="!isStaff" @click="openEpisode(ep)"><AdminIcon name="edit" :size="15" />编辑</button><button class="danger-link" :disabled="busy" v-if="!isStaff" @click="removeEpisode(ep)"><AdminIcon name="trash" :size="15" />删除</button></div></div><AdminPagination v-model:page="episodePager.page.value" v-model:size="episodePager.size.value" :total="filteredEpisodes.length" />
            <StudioDialog v-if="editor?.kind==='episode'" :title="editingEpisodeNumber===null ? '新增剧集' : '编辑剧集'"
              :subtitle="currentDrama.title+' (#'+currentDrama.id+')'" :locked="busy" :error="error" @close="dismissEditor">
              <form class="studio-form episode-draft" @submit.prevent="saveEpisode">
                <label>集数<input v-model.number="episodeForm.number" :disabled="editingEpisodeNumber!==null" type="number" min="1" step="1" required /></label>
                <label>标题<input v-model="episodeForm.title" maxlength="160" required /></label>
                <label class="wide">视频地址<input v-model="episodeForm.videoUrl" maxlength="2048" placeholder="/api/media/..." required /></label>
                <label class="check-label wide"><input v-model="episodeForm.sample" type="checkbox" /> 示例片源</label>
                <div class="studio-form-actions wide">
                  <button class="admin-secondary" type="button" :disabled="busy" @click="dismissEditor">取消</button>
                  <button class="admin-primary" :disabled="busy">保存剧集</button>
                </div>
              </form>
            </StudioDialog>
          </section>
        </div>
        </StudioInspector>
      </section>
      <section v-else-if="activePanel==='taxonomy'" class="taxonomy-grid"><div class="admin-filter-grid" style="grid-column:1/-1;margin:0"><label>类型 / 标签名称<input v-model="taxonomyQuery" placeholder="搜索类型或标签" /></label><label>关联状态<select v-model="taxonomyUsage"><option value="">全部关联状态</option><option value="yes">已关联短剧</option><option value="no">未关联短剧</option></select></label><button class="admin-secondary" @click="taxonomyQuery='';taxonomyUsage=''">重置</button></div>
        <section v-for="kind in [{id:'GENRE',name:'类型 / 题材'},{id:'TAG',name:'标签'}]" :key="kind.id" class="admin-card"><div class="section-head"><div><h2 class="studio-panel-title"><component :is="kind.id==='GENRE' ? FolderOpen : Tags" :size="18" aria-hidden="true" />{{ kind.name }}</h2></div><span class="studio-count">{{ taxonomyPager(kind.id).total.value }} 项</span></div><form v-if="can('taxonomy.manage')" class="taxonomy-add" @submit.prevent="addTaxonomy(kind.id)"><input v-model="taxonomyNames[kind.id]" maxlength="40" placeholder="输入新名称" required /><button class="admin-secondary" :disabled="busy"><AdminIcon name="plus" :size="16" /> 添加</button></form><p class="admin-hint">{{ isStaff?'类型与标签用于整理短剧资料。':'重命名会同步更新短剧；删除会移除短剧中的对应类型或标签。' }}</p><div v-for="item in taxonomyPager(kind.id).items.value" :key="item.id" class="taxonomy-row"><strong class="taxonomy-name">{{ item.name }}</strong><span class="usage-badge">{{ item.usageCount }} 部短剧</span><button class="admin-secondary" :disabled="busy" aria-haspopup="dialog" v-if="can('taxonomy.manage')" @click="openEditor('taxonomy',item)">编辑</button><button class="danger-link" :disabled="busy" v-if="!isStaff" @click="removeTaxonomy(item)"><AdminIcon name="trash" :size="15" />删除</button></div><p v-if="!taxonomyPager(kind.id).total.value" class="admin-hint">暂无内容</p><AdminPagination v-model:page="taxonomyPager(kind.id).page.value" v-model:size="taxonomyPager(kind.id).size.value" :total="taxonomyPager(kind.id).total.value" /></section>
      </section>
      <SeriesStorage v-else-if="activePanel === 'storage'" :api="api" :dramas="dramas" :tags="tags" @refresh="refreshStorage" />
      <MediaWorkspace v-else-if="activePanel === 'upload'" :api="api" mode="upload" :initial-drama-id="uploadDramaId" :site="selectedSite" :dramas="dramas" :jobs="jobs" @refresh="refreshJobs" />
      <AdminBilling v-else-if="isAdmin && activePanel === 'billing'" :api="api" :dramas="dramas" :workspace-site="siteWorkspacesEnabled ? selectedSite : ''" />
      <DisputeReview v-else-if="activePanel==='disputes' && isAdmin && !isDemoAdmin()" admin :api="api" />
      <AdminOrders v-else-if="activePanel === 'orders'" :api="api" :source-order="sourceOrder" />
      <AdminStripeMonitor v-else-if="activePanel==='stripe-monitor' && isAdmin && !isDemoAdmin()"
        :key="selectedSite" :api="api" :site="workspace.name" :night="theme !== 'day'" @navigate="selectPanel" />
      <AdminWatchAnalytics v-else-if="activePanel === 'watch'" :api="api" :dramas="dramas" />
      <AdminComments v-else-if="activePanel === 'comments'" :api="api" :dramas="dramas" />
      <AdminTraffic v-else-if="activePanel === 'traffic'" :api="api" :dramas="dramas" :quality-link="qualityLink" />
      <AdminHome v-else-if="activePanel === 'home'" :homepage="homepage" :api="api" :dramas="dramas" :tags="tags" />
      <AdminLogs v-else-if="activePanel==='logs'" :api="api" />
      <AdminPlaybackQuality v-else-if="activePanel==='quality' && !isOperator && !isDemoAdmin()" :key="selectedSite" :api="api" :site="workspace.name" @locate-link="locateQualityLink" />
      <AdminBotTraffic v-else-if="activePanel==='bot-traffic'" :api="api" />
      <section v-else class="admin-card users-panel"><div class="section-head"><div><h2 class="studio-panel-title"><Users :size="18" aria-hidden="true" />用户管理 <span class="studio-count">{{ Number(userTotal || 0).toLocaleString('zh-CN') }} 人</span></h2><p class="admin-hint">注册归属以建号时的有效广告点击为准。游客首次结账单独记录。</p></div></div><form class="admin-filter-grid" @submit.prevent="queryUsers"><label>昵称 / 邮箱 / 用户编号 / 完整订单号<input v-model="userQuery" maxlength="255" placeholder="可粘贴完整订单号" /></label><label>账户状态<select v-model="userStatusFilter"><option value="">全部状态</option><option value="ACTIVE">正常</option><option value="DISABLED">已禁用</option></select></label><label>账户类型<select v-model="userKind"><option value="">全部类型</option><option value="GUEST">游客</option><option value="EMAIL">邮箱</option><option value="GOOGLE">Google</option></select></label><label>付费状态<select :value="missingAttribution ? 'live' : userPaid" :disabled="missingAttribution" @change="userPaid=$event.target.value"><option value="">全部用户</option><option value="live">仅正式到账</option><option value="yes">有成功订单（含沙盒和模拟）</option><option value="no">无成功订单（含测试）</option></select></label><label>投手归属<select v-model="userAttribution" @change="queryUsers"><option value="">全部来源</option><option value="missing">未归因付费用户</option><option value="manual">人工归属</option></select></label><AdminDateRange v-model:from="userFrom" v-model:to="userTo" label="注册日期" :disabled="usersLoading" optional @change="queryUsers" /><button class="admin-primary" :disabled="usersLoading"><Search :size="15" aria-hidden="true" />查询</button><button type="button" class="admin-secondary" :disabled="usersLoading" @click="resetUsers">重置</button></form><StudioTableFocus adaptive title="用户列表" :page="userPage" :total="userTotal" :error="error">
      <SystemReadNotice :query="userRead" label="用户列表" />
      <p v-if="userFiltersChanged && !usersLoading && !userRead.error" class="admin-hint" role="status">筛选已修改，请查询后再翻页或操作用户。</p>
      <div class="table-wrap"><table><thead><tr><th>用户</th><th>邮箱</th><th>账户类型</th><th>投手归因</th><th>状态</th><th>注册 / 首次结账时间</th><th>操作</th></tr></thead><tbody><tr v-for="item in users" :key="item.subject"><td><div class="member-cell"><span class="member-avatar">{{ (item.display_name || 'U').slice(0,1).toUpperCase() }}</span><div><strong>{{ item.display_name || '未设置昵称' }}</strong><small>{{ item.subject }}</small><small v-if="item.paid_environments">成功订单 · {{ item.paid_environments }}</small></div></div></td><td>{{ item.email || '—' }}<AdminCopy :value="item.email" label="邮箱"/></td><td>{{ ({ GUEST: '游客', EMAIL: '邮箱注册', GOOGLE: 'Google' })[item.account_kind] || item.account_kind }}</td><td><div v-if="item.account_kind!=='GUEST'">{{ item.attribution==='manual' ? '人工归属' : '正式注册' }} · {{ item.registration_operator_name || (item.registration_traffic_id ? '未分配' : '未归因') }}<small v-if="Number(item.registration_inferred)">根据注册前访问推断</small></div><small v-if="item.registration_traffic_id && item.attribution!=='manual'">注册链接 · {{ item.registration_traffic_id }}</small><div>最近有效点击 · {{ item.active_operator_name || '—' }}</div><small v-if="item.attribution!=='manual'">首次来源 · {{ item.owner_name || '—' }}</small><button v-if="!isStaff && item.attribution==='manual'" :disabled="userActionsBlocked" @click="assignmentUser=item">人工归属 · 记录</button><button v-else-if="!isStaff && !item.attribution && appliedUsers.attribution==='missing' && item.account_kind!=='GUEST'" @click="assignmentUser=item" :disabled="userActionsBlocked">人工归属</button><small v-else-if="!isStaff && !item.attribution && appliedUsers.attribution==='missing'">待注册</small></td><td><span :class="['user-status', item.status.toLowerCase()]">{{ item.status==='ACTIVE' ? '正常' : '已禁用' }}</span></td><td><div v-if="item.account_kind!=='GUEST'">注册 · {{ formatDate(item.formal_at) }}</div><small v-if="item.account_kind==='GUEST' || (item.registered_at && new Date(item.registered_at).getTime() < new Date(item.formal_at).getTime())">首次结账 · {{ formatDate(item.registered_at) }}</small></td><td class="user-row-actions"><button :disabled="userActionsBlocked" aria-haspopup="dialog" v-if="can('users.activity')" @click="activityUser = item">行为</button><button :disabled="userActionsBlocked" aria-haspopup="dialog" v-if="can('users.rename')" @click="openEditor('user',item)">改昵称</button><button :disabled="userActionsBlocked" aria-haspopup="dialog" v-if="can('users.status')" @click="toggleUser(item)">{{ item.status==='ACTIVE'?'禁用':'重新启用' }}</button><button class="danger-link" :disabled="userActionsBlocked" v-if="!isStaff" @click="removeUser(item)"><AdminIcon name="trash" :size="15" />删除</button></td></tr><tr v-if="!users.length"><td colspan="7" class="admin-hint">{{ usersLoading ? '正在加载…' : userRead.error ? '用户列表暂不可用' : '没有匹配的用户' }}</td></tr></tbody></table></div><AdminPagination :page="userPage" :size="userSize" :total="userTotal" :busy="userActionsBlocked" @update:page="searchUsers($event)" @update:size="searchUsers(1,$event)" />
      </StudioTableFocus></section>
    </template>
      <StudioDialog v-if="activePanel==='users' && editor?.kind==='user'" title="修改观众昵称" size="small"
        :subtitle="editor.draft.email || editor.draft.subject" :error="error" :locked="busy" @close="dismissEditor">
        <form class="studio-form" @submit.prevent="saveUser(editor.draft)">
          <label>用户昵称<input v-model="editor.draft.display_name" maxlength="255" /></label>
          <p class="admin-hint">仅保存昵称。禁用和重新启用须在用户列表单独确认。</p>
          <div class="studio-form-actions">
            <button type="button" class="admin-secondary" :disabled="busy" @click="dismissEditor">取消</button>
            <button class="admin-primary" :disabled="busy">保存昵称</button>
          </div>
        </form>
      </StudioDialog>
      <StudioDialog v-if="activePanel==='taxonomy' && editor?.kind==='taxonomy'" :title="editor.draft.kind==='GENRE'?'编辑类型':'编辑标签'"
        size="small" :error="error" :locked="busy" @close="dismissEditor">
        <form class="studio-form" @submit.prevent="saveTaxonomy(editor.draft)">
          <label>名称<input v-model="editor.draft.name" maxlength="40" required /></label>
          <p class="studio-dialog-note">重命名将同步更新 {{ editor.draft.usageCount || 0 }} 部关联短剧。</p>
          <div class="studio-form-actions">
            <button type="button" class="admin-secondary" :disabled="busy" @click="dismissEditor">取消</button>
            <button class="admin-primary" :disabled="busy">保存名称</button>
          </div>
        </form>
      </StudioDialog>
      <AdminAttribution v-if="assignmentUser && activePanel==='users'" :user="assignmentUser" :dramas="dramas" :api="api" @close="assignmentUser=null" @assigned="assignmentUser=null;message='已记录人工归属';searchUsers(userPage)" />
      <AdminUserActivity v-if="activityUser && activePanel === 'users'" :key="activityUser.subject" :api="api" :user="activityUser" @close="activityUser = null" />
    </main>
  </div>
</template>
<style src="./admin.css"></style>
<style src="./studio-ui.css"></style>

<style src="./studio-popups.css"></style>
<style src="./studio-theme.css"></style>
<style src="./studio-design.css"></style>
<style src="./studio-metrics.css"></style>
<style src="./studio-tables.css"></style>
