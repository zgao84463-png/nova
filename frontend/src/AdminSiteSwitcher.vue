<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'

const props = defineProps({ modelValue: { type: String, required: true }, sites: { type: Array, default: () => [] }, disabled: Boolean })
const emit = defineEmits(['update:modelValue'])
const root = ref(null), trigger = ref(null), open = ref(false), active = ref(0)
const current = computed(() => props.sites.find(site => site.key === props.modelValue) || { key: props.modelValue, name: '网站' })
const initials = site => (site.name || site.key || '').slice(0, 1).toUpperCase()
async function expand() {
  if (props.disabled) return
  open.value = !open.value
  active.value = Math.max(0, props.sites.findIndex(site => site.key === props.modelValue))
  if (open.value) { await nextTick(); root.value?.querySelectorAll('[role="option"]')[active.value]?.focus() }
}
function close() { open.value = false; trigger.value?.focus() }
function choose(site) {
  if (props.disabled) return
  close()
  if (site.key !== props.modelValue) emit('update:modelValue', site.key)
}
function keyboard(event) {
  if (event.key === 'Escape') { event.preventDefault(); close(); return }
  if (!['ArrowDown', 'ArrowUp', 'Home', 'End'].includes(event.key) || !props.sites.length) return
  event.preventDefault()
  if (event.key === 'Home') active.value = 0
  else if (event.key === 'End') active.value = props.sites.length - 1
  else active.value = (active.value + (event.key === 'ArrowDown' ? 1 : -1) + props.sites.length) % props.sites.length
  root.value?.querySelectorAll('[role="option"]')[active.value]?.focus()
}
function outside(event) { if (!root.value?.contains(event.target)) open.value = false }
function focusout(event) { if (!root.value?.contains(event.relatedTarget)) open.value = false }
onMounted(() => document.addEventListener('pointerdown', outside))
onBeforeUnmount(() => document.removeEventListener('pointerdown', outside))
</script>

<template>
  <div ref="root" class="site-picker" @focusout="focusout">
    <div class="site-picker-label">当前网站<span class="site-picker-dot" /></div>
    <button ref="trigger" class="site-picker-trigger" type="button" :disabled="disabled" aria-label="切换管理网站" aria-haspopup="listbox" :aria-expanded="open" @mousedown.prevent @click="expand" @keydown.down.prevent="!open && expand()">
      <span class="site-picker-avatar" aria-hidden="true">{{ initials(current) }}</span>
      <span class="site-picker-copy"><strong>{{ current.name }}</strong><small :title="current.key">{{ current.key }}</small></span>
      <svg class="site-picker-chevron" :class="{ expanded: open }" width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true"><path d="m7 10 5 5 5-5" /></svg>
    </button>
    <div v-if="open" class="site-picker-menu" role="listbox" aria-label="选择管理网站" @keydown="keyboard">
      <div class="site-picker-menu-label">切换网站</div>
      <button v-for="site in sites" :key="site.key" class="site-picker-option" type="button" role="option" :aria-selected="site.key === modelValue" :disabled="disabled" @mousedown.prevent @click="choose(site)">
        <span class="site-picker-avatar" aria-hidden="true">{{ initials(site) }}</span>
        <span class="site-picker-copy"><strong>{{ site.name }}</strong><small :title="site.key">{{ site.key }}</small></span>
        <svg v-if="site.key === modelValue" class="site-picker-check" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true"><path d="m5 12 4 4L19 6" /></svg>
      </button>
    </div>
  </div>
</template>

<style scoped>
.site-picker{position:relative;flex-shrink:0;margin:4px 0 24px;min-width:0;color:#f6f1ff;z-index:25}
.site-picker-label{display:flex;align-items:center;gap:7px;margin:0 2px 9px;color:var(--night-muted,#b5a9c9);font-size:11px;letter-spacing:.08em;font-weight:600}
.site-picker-dot{width:5px;height:5px;border-radius:50%;background:var(--night-success-soft,#9edac1);box-shadow:0 0 0 3px #9edac10d}
.site-picker-trigger,.site-picker-option{box-sizing:border-box;display:flex;align-items:center;gap:10px;width:100%;min-width:0;text-align:left;font:inherit;cursor:pointer;outline:none}
.site-picker-trigger{min-height:68px;padding:12px 10px;border:1px solid #59466c;border-radius:12px;color:#f6f1ff;background:linear-gradient(125deg,#3b2d4d,#2b243c);box-shadow:0 4px 12px #100c1926;transition:border-color .16s,box-shadow .16s}
.site-picker-trigger:hover{border-color:var(--night-accent-border,#9471be);box-shadow:0 4px 16px #100c1940}
.site-picker-trigger:focus-visible,.site-picker-option:focus-visible{outline:2px solid var(--night-accent-border,#c5a4fa);outline-offset:3px}
.site-picker-trigger:disabled,.site-picker-option:disabled{opacity:.55;cursor:wait}
.site-picker-avatar{display:grid;place-items:center;flex:0 0 31px;height:34px;border:1px solid #b896e63d;border-radius:9px;background:linear-gradient(140deg,#8c60bc3d,#b794d70f);color:#ead8ff;font-size:16px;font-weight:750}
.site-picker-copy{display:flex;flex:1;min-width:0;flex-direction:column;gap:5px}
.site-picker-copy strong{overflow:hidden;text-overflow:ellipsis;white-space:nowrap;font-size:12px;line-height:1.3;font-weight:650;letter-spacing:.015em}
.site-picker-copy small{overflow:hidden;text-overflow:ellipsis;white-space:nowrap;color:var(--night-muted,#b8accb);font-size:10px;line-height:1.4}
.site-picker-chevron{flex:0 0 15px;color:var(--night-muted,#c6afd9);transition:transform .18s}.site-picker-chevron.expanded{transform:rotate(180deg)}
.site-picker-menu{position:absolute;top:calc(100% + 8px);left:0;right:0;padding:6px;border:1px solid #655077;border-radius:12px;background:#2e253f;box-shadow:0 14px 32px #100b1d66;max-height:290px;overflow:auto}
.site-picker-menu-label{padding:6px 8px 8px;color:var(--night-muted,#b4a4c6);font-size:10px;letter-spacing:.08em}
.site-picker-option{min-height:62px;padding:10px 7px;margin:2px 0;border:1px solid transparent;border-radius:8px;background:transparent;color:#f2ebfc}
.site-picker-option:hover,.site-picker-option:focus-visible{background:#49375e}
.site-picker-option[aria-selected=true]{background:#563c72;border-color:#a77bd04d}
.site-picker-check{flex:0 0 16px;color:#d9bcff}
@media(max-width:980px) and (min-width:721px){.site-picker-trigger,.site-picker-option{gap:7px;padding-inline:8px}.site-picker-avatar{flex-basis:26px;height:30px;font-size:14px}.site-picker-copy strong{font-size:11px}.site-picker-copy small{font-size:9px}}
@media(max-width:720px){.site-picker{margin:0 0 12px}.site-picker-label{display:none}.site-picker-trigger{min-height:52px;padding:8px 12px}.site-picker-copy{flex-direction:row;align-items:center;gap:10px}.site-picker-copy strong{font-size:13px}.site-picker-copy small{font-size:11px}.site-picker-menu{max-width:360px}.site-picker-option .site-picker-copy{flex-direction:column;align-items:flex-start;gap:4px}}
</style>
