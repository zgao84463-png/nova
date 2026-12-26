<script setup>
import StudioTableFocus from './StudioTableFocus.vue'
import StudioDialog from './StudioDialog.vue'
import { Users, UserRoundPlus, ShieldAlert } from '@lucide/vue'
import { adminDate } from './admin-time.js'
import { onMounted,ref } from 'vue'
import AdminPagination from './AdminPagination.vue'
import AdminTrafficAnalytics from './AdminTrafficAnalytics.vue'
import SearchableSelect from './SearchableSelect.vue'
import OperatorPermissionEditor from './OperatorPermissionEditor.vue'
const permissionOperator=ref(null), linksFor=ref(null)
const props=defineProps({api:Function,dramas:Array})
const rows=ref({items:[],total:0,page:1,size:20}),links=ref({items:[],total:0,page:1,size:20}),accounts=ref([])
const q=ref(''),status=ref(''),linkQ=ref(''),owner=ref(''),tab=ref('accounts'),selected=ref(null),form=ref(null),busy=ref(false),error=ref(''),message=ref('')
let applied={q:'',enabled:''},appliedLinks={q:'',operatorId:''}
const request=(method,body)=>({method,headers:{'Content-Type':'application/json'},body:JSON.stringify(body)})
async function run(work){if(busy.value)return;busy.value=true;error.value='';message.value='';try{await work()}catch(e){error.value=e.message}finally{busy.value=false}}
async function load(page=1,size=rows.value.size){rows.value=await props.api('/api/admin/operators?'+new URLSearchParams({...applied,page,size}))}
async function loadAccounts(){accounts.value=(await props.api('/api/admin/traffic/options')).operators||[]}
async function loadLinks(page=1,size=links.value.size){links.value=await props.api('/api/admin/operators/links?'+new URLSearchParams({...appliedLinks,page,size}))}
function edit(row){error.value='';message.value='';form.value=row?{...row,password:''}:{username:'',name:'',password:'',enabled:true}}
async function save(){await run(async()=>{const f=form.value;await props.api('/api/admin/operators'+(f.id?'/'+f.id:''),request(f.id?'PUT':'POST',f));form.value=null;await Promise.all([load(f.id ? rows.value.page : 1),loadAccounts()]);message.value='投手账号已保存'})}
async function toggle(row){await run(async()=>{await props.api('/api/admin/operators/'+row.id,request('PUT',{...row,enabled:!row.enabled,password:''}));await Promise.all([load(rows.value.page),loadAccounts()]);message.value=row.enabled?'已停用，现有会话立即失效':'已启用'})}
function view(row){if(row)selected.value=row}
let previousLinks
function closeLinks(){
  if(busy.value)return
  linksFor.value=null
  error.value=''
  if(previousLinks){
    const state=previousLinks
    previousLinks=null
    owner.value=state.owner
    linkQ.value=state.query
    appliedLinks=state.applied
    links.value=state.result
    if(state.changed)void run(()=>loadLinks(state.result.page))
  }
}
function viewLinks(row){
  if(busy.value)return
  previousLinks={owner:owner.value,query:linkQ.value,applied:appliedLinks,result:links.value,changed:false}
  linksFor.value=row
  owner.value=String(row.id)
  appliedLinks={q:'',operatorId:owner.value}
  linkQ.value=''
  links.value={...links.value,items:[],total:0,page:1}
  run(()=>loadLinks())
}
async function assign(link,event){const id=event.target.value;await run(async()=>{await props.api('/api/admin/operators/links/'+link.id,request('PUT',{operatorId:id?Number(id):null}));if(previousLinks)previousLinks.changed=true;await loadLinks(links.value.page);message.value='链接归属已更新，历史数据按当前归属统计'})}
async function copy(value){try{await navigator.clipboard.writeText(value);message.value='链接已复制'}catch{error.value='复制失败，请直接复制下方地址'}}
onMounted(()=>run(async()=>{await Promise.all([load(),loadAccounts(),loadLinks()])}))
</script>
<template>
  <div class="operators-page"><OperatorPermissionEditor v-if="permissionOperator" :api="api" :operator="permissionOperator" @close="permissionOperator=null" @saved="message='投手权限已保存，即时生效'" />
    <section class="admin-card operator-intro"><div><h2><Users :size="18"/>投手工作台</h2><p>统一管理子账户、分配剧集推广链接，查看每位投手从访问到成交的数据。</p><small>投手与管理员共用 /admin 登录入口。子账户仅能查看自己的推广链接和数据。</small></div><button class="admin-primary" :disabled="busy" @click="edit()"><UserRoundPlus :size="16"/>新增投手</button></section>
    <nav class="operator-tabs" aria-label="投手管理"><button :class="{active:tab==='accounts'}" @click="tab='accounts'">投手账号</button><button :class="{active:tab==='links'}" @click="tab='links'">链接归属</button></nav>
    <p v-if="error && !form && !linksFor" class="admin-error" role="alert">{{ error }}</p><p v-if="message && !linksFor" class="admin-success" role="status">{{ message }}</p>
    <section v-if="tab==='accounts'" class="admin-card">
      <form class="operator-filters" @submit.prevent="applied={q,enabled:status};run(()=>load())"><input v-model.trim="q" maxlength="100" placeholder="搜索投手名称 / 登录账号" aria-label="搜索投手"/><select v-model="status" aria-label="账号状态"><option value="">全部状态</option><option value="yes">已启用</option><option value="no">已停用</option></select><button class="admin-primary" :disabled="busy">查询</button></form>
      <StudioTableFocus adaptive title="投手账号" :page="rows.page" :total="rows.total" :error="error">
      <div class="table-wrap"><table><thead><tr><th>投手 / ID</th><th>登录账号</th><th>状态</th><th>有效链接</th><th>最近登录 · UTC−7</th><th>操作</th></tr></thead><tbody><tr v-for="row in rows.items" :key="row.id"><td><b>{{ row.name }}</b><small>#{{ row.id }}</small></td><td>{{ row.username }}</td><td><span class="operator-state" :class="{enabled:row.enabled}">{{ row.enabled?'已启用':'已停用' }}</span></td><td>{{ row.linkCount }}</td><td>{{ row.last_login?adminDate(row.last_login):'尚未登录' }}</td><td><div class="operator-actions"><button :disabled="busy" aria-haspopup="dialog" @click="view(row)">查看数据</button><button :disabled="busy" aria-haspopup="dialog" @click="viewLinks(row)">查看链接</button><button :disabled="busy" @click="permissionOperator=row">权限分配</button><button :disabled="busy" @click="edit(row)">编辑 / 重置密码</button><button :disabled="busy" :class="{suspend:row.enabled}" @click="toggle(row)">{{ row.enabled?'停用':'启用' }}</button></div></td></tr><tr v-if="!rows.items.length"><td colspan="6">暂无投手，请先新增账号。</td></tr></tbody></table></div>
      <AdminPagination :page="rows.page" :size="rows.size" :total="rows.total" :busy="busy" @update:page="run(()=>load($event))" @update:size="run(()=>load(1,$event))" />
      </StudioTableFocus>
    </section>
    <component v-if="tab==='links' || linksFor" :is="linksFor ? StudioDialog : 'section'" :class="{'admin-card':!linksFor}"
      v-bind="linksFor ? {title:'投手链接归属',size:'full',stable:true,error,locked:busy} : {}" @close="closeLinks">
      <h2 v-if="!linksFor">分配推广链接</h2><p v-if="linksFor && message" role="status">{{ message }}</p><p class="assignment-note"><ShieldAlert :size="16"/><span>历史文字标记不会自动授予数据权限。请明确选择归属账号；重新分配后，链接的全部历史统计随归属转移。未分配的链接仅管理员可见。</span></p>
      <form class="operator-filters" @submit.prevent="appliedLinks={q:linkQ,operatorId:owner};run(()=>loadLinks())"><input v-model.trim="linkQ" maxlength="100" placeholder="搜索链接名称 / 投流 ID" aria-label="搜索推广链接"/><SearchableSelect v-model="owner" :options="[{value:'',label:'全部投手'},...accounts.map(a=>({value:String(a.id),label:a.name+' · '+a.username}))]"/><button class="admin-primary" :disabled="busy">查询</button></form>
      <div class="table-wrap"><table><thead><tr><th>链接 / 剧集</th><th>平台 / 账户</th><th>归属投手</th><th>推广地址</th><th>操作</th></tr></thead><tbody><tr v-for="link in links.items" :key="link.id"><td><b>{{ link.name }}</b><small>{{ dramas?.find(d=>d.id===link.drama_id)?.title||'短剧 #'+link.drama_id }} · 第{{ link.episode }}集</small><small>{{ link.enabled?'投放中':'已暂停' }}</small></td><td>{{ link.platform }}<small>{{ link.account||'未设置' }}</small></td><td><select :value="link.operator_id||''" :disabled="busy" aria-label="归属投手" @change="assign(link,$event)"><option value="">未分配</option><option v-for="a in accounts" :key="a.id" :value="a.id">{{ a.name }} · {{ a.username }}{{ a.enabled?'':'（已停用）' }}</option></select><small v-if="!link.operator_id">历史标记：{{ link.operator_name||'无' }}</small></td><td class="operator-url">{{ link.url }}<small>{{ link.macros }}</small></td><td><button @click="copy(link.url)">复制链接</button><button v-if="link.operator_id" aria-haspopup="dialog" @click="view(accounts.find(a=>a.id===link.operator_id))">投手数据</button></td></tr><tr v-if="!links.items.length"><td colspan="5">暂无匹配链接；在「投流与归因」创建链接时可直接指定投手。</td></tr></tbody></table></div>
      <AdminPagination :page="links.page" :size="links.size" :total="links.total" :busy="busy" @update:page="run(()=>loadLinks($event))" @update:size="run(()=>loadLinks(1,$event))" />
    </component>
    <StudioDialog v-if="selected" :title="selected.name+' · 投流数据'" size="full" stable @close="selected=null">
    <AdminTrafficAnalytics :key="selected.id" :api="api" :dramas="dramas" :products="[]" :fixed-filters="{operatorId:String(selected.id),initialPaymentsOnly:'true'}" :operator-name="selected.name" />
    </StudioDialog>
    <StudioDialog v-if="form" :title="form.id?'编辑投手 / 重置密码':'新增投手'" size="small" :error="error" :locked="busy" @close="form=null;error=''">
      <form class="studio-form" @submit.prevent="save"><label>投手名称<input v-model.trim="form.name" required maxlength="80" /></label><label>登录账号<input v-model.trim="form.username" required minlength="3" maxlength="64" autocomplete="off" pattern="[A-Za-z0-9][A-Za-z0-9_.@-]{2,63}" /></label><label>{{ form.id?'新密码（留空保留原密码）':'登录密码' }}<input v-model="form.password" type="password" :required="!form.id" minlength="10" maxlength="72" autocomplete="new-password"/></label><label class="check-label"><input v-model="form.enabled" type="checkbox"/>启用子账户</label><p class="admin-hint">保存修改后该投手需重新登录。密码至少10位，重置密码同时解除临时锁定。</p><div class="studio-form-actions"><button class="admin-primary" :disabled="busy">{{ busy?'保存中…':'保存' }}</button><button type="button" class="admin-secondary" :disabled="busy" @click="form=null;error=''">取消</button></div></form>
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
@media(max-width:560px){
 .operator-intro button{width:100%;justify-content:center}
 .operator-filters input,.operator-filters>div{max-width:none;flex-basis:100%}
 .operator-filters select{flex:1}
}
</style>
