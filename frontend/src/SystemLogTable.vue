<script setup>
import { computed } from 'vue'
import AdminCopy from './AdminCopy.vue'
import { adminDate } from './admin-time.js'
import { categoryNames } from './system-query.js'

const props = defineProps({ rows: Array, busy: Boolean, traceable: Boolean, label: String, empty: String })
const emit = defineEmits(['detail', 'trace'])
const levels = { ERROR: '错误', WARN: '警告', INFO: '信息' }
const entries = computed(() => props.rows.map(row => {
  const [day, time] = adminDate(row.created_at).split(' ')
  const request = [row.method, row.path].filter(Boolean).join(' ')
  // Access logs already include the method and path in the message.
  const message = [request, row.path].includes(row.message) ? '' : row.message
  const headline = row.category === 'ACCESS' ? row.path || message : message || row.path
  const reason = row.reason || row.exception_class
  const actor = { VISITOR: '访客', ADMIN: '管理员', SYSTEM: '系统任务' }[row.actor] || row.actor
  const sub = [reason, row.category === 'ACCESS' ? message : request, actor].find(
    value => value && value !== headline && !(value === request && headline === row.path)
  )
  const id = String(row.trace_id || '')
  return { row, day, time, headline, sub, id, shortId: id.length > 14 ? id.slice(0, 7) + '…' + id.slice(-4) : id }
}))
</script>

<template>
  <div class="table-wrap sys-table log-events" tabindex="0" role="region" :aria-label="label" :aria-busy="busy">
    <table>
      <thead><tr>
        <th class="log-when">时间 · UTC−7</th><th class="log-level">级别</th>
        <th class="log-origin">来源 / 模块</th><th class="log-summary">事件与请求</th>
        <th class="log-status">状态 / 耗时</th><th v-if="traceable" class="log-id">追踪编号</th>
        <th class="log-view">操作</th>
      </tr></thead>
      <tbody>
        <tr v-for="{ row, day, time, headline, sub, id, shortId } in entries" :key="row.id" :data-level="row.level">
          <td class="log-when"><time :title="day + ' ' + (time || '')">{{ time || '—' }}</time><small>{{ day }}</small></td>
          <td class="log-level"><span :class="['sys-badge', 'level-' + row.level]" :title="levels[row.level]">{{ row.level || '—' }}</span></td>
          <td class="log-origin"><span>{{ categoryNames[row.category] || row.category || '—' }}</span><small class="sys-cut" :title="row.module">{{ row.module }}</small></td>
          <td class="log-summary">
            <div class="sys-line">
              <span v-if="row.method && headline === row.path" class="sys-verb">{{ row.method }}</span>
              <strong class="sys-cut" :title="headline">{{ headline || '后台任务' }}</strong>
            </div>
            <small v-if="sub" class="sys-cut" :title="sub">{{ sub }}</small>
          </td>
          <td class="log-status">
            <span v-if="row.status" class="sys-http" :class="{ rejected: row.status >= 400, broken: row.status >= 500 }">HTTP {{ row.status }}</span>
            <span v-else class="sys-muted">—</span>
            <small :class="{ 'log-slow': row.duration_ms >= 1000 }">{{ row.duration_ms == null ? '—' : row.duration_ms + ' ms' }}</small>
          </td>
          <td v-if="traceable" class="log-id">
            <div v-if="id" class="sys-line">
              <button type="button" class="logs-trace sys-link sys-cut" aria-haspopup="dialog" :title="id" :aria-label="'查询追踪编号 ' + id" @click="emit('trace', id)">{{ shortId }}</button>
              <AdminCopy :value="id" label="追踪编号"/>
            </div>
            <span v-else class="sys-muted">—</span>
          </td>
          <td class="log-view"><button class="sys-link" type="button" aria-haspopup="dialog" @click="emit('detail', row)">详情</button></td>
        </tr>
        <tr v-if="!entries.length"><td :colspan="traceable ? 7 : 6" class="sys-empty">{{ busy ? '正在查询日志…' : empty || '没有符合条件的日志' }}</td></tr>
      </tbody>
    </table>
  </div>
</template>

<style scoped>
.log-events .log-when{width:110px}
.log-when time{font-variant-numeric:tabular-nums;font-weight:570}
.log-events .log-level{width:84px}
.log-events .log-origin{width:14%}
.log-events .log-status{width:113px}
.log-events .log-id{width:160px}
.log-events .log-view{width:66px;text-align:right}
.log-origin span,.log-status span,.log-when small{white-space:nowrap}
.log-summary strong{font-weight:550;line-height:1.5}
.log-events tr[data-level=ERROR] .log-when{box-shadow:inset 3px 0 var(--ui-danger)}
.log-events :is(.log-when,.log-status,.log-origin,.log-summary) small{display:block;margin-top:2px}
.log-events .log-status .log-slow{color:var(--ui-warning);font-weight:650}
.log-id .logs-trace{font:12px ui-monospace,Consolas,monospace;min-width:0}
.log-events .log-view button{font-size:13px;font-weight:550;min-height:32px}
@container sys-table (min-width:761px) and (max-width:920px){
  .log-events .log-origin{width:114px}
  .log-events .log-id{width:119px}
  .log-events .log-when{width:96px}
  .log-events .log-level{width:70px}
  .log-events .log-status{width:96px}
  .log-events .log-view{width:50px}
}
@container sys-table (max-width:760px){
  .log-events tbody tr[data-level]{display:grid;gap:7px 9px;align-items:center;grid-template-columns:auto minmax(0,1fr) auto;grid-template-areas:'level origin view' 'summary summary summary' 'status status status' 'stamp stamp trace'}
  .log-events .log-level{grid-area:level}
  .log-events .log-origin{grid-area:origin;display:flex;gap:6px;align-items:baseline}
  .log-events .log-summary{grid-area:summary}
  .log-events .log-status{grid-area:status;display:flex;gap:10px;align-items:center}
  .log-events .log-view{grid-area:view}
  .log-events .log-id{grid-area:trace}
  .log-events .log-when{grid-area:stamp;display:flex;gap:5px;align-items:center;color:var(--ui-muted);flex-wrap:wrap;font-size:12px!important}
  .log-events .log-when small{order:-1}
  .log-events .log-view button{min-height:30px}
  .log-events tr[data-level=ERROR] .log-when{box-shadow:none}
  .log-events .log-when small,.log-events .log-status small{margin-top:0}
  .log-events .log-summary .sys-cut{white-space:normal;display:-webkit-box;-webkit-line-clamp:2;-webkit-box-orient:vertical;overflow-wrap:anywhere}
}
@container sys-table (max-width:293px){
  .log-events tbody tr[data-level]{grid-template-areas:'level origin view' 'summary summary summary' 'status status status' 'stamp stamp stamp' 'trace trace trace'}
}
</style>
