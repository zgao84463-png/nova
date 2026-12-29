<script setup>
import { metricTone } from './admin-metrics.js'
import StudioDialog from './StudioDialog.vue'
import { FolderOpen, Film, LoaderCircle } from '@lucide/vue'
import { useAdminConfirm } from './admin-confirm.js'
const askAdmin = useAdminConfirm()
import { adminApiPath, adminMediaUrl } from './admin-routing.js'
import AdminPagination from './AdminPagination.vue'
import { usePagination } from './use-pagination.js'
import SearchableSelect from './SearchableSelect.vue'
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import AdminIcon from './AdminIcon.vue'
import HlsPlayer from './HlsPlayer.vue'
import ImagePicker from './ImagePicker.vue'
import { imageUrl } from './image-url.js'
import { runUploadPool, sendVideoFile, uploadProgress, uploadConflictNote } from './upload-pool.js'
import './series-storage.css'

const props = defineProps({ api: Function, dramas: Array, tags: Object })
const emit = defineEmits(['refresh'])
const config = ref({ enabled: false })
const library = ref({ items: [], total: 0, page: 1 })
const selected = ref(null)
const search = ref('')
const filter = ref('all')
const loading = ref(false)
const busy = ref(false)
const imageBusy = ref(false)
const uploading = ref(false)
const error = ref('')
const message = ref('')
const editor = ref(null)
const draft = ref({ title: '', image: '', description: '' })
const uploadOpen = ref(false)
const queue = ref([])
const sort = ref('name')
const uploadConcurrency = ref(3)
const startNumber = ref(1)
const dragOver = ref(false)
const bindForm = ref(null)
const bindTarget = computed(() => props.dramas?.find(drama => drama.id === bindForm.value?.dramaId))
watch(() => {
  const form = bindForm.value
  return form && [form.mode, form.dramaId, ...form.entries.map(item => item.number)]
}, () => {
  if (bindForm.value) bindForm.value.replace = false
}, { flush: 'sync' })
const preview = ref(null)
const fileInput = ref(null)
const folderInput = ref(null)
const apiBase = (import.meta.env.VITE_API_BASE || '').replace(/\/$/, '')
const collator = new Intl.Collator('zh-CN', { numeric: true, sensitivity: 'base' })
const stateLabels = { UPLOADING: '上传中', READY: '待生成剧集', QUEUED: '等待转码', PROCESSING: '生成 HLS', COMPLETED: '已生成剧集', FAILED: '处理失败', DELETING: '删除中', DELETE_FAILED: '删除未完成' }
const jsonRequest = (method, data) => ({ method, headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(data) })
const supported = name => /\.(mp4|mov|mkv|webm|avi|m4v)$/i.test(name)
const sizeLabel = size => size >= 1024 ** 3 ? `${(size / 1024 ** 3).toFixed(2)} GB` : `${(size / 1024 ** 2).toFixed(1)} MB`
const visibleSeries=computed(()=>library.value.items)
const librarySize=ref(20)
const assetCount = computed(() => library.value.items.reduce((sum, item) => sum + Number(item.assetCount), 0))
const activeCount = computed(() => library.value.items.reduce((sum, item) => sum + Number(item.activeCount), 0))
const assets = computed(() => selected.value?.assets || [])
const assetQuery=ref(''),assetStatus=ref('')
const filteredAssets=computed(()=>assets.value.filter(a=>(!assetQuery.value||[a.title,a.originalName,a.episodeNumber||a.number,a.jobId].join(' ').toLowerCase().includes(assetQuery.value.trim().toLowerCase()))&&(!assetStatus.value||a.status===assetStatus.value)))
watch([assetQuery,assetStatus],()=>{assetPager.page.value=1;selectedAssetIds.value=[]})
const assetPager=usePagination(filteredAssets),queuePager=usePagination(queue),bindPager=usePagination(computed(()=>bindForm.value?.entries||[]))
const selectedAssetIds = ref([])
const batchFailures = ref([])
const batchMode = ref('')
const isSelectable = asset => !['UPLOADING', 'QUEUED', 'PROCESSING', 'DELETING'].includes(asset.status) && asset.uploadStatus !== 'UPLOADING'
const selectableAssets = computed(() => filteredAssets.value.filter(isSelectable))
const chosenAssets = computed(() => assets.value.filter(asset => selectedAssetIds.value.includes(asset.id)))
const allAssetsSelected = computed(() => selectableAssets.value.length > 0 && selectableAssets.value.every(asset => selectedAssetIds.value.includes(asset.id)))
const canRetry = asset => asset.uploadStatus === 'READY' && (asset.jobId ? ['FAILED', 'COMPLETED'].includes(asset.status) : !!selected.value?.dramaId)
const retryCount = computed(() => chosenAssets.value.filter(canRetry).length)
watch(() => selected.value?.id, () => { selectedAssetIds.value = []; batchFailures.value = [];assetQuery.value='';assetStatus.value='';assetPager.page.value=1 })
watch(assets, value => { selectedAssetIds.value = selectedAssetIds.value.filter(id => value.some(asset => asset.id === id && isSelectable(asset))) })
const readyAssets = computed(() => assets.value.filter(item => item.uploadStatus === 'READY' && !item.jobId))
const publishedCount = computed(() => assets.value.filter(item => item.status === 'COMPLETED').length)
const lockedQueue = computed(() => queue.value.some(item => item.status === 'done'))
const pendingQueue = computed(() => queue.value.filter(item => item.status !== 'done'))
const totalProgress = computed(() => uploadProgress(queue.value))
let polling = false
let pollTimer
let disposed = false
const activeRequests = new Set()
let requestVersion = 0
const opening=ref(null)
let folderVersion=0
async function loadLibrary(page = library.value.page,size=librarySize.value) {
  const version = ++requestVersion
  loading.value = true
  try {
    const result = await props.api('/api/admin/storage/series?' + new URLSearchParams({ q: search.value, page,size,filter:filter.value }))
    if (version === requestVersion && !disposed) {library.value = result;librarySize.value=result.size}
  } catch (e) { error.value = e.message } finally { if (version === requestVersion) loading.value = false }
}
async function openSeries(item) {
  if (uploading.value || busy.value || opening.value) return
  const id=++folderVersion
  opening.value=item
  error.value='';message.value='';queue.value=[];uploadOpen.value=false
  try {
    const details=await props.api('/api/admin/storage/series/'+item.id)
    if (id===folderVersion) selected.value=details
  } catch (e) { if (id===folderVersion) error.value=e.message }
  finally { if (id===folderVersion) opening.value=null }
}
async function refreshDetail() {
  const id = selected.value?.id
  if (!id || disposed) return
  const value = await props.api(`/api/admin/storage/series/${id}`)
  if (!disposed && selected.value?.id === id) selected.value = value
}
async function refresh() {
  error.value = ''
  try { if (selected.value) await refreshDetail(); else await loadLibrary() } catch (e) { error.value = e.message }
}
function startEditor(item = null) {
  error.value = ''; editor.value = item ? 'edit' : 'new'
  draft.value = { title: item?.title || '', image: item?.image || '', description: item?.description || '' }
}
async function saveSeries() {
  if (busy.value || imageBusy.value || !draft.value.title.trim()) return
  busy.value = true; error.value = ''
  try {
    const value = await props.api('/api/admin/storage/series' + (editor.value === 'edit' ? '/' + selected.value.id : ''), jsonRequest(editor.value === 'edit' ? 'PUT' : 'POST', draft.value))
    const isNew = editor.value === 'new'
    selected.value = value; editor.value = null; await nextTick()
    if (isNew) { queue.value = []; startUpload(); message.value = '短剧文件夹已创建，请添加整部视频' }
    else message.value = '文件夹资料已更新'
  } catch (e) { error.value = e.message } finally { busy.value = false }
}
async function removeSeries() {
  if (assets.value.length || busy.value || !(await askAdmin('删除这个空短剧文件夹？', '删除文件夹', true))) return
  busy.value = true
  try { await props.api(`/api/admin/storage/series/${selected.value.id}`, { method: 'DELETE' }); selected.value = null; await loadLibrary(); message.value = '空文件夹已删除' }
  catch (e) { error.value = e.message } finally { busy.value = false }
}
async function backToLibrary() {
  if (uploading.value || busy.value) return
  folderVersion++
  opening.value=null
  if(!selected.value)return
  if(pendingQueue.value.length && !await askAdmin('还有未上传的视频，关闭文件夹会清空待上传列表。', '关闭文件夹'))return
  selected.value=null;queue.value=[];uploadOpen.value=false
  error.value='';message.value=''
  await loadLibrary()
}
function startUpload() {
  if (uploading.value) return
  if (!queue.value.length) startNumber.value = Math.max(0, ...assets.value.map(item => item.number)) + 1
  uploadOpen.value = true
}
function arrange() {
  if (uploading.value || lockedQueue.value) return
  queue.value.sort((a, b) => sort.value === 'modified' ? a.file.lastModified - b.file.lastModified || collator.compare(a.file.name, b.file.name) : collator.compare(a.file.name, b.file.name) || collator.compare(a.file.webkitRelativePath || '', b.file.webkitRelativePath || ''))
  renumber()
}
function renumber() { queue.value.forEach((item, index) => { item.number = Number(startNumber.value) + index; item.title = `第 ${item.number} 集` }) }
function chooseFiles(values, folder = false) {
  if (uploading.value || lockedQueue.value) return
  error.value = ''; message.value = ''; dragOver.value = false
  const chosen = Array.from(values || []).filter(file => !folder || supported(file.name))
  if (!chosen.length) { error.value = '没有找到可上传的视频'; return }
  const invalid = chosen.find(file => !supported(file.name) || !file.size || file.size > 2 * 1024 ** 3)
  if (invalid) { error.value = `${invalid.name}：只支持有效视频，每个文件最大 2GB`; return }
  if (chosen.length + assets.value.length > 500) { error.value = '每部短剧最多 500 集'; return }
  queue.value = chosen.map(file => ({ file, id: crypto.randomUUID().replaceAll('-', ''), number: 0, title: '', progress: 0, status: 'ready', failure: '' }))
  arrange()
}
function moveFile(index, offset) {
  if (uploading.value || lockedQueue.value || index + offset < 0 || index + offset >= queue.value.length) return
  const moved = queue.value.splice(index, 1)[0]; queue.value.splice(index + offset, 0, moved); renumber()
}
async function uploadAll() {
  if (uploading.value || !pendingQueue.value.length || !selected.value) return
  const batch = pendingQueue.value.slice(); const id = selected.value.id
  const numbers = batch.map(item => item.number)
  if (numbers.some(n => !Number.isInteger(n) || n < 1 || n > 100000) || new Set(numbers).size !== numbers.length || batch.some(item => !item.title.trim())) { error.value = '请检查集数和标题，集数必须是不同的正整数'; return }
  if (batch.some(item => assets.value.some(asset => asset.number === item.number && asset.id !== item.id))) { error.value = '该文件夹已有同集数原片，请调整起始集数'; return }
  uploading.value = true; error.value = ''; message.value = ''
  let stopped = false
  try {
    const csrf = await props.api('/api/auth/csrf')
    await runUploadPool(batch, uploadConcurrency.value, async item => {
      item.status = 'uploading'; item.progress = 0; item.failure = ''
      const form = new FormData(); form.append('file', item.file); form.append('number', item.number); form.append('title', item.title.trim())
      try {
        const result = await sendVideoFile('/api/admin/storage/series/' + id + '/assets/' + item.id + '?compact=true', form, item, csrf.token, activeRequests)
        item.failure = result.autoQueueError || ''
        item.status = 'done'; item.progress = 100
      } catch (e) {
        item.status = 'failed'; item.failure = e.message
        if (e.status === 401 || e.status === 403) stopped = true
      }
    }, () => disposed || stopped)
    if (!disposed) {
      message.value = queue.value.filter(item => item.status === 'done').length + ' 集已保存到独立 R2 目录' + (pendingQueue.value.length ? '，可重试未完成项' : selected.value.dramaId ? '，已自动加入 HLS 处理队列' : '，请绑定短剧以自动生成 HLS')
      if (queue.value.some(item => item.status === 'done' && item.failure)) message.value = '原片已保存；部分视频未能自动生成 HLS，请查看下方原因并手动绑定处理'
    }
  } catch (e) { if (!disposed) error.value = e.message }
  finally {
    uploading.value = false
    if (!disposed) {
      try { await refreshDetail() } catch (e) { error.value = '读取最新素材失败：' + e.message }
    }
  }
}
function startBind() {
  if (!readyAssets.value.length || uploading.value) return
  error.value = ''
  bindForm.value = { mode: selected.value.dramaId ? 'existing' : 'new', dramaId: selected.value.dramaId || '', title: selected.value.title, image: selected.value.image, en: '', genre: '', tags: '', replace: false, entries: readyAssets.value.map(item => ({ assetId: item.id, number: item.number, title: item.title, originalName: item.originalName })) }
}
async function bindSeries() {
  if (busy.value || imageBusy.value || !bindForm.value) return
  const form = bindForm.value
  const target = form.mode === 'existing' ? bindTarget.value : null
  if (form.mode === 'existing' && !target) { error.value = '请选择要绑定的短剧'; return }
  if (target && form.replace) {
    const files = form.entries.map(item => ({ number: item.number, file: { name: item.originalName } }))
    if (!await askAdmin(uploadConflictNote(target, files), '替换片源', true)) {
      form.replace = false
      return
    }
  }
  busy.value = true; error.value = ''
  try {
    selected.value = await props.api(`/api/admin/storage/series/${selected.value.id}/bind`, jsonRequest('POST', { ...form, dramaId: target?.id ?? null, replace: !!target && form.replace, tags: form.tags.split(/[,，\n]/).map(tag => tag.trim()).filter(Boolean) }))
    bindForm.value = null; uploadOpen.value = false; queue.value = []; message.value = '短剧已绑定，各集已加入 HLS 队列，处理成功后自动发布'; emit('refresh')
  } catch (e) { error.value = e.message } finally { busy.value = false }
}
async function retryAsset(asset) {
  if (busy.value || !asset.jobId) return
  busy.value = true; error.value = ''
  try { await props.api(`/api/admin/jobs/${asset.jobId}/retry`, { method: 'POST' }); await refreshDetail(); emit('refresh'); message.value = '已重新提交 HLS 转码' }
  catch (e) { error.value = e.message } finally { busy.value = false }
}
async function removeAsset(asset) {
  if (busy.value || uploading.value || !(await askAdmin(`永久删除未绑定原片「${asset.originalName}」？`, '永久删除', true))) return
  busy.value = true; error.value = ''
  try { await props.api(`/api/admin/storage/series/${selected.value.id}/assets/${asset.id}`, { method: 'DELETE' }); await refreshDetail(); message.value = '未绑定原片已删除' }
  catch (e) { error.value = e.message } finally { busy.value = false }
}
function selectAllAssets(checked) { selectedAssetIds.value = checked ? selectableAssets.value.map(asset => asset.id) : [] }
function selectFailedAssets() { selectedAssetIds.value = selectableAssets.value.filter(asset => ['FAILED', 'DELETE_FAILED'].includes(asset.status)).map(asset => asset.id); batchFailures.value = [] }
async function runBatch(action) {
  if (busy.value || uploading.value || !chosenAssets.value.length) return
  const count = chosenAssets.value.length
  const prompt = action === 'delete'
    ? `永久删除所选 ${count} 集？\n将清理 R2 原片、已记录的 HLS 及对应播放剧集，无法恢复。用户已购权益和交易记录保留。`
    : `重新生成所选 ${count} 集的 HLS？\n使用云端原片，无需重新上传；已成功的剧集在新版本完成前继续使用旧片源。`
  if (!(await askAdmin(prompt, action === 'delete' ? '永久删除' : '重新生成', action === 'delete'))) return
  const id = selected.value.id; const ids = selectedAssetIds.value.slice()
  busy.value = true; batchMode.value = action; error.value = ''; message.value = ''; batchFailures.value = []
  try {
    const result = await props.api(`/api/admin/storage/series/${id}/assets/batch-${action}`, jsonRequest('POST', { assetIds: ids }))
    batchFailures.value = result.results.filter(item => !item.success).map(item => ({ ...item, title: assets.value.find(asset => asset.id === item.assetId)?.title || item.assetId }))
    selectedAssetIds.value = batchFailures.value.map(item => item.assetId)
    message.value = `批量${action === 'delete' ? '删除' : '重新转码'}：${result.succeeded} 项成功` + (result.failed ? `，${result.failed} 项未完成，请查看原因` : '')
    await refreshDetail(); emit('refresh')
  } catch (e) {
    error.value = e.message
    try { await refreshDetail() } catch { }
  } finally { busy.value = false; batchMode.value = '' }
}
const previewUrl = asset => apiBase + adminMediaUrl(adminApiPath('/api/admin/storage/preview?') + new URLSearchParams({ key: asset.previewKey }))

