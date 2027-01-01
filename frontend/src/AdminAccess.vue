<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import { Users, ShieldCheck, History, Search, Plus, RefreshCw, Copy, Check, Eye, LockKeyhole, Pencil } from '@lucide/vue'
import AdminPagination from './AdminPagination.vue'
import StudioDialog from './StudioDialog.vue'
import { useAdminConfirm } from './admin-confirm.js'
import { usePagination } from './use-pagination.js'
import { adminDate } from './admin-time.js'
import { assignedRoles, previewAccess, roleTemplates, siteName, toggleFunction } from './staff-access.js'

const props = defineProps({ api: { type: Function, required: true } })
const emit = defineEmits(['operators'])
const ask = useAdminConfirm()
const data = ref({ roles: [], staff: [], menus: [], sites: [], shared: [], audit: [] })
const tabs = [
  { id: 'staff', name: '员工账号', icon: Users },
  { id: 'roles', name: '角色权限', icon: ShieldCheck },
  { id: 'audit', name: '变更记录', icon: History }
]
const tab = ref('staff'), search = ref(''), filter = ref(''), roleId = ref('')
const busy = ref(false), loaded = ref(false), error = ref(''), message = ref('')
const editor = ref(''), draft = ref(null), formError = ref(''), confirmPassword = ref('')
const available = computed(() => data.value.roles.some(r => r.enabled))
const inputs = computed(() => data.value.menus.flatMap(menu => menu.functions))
const title = key => inputs.value.find(item => item.key === key)?.name || key
const members = id => data.value.staff.filter(user => Object.values(user.assignments).some(ids => ids.includes(id)))
const assigned = (user, site) => assignedRoles(data.value.roles, user.assignments, site)
const selection = computed(() => previewAccess(data.value, draft.value?.assignments || {}))
const menusFor = keys => data.value.menus.filter(menu => keys.includes(menu.id + '.view')).map(menu => menu.name)
function auditDetail(row) {
  if (!row.action.includes('角色')) return row.detail
  return row.detail.replace(/[a-z][a-z-]*\.[a-z]+/g, key => {
    const menu = data.value.menus.find(item => item.id === key.split('.')[0])
    return menu ? menu.name+' · '+title(key) : key
  }).replaceAll(', ', '、')
}
const disabledCount = computed(() => data.value.staff.filter(u => !u.enabled).length)
const selectedCount = computed(() => draft.value?.permissions?.length || 0)
const filtered = computed(() => data.value[tab.value].filter(row => {
  const text = [row.name, row.username, row.description, row.actor, row.action, row.target, row.detail]
  if (tab.value === 'staff') {
    const roles = data.value.sites.flatMap(site => assigned(row, site))
    if (roleId.value && !roles.some(role => role.id === roleId.value)) return false
    text.push(...roles.map(role => role.name))
  }
  return (!filter.value || row.enabled === (filter.value === 'on')) &&
    text.join(' ').toLowerCase().includes(search.value.trim().toLowerCase())
}))
const { page, size, total, items } = usePagination(filtered)
function clearFilters() { search.value = ''; filter.value = ''; roleId.value = ''; page.value = 1 }
watch(tab, () => { clearFilters(); message.value = '' }, { flush: 'sync' })
watch([search, filter, roleId], () => { page.value = 1 })

async function load() {
  busy.value = true
  error.value = ''
  try {
    data.value = await props.api('/api/admin/access')
    loaded.value = true
  } catch (e) { error.value = e.message; loaded.value = false }
  finally { busy.value = false }
}
onMounted(load)

