<script setup>
import { computed, nextTick, onMounted, onBeforeUnmount, ref, watch } from 'vue'
import { DialogRoot, DialogPortal, DialogOverlay, DialogContent, DialogTitle, DialogDescription, DialogClose, DialogTrigger } from 'reka-ui'
import { useOperatorPermission } from './operator-permissions.js'
import { normalizeSearch } from './catalog-search.js'
import { Menu, Search, X, Check, ArrowUpRight } from '@lucide/vue'

const props = defineProps({ groups:Array, active:String, icons:Object })
const emit = defineEmits(['select'])
const visible = ref(false), query = ref(''), index = ref(0), results = ref(null)
const can = useOperatorPermission()
function aliases(id) {
  if (id==='traffic') return ['投流链接','像素',can('traffic.links.manage')?'建链 新建链接':''].join(' ')
  if (id==='library') return '选剧 查剧 搜剧 分集'
  if (id==='marketing' && can('marketing.entry')) return '录入 填消耗 补录'
  return ''
}
const pages = computed(() => {
  const term = normalizeSearch(query.value.trim())
  return props.groups.flatMap(g => g.items.map(item => ({ ...item, category:g.label })))
    .filter(item => normalizeSearch([item.name,item.category,item.id,aliases(item.id)].join(' ')).includes(term))
})
watch(query, () => index.value=0)
watch(visible, value => {
  if (value) {query.value=''; index.value=0}
})
function go(item) {
  if (!item) return
  visible.value=false
  emit('select', item.id)
}
function move(step) {
  const n = pages.value.length
  if (!n) return
  index.value=(index.value+step+n)%n
  nextTick(()=>results.value?.querySelector('[aria-selected=true]')?.scrollIntoView({block:'nearest'}))
}
function shortcut(e) {
  if (e.isComposing || e.repeat || !(e.ctrlKey || e.metaKey) || e.key.toLowerCase()!=='k' || e.altKey) return
  if (!visible.value && document.querySelector('dialog[open], [role=dialog][aria-modal=true], .studio-popup')) return
  e.preventDefault()
  visible.value=!visible.value
}
onMounted(()=>window.addEventListener('keydown',shortcut))
onBeforeUnmount(()=>window.removeEventListener('keydown',shortcut))
</script>
<template>
  <DialogRoot v-model:open="visible">
    <DialogTrigger class="studio-find" type="button" aria-label="导航与搜索" title="搜索功能 (Ctrl / ⌘ K)">
      <Menu class="mobile-menu" :size="21"/><Search class="desktop-search" :size="16"/><span>搜索功能</span><kbd>Ctrl K</kbd>
    </DialogTrigger>
    <DialogPortal>
      <DialogOverlay class="studio-scrim"/>
      <DialogContent class="studio-popup studio-finder">
        <DialogTitle>前往功能</DialogTitle>
        <DialogDescription>搜索当前账号可用的后台页面</DialogDescription>
        <div class="find-input"><Search :size="18"/><input v-model="query" type="search" aria-label="搜索后台功能" role="combobox" aria-expanded="true" aria-controls="studio-results" :aria-activedescendant="pages.length ? 'nav-choice-'+index : undefined" placeholder="输入功能名称" @keydown.down.prevent="move(1)" @keydown.up.prevent="move(-1)" @keydown.enter.prevent="!$event.isComposing && go(pages[index])"/><DialogClose type="button" aria-label="关闭导航"><X :size="18"/></DialogClose></div>
        <div ref="results" id="studio-results" role="listbox" aria-label="后台页面">
          <button v-for="(item,i) in pages" :key="item.id" :id="'nav-choice-'+i" type="button" role="option" :aria-selected="i===index" @mousemove="index=i" @click="go(item)">
            <component :is="icons[item.id] || ArrowUpRight" :size="18"/>{{ item.name }}<small>{{ item.category }}</small><Check v-if="active===item.id" :size="16" aria-label="当前页面"/>
          </button>
        </div>
        <p v-if="!pages.length" role="status">没有匹配的功能，请换个关键词</p>
      </DialogContent>
    </DialogPortal>
  </DialogRoot>
</template>
<style>
.admin-shell .studio-find {display:flex;align-items:center;gap:8px;flex-shrink:0;margin:0 0 14px;padding:9px 10px;color:var(--slate-11);background:var(--night-raised,#ffffffbd);border:1px solid var(--slate-6);border-radius:10px;font-size:13px}
.studio-find kbd{margin-left:auto;border:1px solid var(--slate-6);padding:1px 4px;border-radius:5px;font:11px system-ui}
.admin-shell .studio-find:hover{border-color:var(--indigo-7);color:var(--indigo-11)}
.studio-find .mobile-menu{display:none}
.studio-popup.studio-finder{width:min(520px,94vw);padding:20px;display:flex;flex-direction:column;max-height:min(650px,86dvh)}
.studio-finder p{color:var(--slate-11);margin:4px 0 12px;font-size:13px}
.studio-finder .find-input{display:flex;align-items:center;gap:9px;border-radius:11px;border:1px solid var(--slate-7);padding:6px 8px 6px 12px;margin-bottom:10px;flex-shrink:0}
.studio-finder .find-input:focus-within{border-color:var(--indigo-8);box-shadow:0 0 0 3px var(--indigo-3)}
.studio-finder .find-input input{min-width:0;flex:1;font:inherit;background:var(--night-surface,white);color:var(--slate-12);border:none;outline:none;padding:3px}
.studio-finder .find-input button{padding:0;width:32px;min-height:32px;display:grid;place-items:center}
#studio-results{overflow:auto;overscroll-behavior:contain;min-height:0}
#studio-results button{display:flex;align-items:center;gap:10px;width:100%;min-height:43px;color:var(--slate-12);background:transparent}
#studio-results button small{margin-left:auto;color:var(--slate-11)}
#studio-results button[aria-selected=true],#studio-results button:hover{background:var(--indigo-3);color:var(--indigo-11)}
@media(min-width:721px){.studio-compact .studio-find :is(span,kbd){display:none}.studio-compact .studio-find{justify-content:center}}
@media(max-width:720px){
 .admin-shell .studio-sidebar{display:flex;align-items:center;flex-direction:row;gap:10px;padding:10px 12px}
 .admin-shell .studio-sidebar .studio-brand,.admin-shell .studio-sidebar .site-picker,.admin-shell .studio-sidebar .studio-find{margin:0}
 .admin-shell .studio-sidebar .site-picker{flex:1;min-width:0}
 .admin-shell .studio-sidebar .site-picker-menu{left:auto;right:0;width:min(260px,80vw)}
 .admin-shell .studio-sidebar .studio-nav,.studio-sidebar .studio-brand div,.studio-find :is(.desktop-search,span,kbd){display:none}
 .admin-shell .studio-sidebar .studio-find{order:-1;margin:0;min-height:42px}
 .studio-find .mobile-menu{display:block}
 .studio-popup.studio-finder{inset:0 auto 0 0;transform:none;width:min(360px,92vw);max-height:100dvh;height:100dvh;border-radius:0 20px 20px 0;padding:22px 14px}
 .studio-finder .find-input input{font-size:16px}
}
</style>
