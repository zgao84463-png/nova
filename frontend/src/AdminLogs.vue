<script setup>
import { metricTone } from './admin-metrics.js'
import { computed, onMounted, onUnmounted, reactive, ref } from 'vue'
import { Activity, Archive, ChevronDown, Download, Filter, Info, RefreshCw, Search, ShieldCheck, X } from '@lucide/vue'
import StudioTableFocus from './StudioTableFocus.vue'
import StudioDialog from './StudioDialog.vue'
import AdminCopy from './AdminCopy.vue'
import { isDemoAdmin } from './admin-routing.js'
import { useAdminConfirm } from './admin-confirm.js'
import AdminDateRange from './AdminDateRange.vue'
import AdminPagination from './AdminPagination.vue'
import SystemLogTable from './SystemLogTable.vue'
import SystemReadNotice from './SystemReadNotice.vue'
import { adminDate, adminRange, adminExportValue } from './admin-time.js'
import { categoryNames, changedFilters, createSystemRead, emptyPage, pageSnapshot, queryUrl, systemCount } from './system-query.js'
import './system-workspace.css'

const props = defineProps({ api: Function })
const base = '/api/admin/logs'
const demo = isDemoAdmin()
const confirmMaintenance = useAdminConfirm()
const tabs = ref('logs')
const more = ref(false)
const showStatus = ref(false)
const maintaining = ref(false)
const maintenanceError = ref(''), message = ref('')
const defaults = { level: '', category: '', module: '', path: '', trace_id: '', q: '', http: '', min_ms: '' }
const levelTones = { ERROR:'danger', WARN:'warning', INFO:'volume' }
const levels = [['', '全部'], ['ERROR', '错误'], ['WARN', '警告'], ['INFO', '信息']]
const exact = [['module', '模块'], ['path', '接口路径'], ['trace_id', '追踪编号'], ['http', '状态'], ['min_ms', '最低耗时']]
const filterLabel = key => key === 'min_ms' ? filters[key] + ' ms' : filters[key]
const filters = reactive({ ...adminRange(1), ...defaults })
const archiveFilters = reactive(adminRange(366))
const archiveQuery = ref('')
const logs = createSystemRead(props.api, args => queryUrl(base, args), emptyPage())
const storage = createSystemRead(props.api, () => base + '/status')
const index = createSystemRead(props.api, args => queryUrl(base + '/archives', args), emptyPage())
const file = createSystemRead(props.api, ({ id, ...args }) => queryUrl(base + '/archives/' + encodeURIComponent(id), args), emptyPage())
const related = createSystemRead(props.api, args => queryUrl(base, args), emptyPage())
const record = createSystemRead(props.api, ({ id }) => base + '/detail/' + encodeURIComponent(id))
const dirty = computed(() => changedFilters(filters, logs.applied))
const archiveDirty = computed(() => !!file.applied && file.applied.q !== archiveQuery.value)
const fileLocked = computed(() => file.busy || !!file.error || archiveDirty.value)
const loadedLevels = computed(() => logs.data.levelCounts || Object.fromEntries((logs.data.levels || []).map(item => [item.level, item.total])))
const allLevels = computed(() => Object.values(loadedLevels.value).reduce((sum, n) => sum + Number(n), 0))
const activeExact = computed(() => exact.filter(([key]) => filters[key]))
const status = computed(() => storage.data || {})
const enabled = computed(() => status.value.archiveEnabled && status.value.r2Enabled)
const storageLabel = computed(() => storage.error ? '状态读取失败' : !storage.data ? '读取归档状态…'
  : status.value.running ? '正在维护' : status.value.lastError ? '归档异常' : enabled.value ? '自动归档已启用' : '归档待配置')
const openedArchive = ref(null)
const selected = ref(null), traceId = ref('')
const selectedData = computed(() => record.data || selected.value)
const sizeText = value => value >= 1048576 ? (value / 1048576).toFixed(1) + ' MB' : ((value || 0) / 1024).toFixed(1) + ' KB'
let timer, disposed = false