let original
function open(kind, source = null, copy = false) {
  formError.value = ''; confirmPassword.value = ''; message.value = ''
  if (kind === 'roles') {
    draft.value = {
      id: copy ? null : source?.id, revision: copy ? null : source?.revision,
      name: (source?.name || '') + (copy ? ' 副本' : ''), description: source?.description || '',
      enabled: source?.enabled ?? true, permissions: [...(source?.permissions || [])]
    }
  } else {
    draft.value = {
      id: source?.id, revision: source?.revision, username: source?.username || '', name: source?.name || '',
      password: '', enabled: source?.enabled ?? true,
      assignments: Object.fromEntries(data.value.sites.map(site => [site, [...(source?.assignments[site] || [])]]))
    }
  }
  original = JSON.stringify(draft.value)
  editor.value = kind
}
function close() {
  draft.value = null; editor.value = ''; formError.value = ''; confirmPassword.value = ''; original = ''
}
async function dismiss() {
  if (!busy.value && (editor.value === 'preview' || original === JSON.stringify(draft.value) ||
      await ask('当前修改尚未保存，确定放弃吗？', '放弃修改', true))) close()
}
function applyTemplate(template) {
  if (!draft.value.id && (!draft.value.name || roleTemplates.some(t => t.name === draft.value.name)))
    draft.value.name = template.name
  draft.value.permissions = template.keys.filter(key => inputs.value.some(item => item.key === key))
}
function choose(menu, key, checked) {
  draft.value.permissions = toggleFunction(draft.value.permissions, menu, key, checked)
}
function viewMembers(role) {
  tab.value = 'staff'
  roleId.value = role.id
}
async function mutate(path, method, body, success) {
  if (busy.value) return
  busy.value = true
  error.value = ''; formError.value = ''; message.value = ''
  try {
    await props.api('/api/admin/access/' + path, {
      method, headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body)
    })
    close()
    message.value = success
    clearFilters()
    await load()
  } catch (e) {
    if (editor.value) formError.value = e.message
    else error.value = e.message
  } finally { busy.value = false }
}
async function save() {
  const value = draft.value
  if (!value || busy.value || editor.value==='preview') return
  const role = editor.value === 'roles'
  formError.value = ''
  if (role && !selectedCount.value) { formError.value = '请至少选择一个菜单'; return }
  if (!role) {
    if (value.password !== confirmPassword.value) { formError.value = '两次密码输入不一致'; return }
    if (value.enabled && !Object.values(selection.value.grants).some(set => set.size)) {
      formError.value = '请至少分配一个有生效权限的角色，或先停用账号'; return
    }
  }
  const count = role && value.id ? members(value.id).length : 0
  if (count && !await ask('此修改将立即影响 '+count+' 名员工，确定保存角色「'+value.name+'」吗？','保存角色',!value.enabled)) return
  if (!role && value.id && !await ask('保存后，'+value.username+' 的现有会话将失效。'+(value.enabled?'员工需要重新登录。':'该账号将不能登录。'),'确认保存',!value.enabled)) return
  if (!role) {
    value.roleRevisions = Object.fromEntries(data.value.roles
      .filter(role => Object.values(value.assignments).some(ids => ids.includes(role.id)))
      .map(role => [role.id, role.revision]))
  }
  const nextTab = editor.value
  tab.value = nextTab
  await mutate(nextTab + (value.id ? '/'+value.id : ''), value.id ? 'PUT' : 'POST', value,
    (role ? '角色' : '员工')+'「'+value.name+'」已保存')
}
async function remove(role) {
  if (!await ask('确定删除未分配的角色「'+role.name+'」吗？此操作无法撤销。','删除角色',true)) return
  await mutate('roles/'+role.id+'?revision='+role.revision,'DELETE',undefined,'角色已删除')
}
</script>

