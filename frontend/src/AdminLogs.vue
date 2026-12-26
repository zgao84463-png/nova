<script setup>
import StudioTableFocus from './StudioTableFocus.vue'
import StudioDialog from './StudioDialog.vue'
import { Archive, RefreshCw, ShieldCheck, Activity, Info } from '@lucide/vue'
import AdminCopy from './AdminCopy.vue'
import AdminDateRange from './AdminDateRange.vue'
import { adminDate, adminDay, adminExportValue } from './admin-time.js'
import { onMounted, onUnmounted, reactive, ref } from 'vue'
import AdminPagination from './AdminPagination.vue'
const props=defineProps({api:Function})
const now=new Date(),today=adminDay(now)
const filters=reactive({from:adminDay(Date.now()-6*86400000),to:today,level:'',category:'',module:'',path:'',trace_id:'',q:''})
const archiveFilters=reactive({from:adminDay(Date.now()-365*86400000),to:today})
const result=ref({items:[],total:0,page:1,size:20,levels:[]}),archives=ref({items:[],total:0,page:1,size:20}),archiveRows=ref({items:[],total:0,page:1,size:20})
const status=ref({}),tab=ref('logs'),busy=ref(false),error=ref(''),message=ref(''),selected=ref(null),openedArchive=ref(null),archiveQuery=ref('')
let version=0,timer,disposed=false
const categoryNames={ACCESS:'接口访问',EXCEPTION:'接口异常',APPLICATION:'应用与任务',FRONTEND:'前端异常',PLAYBACK:'首播诊断'}
const date=adminDate
const size=v=>((v||0)/1024).toFixed(1)+' KB'
async function load(page=1,limit=result.value.size){const id=++version;busy.value=true;error.value='';try{const data=await props.api('/api/admin/logs?'+new URLSearchParams({...filters,page,size:limit}));if(id===version&&!disposed)result.value=data}catch(e){if(id===version)error.value=e.message}finally{if(id===version)busy.value=false}}
async function loadStatus(){try{status.value=await props.api('/api/admin/logs/status')}catch(e){error.value=e.message}}
async function loadArchives(page=1,limit=archives.value.size){const id=++version;busy.value=true;error.value='';try{const data=await props.api('/api/admin/logs/archives?'+new URLSearchParams({...archiveFilters,page,size:limit}));if(id===version&&!disposed)archives.value=data}catch(e){error.value=e.message}finally{if(id===version)busy.value=false}}
const detailLoading=ref(false), detailError=ref(''), archiveLoading=ref(false), archiveError=ref('')
const traceId=ref(''), traceRows=ref(null), traceLoading=ref(false), traceError=ref('')
let detailRequest=0, archiveRequest=0, traceRequest=0
function closeDetail(){detailRequest++;selected.value=null;detailLoading.value=false;detailError.value=''}
async function detail(row){
  const request=++detailRequest
  selected.value=row
  detailError.value=''
  detailLoading.value=true
  try{
    const data=await props.api('/api/admin/logs/detail/'+row.id)
    if(!disposed && detailRequest===request)selected.value=data
  }catch(e){if(detailRequest===request)detailError.value=e.message}
  finally{if(detailRequest===request)detailLoading.value=false}
}
function closeArchive(){archiveRequest++;openedArchive.value=null;archiveError.value='';archiveLoading.value=false}
async function readArchive(row=openedArchive.value,page=1,limit=archiveRows.value.size){
  if(!row)return
  const request=++archiveRequest
  if(!openedArchive.value)archiveRows.value={items:[],total:0,page:1,size:limit}
  openedArchive.value=row
  archiveError.value=''
  archiveLoading.value=true
  try{
    const data=await props.api('/api/admin/logs/archives/'+row.id+'?'+new URLSearchParams({page,size:limit,q:archiveQuery.value}))
    if(!disposed && request===archiveRequest)archiveRows.value=data
  }catch(e){if(request===archiveRequest)archiveError.value=e.message}
  finally{if(request===archiveRequest)archiveLoading.value=false}
}
function closeTrace(){traceRequest++;traceId.value='';traceRows.value=null;traceLoading.value=false;traceError.value=''}
async function trace(value,page=1,limit=traceRows.value?.size || result.value.size){
  if(!value)return
  closeDetail()
  const request=++traceRequest
  traceId.value=value
  traceError.value=''
  traceLoading.value=true
  try{
    const data=await props.api('/api/admin/logs?'+new URLSearchParams({...filters,trace_id:value,page,size:limit}))
    if(!disposed && request===traceRequest)traceRows.value=data
  }catch(e){if(request===traceRequest)traceError.value=e.message}
  finally{if(request===traceRequest)traceLoading.value=false}
}
async function maintain(){busy.value=true;error.value='';try{await props.api('/api/admin/logs/maintenance',{method:'POST',headers:{'Content-Type':'application/json'},body:'{}'});message.value='维护任务已在后台启动，可刷新状态查看结果。';await loadStatus()}catch(e){error.value=e.message}finally{busy.value=false}}