function beforeUnload(event) { if (uploading.value || batchMode.value) { event.preventDefault(); event.returnValue = '' } }
onMounted(async () => {
  try { config.value = await props.api('/api/admin/storage/config'); await loadLibrary(1) } catch (e) { error.value = e.message }
  window.addEventListener('beforeunload', beforeUnload)
  pollTimer = setInterval(async () => {
    if (disposed || polling || uploading.value || busy.value || loading.value) return
    const active = selected.value ? assets.value.some(item => ['UPLOADING', 'QUEUED', 'PROCESSING', 'DELETING'].includes(item.status)) : library.value.items.some(item => item.activeCount > 0)
    if (!active) return
    polling = true
    try { await refresh() } finally { polling = false }
  }, 5000)
})
onUnmounted(() => { disposed = true; clearInterval(pollTimer); window.removeEventListener('beforeunload', beforeUnload); folderVersion++; activeRequests.forEach(xhr => xhr.abort()) })
</script>

<template>
  <div class="series-storage">
    <p v-if="error && !selected && !editor" class="admin-error global-message" role="alert">{{ error }}</p>
    <p v-if="message && !selected" class="admin-success global-message" role="status">{{ message }}</p>
      <section class="studio-upload"><button class="admin-primary" :disabled="!config.enabled || loading" @click="startEditor()"><AdminIcon name="plus" :size="18" />上传一部短剧</button></section>
      <div class="series-stats"><div><span class="series-stat-name"><FolderOpen :size="16" aria-hidden="true" />短剧文件夹</span><strong :data-metric="metricTone('volume',library.total)">{{ library.total }}<small>部</small></strong></div><div><span class="series-stat-name"><Film :size="16" aria-hidden="true" />当前页原片</span><strong :data-metric="metricTone('volume',assetCount)">{{ assetCount }}<small>集</small></strong></div><div><span class="series-stat-name"><LoaderCircle :size="16" aria-hidden="true" />当前页处理中</span><strong :data-metric="metricTone('warning',activeCount)">{{ activeCount }}<small>集</small></strong></div><div class="series-connection"><i :class="{ offline: !config.enabled }"></i><span>{{ config.enabled ? 'R2 已连接配置' : 'R2 尚未配置' }}<small>{{ config.bucket || '—' }}</small></span></div></div>
      <section class="series-library">
        <div class="series-library-toolbar"><div><h2 class="studio-panel-title"><FolderOpen :size="18" aria-hidden="true" />短剧文件夹 <span>{{ library.total }}</span></h2></div><form class="series-search" @submit.prevent="loadLibrary(1)"><AdminIcon name="search" :size="17" /><input v-model="search" placeholder="搜索短剧名称" aria-label="搜索短剧名称" /><button class="admin-secondary" :disabled="loading">搜索</button></form></div>
        <div class="series-filters"><button v-for="tab in [{ id: 'all', name: '全部' }, { id: 'unbound', name: '未绑定' }, { id: 'processing', name: '处理中' }, { id: 'published', name: '已生成' }, { id: 'failed', name: '有失败项' }]" :key="tab.id" :class="{ active: filter === tab.id }" :aria-pressed="filter === tab.id" @click="filter = tab.id;loadLibrary(1)">{{ tab.name }}</button><button class="series-refresh" :disabled="loading" @click="refresh">{{ loading ? '加载中…' : '刷新' }}</button></div>
        <div v-if="visibleSeries.length" class="series-folder-grid"><button v-for="item in visibleSeries" :key="item.id" class="series-folder-card" :disabled="loading" aria-haspopup="dialog" @click="openSeries(item)"><div class="series-card-cover"><AdminIcon name="film" :size="40" /><img v-if="item.image" :src="imageUrl(item.image)" :alt="item.title" @error="$event.target.style.display = 'none'" /><span class="series-card-badge" :class="{ failed: item.failedCount > 0 }">{{ item.failedCount ? '有失败项' : item.activeCount ? '处理中' : item.completedCount ? '已生成剧集' : item.dramaId ? '已绑定' : '未绑定' }}</span><span class="series-card-open"><AdminIcon name="folder" :size="19" />查看分集<AdminIcon name="arrow" :size="15" /></span></div><div class="series-card-content"><h3>{{ item.title }}</h3><p>{{ item.assetCount }} 集原片<span>·</span>{{ sizeLabel(item.totalSize) }}</p><div class="series-card-footer"><span>{{ item.dramaTitle ? '绑定：' + item.dramaTitle : '等待绑定短剧' }}</span><b>{{ item.completedCount }}/{{ item.assetCount }}</b></div><div class="series-card-progress"><i :style="{ width: (item.assetCount ? item.completedCount / item.assetCount * 100 : 0) + '%' }"></i></div></div></button><button class="series-new-card" :disabled="!config.enabled" @click="startEditor()"><span><AdminIcon name="plus" :size="26" /></span><strong>上传下一部故事</strong><small>整剧上传 · 独立目录</small></button></div>
        <div v-else class="series-library-empty"><span><AdminIcon name="folder" :size="34" /></span><h3>{{ loading ? '正在读取短剧文件夹…' : library.total ? '当前筛选下没有短剧' : '让第一部故事住进云端' }}</h3><p>{{ library.total ? '试试其他筛选条件，或搜索另一部短剧。' : '创建一个短剧文件夹，选择整部视频，再直接生成片库剧集。' }}</p><button v-if="!library.total && !loading" class="admin-primary" :disabled="!config.enabled" @click="startEditor()">新建短剧文件夹</button></div>
        <AdminPagination :page="library.page" :size="librarySize" :total="library.total" :busy="loading" @update:page="loadLibrary($event)" @update:size="loadLibrary(1,$event)" />
      </section>
    <StudioDialog v-if="opening || selected" title="分集素材" :subtitle="selected?.title || opening?.title" size="full" stable
      :locked="uploading || busy" :error="editor || bindForm || preview || uploadOpen ? '' : error" @close="backToLibrary">
      <p v-if="opening" class="studio-status" role="status">正在读取分集…</p>
      <div v-else-if="selected" class="series-workspace">
        <p v-if="message && !uploadOpen" class="admin-success" role="status">{{ message }}</p>
      <section class="series-detail-header admin-card"><div class="series-detail-cover"><AdminIcon name="film" :size="28" /><img v-if="selected.image" :src="imageUrl(selected.image)" :alt="selected.title" @error="$event.target.style.display = 'none'" /></div><div class="series-detail-copy"><h2>{{ selected.title }}</h2><p>{{ assets.length }} 集原片 · {{ publishedCount }} 集已生成 <span :class="{ bound: selected.dramaId }">{{ selected.dramaId ? '已绑定片库 #' + selected.dramaId : '尚未绑定片库' }}</span></p><small v-if="selected.description">{{ selected.description }}</small></div><div class="series-detail-actions"><button class="admin-secondary" :disabled="uploading || busy" @click="startEditor(selected)"><AdminIcon name="edit" :size="15" />编辑资料</button><button class="admin-primary" :disabled="uploading || !config.enabled" @click="startUpload"><AdminIcon name="upload" :size="16" />添加分集视频</button><button v-if="!assets.length" class="danger-link" :disabled="busy" @click="removeSeries">删除空文件夹</button></div></section>
      <div class="series-workflow"><span class="done"><b>01</b>独立短剧目录</span><i></i><span :class="{ done: assets.length }"><b>02</b>整剧原片上传</span><i></i><span :class="{ done: selected.dramaId }"><b>03</b>绑定并生成剧集</span><i></i><span :class="{ done: publishedCount > 0 }"><b>04</b>HLS 自动发布</span></div>
      <StudioDialog v-if="uploadOpen" title="添加整部视频" :subtitle="selected.title" stable size="wide"
        :locked="uploading" :error="error" @close="uploadOpen=false">
        <p v-if="message" role="status" class="admin-success">{{ message }}</p>
        <section class="series-upload-panel"><div class="media-controls"><label>起始集数<input v-model.number="startNumber" type="number" min="1" max="100000" :disabled="uploading || lockedQueue" @change="arrange" /></label><label>同时上传<select v-model.number="uploadConcurrency" aria-label="同时上传" :disabled="uploading"><option :value="1">1 集 · 网络较慢</option><option :value="2">2 集 · 稳定优先</option><option :value="3">3 集 · 推荐</option><option :value="4">4 集 · 高速网络</option></select></label><label>分集排序<select v-model="sort" :disabled="uploading || lockedQueue" @change="arrange"><option value="name">文件名数字顺序（1、2、10）</option><option value="modified">修改时间从早到晚</option></select></label></div><div class="series-dropzone" :class="{ dragging: dragOver, disabled: uploading || lockedQueue }" @dragover.prevent="dragOver = !uploading && !lockedQueue" @dragleave.prevent="dragOver = false" @drop.prevent="chooseFiles($event.dataTransfer.files)"><span><AdminIcon name="upload" :size="27" /></span><strong>把整部视频拖到这里</strong><p>或者选择多个视频、选择整部剧的本地文件夹</p><div><button class="admin-primary" :disabled="uploading || lockedQueue" @click="fileInput.click()">选择分集视频</button><button class="admin-secondary" :disabled="uploading || lockedQueue" @click="folderInput.click()">选择整剧文件夹</button></div><small>MP4 / MOV / MKV / WebM / AVI / M4V · 每集最大 2GB · 每部最多 500 集</small><input ref="fileInput" type="file" multiple hidden accept=".mp4,.mov,.mkv,.webm,.avi,.m4v" @change="chooseFiles($event.target.files); $event.target.value = ''" /><input ref="folderInput" type="file" multiple webkitdirectory hidden @change="chooseFiles($event.target.files, true); $event.target.value = ''" /></div>
        <div v-if="queue.length" class="series-upload-queue"><div class="series-queue-heading"><strong>{{ queue.length }} 集待上传视频</strong><span>{{ queue.filter(item => item.status === 'done').length }}/{{ queue.length }} 已保存</span></div><div class="series-upload-total"><i :style="{ width: totalProgress + '%' }"></i></div><div v-for="(item, pageIndex) in queuePager.items.value" :key="item.id" class="series-upload-row"><span class="series-upload-order">{{ ((queuePager.page.value-1)*queuePager.size.value+pageIndex) + 1 }}</span><div class="series-upload-filename"><strong>{{ item.file.name }}</strong><small>{{ sizeLabel(item.file.size) }}</small><small v-if="item.failure" class="admin-error">{{ item.failure }}</small></div><label>集数<input v-model.number="item.number" type="number" min="1" :disabled="uploading || item.status === 'done'" /></label><label>标题<input v-model="item.title" maxlength="160" :disabled="uploading || item.status === 'done'" /></label><span :class="['series-upload-status', item.status]">{{ ({ ready: '待上传', uploading: item.progress + '%', saving: '保存到 R2…', done: '已保存', failed: '上传失败' })[item.status] }}</span><div class="series-reorder"><button :disabled="uploading || lockedQueue || ((queuePager.page.value-1)*queuePager.size.value+pageIndex) === 0" aria-label="上移" @click="moveFile(((queuePager.page.value-1)*queuePager.size.value+pageIndex), -1)">↑</button><button :disabled="uploading || lockedQueue || ((queuePager.page.value-1)*queuePager.size.value+pageIndex) === queue.length - 1" aria-label="下移" @click="moveFile(((queuePager.page.value-1)*queuePager.size.value+pageIndex), 1)">↓</button></div></div></div>
        <AdminPagination v-if="queue.length" v-model:page="queuePager.page.value" v-model:size="queuePager.size.value" :total="queue.length" />
        <div class="series-upload-footer"><p>{{ selected.dramaId ? '已绑定短剧：上传成功后自动生成 HLS，无需再次绑定。' : '原片保存到专属 R2 目录，绑定短剧后自动生成 HLS。' }}</p><button v-if="!pendingQueue.length && queue.length" class="admin-secondary" @click="queue = []; startUpload()">继续添加视频</button><button class="admin-primary" :disabled="uploading || !pendingQueue.length || !config.enabled" @click="uploadAll">{{ uploading ? '正在上传，请保留此页面…' : '整剧上传到 R2' }}</button></div>
        </section>
      </StudioDialog>
      <section class="admin-card series-assets"><div class="section-head"><div><h2>分集素材 <span class="count-pill">{{ assets.length }}</span></h2></div><div class="series-asset-toolbar"><button class="admin-secondary" :disabled="uploading || busy" @click="refresh">刷新</button><button class="admin-primary" :disabled="uploading || busy || !readyAssets.length" @click="startBind"><AdminIcon name="film" :size="16" />绑定并生成 {{ readyAssets.length }} 集</button></div></div><p class="admin-hint">确认分集顺序后，可直接新建短剧或绑定已有短剧。原片会保留，HLS 处理成功后自动生成可播放剧集。</p>
        <div class="admin-filter-grid"><label>标题 / 文件 / 集数 / 任务<input v-model="assetQuery" placeholder="搜索本剧分集" /></label><label>处理状态<SearchableSelect v-model="assetStatus" :options="[{value:'',label:'全部状态'},...Object.entries(stateLabels).map(([value,label])=>({value,label}))]" /></label><button class="admin-secondary" @click="assetQuery='';assetStatus=''">重置</button><span class="admin-hint">符合 {{filteredAssets.length}} / {{assets.length}} 集；修改筛选会清空选择。</span></div>
        <div v-if="assets.length" class="series-batch-toolbar" aria-label="分集批量操作">
          <label class="series-select-all"><input type="checkbox" :checked="allAssetsSelected" :indeterminate="chosenAssets.length > 0 && !allAssetsSelected" :disabled="busy || uploading || !selectableAssets.length" @change="selectAllAssets($event.target.checked)" />全选筛选结果中的可操作分集</label>
          <span>已选 <b>{{ chosenAssets.length }}</b> / {{ assets.length }} 集</span>
          <button class="admin-secondary" :disabled="busy || uploading || !selectableAssets.some(asset => ['FAILED', 'DELETE_FAILED'].includes(asset.status))" @click="selectFailedAssets">只选失败项</button>
          <button class="admin-secondary" :disabled="busy || uploading || !chosenAssets.length" @click="selectedAssetIds = []">取消选择</button>
          <div class="series-batch-actions"><button class="admin-primary" :disabled="busy || uploading || !retryCount" @click="runBatch('retry')">{{ batchMode === 'retry' ? '正在提交…' : '批量重新转码' }}</button><button class="series-batch-delete" :disabled="busy || uploading || !chosenAssets.length" @click="runBatch('delete')">{{ batchMode === 'delete' ? '正在删除云端文件…' : '批量删除' }}</button></div>
          <p>上传、排队和处理中不可选择。重新转码保留原片；删除会清理云端视频并下架对应集数。</p>
        </div>
        <div v-if="batchFailures.length" class="series-batch-errors" role="alert"><strong>以下项目未完成，可调整选择后重试</strong><ul><li v-for="item in batchFailures" :key="item.assetId"><b>{{ item.title }}</b>：{{ item.message }}</li></ul></div>
        <p v-if="assets.length&&!filteredAssets.length" class="admin-hint">没有符合条件的分集。</p><div v-if="assets.length" class="series-asset-grid"><article v-for="asset in assetPager.items.value" :key="asset.id" class="series-asset-card" :class="{ chosen: selectedAssetIds.includes(asset.id) }"><label class="series-select-asset"><input v-model="selectedAssetIds" type="checkbox" :value="asset.id" :disabled="busy || uploading || !isSelectable(asset)" :aria-label="'选择 ' + asset.title" /><span>选择</span></label><button class="series-asset-visual" :disabled="asset.uploadStatus !== 'READY'" :aria-label="'预览 ' + asset.title" @click="preview = asset"><AdminIcon name="play" :size="23" /><span>EP {{ String(asset.episodeNumber || asset.number).padStart(2, '0') }}</span><b :class="['series-state', asset.status.toLowerCase()]">{{ stateLabels[asset.status] || asset.status }}</b></button><div class="series-asset-copy"><h3>{{ asset.title }}</h3><p :title="asset.originalName">{{ asset.originalName }}</p><small>{{ sizeLabel(asset.size) }}<span v-if="asset.jobId"> · 任务 #{{ asset.jobId }}</span></small><div v-if="['QUEUED', 'PROCESSING'].includes(asset.status)" class="series-asset-processing"><i :style="{ width: asset.progress + '%' }"></i><span>{{ asset.progress }}%</span></div><p v-if="asset.errorMessage" class="admin-error series-asset-error">{{ asset.errorMessage }}</p><div class="series-asset-actions"><button :disabled="asset.uploadStatus !== 'READY'" @click="preview = asset">预览{{ asset.status === 'COMPLETED' ? ' HLS' : '原片' }}</button><button v-if="asset.status === 'FAILED' && asset.jobId" :disabled="busy" @click="retryAsset(asset)">重新转码</button><button v-if="!asset.jobId && asset.uploadStatus !== 'UPLOADING'" class="danger-link" :disabled="busy || uploading" @click="removeAsset(asset)">删除原片</button></div></div></article></div><div v-else class="series-library-empty compact"><AdminIcon name="film" :size="30" /><h3>这个文件夹还没有分集</h3><p>添加整部视频，自动按顺序分配集数。</p><button class="admin-secondary" @click="startUpload">添加整剧视频</button></div>
        <AdminPagination v-if="assets.length" v-model:page="assetPager.page.value" v-model:size="assetPager.size.value" :total="filteredAssets.length" /><p class="admin-hint">批量选择跨页保留；「全选」和「选择失败项」作用于全部筛选结果。已选 {{ selectedAssetIds.length }} 集。</p>
      </section>
      <details class="series-path-details"><summary><AdminIcon name="folder" :size="16" />R2 目录结构<span>{{ selected.prefix }}</span></summary><pre>{{ selected.prefix }}
