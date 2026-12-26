<script setup>
import { computed, onMounted, onUnmounted, reactive, ref } from 'vue'
import { Filter, Search, X } from '@lucide/vue'
import AdminCopy from './AdminCopy.vue'
import AdminDateRange from './AdminDateRange.vue'
import AdminPagination from './AdminPagination.vue'
import StudioDialog from './StudioDialog.vue'
import StudioTableFocus from './StudioTableFocus.vue'
import SystemReadNotice from './SystemReadNotice.vue'
import { changedFilters, createSystemRead, emptyPage, pageSnapshot } from './system-query.js'
import { adminDate } from './admin-time.js'
import { BOT_ACTIONS, BOT_KINDS, botActionLabel, botKindLabel, botQuery, formatCount } from './bot-traffic.js'

const props = defineProps({ api: Function, initial: Object, embedded: Boolean })
const defaults = { kind: '', ip: '', path: '', q: '', exact: '', throughId: '' }
const filters = reactive({ ...defaults, ...props.initial })
const exactTitles = { ip: 'IP', path: '路径', q: 'User-Agent' }
const read = createSystemRead(props.api, args => '/api/admin/bot-traffic?' + botQuery(args, args.page, args.size, args.snapshot), emptyPage())
const changed = computed(() => changedFilters(filters, read.applied))
const selected = ref(null)
const more = ref(false)
const advanced = computed(() => [
  ['ip', 'IP 前缀'], ['q', 'UA 关键词'], ['path', '路径前缀']
].filter(([key]) => filters[key] && key !== filters.exact))
const rowData = computed(() => read.data.items.map(row => {
  const [date, time] = adminDate(row.created_at).split(' ')
  return { row, date, time }
}))
function load(page = 1, size = read.data.size, paginate = false) {
  selected.value = null
  return read.run({ ...filters, page, size, snapshot: paginate ? pageSnapshot(read, filters) : undefined })
}
function latest() {
  filters.throughId = ''
  return load()
}
function releaseExact() {
  filters[filters.exact] = ''
  filters.exact = ''
  return load()
}
function reset() {
  Object.assign(filters, defaults)
  more.value = false
  return load()
}
function onlyIp(ip) {
  Object.assign(filters, { ip, exact: 'ip', kind: '', q: '', path: '' })
  more.value = false
  return load()
}
onMounted(() => { void load() })
onUnmounted(() => read.clear())
defineExpose({ refresh: () => load(changed.value ? 1 : read.data.page), busy: computed(() => read.busy) })
</script>

