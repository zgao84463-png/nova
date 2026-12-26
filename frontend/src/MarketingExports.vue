<script setup>
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { Download, RefreshCw } from '@lucide/vue'
import { adminApiPath, adminSiteHeaders, isDemoAdmin } from './admin-routing.js'
import { adminDate } from './admin-time.js'

const props = defineProps({ api: { type: Function, required: true } })
const root = '/api/admin/marketing/exports'
const base = (import.meta.env.VITE_API_BASE || '').replace(/\/$/, '')
const jobs = ref([]), sending = ref(new Set()), downloading = ref(new Set())
const expanded = ref(false), error = ref(''), pollError = ref('')
const automatic = new Set()
const inDemo = isDemoAdmin()
const lifetime = new AbortController()
const signal = lifetime.signal
let timer, revision = 0, failures = 0
const retry = [2000, 5000, 10000, 30000, 60000]
const active = job => job.status === 'queued' || job.status === 'running'
const labels = { queued: '排队中', running: '正在生成', ready: '可下载', failed: '生成失败' }
const reportName = kind => kind === 'report' ? '消耗与 ROI' : 'ROI 汇总'
const busy = kind => sending.value.has(kind) || jobs.value.some(j => j.kind === kind && active(j))

async function file(path, kind, range) {
  const response = await fetch(base + adminApiPath(path), {
    credentials: 'include', headers: adminSiteHeaders(), cache: 'no-store', signal
  })
  if (!response.ok || !response.headers.get('content-type')?.includes('text/csv')) {
    const problem = await response.json().catch(() => ({}))
    throw new Error(problem.msg || problem.message || '无法下载，请刷新导出记录后重试')
  }
  const blob = await response.blob()
  if (signal.aborted) return
  const link = document.createElement('a')
  link.href = URL.createObjectURL(blob)
  link.download = (kind === 'report' ? 'marketing-roi' : 'roi-summary') + (range ? '-' + range.replace('_','-') : '') + '.csv'
  link.click()
  setTimeout(() => URL.revokeObjectURL(link.href), 1000)
}
async function download(job) {
  if (downloading.value.has(job.id)) return
  downloading.value.add(job.id)
  error.value = ''
  try {
    await file(root + '/' + encodeURIComponent(job.id) + '/file', job.kind, job.range)
  } catch (e) {
    if (!signal.aborted) error.value = e.message
  } finally { downloading.value.delete(job.id) }
}
function schedule() {
  clearTimeout(timer)
  if (signal.aborted || !jobs.value.length) return
  timer = setTimeout(refresh, jobs.value.some(active) ? 1500 : 60000)
}
async function refresh() {
  const current = ++revision
  clearTimeout(timer)
  try {
    const result = await props.api(root, { signal, cache: 'no-store' })
    if (current !== revision || signal.aborted) return
    jobs.value = Array.isArray(result) ? result : []
    failures = 0
    pollError.value = ''
    for (const job of jobs.value) {
      if (active(job) || !automatic.delete(job.id)) continue
      if (job.status === 'ready' && !document.hidden) void download(job)
    }
    for (const id of automatic) if (!jobs.value.some(j => j.id === id)) automatic.delete(id)
    schedule()
  } catch (e) {
    if (current !== revision || signal.aborted) return
    if (e.status === 401 || e.status === 403) {
      automatic.clear()
      jobs.value = []
      pollError.value = ''
      error.value = '会话或导出权限已变化，请重新确认。'
      return
    }
    if (e.status && e.status < 500 && e.status !== 429) {
      pollError.value = e.message || '无法读取导出记录'
      return
    }
    const delay = retry[Math.min(failures++, retry.length - 1)]
    pollError.value = '暂时无法读取导出进度，' + delay / 1000 + ' 秒后自动重试。'
    timer = setTimeout(refresh, delay)
  }
}
async function submit(kind, filters) {
  if (busy(kind)) return
  const query = Object.fromEntries(Object.entries(filters).filter(([k,v]) =>
    !['snapshot','history','page','size'].includes(k) && v != null && v !== ''))
  sending.value.add(kind)
  error.value = ''
  try {
    // The read-only demo cannot schedule work against a production data source.
    if (inDemo) {
      const suffix = kind === 'report' ? 'export' : 'roi-summary/export'
      await file('/api/admin/marketing/' + suffix + '?' + new URLSearchParams(query),
        kind, query.from + '_' + query.to)
      return
    }
    const job = await props.api(root + '/' + kind, {
      method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(query), signal
    })
    if (signal.aborted) return
    ++revision
    jobs.value = [job, ...jobs.value.filter(item => item.id !== job.id)]
    automatic.add(job.id)
    expanded.value = true
    schedule()
  } catch (e) {
    if (!signal.aborted) error.value = e.status ? e.message : '未能确认导出请求，请先刷新记录，避免重复提交。'
  } finally { sending.value.delete(kind) }
}
function reconnect() {
  if (!inDemo && !document.hidden && (pollError.value || jobs.value.length)) void refresh()
}
onMounted(() => {
  if (inDemo) return
  window.addEventListener('online', reconnect)
  document.addEventListener('visibilitychange', reconnect)
  void refresh()
})
onBeforeUnmount(() => {
  clearTimeout(timer)
  window.removeEventListener('online', reconnect)
  document.removeEventListener('visibilitychange', reconnect)
  lifetime.abort()
})
defineExpose({ submit, busy })
</script>