<template>
  <section class="access-center">
    <div class="access-intro">
      <span class="access-emblem"><ShieldCheck :size="23" /></span>
      <div><h2>团队访问权限</h2><p>两站共用员工账号，按站点分配角色。同一站点的多个角色合并生效。</p></div>
      <button class="admin-secondary" :disabled="busy" @click="load"><RefreshCw :size="15" />刷新</button>
    </div>
    <div class="admin-card access-card">
      <nav aria-label="权限管理分区" class="access-tabs">
        <button v-for="item in tabs" :key="item.id" type="button" :aria-pressed="tab===item.id" @click="tab=item.id">
          <component :is="item.icon" :size="17" />{{ item.name }}<span v-if="loaded && item.id!=='audit'">{{data[item.id].length}}</span>
        </button>
      </nav>
      <p v-if="message" class="admin-success" role="status">{{message}}</p>
      <p v-if="error" class="admin-error" role="alert">{{ error }}</p>
      <p v-if="!loaded && busy" class="admin-hint" role="status">正在读取员工和角色…</p>
      <template v-if="loaded">
        <div class="access-toolbar">
          <label class="access-search"><Search :size="16"/><input v-model="search" type="search" aria-label="搜索权限记录"
            :placeholder="tab==='staff'?'搜索姓名、账号或角色':tab==='roles'?'搜索角色名称或说明':'搜索操作人、对象或内容'" /></label>
          <select v-if="tab==='staff'" v-model="roleId" aria-label="按角色筛选">
            <option value="">全部角色</option><option v-for="r in data.roles" :key="r.id" :value="r.id">{{r.name}}</option>
          </select>
          <select v-if="tab!=='audit'" v-model="filter" aria-label="按状态筛选">
            <option value="">全部状态</option><option value="on">已启用</option><option value="off">已停用</option>
          </select>
          <button v-if="search||filter||roleId" class="admin-secondary" @click="clearFilters">重置</button>
          <button v-if="tab!=='audit'" class="admin-primary access-add" :disabled="busy" @click="open(tab==='staff'&&!available?'roles':tab)">
            <Plus :size="16"/>{{tab==='staff'&&available?'新建员工':'新建角色'}}
          </button>
        </div>
        <div class="access-caption">
          <span v-if="tab==='staff'">已启用 {{data.staff.length-disabledCount}} 人，停用 {{disabledCount}} 人。管理员账号不参与分配。</span>
          <span v-else-if="tab==='roles'">编辑角色会同步更新已分配的员工。停用角色可暂停授权并保留成员。</span>
          <span v-else>最近 100 次权限变更，时间按 UTC−7 显示。</span>
          <button v-if="tab==='staff'" class="access-link" @click="emit('operators')">投手账号与链接归属 →</button>
        </div>
        <div v-if="!items.length && !data.roles.length && tab!=='audit'" class="access-starter">
          <h3>先建立角色，再分配员工</h3>
          <p>选择岗位模板查看权限，保存前可以逐项调整。</p>
          <div class="starter-grid">
            <button v-for="template in roleTemplates" :key="template.name" @click="open('roles');applyTemplate(template)">
              <b>{{template.name}} <Plus :size="15"/></b><span>{{menusFor(template.keys).join(' · ')}}</span>
            </button>
          </div>
        </div>
        <div v-else-if="!items.length" class="access-empty">
          {{data[tab].length?'没有匹配结果':tab==='audit'?'暂无权限变更':available?'还没有员工账号，请新建员工并分配角色。':'请先启用角色或新建角色。'}}
        </div>
        <div v-else-if="tab==='staff'" class="access-list">
          <article v-for="user in items" :key="user.id" class="employee-row">
            <div class="access-who"><span>{{ user.name.slice(0,1) }}</span><div><b>{{user.name}}</b><small>{{user.username}}</small></div></div>
            <div class="access-scopes">
              <div v-for="site in data.sites" :key="site"><strong>{{siteName(site)}}</strong>
                <span v-for="role in assigned(user,site)" :key="role.id" class="access-tag" :class="{muted:!role.enabled}">{{role.name}}{{role.enabled?'':'（已停用）'}}</span>
                <small v-if="!assigned(user,site).length">未授权</small>
              </div>
            </div>
            <div><span class="access-status" :class="{on:user.enabled&&!user.locked_until}">{{!user.enabled?'已停用':user.locked_until?'暂时锁定':'已启用'}}</span>
              <small>{{user.locked_until?'解锁时间 '+adminDate(user.locked_until):user.last_login?'上次登录 '+adminDate(user.last_login):'尚未登录'}}</small>
            </div>
            <div class="access-controls">
              <button class="admin-secondary" @click="open('preview',user)"><Eye :size="15"/>查看权限</button>
              <button class="admin-secondary" @click="open('staff',user)"><Pencil :size="15"/>编辑</button>
            </div>
          </article>
        </div>
        <div v-else-if="tab==='roles'" class="access-list">
          <article v-for="role in items" :key="role.id" class="role-row">
            <div><b>{{role.name}}</b> <span class="access-status" :class="{on:role.enabled}">{{role.enabled?'已启用':'已停用'}}</span>
              <small>{{role.description || '未填写说明'}}</small>
            </div>
            <div>{{role.permissions.length}} 项权限<small>{{menusFor(role.permissions).join(' · ')}}</small></div>
            <button class="access-link" @click="viewMembers(role)">{{members(role.id).length}} 名员工</button>
            <div class="access-controls">
              <button class="admin-secondary" @click="open('roles',role)">编辑权限</button>
              <button class="admin-secondary" @click="open('roles',role,true)"><Copy :size="14"/>复制</button>
              <button class="danger-link" :disabled="busy||!!members(role.id).length" :title="members(role.id).length?'请先解除员工分配':'删除角色'" @click="remove(role)">删除</button>
            </div>
          </article>
        </div>
        <div v-else class="access-list">
          <article v-for="row in items" :key="row.id" class="audit-row">
            <div><b>{{row.action}}</b> · {{row.target}}<small>{{adminDate(row.created_at)}} · {{row.actor}}</small></div>
            <span>{{auditDetail(row)}}</span>
          </article>
        </div>
        <AdminPagination v-if="total" v-model:page="page" v-model:size="size" :total="total" :busy="busy" />
      </template>
    </div>
    <p class="access-foot"><LockKeyhole :size="15"/>仅管理员可以管理权限、投手账号、支付配置和存储。员工权限默认关闭，按岗位需要勾选。</p>

    <StudioDialog v-if="editor" :title="editor==='preview'?draft.name+' 的实际权限':(draft.id?'编辑':'新建')+(editor==='staff'?'员工':'角色')"
      :subtitle="editor==='roles'?'勾选操作会同时开启所属菜单。取消查看会一并关闭下属操作。':editor==='staff'?'账号使用现有后台登录入口。每个站点可选择多个角色。':'按站点汇总已启用角色的权限。'"
      size="wide" stable :locked="busy" :error="formError" @close="dismiss">
      <form id="access-form" class="access-form" @submit.prevent="save">
        <fieldset v-if="editor!=='preview'" :disabled="busy" class="access-fields">
          <label>{{ editor==='staff'?'员工姓名':'角色名称' }}<input v-model.trim="draft.name" :maxlength="editor==='staff'?80:50" required :placeholder="editor==='staff'?'输入姓名或工作昵称':'例如 客服主管'" /></label>
          <label v-if="editor==='roles'">角色说明<input v-model.trim="draft.description" maxlength="200" placeholder="选填，说明负责的工作" /></label>
          <template v-else>
            <label>登录账号<input v-model.trim="draft.username" required autocomplete="off" minlength="3" maxlength="64" placeholder="3 至 64 位，字母或数字开头" /></label>
            <label>{{draft.id?'重置密码':'登录密码'}}<input v-model="draft.password" type="password" :required="!draft.id" minlength="10" maxlength="72" autocomplete="new-password" :placeholder="draft.id?'留空则不修改':'至少 10 位，不超过 72 字节'" /></label>
            <label>确认密码<input v-model="confirmPassword" type="password" :required="!draft.id || !!draft.password" maxlength="72" autocomplete="new-password" placeholder="再次输入新密码" /></label>
          </template>
          <label class="check-row"><input v-model="draft.enabled" type="checkbox" />启用{{editor==='staff'?'账号':'角色'}}</label>
        </fieldset>
        <template v-if="editor==='roles'">
          <div v-if="!draft.id" class="access-presets">
            <b>从模板开始</b>
            <button v-for="preset in roleTemplates" :key="preset.name" type="button" :disabled="busy" @click="applyTemplate(preset)">{{preset.name}}</button>
          </div>
          <div class="access-heading"><h3>菜单和操作</h3><button type="button" class="access-link" :disabled="busy" @click="draft.permissions=[]">清空选择</button></div>
          <p class="shared-note">员工只能查看主动付款。即使勾选全部权限，仍无法查看或导出续订数据。</p>
          <p v-if="data.shared.length" class="shared-note">标有「共享」的权限会影响两站，员工需要在两个站点都获得该权限才会生效。</p>
          <div class="access-grid">
            <fieldset v-for="menu in data.menus" :key="menu.id" :disabled="busy" :class="{chosen:draft.permissions.includes(menu.id+'.view')}">
              <legend>{{menu.name}}</legend>
              <label class="check-row" v-for="item in menu.functions" :key="item.key">
                <input type="checkbox" :checked="draft.permissions.includes(item.key)" @change="choose(menu,item.key,$event.target.checked)" />
                {{item.name}}<small v-if="data.shared.includes(item.key)">共享</small>
              </label>
            </fieldset>
          </div>
        </template>
        <template v-else>
          <div class="access-heading"><h3>{{editor==='staff'?'站点与角色':'权限详情'}}</h3><small v-if="!draft.enabled">账号已停用，以下权限暂不生效</small></div>
          <p v-if="selection.blocked.length" class="shared-note">两站授权不一致，以下共享权限未生效：{{selection.blocked.map(title).join('、')}}</p>
          <div class="site-grid">
            <section v-for="site in data.sites" :key="site" class="role-site">
              <h4>{{siteName(site)}} <small>{{site}}</small></h4>
              <div v-if="editor==='staff'" class="role-checks">
                <label class="check-row" v-for="role in data.roles" :key="role.id">
                  <input v-model="draft.assignments[site]" type="checkbox" :value="role.id" :disabled="busy||(!role.enabled&&!draft.assignments[site].includes(role.id))"/>
                  {{role.name}}<small v-if="!role.enabled">已停用</small>
                </label>
              </div>
              <div v-else class="access-controls"><span v-for="role in assigned(draft,site)" :key="role.id" class="access-tag">{{role.name}}{{role.enabled?'':'（已停用）'}}</span></div>
              <div v-if="selection.grants[site].size" class="effective">
                <b>{{draft.enabled?'生效':'已分配'}} {{selection.grants[site].size}} 项权限</b>
                <template v-for="menu in data.menus" :key="menu.id">
                  <p v-if="selection.grants[site].has(menu.id+'.view')">{{menu.name}}<small>{{menu.functions.filter(item=>selection.grants[site].has(item.key)).map(item=>item.name).join('、')}}</small></p>
                </template>
              </div>
              <p v-else class="access-empty">无可用菜单</p>
            </section>
          </div>
        </template>
      </form>
      <template #footer>
        <span class="access-summary" v-if="editor==='roles'">已选 {{selectedCount}} / {{inputs.length}} 项{{draft.id?' · 影响 '+members(draft.id).length+' 人':''}}</span>
        <span class="access-summary" v-else-if="editor==='staff' && draft.id">保存后需重新登录</span>
        <button type="button" class="admin-secondary" :disabled="busy" @click="dismiss">{{editor==='preview'?'关闭':'取消'}}</button>
        <button v-if="editor!=='preview'" form="access-form" class="admin-primary" :disabled="busy"><Check :size="16"/>{{busy?'保存中…':editor==='roles'?'保存角色':'保存员工'}}</button>
      </template>
    </StudioDialog>
  </section>