<template>
  <section class="bot-records" :class="{ 'admin-card sys-panel': !embedded, embedded }">
    <form class="sys-controls bot-fields" @submit.prevent="load()">
      <AdminDateRange v-model:from="filters.from" v-model:to="filters.to" label="判定日期" :max-days="366" @change="latest()"/>
      <label class="bot-kind">判定结果或类型
        <select v-model="filters.kind" @change="load()">
          <option value="">全部判定</option>
          <optgroup label="判定结果"><option v-for="(name, key) in BOT_ACTIONS" :key="key" :value="key">{{ name }}</option></optgroup>
          <optgroup label="机器人类型"><option v-for="(item, key) in BOT_KINDS" :key="key" :value="key">{{ item.label }}</option></optgroup>
        </select>
      </label>
      <div class="sys-actions bot-field-actions">
        <button type="button" class="admin-secondary" :aria-expanded="more" @click="more = !more"><Filter :size="15"/>更多筛选{{ advanced.length ? ' · ' + advanced.length : '' }}</button>
        <button class="admin-primary" :disabled="read.busy"><Search :size="15"/>{{ read.busy ? '查询中…' : '查询' }}</button>
        <button type="button" class="sys-quiet" @click="reset">清空条件</button>
      </div>
      <div v-if="more" class="sys-controls bot-search">
        <label v-if="filters.exact !== 'ip'">IP 前缀<input v-model.trim="filters.ip" maxlength="64" placeholder="输入 IP 或前缀"/></label>
        <label v-if="filters.exact !== 'q'">UA 关键词<input v-model.trim="filters.q" maxlength="200" placeholder="搜索 User-Agent"/></label>
        <label v-if="filters.exact !== 'path'">路径前缀<input v-model.trim="filters.path" maxlength="200" placeholder="例如 /api/"/></label>
      </div>
      <div v-else-if="advanced.length" class="bot-query-tags sys-actions">
        <button v-for="[key, label] in advanced" :key="key" type="button" class="sys-quiet" @click="more=true"><span class="sys-cut">{{ label }} · {{ filters[key] }}</span></button>
      </div>
    </form>
    <div v-if="filters.exact || filters.throughId" class="sys-row bot-context">
      <div v-if="filters.exact" class="sys-line bot-match">
        <span>精确匹配 · {{ exactTitles[filters.exact] }}</span>
        <span class="sys-cut" :title="filters[filters.exact]">{{ filters[filters.exact] }}</span>
        <AdminCopy :value="filters[filters.exact]" :label="exactTitles[filters.exact]"/>
        <button type="button" class="sys-link" aria-label="移除精确筛选" @click="releaseExact"><X :size="16"/></button>
      </div>
      <div v-if="filters.throughId" class="sys-line">
        <span class="sys-caption">截至概览查询时</span>
        <button type="button" class="sys-link" @click="latest">读取最新</button>
      </div>
    </div>
    <p v-if="changed && !read.busy && !read.error" role="status" class="sys-dirty">筛选已修改，请查询后再翻页。</p>
    <SystemReadNotice :query="read"/>
    <StudioTableFocus :adaptive="embedded" title="判定明细" :page="read.data.page" :disabled="!read.data.items.length">
      <template #heading>
        <div class="sys-row"><h2 class="sys-title">判定明细 <span class="sys-muted">{{ formatCount(read.data.total) }} 条</span></h2>
          <span v-if="read.updated" class="sys-caption">{{ adminDate(read.updated).slice(-8) }} 更新</span>
        </div>
      </template>
      <template #status><SystemReadNotice :query="read"/></template>
      <div class="table-wrap sys-table bot-events" role="region" tabindex="0" :aria-busy="read.busy" aria-label="机器人判定记录">
        <table class="bot-table">
          <thead><tr>
            <th class="b-when">时间 · UTC−7</th>
            <th class="b-action">结果 / 类型</th>
            <th class="b-host">IP / 国家</th>
            <th class="b-path">请求 / 状态</th>
            <th class="b-agent">User-Agent</th>
            <th class="b-view">操作</th>
          </tr></thead>
          <tbody>
            <tr v-for="{ row, date, time } in rowData" :key="row.id" class="bot-record">
              <td class="b-when"><time>{{ time || '—' }}</time><small>{{ date }}</small></td>
              <td class="b-action">
                <span class="sys-badge" :class="{ 'is-blocked': row.action === 'BLOCKED', 'is-allowed': row.action === 'ALLOWED' }">{{ row.action === 'BLOCKED' ? '已拦截' : row.action === 'ALLOWED' ? '已放行' : botActionLabel(row.action) }}</span>
                <small class="sys-cut" :title="botKindLabel(row.kind)">{{ botKindLabel(row.kind) }}</small>
              </td>
              <td class="b-host"><div class="sys-line"><span class="sys-cut" :title="row.ip">{{ row.ip || '未知 IP' }}</span><AdminCopy :value="row.ip" label="IP"/></div><small>{{ row.country || '国家未知' }}</small></td>
              <td class="b-path"><div class="sys-line"><span class="sys-verb">{{ row.method || '—' }}</span><span class="sys-cut" :title="row.path">{{ row.path || '—' }}</span></div><small>{{ row.status ? 'HTTP ' + row.status : '—' }} <span v-if="row.host">· {{ row.host }}</span></small></td>
              <td class="b-agent"><span class="sys-cut" :title="row.ua">{{ row.ua || '未提供 UA' }}</span></td>
              <td class="b-view"><button type="button" class="sys-link" aria-haspopup="dialog" @click="selected = row">详情</button></td>
            </tr>
            <tr v-if="!rowData.length"><td colspan="6" class="sys-empty">{{ read.busy ? '正在查询判定记录…' : '没有符合条件的判定记录' }}</td></tr>
          </tbody>
        </table>
      </div>
      <AdminPagination :page="read.data.page" :size="read.data.size" :total="read.data.total" :busy="read.busy || changed" @update:page="load($event, read.data.size, true)" @update:size="load(1, $event, true)"/>
    </StudioTableFocus>
    <StudioDialog v-if="selected" title="判定记录详情" size="medium" :subtitle="adminDate(selected.created_at) + ' · UTC−7'" @close="selected = null">
      <dl class="sys-data bot-record-data">
        <dt>判定结果</dt><dd>{{ botActionLabel(selected.action) }}</dd>
        <dt>类型</dt><dd>{{ botKindLabel(selected.kind) }}</dd>
        <dt>IP</dt><dd>{{ selected.ip || '未知' }} <AdminCopy :value="selected.ip" label="IP"/></dd>
        <dt>国家</dt><dd>{{ selected.country || '未知' }}</dd>
        <dt>请求</dt><dd>{{ selected.method }} {{ selected.path || '—' }} <AdminCopy :value="selected.path" label="路径"/></dd>
        <dt>域名</dt><dd>{{ selected.host || '—' }}</dd>
        <dt>状态码</dt><dd>{{ selected.status || '—' }}</dd>
        <dt>User-Agent</dt><dd>{{ selected.ua || '未提供' }} <AdminCopy :value="selected.ua" label="User-Agent"/></dd>
      </dl>
      <template v-if="selected.ip" #footer>
        <button class="admin-secondary" :disabled="read.busy" @click="onlyIp(selected.ip)">仅看此 IP</button>
      </template>
    </StudioDialog>
  </section>