<template>
  <section v-if="jobs.length || error || pollError" class="export-panel" aria-label="导出记录">
    <div v-if="pollError" role="status" class="export-error">{{ pollError }} <button type="button" @click="refresh">立即重试</button></div>
    <div v-if="error" role="alert" class="export-error">
      {{ error }}
      <button v-if="!inDemo" type="button" @click="refresh">刷新记录</button>
    </div>
    <template v-if="jobs.length">
      <div class="export-head">
        <button type="button" :aria-expanded="expanded" @click="expanded=!expanded">
          <Download :size="15"/>导出记录 · {{ jobs.length }} {{ expanded ? '收起' : '展开' }}
        </button>
        <small aria-live="polite">{{ jobs.some(active) ? '后台生成中，可继续操作' : '生成后保留 10 分钟，服务重启后清空' }}</small>
        <button type="button" aria-label="刷新导出记录" @click="refresh"><RefreshCw :size="14"/></button>
      </div>
      <ul v-if="expanded" aria-live="polite">
        <li v-for="job in jobs" :key="job.id">
          <strong>{{ reportName(job.kind) }}</strong>
          <span>{{ job.range?.replace('_',' 至 ') }}</span>
          <small>申请于 {{ adminDate(job.createdAt) }} UTC−7</small>
          <button v-if="job.status==='ready'" type="button" :disabled="downloading.has(job.id)" @click="download(job)">
            <Download :size="14"/>下载 CSV
          </button>
          <span v-else :class="{ 'export-error': job.status==='failed' }">{{ job.message || labels[job.status] }}</span>
        </li>
      </ul>
    </template>
  </section>
</template>

<style scoped>
.export-panel{border:1px solid var(--mk-line);border-radius:12px;background:var(--mk-paper);padding:10px 14px;color:var(--mk-ink);font-size:13px}
.export-panel :is(.export-head,li){display:flex;align-items:center;flex-wrap:wrap;gap:6px 14px}
.export-panel ul{padding:0;margin:6px 0 0;list-style:none}
.export-panel li{border-top:1px solid var(--mk-line);padding:8px 0}
.export-panel li:last-child{padding-bottom:0}
.export-panel small{color:var(--mk-muted);font-size:12px}
.export-panel :is(.export-head,li)>:last-child{margin-left:auto}
.export-panel button{display:inline-flex;align-items:center;gap:6px;font:inherit;padding:5px 8px;color:var(--mk-accent);background:var(--mk-wash);border-radius:7px;cursor:pointer;border:1px solid var(--mk-line)}
.export-error{color:var(--ui-danger);overflow-wrap:anywhere}
@media(max-width:520px){
 .export-panel .export-head small{order:3;width:100%}
 .export-panel li{display:grid;grid-template-columns:minmax(0,1fr) auto}
 .export-panel li>span:first-of-type{grid-column:1/-1}
 .export-panel li button{grid-row:1;grid-column:2}
 .export-panel li small,.export-panel li>span:last-child{grid-column:1/-1;margin-left:0}
}
</style>