</template>

<style scoped>
.access-center {
  --tint:color-mix(in srgb,var(--ui-accent) 8%,var(--ui-paper));
  color:var(--ui-ink);font-size:14px;line-height:1.6;min-width:0;
  container:permissions / inline-size;
}
.access-center :where(h2,h3,h4,p,fieldset){margin:0}
.access-center h2{font-size:19px;font-weight:650;line-height:1.55}
.access-center h3,.access-center h4{font-size:16px;font-weight:650}
.access-center :where(small,.access-intro p,.access-caption,.access-foot,.access-summary,.access-empty,.access-starter p){
  color:var(--ui-muted);font-size:13px;line-height:1.6
}
.access-center :where(button,input,select){font:inherit}
.access-center button{cursor:pointer}
.access-center button:disabled{opacity:.55;cursor:not-allowed}
.access-intro,.access-toolbar,.access-tabs,.access-tabs button,.access-caption,.access-controls,.access-who,
.access-scopes>div,.access-foot,.check-row,.access-presets,.access-heading,.starter-grid b,.role-checks{
  display:flex;align-items:center;gap:10px;flex-wrap:wrap
}
.access-intro{flex-wrap:nowrap;gap:14px;margin:2px 0 20px}
.access-intro button,.access-add{margin-left:auto;flex-shrink:0}
.access-emblem,.access-who>span{display:grid;place-items:center;width:46px;height:46px;background:var(--tint);color:var(--ui-accent);border-radius:14px;flex:none}
.access-card.admin-card{padding:0 22px 16px;min-width:0}
.access-tabs{gap:24px;border-bottom:1px solid var(--ui-line);margin:0 0 18px}
.access-tabs button,.access-link{border:0;background:none;padding:0;color:var(--ui-accent);box-shadow:none;font-weight:550}
.access-tabs button{padding:16px 3px 13px;border-radius:0;border-bottom:3px solid transparent;color:var(--ui-muted);gap:7px}
.access-tabs button[aria-pressed=true]{color:var(--ui-accent);border-color:currentColor}
.access-tabs span,.access-tag,.access-presets button{font-size:13px;padding:2px 9px;border-radius:7px;background:var(--tint);color:var(--ui-accent)}
.access-tabs span{font-size:12px;border-radius:20px;min-width:24px}
.access-tag.muted{color:var(--ui-muted);background:transparent;border:1px dashed var(--ui-line)}
.access-toolbar{margin:14px 0 10px}
.access-search{position:relative;flex:1 1 230px;max-width:365px;min-width:0}
.access-search svg{position:absolute;left:12px;top:50%;transform:translateY(-50%);color:var(--ui-muted)}
.access-toolbar :is(input,select),.access-fields input:not([type=checkbox]){height:40px;background:var(--ui-paper);border:1px solid var(--ui-line);padding:0 12px;border-radius:9px;color:var(--ui-ink);min-width:0;box-sizing:border-box}
.access-toolbar input{padding-left:36px;width:100%}
.access-toolbar select{max-width:185px;width:auto}
.access-caption,.access-heading,.starter-grid b{justify-content:space-between}
.access-caption{padding:0 0 16px}
.access-controls{gap:7px}
.access-controls :is(button,.danger-link){padding:7px 10px;min-height:34px;font-size:13px!important;white-space:nowrap}
.access-list article{display:grid;align-items:center;gap:18px;padding:18px 0;border-top:1px solid var(--ui-line);overflow-wrap:anywhere}
.employee-row{grid-template-columns:minmax(150px,1fr) 2fr 1fr auto}
.role-row{grid-template-columns:1.3fr 1.5fr auto auto}
.audit-row{grid-template-columns:minmax(200px,.7fr) 2fr}
.access-who{flex-wrap:nowrap}
.access-who>span{width:36px;height:36px;border-radius:50%;font-size:16px}
.access-list small,.effective small,.starter-grid span{display:block;color:var(--ui-muted);font-size:13px}
.access-scopes>div{gap:6px;margin:4px 0}
.access-scopes strong{min-width:56px;font-size:12px;letter-spacing:.02em}
.access-status{font-size:13px;color:var(--ui-muted);white-space:nowrap}
.access-status:before{display:inline-block;content:"";width:7px;height:7px;border-radius:50%;margin:0 6px 1px 3px;background:currentColor}
.access-status.on:before{background:var(--night-success,#168363)}
.access-foot{margin:15px 0;align-items:baseline;flex-wrap:nowrap}
.access-foot svg{flex-shrink:0;align-self:flex-start;margin-top:3px}
.access-empty,.access-starter{padding:34px 0;text-align:center;border-top:1px solid var(--ui-line)}
.starter-grid,.access-grid,.site-grid,.access-fields{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:14px}
.starter-grid{grid-template-columns:repeat(3,minmax(0,1fr));margin:22px auto 0;max-width:920px;text-align:left}
.starter-grid button,.access-grid fieldset,.role-site{padding:16px 18px;border:1px solid var(--ui-line);border-radius:12px;background:var(--ui-paper);text-align:left;min-width:0;color:var(--ui-ink)}
.starter-grid button{display:grid;align-content:start;gap:4px;cursor:pointer}
.starter-grid button:hover,.starter-grid button:focus-visible,.access-grid fieldset.chosen{border-color:var(--ui-accent);background:var(--tint)}
.starter-grid svg{color:var(--ui-accent)}
.access-fields{padding:0;border:0;min-width:0}
.access-fields label:not(.check-row){display:grid;gap:6px;min-width:0;font-weight:550}
.access-fields input:not([type=checkbox]){width:100%;font-weight:400}
.access-form .check-row{display:flex;flex-flow:row nowrap;gap:8px;align-items:center;min-width:0;line-height:1.5;overflow-wrap:anywhere;cursor:pointer}
.access-form .check-row input[type=checkbox]{flex:none;width:16px;height:16px;margin:0;accent-color:var(--ui-accent);cursor:pointer}
.access-presets,.access-heading{margin-top:18px}
.access-presets button{border:1px solid var(--ui-line);padding:6px 10px}
.access-presets button:hover{border-color:currentColor}
.access-grid,.site-grid{margin-top:12px;gap:12px}
.access-grid fieldset{display:flex;flex-flow:row wrap;align-content:flex-start;gap:10px 18px;padding:10px 15px 16px}
.access-grid legend{font-size:14px;font-weight:650;padding:0 6px}
.access-grid small,.shared-note{color:var(--night-warning,#88500c);font-size:12px}
.shared-note{padding:9px 13px;background:var(--night-warning-soft,#fff5e0);margin-top:10px;border-radius:8px;font-size:13px}
.role-site{overflow-wrap:anywhere}
.role-site h4 small{font-weight:400;margin-left:6px}
.role-checks,.role-site .access-controls{margin:14px 0}
.role-checks{gap:12px 18px}
.effective{border-top:1px solid var(--ui-line);padding-top:12px}
.effective p{margin-top:7px}
.access-summary{margin-right:auto}
@container permissions (max-width:960px){
  .employee-row,.role-row{grid-template-columns:1fr 1.5fr}
  .role-row .access-link{text-align:left}
  .starter-grid{grid-template-columns:repeat(2,minmax(0,1fr))}
}
@container permissions (max-width:620px){
  .access-emblem,.access-tabs svg{display:none}
  .access-intro{align-items:start;gap:10px;margin-bottom:14px}
  .access-intro .admin-secondary{padding:8px}
  .access-card.admin-card{padding-inline:12px}
  .access-tabs{justify-content:space-between;gap:4px}
  .access-tabs button{font-size:13px;gap:4px;padding-inline:0}
  .access-tabs span{padding:0 4px;min-width:18px}
  .access-search{flex-basis:100%;max-width:none}
  .access-toolbar select{flex:1 1 36%;max-width:100%}
  .access-toolbar .access-add{width:100%}
  .access-list article,.starter-grid{grid-template-columns:minmax(0,1fr);gap:10px}
  .access-starter{padding-block:18px}
  .starter-grid button{padding:12px}
}
@media(max-width:680px){
  .access-grid,.access-fields,.site-grid{grid-template-columns:minmax(0,1fr)}
  .access-summary{font-size:12px}
  .access-form .check-row{font-size:14px}
}
</style>