function load(page = 1, size = logs.data.size, paginate = false) {
  return logs.run({ ...filters, page, size, snapshot: paginate ? pageSnapshot(logs, filters) : undefined })
}
function setRecent(days) {
  Object.assign(filters, adminRange(days))
  return load()
}
function filterLevel(level) {
  filters.level = level
  return load()
}
function clear() {
  Object.assign(filters, defaults)
  more.value = false
  return load()
}
function changeTab(value) {
  if (tabs.value === value) return
  tabs.value = value
  if (value === 'archives' && !index.applied) void loadArchives()
}
function loadArchives(page = 1, size = index.data.size) {
  return index.run({ ...archiveFilters, page, size })
}
function closeDetail() {
  record.clear()
  selected.value = null
}
async function detail(row) {
  record.clear()
  selected.value = row
  if (!openedArchive.value) await record.run({ id: row.id })
}
function closeArchive() {
  closeDetail()
  file.clear()
  openedArchive.value = null
  archiveQuery.value = ''
}
function readArchive(row = openedArchive.value, page = 1, size = file.data.size) {
  if (!row || demo) return
  if (openedArchive.value?.id !== row.id) {
    file.clear()
    archiveQuery.value = ''
  }
  openedArchive.value = row
  return file.run({ id: row.id, page, size, q: archiveQuery.value })
}
function closeTrace() {
  closeDetail()
  related.clear()
  traceId.value = ''
}
function trace(value, page = 1, size = related.data.size, paginate = false) {
  if (!value) return
  closeDetail()
  if (openedArchive.value) {
    archiveQuery.value = value
    return readArchive()
  }
  if (traceId.value !== value) related.clear()
  traceId.value = value
  // A trace can cross severity, module and category boundaries.
  const { from, to } = logs.applied || filters
  const selection = { from, to, trace_id: value }
  return related.run({ ...selection, page, size, snapshot: paginate ? pageSnapshot(related, selection) : undefined })
}
function loadStatus() { return storage.run() }
async function maintain() {
  if (demo || maintaining.value || storage.busy || storage.error || status.value.running || !enabled.value) return
  const confirmed = await confirmMaintenance(
    '将立即归档超过本地保留期限的日志，回读校验成功后清理相应的本地记录。此操作不影响最近 7 个 UTC 自然日的日志。',
    '启动日志维护', true
  )
  if (!confirmed || disposed || maintaining.value || storage.busy || storage.error || status.value.running || !enabled.value) return
  maintaining.value = true
  maintenanceError.value = message.value = ''
  try {
    await props.api(base + '/maintenance', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: '{}' })
    if (disposed) return
    message.value = '维护任务已提交，请刷新状态查看进度。'
    await loadStatus()
  } catch (e) {
    maintenanceError.value = e.status ? e.message : '维护请求结果未知，请先刷新状态。'
  } finally { maintaining.value = false }
}
function exportPage(source, blocked) {
  const rows = source.data.items
  if (!rows.length || blocked || source.busy || source.error) return
  const keys = Object.keys(rows[0])
  const escape = value => '"' + String(value ?? '').replace(/^(?=\s*[=+@-]|[\t\r\n])/, "'").replaceAll('"','""') + '"'
  const content = '\uFEFF' + [keys, ...rows.map(row => keys.map(key => adminExportValue(key, row[key])))]
    .map(row => row.map(escape).join(',')).join('\r\n')
  const url = URL.createObjectURL(new Blob([content], { type: 'text/csv;charset=utf-8' }))
  const link = document.createElement('a')
  link.href = url
  link.download = (source === file ? '归档日志' : '系统日志') + '-第' + source.data.page + '页.csv'
  link.click()
  setTimeout(() => URL.revokeObjectURL(url), 1000)
}
function poll() {
  if (!document.hidden && status.value.running && !maintaining.value) void loadStatus()
}
onMounted(() => {
  void load()
  void loadStatus()
  timer = setInterval(poll, 30000)
  document.addEventListener('visibilitychange', poll)
})
onUnmounted(() => {
  disposed = true
  clearInterval(timer)
  document.removeEventListener('visibilitychange', poll)
  for (const read of [logs, storage, index, related, file, record]) read.clear()
})
</script>
<template>
  <div class="sys-page admin-logs">
    <div class="sys-nav">
      <nav class="sys-tabs" aria-label="日志来源">
        <button type="button" :aria-pressed="tabs === 'logs'" @click="changeTab('logs')"><Activity :size="16"/>实时日志与异常</button>
        <button type="button" :aria-pressed="tabs === 'archives'" @click="changeTab('archives')"><Archive :size="16"/>R2 历史归档</button>
      </nav>
      <div class="sys-actions log-options">
        <button class="sys-quiet status-link" :class="{ problem: storage.error || status.lastError }" aria-haspopup="dialog" @click="showStatus = true">
          <span class="storage-light" :class="{ ok: enabled && !storage.error && !status.lastError, working: status.running }"></span>
          {{ storageLabel }}<span v-if="status.queued" class="log-queue">排队 {{ systemCount(status.queued) }}</span>
          <span class="status-manage">归档管理</span><ChevronDown :size="14"/>
        </button>
      </div>
    </div>

    <section v-if="tabs === 'logs'" class="admin-card sys-panel">
      <form class="log-form" @submit.prevent="load()">
        <div class="sys-controls log-main-fields">
          <div class="log-date">
            <AdminDateRange v-model:from="filters.from" v-model:to="filters.to" label="日期范围" :max-days="366" @change="load()"/>
            <div class="sys-actions log-shortcuts">
              <button type="button" class="sys-link" @click="setRecent(1)">今天</button>
              <button type="button" class="sys-link" @click="setRecent(7)">近 7 天</button>
            </div>
          </div>
          <label class="log-source">来源
            <select v-model="filters.category" @change="load()">
              <option value="">全部来源</option><option v-for="(label, key) in categoryNames" :key="key" :value="key">{{ label }}</option>
            </select>
          </label>
          <label class="log-term">关键词
            <span class="sys-search"><Search :size="16"/><input v-model.trim="filters.q" type="search" maxlength="250" placeholder="异常、接口或编号"/></span>
          </label>
          <div class="sys-actions">
            <button type="button" class="admin-secondary" :class="{ highlighted: more || activeExact.length }" :aria-expanded="more" @click="more = !more">
              <Filter :size="15"/>精确筛选<span v-if="activeExact.length">{{ activeExact.length }}</span>
            </button>
            <button class="admin-primary" :disabled="logs.busy">{{ logs.busy ? '查询中…' : '查询日志' }}</button>
            <button type="button" class="sys-quiet clear-log" @click="clear">清空条件</button>
          </div>
        </div>
        <div v-if="more" class="sys-controls log-extra">
          <label>模块（精确）<input v-model.trim="filters.module" maxlength="200" placeholder="例如 ApiErrors"/></label>
          <label>接口路径（精确）<input v-model.trim="filters.path" maxlength="250" placeholder="例如 /api/home"/></label>
          <label>HTTP 状态段
            <select v-model="filters.http" @change="load()">
              <option value="">全部状态</option>
              <option value="2xx">2xx 成功</option><option value="3xx">3xx 重定向</option>
              <option value="4xx">4xx 请求错误</option><option value="5xx">5xx 服务异常</option>
            </select>
          </label>
          <label>最低耗时
            <select v-model="filters.min_ms" @change="load()">
              <option value="">全部耗时</option>
              <option value="500">≥ 500 ms</option><option value="1000">≥ 1 秒</option>
              <option value="3000">≥ 3 秒</option><option value="5000">≥ 5 秒</option>
            </select>
          </label>
          <label>追踪编号<input v-model.trim="filters.trace_id" maxlength="32" placeholder="X-Trace-ID 或 traceId"/></label>
        </div>
        <div v-else-if="activeExact.length" class="sys-actions log-tags">
          <button v-for="[key, label] in activeExact" :key="key" type="button" class="sys-quiet" :aria-label="'移除' + label + '筛选'" @click="filters[key] = ''; load()">
            <span class="sys-cut">{{ label }} · {{ filterLabel(key) }}</span><X :size="14"/>
          </button>
        </div>
      </form>
      <p v-if="dirty && !logs.busy && !logs.error" class="sys-dirty" role="status">筛选已修改，请查询后再翻页或导出。</p>
      <SystemReadNotice :query="logs" />
      <hr class="sys-separator"/>
      <StudioTableFocus title="系统日志" :page="logs.data.page" :disabled="!logs.data.items.length">
        <template #heading>
          <div class="sys-row log-tools">
            <div class="sys-switch logs-counts" role="group" aria-label="按日志级别筛选">
              <button v-for="[level, label] in levels" :key="level" type="button" :aria-pressed="filters.level === level"
                :title="level || '全部级别'" @click="filterLevel(level)">
                <i v-if="level" :class="'mark-' + level"></i>{{ label }}
                <b v-if="logs.applied && (logs.data.levelCounts || !logs.applied.level || logs.applied.level === level)"
                   :data-metric="metricTone(levelTones[level],loadedLevels[level])">{{ systemCount(level ? loadedLevels[level] : (logs.data.levelCounts ? allLevels : logs.data.total)) }}</b>
              </button>
            </div>
            <div class="sys-actions">
              <span v-if="logs.updated" class="sys-caption last-read" title="1 分钟内翻页沿用计数，刷新可读取最新记录">{{ adminDate(logs.updated).slice(-8) }} 查询</span>
              <button type="button" class="admin-secondary" :disabled="logs.busy" aria-label="刷新日志" title="刷新日志" @click="load(dirty ? 1 : logs.data.page)"><RefreshCw :size="15"/></button>
              <button type="button" class="admin-secondary" :disabled="logs.busy || dirty || !!logs.error || !logs.data.items.length" @click="exportPage(logs, dirty)"><Download :size="15"/>导出当前页</button>
            </div>
          </div>
        </template>
        <template #status><SystemReadNotice :query="logs"/></template>
        <SystemLogTable :rows="logs.data.items" :busy="logs.busy" label="系统日志列表" traceable @detail="detail" @trace="trace"/>
        <AdminPagination :page="logs.data.page" :size="logs.data.size" :total="logs.data.total" :busy="logs.busy || dirty" @update:page="load($event, logs.data.size, true)" @update:size="load(1, $event, true)"/>
      </StudioTableFocus>
    </section>

    <section v-else class="admin-card sys-panel">
      <form class="sys-controls archive-fields" @submit.prevent="loadArchives()">
        <AdminDateRange v-model:from="archiveFilters.from" v-model:to="archiveFilters.to" label="日志日期" :max-days="366" @change="loadArchives()"/>
        <button class="admin-primary" :disabled="index.busy">查询归档</button>
        <p class="sys-caption"><ShieldCheck :size="14"/>加密保存，仅在后台验证权限后读取。</p>
      </form>
      <SystemReadNotice :query="index"/>
      <StudioTableFocus title="历史归档" :page="index.data.page" :disabled="!index.data.items.length">
        <template #heading><h2 class="sys-title"><Archive :size="17"/>历史归档 <span class="sys-muted">共 {{ systemCount(index.data.total) }} 份</span></h2></template>
        <template #status><SystemReadNotice :query="index"/></template>
        <div class="table-wrap sys-table archive-list" role="region" aria-label="归档文件" tabindex="0">
          <table>
            <thead><tr><th style="width:32%">日志日期 · UTC−7</th><th>记录数</th><th>加密文件大小</th><th style="width:22%">归档时间</th><th style="width:146px">操作</th></tr></thead>
            <tbody>
              <tr v-for="item in index.data.items" :key="item.id" class="archive-item">
                <td>{{ adminDate(item.coverageFrom) }}<br/>至 {{ adminDate(item.coverageUntil) }}</td>
                <td>{{ systemCount(item.record_count) }} 条</td>
                <td>{{ sizeText(item.bytes) }}</td>
                <td><small>归档于 </small>{{ adminDate(item.created_at) }}</td>
                <td><span v-if="demo" class="sys-muted">演示只读</span><button v-else class="admin-secondary" aria-haspopup="dialog" @click="readArchive(item)">查看归档内容</button></td>
              </tr>
              <tr v-if="!index.data.items.length"><td colspan="5" class="sys-empty">{{ index.busy ? '查询中…' : '所选日期暂无归档' }}</td></tr>
            </tbody>
          </table>
        </div>
        <AdminPagination :page="index.data.page" :size="index.data.size" :total="index.data.total" :busy="index.busy" @update:page="loadArchives($event)" @update:size="loadArchives(1, $event)"/>
      </StudioTableFocus>
      <StudioDialog v-if="openedArchive" title="归档内容" :subtitle="adminDate(openedArchive.coverageFrom) + ' 至 ' + adminDate(openedArchive.coverageUntil) + ' · UTC−7'"
        size="full" stable @close="closeArchive">
        <form class="sys-controls archive-search" @submit.prevent="readArchive()">
          <span class="sys-search"><Search :size="16"/><input v-model.trim="archiveQuery" type="search" aria-label="搜索当前归档" maxlength="250" placeholder="搜索当前归档内的原因、接口或编号"/></span>
          <button class="admin-primary" :disabled="file.busy">搜索内容</button>
          <button type="button" class="admin-secondary" :disabled="fileLocked || !file.data.items.length" @click="exportPage(file, archiveDirty)"><Download :size="15"/>导出当前页</button>
        </form>
        <p v-if="archiveDirty && !file.busy && !file.error" class="sys-dirty">搜索词已修改，请先搜索。</p>
        <SystemReadNotice :query="file"/>
        <SystemLogTable :rows="file.data.items" :busy="file.busy" label="归档内容" @detail="detail"/>
        <AdminPagination :page="file.data.page" :size="file.data.size" :total="file.data.total" :busy="fileLocked" @update:page="readArchive(openedArchive, $event)" @update:size="readArchive(openedArchive, 1, $event)"/>
      </StudioDialog>
    </section>

    <StudioDialog v-if="traceId" title="同一追踪编号的日志" :subtitle="traceId" size="full" stable @close="closeTrace">
      <div class="sys-row trace-info">
        <span class="sys-caption">{{ (logs.applied || filters).from }} 至 {{ (logs.applied || filters).to }} · UTC−7 · 包含全部级别与来源</span>
        <AdminCopy :value="traceId" label="追踪编号"/>
      </div>
      <SystemReadNotice :query="related"/>
      <SystemLogTable :rows="related.data.items" :busy="related.busy" label="追踪明细" @detail="detail"/>
      <AdminPagination :page="related.data.page" :size="related.data.size" :total="related.data.total" :busy="related.busy" @update:page="trace(traceId, $event, related.data.size, true)" @update:size="trace(traceId, 1, $event, true)"/>
    </StudioDialog>

    <StudioDialog v-if="selected" class="logs-detail" size="wide" stable title="日志详情"
      :subtitle="[selected.level, adminDate(selected.created_at), 'UTC−7'].join(' · ')" @close="closeDetail">
      <p v-if="record.busy" role="status" class="studio-status">正在读取日志…</p>
      <SystemReadNotice v-else-if="record.error" :query="record"/>
      <template v-else>
        <dl class="sys-data">
          <dt>来源 / 模块</dt><dd>{{ categoryNames[selectedData.category] || selectedData.category || '—' }} · {{ selectedData.module || '—' }}</dd>
          <dt>请求</dt><dd>{{ selectedData.method }} {{ selectedData.path || '后台任务' }}</dd>
          <dt>状态 / 耗时</dt><dd>{{ selectedData.status ? 'HTTP ' + selectedData.status : '—' }} · {{ selectedData.duration_ms == null ? '—' : selectedData.duration_ms + ' ms' }} · {{ selectedData.actor || '—' }}</dd>
          <dt>描述</dt><dd>{{ selectedData.message || '—' }}</dd>
          <dt>追踪编号</dt><dd>{{ selectedData.trace_id || '—' }} <AdminCopy :value="selectedData.trace_id" label="追踪编号"/></dd>
          <dt v-if="selectedData.exception_class">异常类型</dt><dd v-if="selectedData.exception_class">{{ selectedData.exception_class }}</dd>
          <dt v-if="selectedData.reason">原因</dt><dd v-if="selectedData.reason">{{ selectedData.reason }}</dd>
        </dl>
        <div class="sys-row stack-title"><h3 class="sys-title">异常堆栈</h3><AdminCopy :value="selectedData.stack" label="堆栈"/></div>
        <pre :class="{ empty: !selectedData.stack }">{{ selectedData.stack || '此日志没有异常堆栈。' }}</pre>
        <details v-if="selectedData.reason || selectedData.stack" class="log-rules"><summary>排查参考</summary>
          <p>先查看原因和堆栈中首个业务代码位置，再查同一追踪编号的请求。超时检查服务连接，数据库异常检查表结构，归档失败检查存储状态。</p>
        </details>
      </template>
      <template v-if="selectedData.trace_id && !traceId && !record.error && !record.busy" #footer>
        <button class="admin-secondary" @click="trace(selectedData.trace_id)">{{ openedArchive ? '在当前归档中追踪' : '查询该追踪编号' }}</button>
      </template>
    </StudioDialog>

    <StudioDialog v-if="showStatus" title="保留与自动归档" size="medium" @close="showStatus = false">
      <SystemReadNotice :query="storage"/>
      <div v-if="storage.data" class="log-retention">
        <h3 class="sys-title"><ShieldCheck :size="18"/>{{ storageLabel }}</h3>
        <p>本地保留最近 {{ status.localDays || 7 }} 个 UTC 自然日，R2 {{ status.r2Retention || '长期保留' }}。较早的日志经压缩加密上传并回读校验成功后才从本地清理。失败会保留原记录并自动重试。</p>
        <dl class="sys-data">
          <dt>计划</dt><dd>{{ status.schedule || '—' }}</dd>
          <dt>待归档</dt><dd>{{ status.pendingArchiveCapped ? '超过 10,000' : systemCount(status.pendingArchive) }} 条</dd>
          <dt>已归档</dt><dd>{{ systemCount(status.archiveCount) }} 份</dd>
          <dt>写入排队</dt><dd>{{ systemCount(status.queued) }} 条</dd>
          <dt>上次运行</dt><dd>{{ adminDate(status.lastRun) }} · UTC−7</dd>
          <dt>上次成功</dt><dd>{{ adminDate(status.lastSuccess) }} · UTC−7</dd>
        </dl>
        <p v-if="status.lastError" role="alert" class="sys-notice">{{ status.lastError }}</p>
      </div>
      <p v-else-if="storage.busy" role="status">正在读取归档状态…</p>
      <p v-if="maintenanceError" role="alert" class="sys-notice">{{ maintenanceError }}</p>
      <p v-if="message" role="status" class="admin-success">{{ message }}</p>
      <template #footer>
        <button class="admin-secondary" :disabled="storage.busy || maintaining" @click="loadStatus"><RefreshCw :size="15"/>刷新状态</button>
        <button v-if="!demo" class="admin-primary" :disabled="storage.busy || !!storage.error || maintaining || status.running || !enabled" @click="maintain">立即维护</button>
      </template>
    </StudioDialog>
    <details class="log-rules"><summary><Info :size="15"/>级别与记录说明</summary><p>错误（ERROR）表示处理失败，警告（WARN）包括业务拒绝和外部服务告警，信息（INFO）包括接口状态和耗时。按 UTC−7 查询，默认今天。1 分钟内翻页可复用计数和位置，点击刷新读取最新记录。追踪只保留已查询日期与追踪编号。日志页自身的查询不会产生访问日志。服务器系统日志不受这里的归档操作影响。</p></details>
  </div>
