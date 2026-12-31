<script setup>
import { useOperatorPermission } from './operator-permissions.js'
const can = useOperatorPermission()
import { useAdminConfirm } from './admin-confirm.js'
const askAdmin = useAdminConfirm()
import { computed, nextTick, onUnmounted, ref, watch } from 'vue'
import AdminIcon from './AdminIcon.vue'
import { imageUrl } from './image-url.js'
import './image-picker.css'

const props = defineProps({ modelValue: { type: String, default: '' }, api: { type: Function, required: true }, disabled: Boolean, label: { type: String, default: '海报图片' } })
const emit = defineEmits(['update:modelValue', 'busy'])
const fileInput = ref(null), dialog = ref(null), opened = ref(false), uploading = ref(false), loading = ref(false)
const error = ref(''), notice = ref(''), search = ref(''), picked = ref(''), failed = ref(false)
const library = ref({ items: [], total: 0, page: 1 })
const preview = ref('')
const currentSrc = computed(() => preview.value || imageUrl(props.modelValue))
let requestVersion = 0, disposed = false
watch(() => props.modelValue, () => { failed.value = false })
watch(uploading, value => emit('busy', value))
const sizeLabel = size => size < 1024 ** 2 ? `${Math.round(size / 1024)} KB` : `${(size / 1024 ** 2).toFixed(1)} MB`
function clearPreview() { if (preview.value) URL.revokeObjectURL(preview.value); preview.value = '' }
function chooseUpload() { if (!uploading.value && !props.disabled) fileInput.value?.click() }
async function upload(event) {
  const file = event.target.files?.[0]; event.target.value = ''
  if (!file || uploading.value) return
  error.value = ''; notice.value = ''
  if (!/\.(png|jpe?g|gif|bmp)$/i.test(file.name) || !file.size || file.size > 10 * 1024 ** 2) { error.value = '请选择 PNG、JPG、GIF 或 BMP 图片，单张最大 10MB'; return }
  clearPreview(); preview.value = URL.createObjectURL(file); failed.value = false; uploading.value = true
  const form = new FormData(); form.append('file', file)
  try {
    const asset = await props.api('/api/admin/images', { method: 'POST', body: form })
    if (disposed) return
    if (opened.value) { picked.value = asset.url; search.value = ''; await loadLibrary(1) }
    else emit('update:modelValue', asset.url)
    notice.value = opened.value ? '已上传，点击“使用所选图片”确认' : '已上传至 R2，保存资料后生效'
  } catch (e) { if (!disposed) error.value = e.message }
  finally { clearPreview(); uploading.value = false }
}
async function loadLibrary(page = 1) {
  const version = ++requestVersion; loading.value = true; error.value = ''
  try {
    const result = await props.api('/api/admin/images?' + new URLSearchParams({ q: search.value, page }))
    if (!disposed && version === requestVersion) library.value = result
  } catch (e) { if (version === requestVersion && !disposed) error.value = e.message }
  finally { if (version === requestVersion) loading.value = false }
}
async function openLibrary() {
  if (uploading.value || props.disabled) return
  picked.value = props.modelValue; search.value = ''; notice.value = ''; error.value = ''
  opened.value = true
  await nextTick()
  if (!dialog.value?.isConnected) return
  dialog.value.showModal()
  await loadLibrary()
}
function close() {
  if (uploading.value) return
  dialog.value?.close()
  opened.value = false; requestVersion++; loading.value = false
}
function confirm() { if (!picked.value || uploading.value) return; emit('update:modelValue', picked.value); close() }
async function remove(asset) {
  if (!(await askAdmin(`删除图片“${asset.name}”？正在使用的海报不能删除。`, '删除图片', true))) return
  loading.value = true; error.value = ''
  try {
    await props.api('/api/admin/images/' + asset.id, { method: 'DELETE' })
    if (picked.value === asset.url) picked.value = ''
    if (props.modelValue === asset.url) emit('update:modelValue', '')
    await loadLibrary(Math.max(1, library.value.page - (library.value.items.length === 1 ? 1 : 0)))
  } catch (e) { error.value = e.message; loading.value = false }
}
onUnmounted(() => {
  emit('busy', false)
  disposed = true; clearPreview()
})
</script>