function exportPage(rows){if(!rows.length)return;const keys=Object.keys(rows[0]),escape=v=>'"'+String(v??'').replace(/^[=+@\-\t\r]/,"'$&").replaceAll('"','""')+'"';const data='\uFEFF'+[keys,...rows.map(r=>keys.map(k=>adminExportValue(k,r[k])))].map(r=>r.map(escape).join(',')).join('\r\n');const url=URL.createObjectURL(new Blob([data],{type:'text/csv;charset=utf-8'}));const a=document.createElement('a');a.href=url;a.download='系统日志-当前页.csv';a.click();setTimeout(()=>URL.revokeObjectURL(url),1000)}
onMounted(async()=>{await Promise.all([load(),loadStatus()]);timer=setInterval(()=>{if(!document.hidden && status.value.running)loadStatus()},30000)})
onUnmounted(()=>{disposed=true;version++;clearInterval(timer)})
</script>
<template>
  <div class="admin-logs">
    
    <p v-if="error" role="alert" class="admin-error">{{ error }}</p><p v-if="message" role="status" class="admin-success">{{ message }}</p>
    <section class="admin-card logs-retention"><div><h2><Archive :size="18"/>保留与自动归档</h2><p>服务器 {{ status.localDays||7 }} 天 · R2 {{ status.r2Retention||'长期保留' }} · {{ status.schedule }}</p><small>本地保留最近 7 个 UTC 自然日。更早的日志压缩加密上传 R2，回读校验通过后清理本地记录。失败时保留本地日志，自动重试。</small><div class="log-security"><ShieldCheck :size="15"/>日志已脱敏，R2 归档加密保存。</div></div><div class="logs-maintenance"><strong :class="{ready:status.archiveEnabled&&status.r2Enabled,working:status.running}">{{ status.running?'正在维护':status.archiveEnabled&&status.r2Enabled?'自动归档已启用':'归档待配置' }}</strong><span>待归档 {{ status.pendingArchiveCapped ? "超过 10,000" : (status.pendingArchive||0) }} 条 · 已归档 {{ status.archiveCount||0 }} 份 · 写入排队 {{ status.queued||0 }}</span><span>上次运行 {{ date(status.lastRun) }} · 成功 {{ date(status.lastSuccess) }}</span><p v-if="status.lastError" class="admin-error">{{ status.lastError }}</p><div><button class="admin-secondary" :disabled="busy" @click="loadStatus"><RefreshCw :size="15"/>刷新状态</button><button class="admin-secondary" :disabled="busy||status.running||!status.archiveEnabled||!status.r2Enabled" @click="maintain">立即维护</button></div></div></section>
    <nav class="logs-tabs" aria-label="日志来源"><button :class="{active:tab==='logs'}" @click="tab='logs';load()"><Activity :size="15"/>实时日志与异常</button><button :class="{active:tab==='archives'}" @click="tab='archives';openedArchive=null;loadArchives()"><Archive :size="15"/>R2 历史归档</button></nav>
    <section v-if="tab==='logs'" class="admin-card">
      <form class="logs-fields" @submit.prevent="load()"><AdminDateRange v-model:from="filters.from" v-model:to="filters.to" label="日期范围" :disabled="busy" :max-days="366" @change="load()" /><label>级别<select v-model="filters.level"><option value="">全部级别</option><option>ERROR</option><option>WARN</option><option>INFO</option></select></label><label>来源<select v-model="filters.category"><option value="">全部来源</option><option v-for="(label,value) in categoryNames" :key="value" :value="value">{{ label }}</option></select></label><label>模块（精确）<input v-model.trim="filters.module" maxlength="200" placeholder="例如 ApiErrors" /></label><label>接口路径（精确）<input v-model.trim="filters.path" maxlength="250" placeholder="例如 /api/admin/videos" /></label><label>追踪编号<input v-model.trim="filters.trace_id" maxlength="32" placeholder="响应中的 X-Trace-ID / traceId" /></label><label>关键词<input v-model.trim="filters.q" maxlength="250" placeholder="异常原因、类型、模块、接口、编号" /></label><div class="logs-filter-actions"><button class="admin-primary" :disabled="busy">{{ busy?'查询中…':'查询日志' }}</button><button type="button" class="admin-secondary" :disabled="busy" @click="Object.assign(filters,{level:'',category:'',module:'',path:'',trace_id:'',q:''});load()">清空条件</button><button type="button" class="admin-secondary" :disabled="busy||!result.items.length" @click="exportPage(result.items)">导出当前页</button></div></form>
      <div class="logs-counts"><span v-for="level in ['ERROR','WARN','INFO']" :key="level" :class="level.toLowerCase()">{{ level }} <b>{{ result.levels.find(r=>r.level===level)?.total||0 }}</b></span><small>统计对应当前查询范围</small></div>
      <StudioTableFocus adaptive title="系统日志" :page="result.page" :total="result.total" :error="error">
      <div class="table-wrap"><table><thead><tr><th>时间 / 级别</th><th>来源 / 模块</th><th>异常 / 原因</th><th>请求 / 耗时</th><th>追踪编号</th><th></th></tr></thead><tbody><tr v-for="r in result.items" :key="r.id"><td>{{ date(r.created_at) }}<small :class="['logs-level',r.level.toLowerCase()]">{{ r.level }}</small></td><td>{{ categoryNames[r.category]||r.category }}<small>{{ r.module }}</small></td><td class="logs-reason"><strong>{{ r.message }}</strong><small>{{ r.reason||r.exception_class||'正常请求' }}</small></td><td>{{ r.method }} {{ r.path||'后台任务' }}<small>HTTP {{ r.status||'—' }} · {{ r.duration_ms }} ms · {{ r.actor }}</small></td><td><button v-if="r.trace_id" class="logs-trace" aria-haspopup="dialog" @click="trace(r.trace_id)">{{ r.trace_id }}</button><span v-else>—</span><AdminCopy :value="r.trace_id" label="追踪编号"/></td><td><button class="admin-secondary" :disabled="busy" aria-haspopup="dialog" @click="detail(r)">详情</button></td></tr><tr v-if="!result.items.length"><td colspan="6" class="logs-empty">{{ busy?'查询中…':'暂无符合条件的日志；系统上线后开始记录。' }}</td></tr></tbody></table></div>
      <AdminPagination :page="result.page" :size="result.size" :total="result.total" :busy="busy" @update:page="load($event)" @update:size="load(1,$event)" />
      </StudioTableFocus>
    </section>
    <section v-else class="admin-card"><div class="section-head"><div><h2>历史加密归档</h2><p class="admin-hint">选择日志日期查询，后台验证权限后读取解密。不会向浏览器提供 R2 凭证、解密密钥或公共下载地址。</p></div></div><form class="logs-archive-filter" @submit.prevent="loadArchives()"><AdminDateRange v-model:from="archiveFilters.from" v-model:to="archiveFilters.to" label="日期范围" :disabled="busy" :max-days="366" @change="loadArchives()" /><button class="admin-secondary" :disabled="busy">查询归档</button></form><StudioTableFocus adaptive title="历史归档" :page="archives.page" :total="archives.total" :error="error">
      <div class="table-wrap"><table><thead><tr><th>日志日期</th><th>记录数</th><th>加密文件大小</th><th>归档时间</th><th></th></tr></thead><tbody><tr v-for="a in archives.items" :key="a.id"><td>{{ date(a.coverageFrom) }} — {{ date(a.coverageUntil) }}</td><td>{{ a.record_count }}</td><td>{{ size(a.bytes) }}</td><td>{{ date(a.created_at) }}</td><td><button class="admin-secondary" :disabled="busy" aria-haspopup="dialog" @click="archiveQuery='';readArchive(a)">查看归档内容</button></td></tr><tr v-if="!archives.items.length"><td colspan="5" class="logs-empty">暂无归档。超过 7 个 UTC 自然日的日志会自动归档。</td></tr></tbody></table></div><AdminPagination :page="archives.page" :size="archives.size" :total="archives.total" :busy="busy" @update:page="loadArchives($event)" @update:size="loadArchives(1,$event)" />
      </StudioTableFocus>
      <StudioDialog v-if="openedArchive" title="归档内容" :subtitle="date(openedArchive.coverageFrom)+' — '+date(openedArchive.coverageUntil)"
        size="full" stable :error="archiveError" @close="closeArchive">
        <form class="logs-archive-filter" @submit.prevent="readArchive()"><input v-model.trim="archiveQuery" maxlength="250" placeholder="在当前归档内搜索原因、接口或追踪编号" /><button class="admin-secondary" :disabled="archiveLoading">搜索内容</button><button type="button" class="admin-secondary" :disabled="archiveLoading" @click="exportPage(archiveRows.items)">导出当前页</button></form><div class="table-wrap"><table><tbody><tr v-for="r in archiveRows.items" :key="r.id"><td>{{ date(r.created_at) }}</td><td>{{ r.level }}</td><td>{{ r.message }}<small>{{ r.reason }}</small></td><td><button class="admin-secondary" aria-haspopup="dialog" @click="selected=r">详情</button></td></tr><tr v-if="!archiveRows.items.length"><td>{{ archiveLoading ? '正在读取归档…' : '没有匹配记录' }}</td></tr></tbody></table></div><AdminPagination :page="archiveRows.page" :size="archiveRows.size" :total="archiveRows.total" :archiveLoading="archiveLoading" @update:page="readArchive(openedArchive,$event)" @update:size="readArchive(openedArchive,1,$event)" />
      </StudioDialog>
    </section>
    <StudioDialog v-if="traceId" title="同一追踪编号的日志" :subtitle="traceId" size="full" stable :error="traceError" @close="closeTrace">
      <p v-if="traceLoading && !traceRows" role="status" class="studio-status">正在查询日志…</p>
      <button v-if="traceError" class="admin-secondary" @click="trace(traceId)">重试</button>
      <template v-if="traceRows">
        <div class="table-wrap"><table>
          <thead><tr><th>时间</th><th>级别</th><th>来源 / 模块</th><th>日志</th><th>请求</th><th>操作</th></tr></thead>
          <tbody><tr v-for="row in traceRows.items" :key="row.id">
            <td>{{ date(row.created_at) }}</td><td>{{ row.level }}</td><td>{{ categoryNames[row.category] || row.category }} · {{ row.module }}</td>
            <td>{{ row.message }}</td><td>{{ row.method }} {{ row.path || '后台任务' }}</td><td><button class="admin-secondary" aria-haspopup="dialog" @click="detail(row)">详情</button></td>
          </tr><tr v-if="!traceRows.items.length"><td colspan="6">当前查询范围内暂无记录</td></tr></tbody>
        </table></div>
        <AdminPagination :page="traceRows.page" :size="traceRows.size" :total="traceRows.total" :busy="traceLoading" @update:page="trace(traceId,$event)" @update:size="trace(traceId,1,$event)" />
      </template>
    </StudioDialog>
    <StudioDialog v-if="selected" class="logs-detail" size="wide" stable title="异常详情与排查参考"
      :subtitle="[selected.level,date(selected.created_at),selected.trace_id||'后台任务'].join(' · ')" :error="detailError" @close="closeDetail">
      <p v-if="detailLoading" role="status" class="studio-status">正在读取日志…</p>
      <button v-else-if="detailError" class="admin-secondary" @click="detail(selected)">重试</button>
      <template v-else><dl><dt>模块</dt><dd>{{ selected.module }}</dd><dt>请求</dt><dd>{{ selected.method }} {{ selected.path||'后台任务' }}</dd><dt>描述</dt><dd>{{ selected.message }}</dd><dt>异常类型</dt><dd>{{ selected.exception_class||'—' }}</dd><dt>根本原因</dt><dd>{{ selected.reason||'无异常堆栈；可按追踪编号查看同请求记录。' }}</dd></dl><div class="logs-reference"><strong>排查顺序</strong><p>先查看根本原因与首个业务代码位置，再按追踪编号查同一请求。网络超时检查服务连通；数据库错误检查表结构和连接；R2 拒绝检查桶权限；转码失败检查 FFmpeg 与片源；支付及回传查看对应订单或事件记录。</p><button v-if="selected.trace_id && !traceId" class="admin-secondary" @click="trace(selected.trace_id)">查询该追踪编号</button></div><pre>{{ selected.stack||'此日志没有异常堆栈。' }}</pre></template>
    </StudioDialog>
    <details class="log-rules"><summary><Info :size="15"/>级别与记录说明</summary><p class="admin-hint">ERROR 表示处理失败；WARN 含业务拒绝、参数错误及外部服务告警；INFO 为接口状态与耗时。日志工作台自身查询不记录访问日志，防止产生大量自查询记录。已有服务器 systemd/journald 的历史日志不受此系统删除。</p></details>
  </div>
