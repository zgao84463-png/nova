<script setup>
import StudioTableFocus from './StudioTableFocus.vue'
import StudioDialog from './StudioDialog.vue'
import { Users, UserRoundPlus, ShieldAlert } from '@lucide/vue'
import { adminDate } from './admin-time.js'
import { computed, onMounted, reactive, ref } from 'vue'
import AdminPagination from './AdminPagination.vue'
import AdminTrafficAnalytics from './AdminTrafficAnalytics.vue'
import SearchableSelect from './SearchableSelect.vue'
import OperatorPermissionEditor from './OperatorPermissionEditor.vue'
import OperatorPermissionFields from './OperatorPermissionFields.vue'
import { useAdminConfirm } from './admin-confirm.js'
import { assignmentMessage } from './operator-assignment.js'
import { changedFilters, createSystemRead, emptyPage, queryUrl } from './system-query.js'
import { permissionSummary, readOnlyPermissions } from './operator-permissions.js'

const props = defineProps({api:Function,dramas:Array,site:String})
const confirmAction = useAdminConfirm()
const permissionOperator = ref(null), linksFor = ref(null), permissionMenus = ref([])
const accounts = ref([]), tab = ref('accounts')
const selected = ref(null), form = ref(null), busy = ref(false), error = ref(''), message = ref(''), needsReload = ref(false)
const operators = operatorList('/api/admin/operators', {q:'',enabled:''})
const linksList = (operatorId = '') => operatorList('/api/admin/operators/links', {q:'',operatorId})
const allLinks = linksList()
const linkView = computed(() => linksFor.value || allLinks)
const rows = computed(() => operators.read.data), links = computed(() => linkView.value.read.data)
const request = (method,body) => ({method,headers:{'Content-Type':'application/json'},body:JSON.stringify(body)})
async function run(work) {
  if (busy.value) return
  busy.value = true
  error.value = ''
  message.value = ''
  try { await work() }
  catch (e) { error.value = e.message }
  finally { busy.value = false }
}
function operatorList(path, initial) {
  const filters = reactive(initial)
  const read = createSystemRead(props.api, args => queryUrl(path,args), emptyPage())
  const dirty = computed(() => changedFilters(filters,read.applied))
  const blocked = computed(() => busy.value || needsReload.value || read.busy || !!read.error || dirty.value)
  async function load(page=1,size=read.data.size,args=read.applied || filters) {
    if (await read.run({...args,page,size})) return
    if (linksFor.value?.read === read && !read.failed) {
      allLinks.read.clear()
      allLinks.read.error = read.error
    }
    throw new Error(read.error)
  }
  const query = () => run(() => load(1,read.data.size,filters))
  return reactive({filters,read,dirty,blocked,load,query})
}
async function loadAccounts() {
  accounts.value = (await props.api('/api/admin/traffic/options')).operators || []
}
// Never leave an earlier owner's row or counts actionable after a successful write.
async function refresh(page=rows.value.page) {
  const results = await Promise.allSettled([operators.load(page), loadAccounts(), linkView.value.load(links.value.page)])
  if (results[0].status === 'rejected') operators.read.data = {...rows.value,items:[],total:0}
  if (results[1].status === 'rejected') accounts.value = []
  if (results[2].status === 'rejected') linkView.value.read.data = {...links.value,items:[],total:0}
  const failed = results.find(r => r.status === 'rejected')
  needsReload.value = !!failed
  if (failed) error.value = '名单或链接读取失败，请重新加载。' + failed.reason.message
}
async function edit(row) {
  if (row && operators.blocked) return
  await run(async () => {
    if (row) {
      // Profile edits must never restore an account disabled in another tab.
      const { id, name, username } = row
      form.value = {id,name,username,password:''}
      return
    }
    permissionMenus.value = await props.api('/api/admin/operators/permission-options')
    if (!permissionMenus.value?.length) throw new Error('未能读取可分配权限，请重试。')
    form.value = {username:'',name:'',password:'',enabled:false,permissions:[...readOnlyPermissions]}
  })
}
async function save() {
  if (!form.value) return
  await run(async () => {
    const f = form.value
    if (!f.id) {
      if (!permissionMenus.value.length) throw new Error('请重新读取可分配权限。')
      const summary = permissionSummary(permissionMenus.value,f.permissions)
      const state = f.enabled ? '创建后可登录两站' : '创建后保持停用'
      if (!await confirmAction(`${f.name}（${f.username}）\n${state}，两站权限共用。\n\n${summary}`, f.enabled ? '确认创建并启用' : '确认创建')) return
    }
    await props.api('/api/admin/operators' + (f.id ? '/' + f.id : ''),request(f.id ? 'PUT' : 'POST',f))
    form.value = null
    message.value = f.id ? '投手账号已保存' : f.enabled ? '已创建并启用投手账号' : '投手账号已创建，当前已停用'
    await refresh(f.id ? rows.value.page : 1)
  })
}
async function toggle(row) {
  if (operators.blocked) return
  await run(async () => {
    const path = '/api/admin/operators/' + row.id
    let note = '停用后，该投手在两站的现有会话立即失效。名下链接不会随账号停用。'
    if (!row.enabled) {
      const {menus,granted} = await props.api(path + '/permissions')
      note = '启用后可登录两站。当前权限如下。\n\n' + permissionSummary(menus,granted)
    }
    if (!await confirmAction(`${row.name}（${row.username}）\n${note}`, row.enabled ? '确认停用' : '确认启用', !!row.enabled)) return
    await props.api(path,request('PUT',{name:row.name,username:row.username,enabled:!row.enabled,password:''}))
    message.value = row.enabled ? '已停用，现有会话立即失效' : '已启用'
    await refresh()
  })
}
function view(row) { if (row) selected.value = row }
function closeLinks() {
  if (busy.value) return
  const changed = linksFor.value?.changed
  linksFor.value = null
  error.value = ''
  if (changed) void run(() => refresh())
}
function viewLinks(row) {
  if (operators.blocked) return
  linksFor.value = linksList(String(row.id))
  return linksFor.value.query()
}
async function assign(link,event) {
  const ownerId = event.target.value ? Number(event.target.value) : null
  const expectedOperatorId = link.operator_id ?? null
  event.target.value = String(expectedOperatorId ?? '')
  if (String(ownerId) === String(expectedOperatorId) || linkView.value.blocked) return
  await run(async () => {
    const note = assignmentMessage({site:props.site,link,accounts:accounts.value,ownerId})
    if (!await confirmAction(note,'确认改派')) return
    try {
      await props.api('/api/admin/operators/links/' + link.id,request('PUT',{operatorId:ownerId,expectedOperatorId}))
      message.value = '链接归属已更新，已录消耗保持原归属。'
    } finally {
      // An interrupted response may still mean the server committed the transfer.
      if (linksFor.value) linksFor.value.changed = true
      await refresh()
    }
  })
}
async function copy(link) {
  if (!link.enabled && !await confirmAction('链接已暂停，本次点击不会归因。仅在核查时复制。','仍要复制')) return
  try { await navigator.clipboard.writeText(link.url);message.value = '链接已复制' }
  catch { error.value = '复制失败，请直接复制下方地址' }
}
onMounted(() => run(() => refresh()))
</script>
<template>
  <div class="operators-page"><OperatorPermissionEditor v-if="permissionOperator" :api="api" :operator="permissionOperator" @close="permissionOperator=null" @saved="message='投手权限已保存，即时生效'" />
    <section class="admin-card operator-intro"><div><h2><Users :size="18"/>投手工作台</h2><p>统一管理子账户、分配剧集推广链接，查看每位投手从访问到成交的数据。</p><small>两站共用账号和权限。投流与 ROI 按本人归属展示，观看报表经授权可查所选站点全部观众。</small></div><button class="admin-primary" :disabled="busy" @click="edit()"><UserRoundPlus :size="16"/>新增投手</button></section>
    <nav class="operator-tabs" aria-label="投手管理"><button :class="{active:tab==='accounts'}" @click="tab='accounts'">投手账号</button><button :class="{active:tab==='links'}" @click="tab='links'">链接归属</button></nav>
    <p v-if="error && !form && !linksFor" class="admin-error" role="alert">{{ error }}</p><p v-if="message && !linksFor" class="admin-success" role="status">{{ message }}</p>
    <button v-if="needsReload && !linksFor" class="admin-secondary" :disabled="busy" @click="run(()=>refresh())">重新加载名单与链接</button>
    <section v-if="tab==='accounts'" class="admin-card">
      <form class="operator-filters" @submit.prevent="operators.query()"><input v-model.trim="operators.filters.q" maxlength="100" placeholder="搜索投手名称 / 登录账号" aria-label="搜索投手"/><select v-model="operators.filters.enabled" aria-label="账号状态"><option value="">全部状态</option><option value="yes">已启用</option><option value="no">已停用</option></select><button class="admin-primary" :disabled="busy">查询</button></form>
      <StudioTableFocus adaptive title="投手账号" :page="rows.page" :total="rows.total" :error="error">
      <p v-if="!busy && operators.read.error" class="admin-hint" role="status">投手账号查询失败，请重新查询后再操作。</p>
      <p v-else-if="!busy && operators.dirty" class="admin-hint" role="status">筛选条件已修改，请查询后再操作。</p>
      <div class="table-wrap"><table><thead><tr><th>投手 / ID</th><th>登录账号</th><th>状态</th><th>名下链接</th><th>最近登录 · UTC−7</th><th>操作</th></tr></thead><tbody><tr v-for="row in rows.items" :key="row.id"><td><b>{{ row.name }}</b><small>#{{ row.id }}</small></td><td>{{ row.username }}</td><td><span class="operator-state" :class="{enabled:row.enabled}">{{ row.enabled?'已启用':'已停用' }}</span></td><td>{{ row.linkCount }}<small v-if="row.activeLinkCount!=null">在投 {{ row.activeLinkCount }}，暂停 {{ row.linkCount-row.activeLinkCount }}</small></td><td>{{ row.last_login?adminDate(row.last_login):'尚未登录' }}</td><td><div class="operator-actions"><button :disabled="operators.blocked" aria-haspopup="dialog" @click="view(row)">查看数据</button><button :disabled="operators.blocked" aria-haspopup="dialog" @click="viewLinks(row)">查看链接</button><button :disabled="operators.blocked" @click="permissionOperator=row">权限分配</button><button :disabled="operators.blocked" @click="edit(row)">编辑 / 重置密码</button><button :disabled="operators.blocked" :class="{suspend:row.enabled}" @click="toggle(row)">{{ row.enabled?'停用':'启用' }}</button></div></td></tr><tr v-if="!rows.items.length"><td colspan="6">{{ needsReload||operators.read.error?'名单暂不可用':busy?'正在读取…':'暂无匹配投手' }}</td></tr></tbody></table></div>
      <AdminPagination :page="rows.page" :size="rows.size" :total="rows.total" :busy="operators.blocked" @update:page="run(()=>operators.load($event))" @update:size="run(()=>operators.load(1,$event))" />
      </StudioTableFocus>
    </section>
    <component v-if="tab==='links' || linksFor" :is="linksFor ? StudioDialog : 'section'" :class="{'admin-card':!linksFor}"
      v-bind="linksFor ? {title:'投手链接归属',size:'full',stable:true,error,locked:busy} : {}" @close="closeLinks">
      <h2 v-if="!linksFor">分配推广链接</h2><button v-if="needsReload && linksFor" class="admin-secondary" :disabled="busy" @click="run(()=>refresh())">重新加载名单与链接</button><p v-if="linksFor && message" role="status">{{ message }}</p><p class="assignment-note"><ShieldAlert :size="16"/><span>{{ site }} 的链接按当前归属统计当日充值。已录消耗不会转移，365 天回款优先沿用匹配的获客归属。历史文字标记不授权，未分配链接仅管理员可见。</span></p>
      <form class="operator-filters" @submit.prevent="linkView.query()"><input v-model.trim="linkView.filters.q" maxlength="100" placeholder="搜索链接名称 / 投流 ID" aria-label="搜索推广链接"/><SearchableSelect v-model="linkView.filters.operatorId" :options="[{value:'',label:'全部投手'},...accounts.map(a=>({value:String(a.id),label:a.name+' · '+a.username}))]"/><button class="admin-primary" :disabled="busy">查询</button></form>
      <p v-if="!busy && linkView.read.error" class="admin-hint" role="status">推广链接查询失败，请重新查询后再操作。</p>
      <p v-else-if="!busy && linkView.dirty" class="admin-hint" role="status">筛选条件已修改，请查询后再操作。</p>
      <div class="table-wrap"><table><thead><tr><th>链接 / 剧集</th><th>平台 / 账户</th><th>归属投手</th><th>推广地址</th><th>操作</th></tr></thead><tbody><tr v-for="link in links.items" :key="link.id"><td><b>{{ link.name }}</b><small>{{ dramas?.find(d=>d.id===link.drama_id)?.title||'短剧 #'+link.drama_id }} · 第{{ link.episode }}集</small><small>{{ link.enabled?'投放中':'已暂停' }}</small></td><td>{{ link.platform }}<small>{{ link.account||'未设置' }}</small></td><td><select :value="link.operator_id||''" :disabled="linkView.blocked" aria-label="归属投手" @change="assign(link,$event)"><option value="">未分配</option><option v-for="a in accounts" :key="a.id" :value="a.id">{{ a.name }} · {{ a.username }}{{ a.enabled?'':'（已停用）' }}</option></select><small v-if="!link.operator_id">历史标记：{{ link.operator_name||'无' }}</small></td><td class="operator-url">{{ link.url }}<small>{{ link.macros }}</small></td><td><button :disabled="linkView.blocked" @click="copy(link)">复制链接</button><button v-if="link.operator_id" :disabled="linkView.blocked" aria-haspopup="dialog" @click="view(accounts.find(a=>a.id===link.operator_id))">投手数据</button></td></tr><tr v-if="!links.items.length"><td colspan="5">{{ needsReload||linkView.read.error?'链接暂不可用':busy?'正在读取…':'暂无匹配链接。在「投流与归因」创建链接时可直接指定投手。' }}</td></tr></tbody></table></div>
      <AdminPagination :page="links.page" :size="links.size" :total="links.total" :busy="linkView.blocked" @update:page="run(()=>linkView.load($event))" @update:size="run(()=>linkView.load(1,$event))" />
    </component>
    <StudioDialog v-if="selected" :title="selected.name+' · 投流数据'" size="full" stable @close="selected=null">
    <AdminTrafficAnalytics :key="selected.id" :api="api" :dramas="dramas" :products="[]" :fixed-filters="{operatorId:String(selected.id),initialPaymentsOnly:'true'}" :operator-name="selected.name" />
    </StudioDialog>
    <StudioDialog v-if="form" :title="form.id?'编辑投手 / 重置密码':'新增投手'" :size="form.id?'small':'medium'"
      subtitle="NOVA 和 GLOWS 共用账号与权限" :error="error" :locked="busy" @close="form=null;error=''">
      <form id="operator-account-form" @submit.prevent="save">
        <div class="studio-form">
          <label>投手名称<input v-model.trim="form.name" required maxlength="80" :disabled="busy" /></label>
          <label>登录账号<input v-model.trim="form.username" required minlength="3" maxlength="64" autocomplete="off"
            pattern="[A-Za-z0-9][A-Za-z0-9_.@\-]{2,63}" :disabled="busy" /></label>
          <label>{{ form.id?'新密码（留空保留原密码）':'登录密码' }}<input v-model="form.password" type="password" :required="!form.id"
            minlength="10" maxlength="72" autocomplete="new-password" :disabled="busy"/></label>
          <p class="admin-hint">密码至少 10 位，最长 72 字节。<span v-if="form.id">保存后该投手需重新登录，重置密码同时解除临时锁定。启用或停用请返回名单操作。</span></p>
        </div>
        <template v-if="!form.id">
          <OperatorPermissionFields v-model="form.permissions" :menus="permissionMenus" :disabled="busy" creating />
          <label class="enable-account"><input v-model="form.enabled" type="checkbox" :disabled="busy"/>创建后启用子账户</label>
        </template>
      </form>
      <template #footer>
        <button type="button" class="admin-secondary" :disabled="busy" @click="form=null;error=''">取消</button>
        <button type="submit" form="operator-account-form" class="admin-primary" :disabled="busy">{{ busy?'处理中…':form.id?'保存':'核对并创建' }}</button>
      </template>
    </StudioDialog>
  </div>
