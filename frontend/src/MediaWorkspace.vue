<script setup>
import StudioDialog from './StudioDialog.vue'
import { CloudUpload, FolderOpen, ListVideo } from '@lucide/vue'
import { useAdminConfirm } from './admin-confirm.js'
const askAdmin = useAdminConfirm()
import { adminMediaUrl } from './admin-routing.js'
import AdminDateRange from './AdminDateRange.vue'
import { adminDate } from './admin-time.js'
import AdminPagination from './AdminPagination.vue'
import { usePagination } from './use-pagination.js'
import SearchableSelect from './SearchableSelect.vue'
import { computed, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { changedFilters, createSystemRead, emptyPage, queryUrl } from './system-query.js'
import SystemReadNotice from './SystemReadNotice.vue'
import { runUploadPool, sendVideoFile, appendFiles, renumberFiles, uploadConflictNote } from './upload-pool.js'
import AdminIcon from './AdminIcon.vue'
import HlsPlayer from './HlsPlayer.vue'

const props = defineProps({ api: Function, mode: String, dramas: Array, jobs: Array, initialDramaId: Number, site: String })
const emit = defineEmits(['refresh'])
const config = ref({ enabled: false, bucket: '', publicDomain: '' })
const dramaId = ref(props.dramas.some(d => d.id === props.initialDramaId) ? props.initialDramaId : '')
const batch = ref(null)
const pickMode = ref('append')
const locked = computed(() => !!batch.value)
const startNumber = ref(1)
const replace = ref(false)
const files = ref([])
const sorting = ref('name')
const uploadConcurrency = ref(3)
const activeRequests = new Set()
let disposed = false
const objects = ref([])
const selection = ref([])
const prefix = ref('')
const nextToken = ref(null)
const loading = ref(false)
const working = ref(false)
const error = ref('')
const message = ref('')
const preview = ref(null)
const uploadInput = ref(null)
const binding = ref(false)
const bindingSort = ref('name')
const maxFile = 2 * 1024 ** 3
const collator = new Intl.Collator('zh-CN', { numeric: true, sensitivity: 'base' })
const supported = name => /\.(mp4|mov|mkv|webm|avi|m4v)$/i.test(name)
const basename = key => key.split('/').at(-1)
const previewUrl = object => config.value.playbackMode === 'cdn' ? object.url : (import.meta.env.VITE_API_BASE || '').replace(/\/$/, '') + adminMediaUrl('/api/admin/storage/preview?' + new URLSearchParams({ key: object.key }))
const formatSize = n => n >= 1024 ** 3 ? (n / 1024 ** 3).toFixed(2) + ' GB' : (n / 1024 ** 2).toFixed(1) + ' MB'
const statuses = { UPLOADING: '保存原片', QUEUED: '排队中', PROCESSING: '转码 / 上传 HLS', COMPLETED: '已发布', FAILED: '失败' }
const selectedDrama = computed(() => props.dramas.find(d => d.id === dramaId.value))
const pendingFiles = computed(() => files.value.filter(f => f.status !== 'done'))
const queuedObjects = computed(() => {
  const chosen = objects.value.filter(o => selection.value.includes(o.key) && supported(o.key))
  return chosen.sort((a, b) => bindingSort.value === 'modified' ? new Date(a.modified) - new Date(b.modified) || collator.compare(basename(a.key), basename(b.key)) : collator.compare(basename(a.key), basename(b.key)))
})
const partlySubmitted = computed(() => files.value.some(f => f.status === 'done'))
const hasConflict = number => selectedDrama.value?.episodeNumbers?.includes(number) ?? selectedDrama.value?.episodes?.some(e => e.number === number)

watch([dramaId,selection,bindingSort],()=>{ replace.value=false },{deep:true,flush:'sync'})
const manualNumbers = computed(() => files.value.some(item=>item.manualNumber))
function arrange() {
  if (working.value || locked.value || partlySubmitted.value) return
  files.value.sort((a, b) => sorting.value === 'modified' ? a.file.lastModified - b.file.lastModified || collator.compare(a.file.name, b.file.name) : collator.compare(a.file.name, b.file.name))
  if (!manualNumbers.value) renumberFiles(files.value,startNumber.value)
  replace.value = false
}
async function requestNumbering() {
  if (working.value || locked.value || partlySubmitted.value) return
  if (!Number.isInteger(startNumber.value) || startNumber.value<1 || startNumber.value+files.value.length-1>100000) {
    error.value='请检查起始集数及最后一集，允许范围为 1 至 100000'; return
  }
  const changes = files.value.map((item,i)=>({item,next:startNumber.value+i})).filter(x=>x.item.number!==x.next)
  if (manualNumbers.value && changes.length) {
    const preview = changes.slice(0,6).map(({item,next})=>item.file.name+'（'+item.number+' → '+next+'）').join('、')
    if (!await askAdmin('将重排 ' + changes.length + ' 个文件的集号，手工标题保留。' + preview + (changes.length>6?'等。':''),'确认重排集号')) return
  }
  replace.value=false
  renumberFiles(files.value,startNumber.value)
}
async function chooseFiles(event) {
  if (working.value) return
  error.value = ''; message.value = ''
  const values = Array.from(event.target.files || [])
  event.target.value = ''
  if (!values.length) return
  const invalid = values.find(f => !supported(f.name) || f.size === 0 || f.size > maxFile)
  if (invalid) { error.value = invalid.name+'：请上传不超过 2GB 的有效视频'; return }
  const append = files.value.length && pickMode.value==='append'
  if (values.length + (append ? files.value.length : 0) > 500) { error.value = '每批最多选择 500 集'; return }
  if (!append && files.value.length && !await askAdmin('将移除当前列表中的 '+files.value.length+' 个文件及手工编辑，已提交的任务不受影响。是否替换整批？','替换整批',true)) return
  if (!append) batch.value=null
  replace.value = false
  files.value = appendFiles(append ? files.value : [],values,startNumber.value)
  if (!append) { arrange();filePager.page.value=1 }
  else filePager.page.value=Math.ceil(files.value.length/filePager.size.value)
  pickMode.value='append'
}
function move(index,offset) {
  const next=index+offset
  if (working.value || locked.value || partlySubmitted.value || next<0 || next>=files.value.length) return
  ;[files.value[index],files.value[next]]=[files.value[next],files.value[index]]
  if (!manualNumbers.value) renumberFiles(files.value,startNumber.value)
  replace.value=false
}
async function separateBatch() {
  if (!locked.value || working.value) return
  const pending = pendingFiles.value
  if (pending.length && !await askAdmin('把尚未完成的 '+pending.length+' 个文件转入新批次？已完成的文件不再提交。新批次需要重新选择短剧。','另开批次',true)) return
  files.value=pending.map(item=>({...item,status:'ready',failure:'',progress:0}))
  batch.value=null; dramaId.value=''; replace.value=false; message.value=''; error.value=''
  filePager.page.value=1
}
async function loadObjects(append = false) {
  loading.value = true; error.value = ''
  try {
    const params = new URLSearchParams({ prefix: prefix.value, token: append ? nextToken.value || '' : '' })
    const result = await props.api('/api/admin/storage/objects?' + params)
    objects.value = append ? [...objects.value, ...result.items] : result.items
    if (!append) selection.value = []
    nextToken.value = result.nextToken || null
  } catch (e) { error.value = e.message } finally { loading.value = false }
}
async function uploadFiles() {
  if (working.value || !pendingFiles.value.length) return
  error.value = ''; message.value = ''
  if (props.mode === 'upload') {
    if (!selectedDrama.value) { error.value = '请选择短剧'; return }
    if (batch.value && (batch.value.site!==props.site || batch.value.dramaId!==dramaId.value)) { error.value = '请回到本批次的原站点和短剧重试'; return }
    const numbers = pendingFiles.value.map(f => f.number)
    if (new Set(files.value.map(f=>f.number)).size !== files.value.length || numbers.some(n => !Number.isInteger(n) || n < 1 || n > 100000)) { error.value = '集数必须为不重复的正整数'; return }
    if (pendingFiles.value.some(f => !f.title.trim())) { error.value = '每集都需要标题'; return }
    if (!replace.value && numbers.some(hasConflict)) { error.value = '部分集数已存在，请调整起始集数或选择替换'; return }
    const conflicts=pendingFiles.value.filter(f=>hasConflict(f.number))
    if (replace.value && !(await askAdmin(uploadConflictNote(selectedDrama.value,conflicts.length?conflicts:pendingFiles.value), '替换剧集', true))) { replace.value=false;return }
    if (!batch.value) batch.value = { site:props.site, dramaId:dramaId.value, title:selectedDrama.value.title }

  }
  working.value = true
  let success = 0, failed = 0, synced = 0
  try {
    const csrf = await props.api('/api/auth/csrf')
    const pending = pendingFiles.value.slice()
    let stopped = false
    await runUploadPool(pending, uploadConcurrency.value, async item => {
      item.failure = ''; item.status = 'uploading'; item.progress = 0
      try {
        const form = new FormData(); form.append('file', item.file)
        if (props.mode === 'upload') {
          form.append('dramaId', batch.value.dramaId); form.append('episodeNumber', item.number)
          form.append('title', item.title.trim()); form.append('replace', replace.value)
        }
        const result = await sendVideoFile(props.mode === 'storage' ? '/api/admin/storage/objects' : '/api/admin/videos', form, item, csrf.token, activeRequests, batch.value?.site)
        if (result?.seriesId) synced++
        item.progress = 100; item.status = 'done'; success++
      } catch (e) { item.status = 'failed'; item.failure = e.message; failed++; if (e.status === 401 || e.status === 403) stopped = true }
    }, () => disposed || stopped)
    if (disposed) return
    replace.value=false
    emit('refresh')
    message.value = `${success} 个视频${props.mode === 'upload' ? '已提交 HLS 处理' : '已保存到 R2'}${synced ? `，${synced} 集已同步到对应短剧文件夹` : ''}${failed ? `，${failed} 个失败，可重新提交失败项` : ''}`
    if (props.mode === 'storage') await loadObjects()
  } catch (e) { if (!disposed) error.value = e.message } finally { working.value = false }
}
async function copyLink(object) {
  try { await navigator.clipboard.writeText(object.url); message.value = '视频链接已复制' } catch { error.value = '复制失败，请从预览区域复制链接' }
}
async function removeObject(object) {
  if (working.value || !(await askAdmin(`确定删除 ${basename(object.key)}？此操作将永久删除 R2 中的这个文件。`, '永久删除', true))) return
  working.value = true; error.value = ''
  try { await props.api('/api/admin/storage/objects?' + new URLSearchParams({ key: object.key }), { method: 'DELETE' }); await loadObjects(); message.value = '文件已删除' }
  catch (e) { error.value = e.message } finally { working.value = false }
}
async function bindObjects() {
  if (!dramaId.value || !queuedObjects.value.length || !Number.isInteger(startNumber.value) || startNumber.value < 1) { error.value = '请选择短剧、原片与有效起始集数'; return }
  if (!replace.value && queuedObjects.value.some((o, i) => hasConflict(startNumber.value + i))) { error.value = '集数已存在，请调整起始集数或选择替换'; return }
  if (!selectedDrama.value) { error.value = '请重新选择短剧'; return }
  const targets=queuedObjects.value.map((o,i)=>({file:{name:basename(o.key)},number:startNumber.value+i}))
  if (replace.value && !(await askAdmin(uploadConflictNote(selectedDrama.value, targets), '替换片源', true))) { replace.value=false;return }
  working.value = true; error.value = ''
  try {
    const entries = queuedObjects.value.map((o, i) => ({ key: o.key, number: startNumber.value + i, title: `第 ${startNumber.value + i} 集` }))
    await props.api('/api/admin/storage/episodes', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ dramaId: dramaId.value, replace: replace.value, entries }) })
    message.value = `${entries.length} 集已加入 HLS 队列`; binding.value = false; selection.value = []; emit('refresh')
  } catch (e) { error.value = e.message } finally { working.value = false }
}
async function retry(job) {
  if (tasksBlocked.value) return
  working.value = true; error.value = ''
  try {
    await props.api(`/api/admin/jobs/${job.id}/retry`, { method: 'POST' })
    if (disposed) return
    message.value = '任务已重新提交'
    emit('refresh')
    await loadTasks()
  } catch (e) { error.value = e.message } finally { working.value = false }
}
async function configureCors() {
  if (working.value) return
  working.value = true; error.value = ''
  try { await props.api('/api/admin/storage/cors', { method: 'POST' }); message.value = '已为当前网站配置 HLS 播放跨域权限' }
  catch (e) { error.value = e.message } finally { working.value = false }
}
async function migrateLocal() {
  if (working.value || !(await askAdmin('将当前使用的本地视频迁入 R2 并生成 HLS？原有文件保留，新片源全部上传完成后才替换。', '迁移视频'))) return
  working.value = true; error.value = ''
  try { const jobs = await props.api('/api/admin/storage/migrate-local', { method: 'POST' }); message.value = jobs.length ? `${jobs.length} 个本地视频已提交迁移` : '没有需要迁移的本地视频'; emit('refresh') }
  catch (e) { error.value = e.message } finally { working.value = false }
}
const filePager=usePagination(files),objectPager=usePagination(objects),bindingPager=usePagination(queuedObjects)
const taskDefaults = () => ({ q: '', status: '', dramaId: '', from: '', to: '' })
const taskFilters = reactive(taskDefaults())
const taskRead = createSystemRead(props.api, args => queryUrl('/api/admin/search/jobs', args), emptyPage())
const taskPage = computed(() => taskRead.data)
const taskDirty = computed(() => changedFilters(taskFilters, taskRead.applied))
const tasksBlocked = computed(() => working.value || taskRead.busy || taskDirty.value || !!taskRead.error)
function loadTasks(page = taskPage.value.page, size = taskPage.value.size, filters = taskRead.applied || taskFilters) {
  return taskRead.run({ ...filters, page, size })
}
function searchTasks() { return loadTasks(1, taskPage.value.size, taskFilters) }
function resetTasks() { Object.assign(taskFilters, taskDefaults()); return searchTasks() }
watch(() => props.jobs, () => {
  if (taskRead.applied && !tasksBlocked.value) void loadTasks()
})
onMounted(async () => {
  if (props.mode !== 'storage') void loadTasks()
  try {
    config.value = await props.api('/api/admin/storage/config')
    if (props.mode === 'storage' && config.value.enabled) await loadObjects()
  } catch (e) { error.value = e.message }
})
onUnmounted(() => { disposed = true; taskRead.clear(); activeRequests.forEach(xhr => xhr.abort()) })
</script>