<template>
  <div class="image-picker">
    <span class="image-picker-label">{{ label }} <small>可上传或从素材库选择</small></span>
    <div class="image-picker-field">
      <div class="image-picker-preview"><img v-if="currentSrc && !failed" :src="currentSrc" :alt="label + '预览'" @error="failed = true" /><span v-else><AdminIcon name="image" :size="26" />{{ failed ? '图片加载失败' : '暂无图片' }}</span><span v-if="uploading" class="image-upload-shade">上传中…</span></div>
      <div class="image-picker-copy"><strong>为故事选一张好封面</strong><p>PNG / JPG / GIF / BMP · 最大 10MB<br />GIF 保存为静态首帧，推荐竖版海报。</p><div class="image-picker-actions"><button type="button" class="admin-primary" :disabled="disabled || uploading" @click="chooseUpload"><AdminIcon name="upload" :size="15" />{{ uploading ? '上传中…' : '上传图片' }}</button><button type="button" class="admin-secondary" :disabled="disabled || uploading" @click="openLibrary"><AdminIcon name="image" :size="15" />选择已有图片</button><button v-if="modelValue" type="button" class="image-clear" :disabled="disabled || uploading" @click="emit('update:modelValue', '')">移除</button></div></div>
    </div>
    <input ref="fileInput" type="file" class="image-picker-file" accept=".png,.jpg,.jpeg,.gif,.bmp" aria-label="上传本地图片" :disabled="disabled || uploading" @change="upload" />
    <details class="image-picker-url"><summary>使用图片链接</summary><input :value="modelValue" :disabled="disabled || uploading" maxlength="2048" :aria-label="label + '地址'" placeholder="https://... 或站内图片路径" @input="emit('update:modelValue', $event.target.value)" /></details>
    <p v-if="error && !opened" class="image-picker-error" role="alert">{{ error }}</p><p v-if="notice && !opened" class="image-picker-notice" role="status">{{ notice }}</p>
    <Teleport to="body"><dialog v-if="opened" ref="dialog" class="image-library-dialog" role="dialog" aria-modal="true" aria-label="图片素材库" @cancel.prevent="close"><header><div><p>IMAGE LIBRARY</p><h2>为故事选择一张图片</h2><span>上传至 R2 的图片素材，可在不同短剧中重复使用。</span></div><button type="button" aria-label="关闭图片素材库" :disabled="uploading" @click="close">×</button></header><div class="image-library-toolbar"><div class="image-library-search"><AdminIcon name="search" :size="17" /><input v-model="search" type="search" placeholder="搜索图片名称" aria-label="搜索图片名称" @keydown.enter.prevent="loadLibrary(1)" /><button type="button" :disabled="loading || uploading" @click="loadLibrary(1)">搜索</button></div><button type="button" class="admin-primary" :disabled="uploading" @click="chooseUpload"><AdminIcon name="plus" :size="16" />{{ uploading ? '上传中…' : '上传新图片' }}</button></div><p v-if="error" class="image-picker-error" role="alert">{{ error }}</p><p v-if="notice" class="image-picker-notice" role="status">{{ notice }}</p><div class="image-library-content" :aria-busy="loading"><div v-if="library.items.length" class="image-library-grid"><article v-for="asset in library.items" :key="asset.id" class="image-library-item" :class="{ selected: picked === asset.url }"><button type="button" class="image-library-choice" :aria-label="'选择图片 ' + asset.name" :aria-pressed="picked === asset.url" :disabled="loading || uploading" @click="picked = asset.url"><div><img :src="imageUrl(asset.url)" :alt="asset.name" loading="lazy" /><i v-if="picked === asset.url"><AdminIcon name="check" :size="16" /></i></div><strong :title="asset.name">{{ asset.name }}</strong><small>{{ asset.width }} × {{ asset.height }} · {{ sizeLabel(asset.size) }}</small></button><button v-if="can('images.delete')" type="button" class="image-library-delete" :aria-label="'删除图片 ' + asset.name" :disabled="loading || uploading" @click="remove(asset)"><AdminIcon name="trash" :size="14" /></button></article></div><div v-else class="image-library-empty"><AdminIcon name="image" :size="40" /><h3>{{ loading ? '正在加载图片…' : search ? '没有找到匹配的图片' : '把第一张海报放进素材库' }}</h3><p>上传本地图片后，就能在片库和整剧文件夹中选择。</p></div></div><footer><div><span>共 {{ library.total }} 张 · 第 {{ library.page }} 页</span><button type="button" :disabled="loading || uploading || library.page <= 1" @click="loadLibrary(library.page - 1)">上一页</button><button type="button" :disabled="loading || uploading || library.page * 24 >= library.total" @click="loadLibrary(library.page + 1)">下一页</button></div><button type="button" class="admin-primary" :disabled="!picked || loading || uploading" @click="confirm">使用所选图片</button></footer></dialog></Teleport>
  </div>
</template>