</template>
<style scoped>
.operators-page{display:grid;grid-template-columns:minmax(0,1fr);gap:16px;min-width:0}
.operator-intro,.operator-actions,.operator-filters,.operator-tabs,.operator-intro h2,.operator-intro button,.assignment-note{display:flex;align-items:center;gap:9px;flex-wrap:wrap}
.operator-intro{justify-content:space-between;gap:14px}
.operator-intro h2{font-size:17px;margin-top:0}
.operator-intro h2 svg{color:var(--ui-accent)}
.operator-intro p,.operator-intro small{font-size:14px;line-height:1.6;margin:6px 0 3px;color:var(--ui-muted)}
.operator-intro small{font-size:13px}
.operator-intro button{white-space:nowrap}
.operator-filters{margin-bottom:15px}
.operator-filters input{flex:1 1 210px;max-width:350px}
.operator-filters>div{min-width:0;flex:1 1 175px;max-width:280px}
.operator-filters select{width:auto}
.operator-filters :is(input,select),.operators-page td select{border:1px solid var(--ui-line);border-radius:9px;background:var(--ui-paper);padding:9px 10px;color:var(--ui-ink);font-size:14px;min-width:0;max-width:100%;margin:0}
.operator-state{display:inline-flex;align-items:center;gap:6px;font-weight:550;font-size:13px;background:var(--ui-wash);border-radius:7px;padding:5px 9px;color:var(--ui-muted)}
.operator-state:before{content:'';width:6px;height:6px;background:currentColor;border-radius:50%}
.operator-state.enabled{background:var(--night-success-soft,#e7f7f1);color:var(--night-success,#09705e)}
.operators-page td small{display:block;color:var(--ui-muted);font-size:13px;margin-top:5px}
.operators-page td{font-size:14px}
.operator-actions{gap:6px 8px}
td .operator-actions{min-width:235px}
.operators-page td button{background:transparent;border:0;color:var(--ui-accent);font-size:13px;padding:6px 5px;border-radius:6px;white-space:nowrap}
.operators-page td button.suspend{color:var(--night-danger,#b12a43)}
.operators-page td button:hover:not(:disabled){background:var(--ui-wash)}
.operator-url{width:310px;max-width:310px;white-space:normal;overflow-wrap:anywhere;line-height:1.6;vertical-align:top}
.operator-url small{white-space:normal;overflow-wrap:anywhere}
.assignment-note{padding:10px 12px;font-size:13px;background:var(--night-warning-soft,#fff6e5);color:var(--night-warning,#854d10);align-items:flex-start;flex-wrap:nowrap;line-height:1.65;border-radius:9px}
.assignment-note svg{flex-shrink:0;margin-top:2px}
.enable-account{display:flex;align-items:center;gap:8px;border-top:1px solid var(--ui-line);padding-top:14px;margin-top:14px;font-size:14px}
.enable-account input{width:16px;height:16px;accent-color:var(--ui-accent)}
#operator-account-form .studio-form{margin-bottom:18px}
@media(max-width:560px){
 .operator-intro button{width:100%;justify-content:center}
 .operator-filters input,.operator-filters>div{max-width:none;flex-basis:100%}
 .operator-filters select{flex:1}
}
</style>