</template>

<style scoped>
.status-link .storage-light{width:8px;height:8px;border-radius:50%;background:var(--ui-warning);flex:none}
.status-link .storage-light.ok{background:var(--ui-teal)}
.status-link .storage-light.working{background:var(--ui-accent)}
.status-link.problem,.status-link.problem .storage-light{color:var(--ui-danger)}
.status-link.problem .storage-light{background:currentColor}
.status-manage{color:var(--ui-accent);border-left:1px solid var(--ui-line);margin-left:5px;padding-left:11px}
.log-date{flex:1 0 244px;position:relative;min-width:0}
.log-date .log-shortcuts{position:absolute;right:6px;top:-2px;gap:10px}
.log-date .sys-link{font-size:12px;min-height:18px}
.log-source{flex:1 1 134px}
.log-term{flex:3 1 200px}
.log-extra{padding-top:13px}
.log-extra label{flex:1 1 154px}
.log-extra label:last-child{flex-grow:1.5}
.log-tags{margin-top:10px}
.log-tags button{max-width:100%}
.log-main-fields .admin-secondary.highlighted,.log-tags button{color:var(--ui-accent);background:var(--ui-tint);border-color:var(--indigo-6)}
.clear-log{min-height:39px}
.log-tools .sys-actions{flex-wrap:nowrap}
.log-tools .last-read{font-size:12px;margin-right:3px}
.logs-counts i{width:7px;height:7px;border-radius:50%;display:inline-block}
.logs-counts .mark-ERROR{background:var(--ui-danger)}
.logs-counts .mark-WARN{background:var(--amber-10,#d58b0c)}
.logs-counts .mark-INFO{background:var(--indigo-9)}
.logs-counts b{font-weight:600;font-size:14px;color:var(--metric-ink,inherit)}
.logs-counts button{padding-inline:9px}
.log-retention p,.log-rules{line-height:1.7;font-size:13px;color:var(--ui-muted);overflow-wrap:anywhere}
.log-rules summary,.archive-fields .sys-caption{display:flex;align-items:center;gap:6px}
.log-rules summary{cursor:pointer;width:fit-content}
.log-rules summary svg{color:var(--ui-accent)}
.log-queue{font-variant-numeric:tabular-nums}
.stack-title{margin:17px 0 10px}
.logs-detail pre{white-space:pre-wrap;overflow-wrap:anywhere;font-size:13px;line-height:1.65;background:#152035;color:#e3ebfa;padding:15px;border-radius:10px;margin:0 0 15px}
.logs-detail pre.empty{color:var(--ui-muted);background:var(--ui-wash)}
.trace-info,.archive-search{margin-bottom:12px}
.archive-search .sys-search{flex:1 1 260px}
.archive-fields .sys-caption{margin-left:auto}
.archive-item small{display:none}
@container sys-table (max-width:760px){
  .admin-logs .archive-list .archive-item{display:grid;grid-template-columns:1fr 1fr;gap:6px 10px;align-items:center}
  .archive-item td:first-child,.archive-item td:nth-child(4){grid-column:1/-1}
  .archive-item td:last-child{grid-column:1/-1}
  .archive-item td:nth-child(4) small{display:inline}
  .archive-item br{display:none}
}
@container sys-page (max-width:964px){
  .log-date{flex:1 1 250px}
  .log-source{flex:1 1 150px}
  .log-term{flex:3 1 200px}
  .log-main-fields .sys-actions{margin-left:auto}
}
@container sys-page (max-width:760px){
  .admin-logs .log-main-fields{display:grid;grid-template-columns:minmax(220px, 1.5fr) minmax(118px, 1fr)}
  .log-main-fields .sys-actions{gap:7px;grid-column:1/-1;margin:0}
  .log-term{grid-column:1/-1}
  .log-options{margin-left:auto}
  .log-tools .last-read{display:none}
  .archive-fields .sys-caption{margin:0}
}
@container sys-page (max-width:445px){
  .sys-nav{gap:5px}
  .admin-logs .sys-tabs{width:100%}
  .sys-tabs button{flex:1;padding-inline:4px}
  .log-options{margin:0}
  .admin-logs .log-main-fields{grid-template-columns:minmax(103px,.74fr) minmax(0,1.4fr)}
  .log-date{grid-column:1/-1}
  .log-source{grid-column:1}
  .log-term{grid-column:2}
  .admin-logs .log-source select{font-size:14px;padding-left:7px}
  .admin-logs .log-term input::placeholder{font-size:13px}
  .log-main-fields .sys-actions{gap:5px}
  .log-main-fields .sys-actions button{padding:7px 9px!important;font-size:13px!important}
  .log-extra label,.archive-fields :deep(.admin-date-range){flex-basis:100%}
  .log-extra label:nth-child(3),.log-extra label:nth-child(4){flex-basis:116px}
  .logs-counts{gap:3px}
  .logs-counts button{padding:5px 6px;gap:4px}
  .logs-counts b{font-size:13px}
  .log-tools .sys-actions{gap:5px}
  .admin-logs :deep(.studio-focus-tools>.log-tools){display:contents}
  .admin-logs .logs-counts{flex:1 0 100%}
  .admin-logs .log-tools .admin-secondary{padding:6px 9px}
  .admin-logs :deep(.studio-focus-tools){gap:9px 5px}
}
</style>
