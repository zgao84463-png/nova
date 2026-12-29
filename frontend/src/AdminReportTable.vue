<script setup>
import { reportTone } from './admin-metrics.js'
import StudioDialog from './StudioDialog.vue'
import { computed, onBeforeUnmount, onMounted, ref, useId, watch } from 'vue'
import { ArrowDown, ArrowUp, ChevronLeft, ChevronRight, Columns3 } from '@lucide/vue'
import { restoreColumns, reportColumns, sortReportRows, pinnedWidth } from './admin-report-table.js'

const props = defineProps({ columns:Array, rows:Array, preferenceKey:String, rowKey:Function, busy:Boolean, empty:{default:'暂无符合条件的数据'} })
const emit = defineEmits(['columns'])
const settings = ref(false), preferences = ref([]), sort = ref(''), descending = ref(false)
const settingsId = useId(), viewport = ref(null), table = ref(null)
const width = ref(0), canLeft = ref(false), canRight = ref(false)
const labels = computed(()=>new Map(props.columns.map(c=>[c.key,c.label])))
const visible = computed(()=>reportColumns(props.columns, preferences.value, width.value).map((col,i,cols)=>({
  ...col, cellClass:{fixed:col.fixed, numeric:col.numeric,
    'group-start':i > 0 && groupLabel(cols[i-1]) !== groupLabel(col)}
})))
const fewerPins = computed(()=>visible.value.some(c=>c.pinned && !c.fixed))
const ordered = computed(()=>sortReportRows(props.rows || [], props.columns.find(c=>c.key===sort.value), descending.value))
function groupLabel(col) {
  return col.group || '基本信息'
}
const grouped = computed(()=>{
  const groups=[]
  for (const c of visible.value) {
    const last=groups.at(-1),label=groupLabel(c)
    if (last?.label===label) last.span++
    else groups.push({label,span:1})
  }
  return groups
})
function persist() {
  try { localStorage.setItem(props.preferenceKey, JSON.stringify(preferences.value)) } catch {}
}
function restore() {
  preferences.value=restoreColumns(props.columns, [])
  sort.value=''
  persist()
}
watch(()=>[props.preferenceKey,props.columns.map(c=>c.key).join(',')],()=>{
  let saved
  try { saved=JSON.parse(localStorage.getItem(props.preferenceKey)) } catch {}
  preferences.value=restoreColumns(props.columns,saved)
  if (!preferences.value.some(c=>c.key===sort.value && c.visible)) sort.value=''
}, {immediate:true})
// Resizing may unpin a column temporarily. The user's column order and export stay intact.
watch(()=>visible.value.filter(c=>c.export!==false).map(c=>c.key).join(','),()=>{
  emit('columns',visible.value.filter(c=>c.export!==false).map(c=>c.key))
},{immediate:true})
function sortBy(col) {
  if (col.sortable===false) return
  descending.value=sort.value!==col.key || !descending.value
  sort.value=col.key
}
function move(index,delta) {
  const next=index+delta
  if (next<0 || next>=preferences.value.length) return
  const items=[...preferences.value]
  ;[items[index],items[next]]=[items[next],items[index]]
  preferences.value=items
  persist()
}
function toggle(p,event) {
  if (!event.target.checked && visible.value.length===1) { event.target.checked=true;return }
  p.visible=event.target.checked
  if (!p.visible && sort.value===p.key) sort.value=''
  persist()
}
function updateEdges() {
  const el=viewport.value
  if (!el) return
  canLeft.value=el.scrollLeft>1
  canRight.value=el.scrollLeft+el.clientWidth<el.scrollWidth-1
}
function measure() {
  if (viewport.value) width.value=viewport.value.clientWidth
  updateEdges()
}
function slide(direction) {
  const locked=visible.value.filter(col=>col.fixed).length*pinnedWidth
  viewport.value.scrollBy({left:direction*Math.max(100,(width.value-locked)*.8)})
}
let observer
onMounted(()=>{
  measure()
  if (typeof ResizeObserver==='function') {
    observer=new ResizeObserver(measure)
    observer.observe(viewport.value)
    observer.observe(table.value)
  } else window.addEventListener('resize',measure)
})
onBeforeUnmount(()=>{
  observer?.disconnect()
  window.removeEventListener('resize',measure)
})
watch([()=>props.rows,sort,descending],()=>{
  if (viewport.value) viewport.value.scrollTop=0
  updateEdges()
},{flush:'post'})
</script>