</template>

<style scoped>
.bot-records{min-width:0}
.bot-fields :deep(.admin-date-range){flex:1 0 245px}
.bot-kind{flex:1.6 1 190px}
.bot-kind select{text-overflow:ellipsis}
.bot-field-actions{gap:8px}
.bot-search,.bot-query-tags{flex-basis:100%;width:100%}
.bot-search label{flex:1 1 170px}
.bot-query-tags button{max-width:100%;background:var(--ui-tint);color:var(--ui-accent)}
.bot-records.embedded .bot-fields{margin-bottom:12px}
.bot-context{margin-bottom:12px;flex:none}
.bot-context .bot-match{flex:1 1 220px;background:var(--ui-tint);color:var(--ui-accent);border-radius:8px;padding:4px 8px;font-size:13px}
.bot-match>span:first-child,.bot-match button{flex:none}
.bot-match .sys-cut{flex:1}
.bot-context .sys-link{font-size:13px;min-height:26px}
.bot-events .b-when{width:111px}
.bot-events .b-when time{font-weight:560}
.bot-events .b-action{width:18%}
.bot-events .b-host{width:19%}
.bot-events .b-path{width:24%}
.bot-events .b-view{width:66px;text-align:right}
.bot-events td small{display:block;margin-top:2px}
.bot-events .b-path small{overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.bot-events .b-view button{font-size:13px;min-height:32px;font-weight:550}
.bot-events .b-agent span{color:var(--ui-muted);font-size:13px;white-space:normal;display:-webkit-box;-webkit-line-clamp:2;-webkit-box-orient:vertical;overflow-wrap:anywhere}
@container sys-table (max-width:760px){
  .bot-events tbody .bot-record{display:grid;align-items:center;gap:7px;grid-template-columns:minmax(0,1fr) auto;grid-template-areas:'action view' 'host host' 'path path' 'agent agent' 'when when'}
  .b-action{grid-area:action;display:flex;gap:8px;align-items:center}
  .b-when{grid-area:when;display:flex;gap:5px;color:var(--ui-muted)!important;align-items:center}
  .b-when small{order:-1}
  .b-host{grid-area:host;display:flex;gap:6px;align-items:center}
  .b-host small{flex:none}
  .b-path{grid-area:path}
  .b-agent{grid-area:agent}
  .b-view{grid-area:view}
  .bot-events .bot-record small{margin:0}
}
@container sys-page (max-width:700px){
  .bot-fields :deep(.admin-date-range),.bot-kind{flex-basis:100%}
  .bot-field-actions{gap:5px}
  .bot-fields .bot-field-actions button{padding:7px 8px;font-size:13px!important}
  .bot-search label{flex:1 1 126px}
  .bot-search label:last-child{flex-basis:100%}
}
.embedded :deep(.studio-table-place),.embedded :deep(.studio-table-content){display:contents}
.embedded .bot-events{max-height:none}
@media (min-width:900px) and (min-height:620px),(min-width:350px) and (min-height:800px){
  .bot-records.embedded{display:flex;height:100%;min-height:0;flex-direction:column}
  .embedded .bot-events{flex:1 1 auto;min-height:0}
  .bot-records.embedded:has(.sys-notice){height:auto;display:block}
  .embedded :deep(.admin-pagination),.embedded .bot-fields{flex:none}
}
@media(max-width:899px) and (max-height:910px){
  .bot-records.embedded:has(.bot-search){height:auto;display:block}
}
</style>