</template>
<style scoped>
.admin-logs{display:grid;grid-template-columns:minmax(0,1fr);gap:16px;min-width:0;container:logs / inline-size}
.admin-logs h2,.log-security,.log-rules summary,.logs-maintenance strong,.logs-tabs button,.logs-maintenance button{display:inline-flex;align-items:center;gap:7px}
.admin-logs h2{margin:0;font-size:17px}
.admin-logs h2 svg,.log-rules summary{color:var(--ui-accent)}
.logs-retention{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:22px}
.logs-retention p{margin:9px 0;font-size:14px;color:var(--ui-ink)}
.logs-retention small,.log-security,.logs-maintenance{font-size:13px;color:var(--ui-muted);line-height:1.65;overflow-wrap:anywhere}
.log-security{display:flex;margin-top:9px}
.log-security svg{color:var(--ui-teal)}
.logs-maintenance{display:grid;align-content:start;gap:6px;padding-left:23px;border-left:1px solid var(--ui-line)}
.logs-maintenance strong{font-size:15px;color:var(--night-warning,#945811)}
.logs-maintenance strong:before{content:'';width:8px;height:8px;background:currentColor;border-radius:50%}
.logs-maintenance strong.ready{color:var(--night-success,#08725d)}
.logs-maintenance strong.working{color:var(--ui-accent)}
.logs-maintenance .admin-error{color:var(--night-danger,#b02542)}
.logs-maintenance>div,.logs-filter-actions,.logs-counts,.logs-archive-filter{display:flex;gap:9px;flex-wrap:wrap;align-items:center}
.logs-tabs{display:flex;gap:8px;flex-wrap:wrap}
.logs-fields{display:grid;grid-template-columns:minmax(245px,1.35fr) repeat(3,minmax(0,1fr));gap:13px;align-items:end}
.logs-fields label,.logs-archive-filter label{display:flex;flex-direction:column;gap:6px;font-size:13px;color:var(--ui-muted);min-width:0}
.logs-fields input,.logs-fields select,.logs-archive-filter input{font:inherit;border:1px solid var(--ui-line);border-radius:9px;background:var(--ui-paper);padding:8px 10px;color:var(--ui-ink);width:100%;min-width:0;margin:0;height:39px}
.logs-filter-actions{grid-column:1/-1}
.logs-counts{gap:9px;margin:16px 0;font-size:13px}
.logs-counts span{display:inline-flex;align-items:center;gap:7px;padding:6px 10px;border-radius:8px;font-weight:500}
.logs-counts span b{font-size:15px;font-weight:650}
.logs-counts small{font-size:12px;color:var(--ui-muted)}
.logs-level{display:inline-block!important;padding:3px 7px;border-radius:6px;width:max-content;font-weight:550}
.admin-logs .error{color:var(--night-danger,#b32941);background:var(--night-danger-soft,#ffedf1)}
.admin-logs .warn{color:var(--night-warning,#92550f);background:var(--night-warning-soft,#fff4de)}
.admin-logs .info{color:var(--ui-accent);background:var(--indigo-3)}
.admin-logs td{font-size:14px;max-width:300px;overflow-wrap:anywhere}
.admin-logs td small{display:block;color:var(--ui-muted);font-size:13px;line-height:1.6;margin-top:5px}
.logs-reason strong{font-size:14px;font-weight:500;display:-webkit-box;-webkit-line-clamp:3;-webkit-box-orient:vertical;overflow:hidden}
.logs-trace{border:0;background:none;color:var(--ui-accent);text-align:left;overflow-wrap:anywhere;cursor:pointer;max-width:130px;font:inherit;font-size:13px}
.logs-empty{text-align:center;padding:28px;color:var(--ui-muted)}
.logs-detail dl{display:grid;grid-template-columns:90px minmax(0,1fr);gap:12px;font-size:14px}
.logs-detail dt{color:var(--ui-muted)}
.logs-detail dd{margin:0;overflow-wrap:anywhere;white-space:pre-wrap;max-height:230px;overflow:auto}
.logs-detail pre{padding:18px;background:#152035;color:#e3ebfa;border-radius:10px;font-size:13px;line-height:1.7;max-height:480px;overflow:auto;white-space:pre-wrap;overflow-wrap:anywhere}
.logs-reference{background:var(--ui-wash);padding:16px;border-radius:10px;color:var(--ui-muted);font-size:14px;line-height:1.75}
.logs-reference strong{color:var(--ui-ink)}
.logs-archive-filter{align-items:flex-end;margin:18px 0}
.logs-archive-filter>input{max-width:460px}

.log-rules summary{font-size:13px;cursor:pointer}
@container logs (max-width:900px){
 .logs-fields{grid-template-columns:repeat(2,minmax(0,1fr))}
}
@container logs (max-width:650px){
 .logs-retention,.logs-fields{grid-template-columns:minmax(0,1fr)}
 .logs-maintenance{padding:14px 0 0;border:none;border-top:1px solid var(--ui-line)}
 .logs-archive-filter{align-items:stretch;flex-direction:column}
 .logs-filter-actions button{flex:auto}
 .logs-tabs button{gap:4px}
 .logs-detail dl{grid-template-columns:64px minmax(0,1fr)}
}
</style>