├── original/    分集原片
└── hls/         按集数存放 HLS 清单和视频分片</pre></details>
      </div>
    </StudioDialog>

    <StudioDialog v-if="editor" :title="editor==='new'?'创建短剧文件夹':'编辑文件夹资料'" :locked="busy || imageBusy" :error="error" @close="editor=null;error=''">
      <form class="studio-form" @submit.prevent="saveSeries">
        <p class="admin-hint">每部短剧拥有独立目录，上传后可直接绑定片库。</p><label>短剧名称<input v-model="draft.title" maxlength="120" required placeholder="例如：只对你失控" /></label><ImagePicker v-model="draft.image" :api="api" :disabled="busy" @busy="imageBusy = $event" /><label>剧情简介 <small>选填</small><textarea v-model="draft.description" maxlength="10000" rows="4" placeholder="介绍这部故事，让素材文件夹更容易识别" /></label><div class="studio-form-actions"><button type="button" class="admin-secondary" :disabled="busy || imageBusy" @click="editor=null;error=''">取消</button><button class="admin-primary" :disabled="busy || imageBusy">{{ busy ? '保存中…' : editor === 'new' ? '创建并添加整剧视频' : '保存资料' }}</button></div>
      </form>
    </StudioDialog>
    <StudioDialog v-if="bindForm" title="绑定短剧并生成剧集" :subtitle="selected.title" size="wide" stable
      :locked="busy || imageBusy" :error="error" @close="bindForm=null;error=''">
      <form class="studio-form" @submit.prevent="bindSeries">
        <div v-if="!selected.dramaId" class="series-bind-mode"><button type="button" :class="{ active: bindForm.mode === 'new' }" @click="bindForm.mode = 'new'">新建短剧</button><button type="button" :class="{ active: bindForm.mode === 'existing' }" @click="bindForm.mode = 'existing'">绑定已有短剧</button></div><template v-if="bindForm.mode === 'new'"><div class="form-grid"><label>短剧名称<input v-model="bindForm.title" maxlength="120" required /></label><label>英文名称<input v-model="bindForm.en" maxlength="160" /></label><label>类型<SearchableSelect v-model="bindForm.genre" :options="[{ value: '', label: '暂不设置' }, ...(tags?.genres || []).map(v => ({ value: v, label: v }))]" placeholder="暂不设置" search-placeholder="搜索类型…" aria-label="类型" /></label><label>标签<input v-model="bindForm.tags" placeholder="多个标签用逗号分隔" /></label></div><ImagePicker v-model="bindForm.image" :api="api" :disabled="busy" @busy="imageBusy = $event" /></template><label v-else>绑定到片库短剧<SearchableSelect drama v-model="bindForm.dramaId" :disabled="!!selected.dramaId" required :options="(dramas || []).map(d => ({ value: d.id, label: d.title, keywords: d.en }))" placeholder="选择短剧" search-placeholder="搜索短剧名称或编号…" aria-label="绑定到片库短剧" /></label><p class="admin-hint">确认原片与集数的对应关系。新建短剧默认沿用文件夹海报，也可单独选择图片。</p><div class="series-bind-entries"><div v-for="entry in bindPager.items.value" :key="entry.assetId"><span :title="entry.originalName">{{ entry.originalName }}</span><label>集数<input v-model.number="entry.number" type="number" min="1" max="100000" required /></label><label>标题<input v-model="entry.title" maxlength="160" required /></label></div></div><AdminPagination v-model:page="bindPager.page.value" v-model:size="bindPager.size.value" :total="bindForm.entries.length" /><label v-if="bindForm.mode === 'existing'" class="check-label"><input v-model="bindForm.replace" type="checkbox" :disabled="!bindTarget || busy" />替换对应集数的已有片源</label><div class="studio-form-actions"><span>{{ bindForm.entries.length }} 集 · 自动转码为 HLS</span><button class="admin-primary" :disabled="busy || imageBusy || (bindForm.mode === 'existing' && !bindTarget)">{{ busy ? '提交中…' : '确认绑定并生成剧集' }}</button></div>
      </form>
    </StudioDialog>
    <StudioDialog v-if="preview" title="分集视频预览" :subtitle="selected.title+' · '+preview.title" :error="error" size="wide" stable @close="preview=null;error=''">
      <div class="studio-video"><HlsPlayer v-if="/\.(mp4|webm|m3u8)$/i.test(preview.previewKey)" :key="preview.previewKey" :src="previewUrl(preview)" autoplay @error="error = '预览加载失败，请检查原片或存储网络'" /><p v-else class="admin-hint">此原片格式请先生成 HLS 后预览。</p><small>{{ preview.status === 'COMPLETED' ? '正在预览已生成的 HLS 剧集' : '正在预览 R2 原片' }}</small></div>
    </StudioDialog>
  </div>
</template>