<template>
  <div class="media-workspace">
    <div class="studio-mode"><span>云端存储 · {{ config.bucket || 'R2' }} · {{ config.publicDomain || '未配置播放域名' }}</span><b :class="{ offline: !config.enabled }">{{ config.enabled ? 'R2 已配置' : '等待配置' }}</b></div>
    <p v-if="error" class="admin-error global-message" role="alert">{{ error }}</p>
    <p v-if="message" class="admin-success global-message" role="status">{{ message }}</p>
    <section class="admin-card">
      <div class="section-head"><div><h2 class="studio-panel-title"><CloudUpload :size="18" aria-hidden="true" />{{ mode === 'storage' ? '上传视频素材' : '整剧 / 单集上传' }}</h2></div><span class="count-pill">{{ files.length }} 个视频</span></div>
      <div class="media-controls" v-if="mode === 'upload'">
        <label>所属短剧<SearchableSelect drama v-model="dramaId" :disabled="working || locked" :options="(dramas || []).map(d => ({ value: d.id, label: d.title, keywords: d.en }))" placeholder="选择短剧" search-placeholder="搜索短剧名称或编号…" aria-label="所属短剧" /></label>
        <label>起始集数<input v-model.number="startNumber" :disabled="working || locked" type="number" min="1" max="100000" @change="requestNumbering" /></label>
        <label>文件排序<select v-model="sorting" :disabled="working || locked" @change="arrange"><option value="name">文件名数字顺序（1、2、10）</option><option value="modified">修改时间：从早到晚</option></select></label>
      </div>
      <div v-if="locked" class="admin-hint" role="status">本批次已锁定《{{batch.title}}》#{{batch.dramaId}} · {{batch.site}}。重试只提交未完成项。
        <button type="button" class="admin-secondary" :disabled="working" @click="separateBatch">{{pendingFiles.length?'将未完成项另开批次':'开始新批次'}}</button>
      </div>
      <div v-if="files.length" class="media-controls">
        <label>再次选文件<select v-model="pickMode" :disabled="working"><option value="append">追加到末尾</option><option value="replace">替换整批</option></select></label>
        <button v-if="mode==='upload' && manualNumbers && !locked" type="button" class="admin-secondary" :disabled="working" @click="requestNumbering">按当前顺序重排集号</button>
      </div>
      <label class="file-picker media-dropzone"><span class="upload-symbol"><AdminIcon name="upload" :size="28" /></span><strong>选择一集，或一次选择整部剧</strong><small>MP4 / MOV / MKV / WebM / AVI / M4V · 每个文件最大 2GB · 最多 500 集</small><input ref="uploadInput" type="file" accept=".mp4,.mov,.mkv,.webm,.avi,.m4v" multiple :disabled="working" @change="chooseFiles" /></label>
      <p class="admin-hint">{{ mode === 'storage' ? '素材保存在 R2，可从下方文件列表选择原片并绑定到一部短剧。' : '先确认集数和排序。已绑定短剧文件夹的作品会自动同步原片和转码状态；HLS 全部保存成功后才发布新片源。' }}</p>
      <div v-if="files.length" class="table-wrap upload-preview"><table><thead><tr><th>顺序 / 文件</th><th v-if="mode === 'upload'">集数</th><th v-if="mode === 'upload'">剧集标题</th><th>上传状态</th><th>调整</th></tr></thead><tbody>
        <tr v-for="(item, pageIndex) in filePager.items.value" :key="item.file"><td><b>{{ item.file.name }}</b><small class="media-subtext">{{ formatSize(item.file.size) }} · {{ adminDate(item.file.lastModified) }}</small></td><td v-if="mode === 'upload'"><input v-model.number="item.number" type="number" min="1" :disabled="working || locked || item.status === 'done'" @input="item.manualNumber=true;replace=false" class="episode-number-input" /><small v-if="hasConflict(item.number)" class="media-subtext">已有此集</small></td><td v-if="mode === 'upload'"><input v-model="item.title" @input="item.manualTitle=true" maxlength="160" :disabled="working || item.status === 'done'" /></td><td><span :class="['upload-state', item.status]">{{ ({ ready: '待上传', uploading: `${item.progress}%`, saving: '保存到 R2…', done: mode === 'storage' ? '已入库' : '已提交转码', failed: '失败' })[item.status] }}</span><small v-if="item.failure" class="admin-error media-subtext">{{ item.failure }}</small></td><td><button :disabled="working || ((filePager.page.value-1)*filePager.size.value+pageIndex) === 0 || partlySubmitted || locked" @click="move(((filePager.page.value-1)*filePager.size.value+pageIndex), -1)">↑</button><button :disabled="working || ((filePager.page.value-1)*filePager.size.value+pageIndex) === files.length - 1 || partlySubmitted || locked" @click="move(((filePager.page.value-1)*filePager.size.value+pageIndex), 1)">↓</button></td></tr>
      </tbody></table></div>
      <AdminPagination v-if="files.length" v-model:page="filePager.page.value" v-model:size="filePager.size.value" :total="files.length" />
      <div class="media-upload-footer"><label class="upload-parallel-label">同时上传<select v-model.number="uploadConcurrency" aria-label="同时上传" :disabled="working"><option :value="1">1 集</option><option :value="2">2 集</option><option :value="3">3 集 · 推荐</option><option :value="4">4 集</option></select></label><label v-if="mode === 'upload'" class="check-label"><input v-model="replace" type="checkbox" :disabled="working" /> 替换同集数的已有视频</label><button class="admin-primary" :disabled="working || !pendingFiles.length || !config.enabled" @click="uploadFiles"><AdminIcon name="upload" :size="17" />{{ working ? '正在处理，请稍候…' : mode === 'storage' ? '上传到 R2' : '上传并生成 HLS' }}</button></div>
    </section>

    <section v-if="mode === 'storage'" class="admin-card">
      <div class="section-head"><div><h2 class="studio-panel-title"><FolderOpen :size="18" />存储文件 <span class="count-pill">{{ objects.length }}</span></h2></div><div class="media-object-actions"><button class="admin-secondary" :disabled="working" @click="migrateLocal">迁移本地视频</button><button class="admin-secondary" :disabled="working" @click="configureCors">配置播放跨域</button><button class="admin-secondary" :disabled="loading || working" @click="loadObjects()">刷新</button></div></div>
      <form class="media-search" @submit.prevent="loadObjects()"><input v-model="prefix" placeholder="按对象路径前缀搜索，例如 nova/hls/" :disabled="loading || working" /><button class="admin-secondary" :disabled="loading || working">搜索</button><button type="button" class="admin-primary" :disabled="!queuedObjects.length || working" @click="binding = !binding">生成 {{ queuedObjects.length }} 集 HLS</button></form>
      <section v-if="binding" class="binding-card"><h3>绑定到短剧</h3><div class="media-controls"><label>所属短剧<SearchableSelect drama v-model="dramaId" :options="(dramas || []).map(d => ({ value: d.id, label: d.title, keywords: d.en }))" placeholder="选择短剧" search-placeholder="搜索短剧名称或编号…" aria-label="所属短剧" /></label><label>起始集数<input v-model.number="startNumber" type="number" min="1" /></label><label>排序<select v-model="bindingSort"><option value="name">文件名数字顺序</option><option value="modified">修改时间从早到晚</option></select></label></div><ol class="binding-preview"><li v-for="(item, pageIndex) in bindingPager.items.value" :key="item.key">第 {{ Number(startNumber) + (bindingPager.page.value-1)*bindingPager.size.value + pageIndex }} 集 ← {{ basename(item.key) }}</li></ol><AdminPagination v-model:page="bindingPager.page.value" v-model:size="bindingPager.size.value" :total="queuedObjects.length" /><div class="media-upload-footer"><label class="check-label"><input v-model="replace" type="checkbox" />替换已有剧集</label><button class="admin-primary" :disabled="working" @click="bindObjects">确认对应关系并转码</button></div></section>
      <div class="table-wrap"><table><thead><tr><th>选择</th><th>文件</th><th>大小</th><th>修改时间</th><th>操作</th></tr></thead><tbody><tr v-for="object in objectPager.items.value" :key="object.key"><td><input v-model="selection" type="checkbox" :value="object.key" :disabled="!supported(object.key) || working" :aria-label="'选择 ' + basename(object.key)" /></td><td><b>{{ basename(object.key) }}</b><small class="media-subtext object-key">{{ object.key }}</small></td><td>{{ formatSize(object.size) }}</td><td>{{ adminDate(object.modified) }}</td><td class="media-object-actions"><button @click="preview = object">预览</button><button @click="copyLink(object)">复制链接</button><button class="danger-link" :disabled="working" @click="removeObject(object)">删除</button></td></tr><tr v-if="!objects.length"><td colspan="5" class="admin-hint">{{ loading ? '正在读取 R2…' : '暂无文件，可上传素材或调整搜索前缀。' }}</td></tr></tbody></table></div>
      <AdminPagination v-model:page="objectPager.page.value" v-model:size="objectPager.size.value" :total="objects.length" /><p class="admin-hint">分页显示已加载对象；继续加载后总数更新，跨页选择会保留。</p>
      <button v-if="nextToken" class="admin-secondary media-load-more" :disabled="loading || working" @click="loadObjects(true)">加载更多文件</button>
    </section>
    <section v-else class="admin-card">
      <div class="section-head"><div><h2 class="studio-panel-title"><ListVideo :size="18" />剧集处理任务</h2></div><button class="admin-secondary" :disabled="tasksBlocked" @click="loadTasks()">刷新</button></div>
      <form class="admin-filter-grid" @submit.prevent="searchTasks">
        <label>名称 / 文件 / 任务编号<input v-model.trim="taskFilters.q" maxlength="255" placeholder="搜索任务" /></label>
        <label>处理状态<SearchableSelect v-model="taskFilters.status" :options="[{value:'',label:'全部状态'},...Object.entries(statuses).map(([value,label])=>({value,label}))]" /></label>
        <label>所属短剧<SearchableSelect drama v-model="taskFilters.dramaId" :options="[{value:'',label:'全部短剧'},...(dramas||[]).map(d=>({value:d.id,label:d.title,keywords:d.en}))]" /></label>
        <AdminDateRange v-model:from="taskFilters.from" v-model:to="taskFilters.to" label="创建日期" :disabled="taskRead.busy || working" optional @change="searchTasks" />
        <button class="admin-secondary" :disabled="taskRead.busy || working">查询</button><button type="button" class="admin-secondary" :disabled="taskRead.busy || working" @click="resetTasks">重置</button>
      </form>
      <SystemReadNotice :query="taskRead" label="剧集处理任务" />
      <p v-if="taskDirty && !taskRead.busy && !taskRead.error" class="admin-hint" role="status">筛选已修改，请查询后再翻页或重试任务。</p>
      <p v-if="!taskPage.items.length && !taskRead.error" class="admin-hint">{{ taskRead.busy ? '正在查询…' : '没有符合条件的处理任务。' }}</p>
      <div v-for="job in taskPage.items" :key="job.id" class="job-row"><div><strong>#{{ job.id }} · 第 {{ job.episodeNumber }} 集 · {{ job.title }}</strong><small>{{ job.originalName }}</small><small v-if="job.errorMessage" class="admin-error">{{ job.errorMessage }}</small></div><div class="job-progress"><span :style="{ width: (job.progress || 0) + '%' }"></span></div><b>{{ job.progress || 0 }}%</b><em :class="'job-' + job.status.toLowerCase()">{{ statuses[job.status] || job.status }}</em><button v-if="job.status === 'FAILED' && job.sourcePath?.startsWith('r2:')" class="admin-secondary compact-button" :disabled="tasksBlocked" @click="retry(job)">重试</button></div>
      <AdminPagination :page="taskPage.page" :size="taskPage.size" :total="taskPage.total" :busy="tasksBlocked" @update:page="loadTasks($event)" @update:size="loadTasks(1,$event)" />
    </section>
    <StudioDialog v-if="preview" title="视频文件预览" :subtitle="basename(preview.key)" :error="error" size="wide" stable @close="preview=null">
      <div class="studio-video"><HlsPlayer v-if="/\.(mp4|webm|m3u8)$/i.test(preview.key)" :src="previewUrl(preview)" @error="error = '预览失败，请检查片源和播放域名访问权限'" /><p v-else class="admin-hint">此文件请先生成 HLS 再在浏览器中预览。</p><a :href="previewUrl(preview)" target="_blank" rel="noopener noreferrer">{{ previewUrl(preview) }}</a></div>
    </StudioDialog>
  </div>
</template>
