<script setup>
import { nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { Maximize2 } from '@lucide/vue'
import StudioDialog from './StudioDialog.vue'

const props = defineProps({ title: { type: String, required: true }, subtitle: String, page: Number, error: String, disabled: Boolean, adaptive: Boolean, total: Number })
const placeholder = ref(null), content = ref(null), stage = ref(null)
const visible = ref(false), expanded = ref(false), nested = ref(false)
const needsSpace = ref(false)
let pagePosition, original, opened, initialPage, observer, closing = false
function measure() {
  const grid = table()
  if (!grid || visible.value) return
  needsSpace.value = grid.scrollHeight > grid.clientHeight + 2 || grid.scrollWidth > grid.clientWidth + 2
}
function table() {
  return content.value?.querySelector('.table-wrap,.report-scroll,.roi-scroll')
}
function position() {
  const el = table()
  return { left:el?.scrollLeft || 0, top:el?.scrollTop || 0 }
}
function restore(pos) {
  const el = table()
  if (el) { el.scrollLeft = pos.left; el.scrollTop = pos.top }
}
// Move the existing grid and its pager together, retaining sort, column settings,
// horizontal position and component state. The placeholder prevents layout shifts.
async function open() {
  if (visible.value || props.disabled) return
  pagePosition = { left:window.scrollX, top:window.scrollY }
  opened = null
  original = position()
  initialPage = props.page
  placeholder.value.style.height = placeholder.value.getBoundingClientRect().height + 'px'
  visible.value = true
  await nextTick()
  if (!stage.value || closing) return
  expanded.value = true
  await nextTick()
  restore(original)
  opened = position()
}
async function close() {
  if (closing) return
  closing = true
  const pos = position()
  // A wider viewport can clamp an existing scroll offset to zero. Restore the
  // source offset unless the user has moved the enlarged grid or changed page.
  if (opened && pos.left === opened.left) pos.left = original.left
  if (opened && props.page === initialPage && pos.top === opened.top) pos.top = original.top
  expanded.value = false
  await nextTick()
  visible.value = false
  if (placeholder.value) placeholder.value.style.height = ''
  await nextTick()
  restore(pos)
  if (placeholder.value?.isConnected) window.scrollTo({ ...pagePosition, behavior:'instant' })
  closing = false
  measure()
}
onMounted(() => {
  nested.value = !!placeholder.value.closest('dialog')
  if (!props.adaptive || nested.value) return
  measure()
  if (typeof ResizeObserver !== 'undefined') {
    observer = new ResizeObserver(measure)
    const grid = table()
    if (grid) observer.observe(grid)
    if (grid?.querySelector('table')) observer.observe(grid.querySelector('table'))
  }
})
onBeforeUnmount(() => observer?.disconnect())
watch(() => props.page, async () => {
  await nextTick()
  const el = table()
  if (el) el.scrollTop = 0
})
</script>

<template>
  <div v-if="!adaptive || (!nested && needsSpace)" class="studio-focus-tools">
    <slot name="heading">
      <span class="admin-hint">{{ title }} · 共 {{ Number(total || 0).toLocaleString() }} 条</span>
    </slot>
    <button v-if="!nested" class="studio-expand-table admin-secondary" type="button" aria-haspopup="dialog"
      :aria-label="'放大查看'+title" :disabled="disabled" @click="open"><Maximize2 :size="15" aria-hidden="true"/>放大查看</button>
  </div>
  <div ref="placeholder" class="studio-table-place">
    <Teleport :to="stage || 'body'" :disabled="!expanded">
      <div ref="content" class="studio-table-content"><slot /></div>
    </Teleport>
  </div>
  <StudioDialog v-if="visible" class="studio-table-dialog" size="full" stable :title="title" :subtitle="subtitle"
    :error="error" close-label="退出放大查看" @close="close">
    <slot name="status" />
    <div ref="stage" class="studio-focus-stage"></div>
  </StudioDialog>
</template>

<style>
.admin-shell .studio-focus-tools{display:flex;flex-wrap:wrap;align-items:center;gap:8px 12px;margin-bottom:12px;min-width:0}
.admin-shell .studio-focus-tools>:not(.studio-expand-table){flex:1 1 320px;min-width:0;margin-block:0}
.admin-shell .studio-focus-tools>.admin-hint{flex-basis:140px}
.admin-shell .studio-focus-tools .studio-expand-table{flex:none;margin-left:auto;display:inline-flex;align-items:center;justify-content:center;gap:6px;font-size:13px;line-height:1.45;white-space:nowrap;min-height:35px;padding:7px 12px;border-radius:9px;color:var(--ui-accent);background:var(--ui-tint);border:1px solid var(--ui-line)}
.admin-shell .studio-focus-tools .studio-expand-table:hover{border-color:var(--ui-accent)}
.studio-table-place,.studio-table-content,.studio-focus-stage{min-width:0;max-width:100%}
.admin-shell dialog.studio-dialog.studio-table-dialog[open]{
 --dialog-width:1920px;width:min(var(--dialog-width),100vw - 32px);height:calc(100dvh - 40px);max-height:calc(100dvh - 40px)
}
.admin-shell .studio-table-dialog .studio-dialog-body{padding:14px 18px}
.admin-shell .studio-table-dialog .studio-table-content>.admin-pagination{flex:none;margin:0;padding-top:12px}
.admin-shell .studio-table-dialog .studio-table-content :is(.report-scroll,.table-wrap,.roi-scroll){
 max-height:none;min-height:0;min-width:0;max-width:100%;overflow:auto;overscroll-behavior-y:auto
}
.admin-shell .studio-table-dialog .studio-table-content .report-tools{margin-top:0;flex:none}
/* Narrow layouts wrap the toolbar and pager. Allow one scrolling dialog body
   on short screens so a retry message cannot squeeze the grid down to its header. */
@media(min-height:520px) and (min-width:641px),(min-height:600px) and (min-width:350px){
 .admin-shell .studio-table-dialog:not(:has(>.studio-dialog-error)) :is(.studio-dialog-body,.studio-focus-stage,.studio-table-content,.report-grid){
   display:flex;flex-flow:column nowrap;min-height:0;min-width:0;flex:1 1 0
 }
 .admin-shell .studio-table-dialog:not(:has(>.studio-dialog-error)) .studio-table-content :is(.report-scroll,.table-wrap,.roi-scroll){
   flex:0 1 auto;min-height:0
 }
}
@media(max-width:640px){
 .admin-shell dialog.studio-dialog.studio-table-dialog[open]{width:calc(100vw - 16px);height:calc(100dvh - 24px);max-height:calc(100dvh - 24px)}
 .admin-shell .studio-table-dialog .studio-dialog-body{padding:10px}
 .admin-shell .studio-focus-tools>.admin-hint{flex-basis:140px}
.admin-shell .studio-focus-tools .studio-expand-table{min-height:40px}
}
</style>