<template>
  <div class="report-grid">
    <div class="report-tools">
      <span>排序仅作用于当前页<span v-if="fewerPins"> · 屏宽有限，已临时减少固定列</span></span>
      <div class="report-controls">
        <template v-if="canLeft || canRight">
          <button type="button" :disabled="!canLeft" aria-label="向左查看报表" @click="slide(-1)"><ChevronLeft :size="16" /></button>
          <button type="button" :disabled="!canRight" aria-label="向右查看报表" @click="slide(1)"><ChevronRight :size="16" /></button>
        </template>
        <button type="button" aria-haspopup="dialog" :aria-expanded="settings" :aria-controls="settingsId" @click="settings=!settings">
          <Columns3 :size="15" /> 列设置 · {{ visible.length }}/{{ columns.length }}
        </button>
      </div>
    </div>
    <StudioDialog v-if="settings" :id="settingsId" title="列设置" subtitle="选择显示列、固定位置或调整顺序。更改会自动保存。" @close="settings=false">
    <div class="report-column-settings">
      <div v-for="(p,i) in preferences" :key="p.key">
        <label><input type="checkbox" :checked="p.visible" :disabled="p.visible && visible.length===1" @change="toggle(p,$event)" />{{ labels.get(p.key) }}</label>
        <label><input v-model="p.pinned" type="checkbox" :aria-label="'固定'+labels.get(p.key)" @change="persist" />固定</label>
        <button type="button" :disabled="!i" :aria-label="'上移'+labels.get(p.key)" @click="move(i,-1)"><ArrowUp :size="14" /></button>
        <button type="button" :disabled="i===preferences.length-1" :aria-label="'下移'+labels.get(p.key)" @click="move(i,1)"><ArrowDown :size="14" /></button>
      </div>
    </div>
    <template #footer>
      <button type="button" @click="restore">恢复默认列</button>
      <button type="button" class="admin-primary" @click="settings=false">完成</button>
    </template>
    </StudioDialog>
    <div ref="viewport" class="report-scroll" tabindex="0" role="region" aria-label="数据报表，可横向滚动" :aria-busy="busy" @scroll.passive="updateEdges">
      <table ref="table">
        <thead>
          <tr class="report-groups">
            <th v-for="(g,i) in grouped" :key="i" :colspan="g.span" scope="colgroup">{{ g.label }}</th>
          </tr>
          <tr>
            <th v-for="col in visible" :key="col.key" scope="col" :class="col.cellClass" :data-metric="col.metric"
              :style="col.style" :aria-sort="sort===col.key?(descending?'descending':'ascending'):'none'">
              <button v-if="col.sortable!==false" type="button" @click="sortBy(col)">{{ col.label }}{{ sort===col.key?(descending?' ↓':' ↑'):'' }}</button>
              <span v-else>{{ col.label }}</span>
            </th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="(row,i) in ordered" :key="rowKey?rowKey(row):i">
            <td v-for="col in visible" :key="col.key" :class="col.cellClass" :style="col.style"
                :data-category="col.metric" :data-metric="reportTone(col, row)">
              <slot :name="'cell-'+col.key" :row="row" :column="col">{{ col.format ? col.format(row[col.key],row) : row[col.key] ?? '—' }}</slot>
            </td>
          </tr>
          <tr v-if="!ordered.length"><td :colspan="visible.length" class="report-empty">{{ busy?'正在加载…':empty }}</td></tr>
        </tbody>
      </table>
    </div>
  </div>
</template>
<style scoped>
.report-grid { min-width:0 }
.report-tools,.report-controls { display:flex;align-items:center;gap:8px;flex-wrap:wrap }
.report-tools { justify-content:space-between;margin:12px 0;color:var(--slate-11);font-size:13px }
.report-controls { gap:6px }
.report-grid button {
  display:inline-flex;align-items:center;justify-content:center;gap:6px;min-height:34px;min-width:34px;
  color:var(--slate-12);border:1px solid var(--slate-6);background:var(--night-surface,white);
  padding:5px 8px;border-radius:8px;cursor:pointer;font:inherit
}
.report-grid button:disabled {cursor:default;opacity:.45}
.report-grid button:not(:disabled):hover,.report-grid button[aria-expanded=true] {background:var(--indigo-3);color:var(--indigo-11)}
.report-column-settings {
  background:var(--slate-2);border:1px solid var(--slate-6);border-radius:10px;
  padding:12px;display:grid;grid-template-columns:repeat(auto-fill,minmax(min(100%,265px),1fr));gap:8px 18px;
  margin-bottom:0;font-size:13px;overflow:auto
}
.report-column-settings>div {display:flex;align-items:center;gap:6px;border-bottom:1px solid var(--slate-6);padding-bottom:6px}
.report-column-settings label:first-child {flex:1;overflow-wrap:anywhere}
.report-column-settings label {display:inline-flex;align-items:center;gap:5px;font-size:13px}
.report-column-settings input {width:16px!important;height:16px;min-height:0!important;margin:0;flex-shrink:0;accent-color:var(--indigo-9)}
.report-scroll {max-height:min(680px,67dvh);overflow:auto;border:1px solid var(--slate-6);border-radius:10px;position:relative;isolation:isolate;scroll-padding-top:96px}
.report-grid table {width:100%;border-collapse:separate;border-spacing:0;white-space:nowrap;font-variant-numeric:tabular-nums}
.report-grid th,.report-grid td {
  box-sizing:border-box;overflow-wrap:anywhere;padding:12px 10px;border-bottom:1px solid var(--slate-5);
  text-align:left;font-size:15px;background:var(--night-surface,white);color:var(--slate-12)
}
.report-grid thead {position:sticky;top:0;z-index:3}
.report-grid th {padding-block:5px;font-size:14px}
.report-grid th button {border:0;background:transparent;padding:0;color:inherit;font-weight:600;width:100%;justify-content:flex-start}
.report-grid th.numeric button {justify-content:flex-end}
.report-grid th[aria-sort=ascending],.report-grid th[aria-sort=descending] {color:var(--indigo-11)}
.report-grid .report-groups th {font-size:13px;padding:9px 13px;background:var(--slate-3);border-right:1px solid var(--slate-6)}
.report-grid .numeric {text-align:right}
.report-grid td[data-metric] {color:var(--metric-ink,var(--slate-12))}
.report-grid td.fixed,.report-grid th.fixed {position:sticky;z-index:1;white-space:normal;box-shadow:1px 0 var(--slate-6)}
.report-grid .report-empty {text-align:center;padding:40px;color:var(--slate-11)}
@media(max-width:720px) {
  .report-grid th,.report-grid td {font-size:14px;padding-inline:10px}
  .report-grid button {min-width:38px;min-height:38px}
  .report-controls {margin-left:auto}
}
</style>
