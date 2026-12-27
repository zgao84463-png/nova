<script setup>
import { metricTone } from './admin-metrics.js'
import StudioTableFocus from './StudioTableFocus.vue'
import StudioDialog from './StudioDialog.vue'
import { Users, CirclePlay, Clock3, Timer, CircleCheck, LogOut, ChartLine, ChartBar, MonitorPlay, Info } from '@lucide/vue'
import AdminDateRange from './AdminDateRange.vue'
import { adminDay, adminRange } from './admin-time.js'
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import AdminPagination from './AdminPagination.vue'
import SearchableSelect from './SearchableSelect.vue'
import { watchStates, watchTime, watchDate, watchPercent } from './watch-format.js'

import { useDramaTitle } from './catalog-titles.js'
const displayDramaTitle = useDramaTitle()
const watchDramaTitle = row => displayDramaTitle({ id: row.dramaId, title: row.dramaTitle })
import { useOperatorPermission } from './operator-permissions.js'
const can=useOperatorPermission()
const props = defineProps({ api: Function, drillScope: Object, dramas: { type: Array, default: () => [] } })
const defaults = () => ({ from: adminDay(Date.now() - 29 * 86400000), to: adminDay(), dramaId: '', episode: '', accountKind: '', state: '', q: '' })
const drilldown=ref(null)
const innerTab=ref(props.drillScope?.episode ? (can('watch.details')?'sessions':'trend') : 'episodes')
const filters = reactive({...defaults(), ...props.drillScope}), applied = ref(defaults()), report = ref(null)
const empty = () => ({ items: [], total: 0, page: 1, size: 20 })
const groups = ref(empty()), sessions = ref(empty()), dimension = ref(props.drillScope ? 'episode' : 'drama'), groupSort = ref('sessions'), sessionSort = ref('started')
const busy = ref(false), groupBusy = ref(false), sessionBusy = ref(false), error = ref(''), metric = ref('sessions')
const summary = computed(() => report.value?.summary || {})
const number = value => Number(value || 0).toLocaleString('zh-CN')
const dramas = computed(() => [{ value: '', label: '全部短剧' }, ...props.dramas.map(d => ({ value: String(d.id), label: d.title, keywords: `${d.id} ${d.en || ''}` }))])
const watchPeriods = [['今天',1,0],['昨天',1,1],['近 7 天',7,0],['近 30 天',30,0]]
function isApplied(days, ago) {
  const range = adminRange(days,ago)
  return applied.value.from === range.from && applied.value.to === range.to
}
const kpis = computed(() => {
  const s = summary.value
  return [
    {name:'观看人数', icon:Users, value:number(s.viewers), hint:'按账户去重，含游客', tone:metricTone('volume',s.viewers)},
    {name:'播放会话', icon:CirclePlay, value:number(s.sessions), hint:'实际开始播放后计入', tone:metricTone('volume',s.sessions)},
    {name:'总观看时长', icon:Clock3, value:watchTime(s.watchedSeconds), hint:'前台实际播放时间', tone:metricTone('rate',s.watchedSeconds)},
    {name:'平均观看时长', icon:Timer, value:watchTime(s.averageSeconds), hint:'每个播放会话平均', tone:metricTone('rate',s.averageSeconds)},
    {name:'播放结束率', icon:CircleCheck, value:watchPercent(s.completed,s.sessions), hint:number(s.completed)+' 次播到结尾', tone:metricTone('income',s.sessions ? s.completed : null)},
    {name:'离开 / 切后台', icon:LogOut, value:number(s.exits), hint:'不含正常结束及切集', tone:'muted'},
  ]
})
const trend = computed(() => {
  const data = new Map((report.value?.trend || []).map(row => [String(row.day).slice(0, 10), row])), rows = []
  for (let time = Date.parse(applied.value.from + 'T00:00:00Z'), end = Date.parse(applied.value.to + 'T00:00:00Z'); time <= end && rows.length < 366; time += 86400000) {
    const day = new Date(time).toISOString().slice(0, 10); rows.push({ day, value: Number(data.get(day)?.[metric.value] || 0) })
  }
  const max = Math.max(1, ...rows.map(row => row.value))
  return { rows, max, points: rows.map((row, i) => `${30 + i * 900 / Math.max(1, rows.length - 1)},${180 - row.value / max * 145}`).join(' ') }
})
const positions = computed(() => {
  const values = new Map((report.value?.exitPositions || []).map(row => [row.bucket, Number(row.total)])), total = [...values.values()].reduce((a, b) => a + b, 0)
  return ['0-25', '25-50', '50-75', '75-95', '95-100', 'UNKNOWN'].map(key => ({ key, label: key === 'UNKNOWN' ? '时长未知' : key + '%', count: values.get(key) || 0, percent: total ? (values.get(key) || 0) / total * 100 : 0 }))
})
let generation = 0, groupVersion = 0, sessionVersion = 0
const params = extra => new URLSearchParams({ ...applied.value, ...extra })
async function loadGroups(page = 1, size = groups.value.size) {
  const version = ++groupVersion, g = generation; groupBusy.value = true
  try { const value = await props.api('/api/admin/watch/groups?' + params({ dimension: dimension.value, sort: groupSort.value, page, size })); if (g === generation && version === groupVersion) groups.value = value }
  catch (e) { if (g === generation && version === groupVersion) error.value = e.message }
  finally { if (version === groupVersion) groupBusy.value = false }
}
async function loadSessions(page = 1, size = sessions.value.size) {
  if(!can('watch.details'))return
  const version = ++sessionVersion, g = generation; sessionBusy.value = true
  try { const value = await props.api('/api/admin/watch/sessions?' + params({ sort: sessionSort.value, page, size })); if (g === generation && version === sessionVersion) sessions.value = value }
  catch (e) { if (g === generation && version === sessionVersion) error.value = e.message }
  finally { if (version === sessionVersion) sessionBusy.value = false }
}
async function query() {
  if (!filters.from || !filters.to || filters.to < filters.from || Date.parse(filters.to) - Date.parse(filters.from) > 365 * 86400000) { error.value = '请选择一年内的有效日期范围'; return }
  const version = ++generation; busy.value = true; error.value = ''; applied.value = { ...filters, q: filters.q.trim() }; report.value = null; groups.value = { ...groups.value, items: [], total: 0 }; sessions.value = { ...sessions.value, items: [], total: 0 }
  try { await Promise.all([props.api('/api/admin/watch/report?' + params({})).then(value => { if (version === generation) report.value = value }), loadGroups(), loadSessions()]) }
  catch (e) { if (version === generation) error.value = e.message }
  finally { if (version === generation) busy.value = false }
}
function reset() { Object.assign(filters, defaults()); dimension.value = 'drama'; void query() }
function quick(days, ago = 0) { Object.assign(filters, adminRange(days, ago)); void query() }
function drill(row) {
  const scope={...applied.value, dramaId:String(row.dramaId),episode:row.episode || ''}
  drilldown.value={title:watchDramaTitle(row)+(row.episode?' · 第 '+row.episode+' 集':''),scope}
}
function exportPage() {
  if (!sessions.value.items.length) return
  const columns = ['用户','邮箱','账户类型','短剧','集数','开始时间UTC−7','退出时间UTC−7','最后上报UTC−7','退出位置秒','视频时长秒','观看时长秒','离开方式']
  const escape = v => '"' + String(v ?? '').replace(/^[=+@\-\t\r]/, "'$&").replaceAll('"', '""') + '"'
  const rows = sessions.value.items.map(row => [row.name,row.email,row.accountKind,watchDramaTitle(row),row.episode,watchDate(row.startedAt),watchDate(row.exitedAt),watchDate(row.lastSeenAt),row.position,row.duration,row.watchedSeconds,watchStates[row.state] || row.state])
  const url = URL.createObjectURL(new Blob(['\uFEFF' + [columns,...rows].map(row => row.map(escape).join(',')).join('\r\n')], { type: 'text/csv;charset=utf-8' }))
  const link = document.createElement('a'); link.href = url; link.download = '观看明细-' + applied.value.from + '.csv'; link.click(); setTimeout(() => URL.revokeObjectURL(url), 1000)
}
onMounted(query)
onBeforeUnmount(() => { generation++; groupVersion++; sessionVersion++ })
</script>

<template>
  <div class="watch-analytics">
    <form v-if="!drillScope" class="admin-card" @submit.prevent="query">
      <div class="watch-toolbar">
        <AdminDateRange v-model:from="filters.from" v-model:to="filters.to" label="日期范围" :disabled="busy" :max-days="366" @change="query" />
        <div class="watch-periods" role="group" aria-label="快捷日期">
          <button v-for="[label,days,ago] in watchPeriods" :key="label" type="button"
            :aria-pressed="isApplied(days,ago)" :disabled="busy" @click="quick(days,ago)">{{ label }}</button>
        </div>
        <span>按播放开始日统计 · UTC−7</span>
      </div>
      <div class="watch-filters"><label>短剧<SearchableSelect drama v-model="filters.dramaId" :options="dramas" placeholder="全部短剧" @update:model-value="filters.episode = ''" /></label><label>分集编号<input v-model="filters.episode" type="number" min="1" step="1" placeholder="全部分集" /></label><label>账户类型<select v-model="filters.accountKind"><option value="">全部账户</option><option value="GUEST">游客</option><option value="EMAIL">邮箱</option><option value="GOOGLE">Google</option></select></label><label>离开方式 / 状态<select v-model="filters.state"><option value="">全部状态</option><option v-for="(name, key) in watchStates" :key="key" :value="key">{{ name }}</option></select></label><label>用户 / 邮箱 / 剧名<input v-model="filters.q" maxlength="255" placeholder="输入关键词" /></label><div class="watch-actions"><button class="admin-primary" :disabled="busy">查询</button><button type="button" class="admin-secondary" :disabled="busy" @click="reset">重置</button></div></div>
      <p v-if="error" class="admin-error" role="alert">{{ error }}</p>
      <details class="watch-definition"><summary><Info :size="15" />观看统计口径</summary><p class="admin-hint">新功能上线后开始采集，历史播放进度不计入本报表。退出信号可能因断网或浏览器被强制关闭而丢失。超过 2 分钟未上报的会话标记为“未收到退出信号”，最后上报时间不等于退出时间。切到后台单独标记。<span v-if="report?.collectedSince">首次采集：{{ watchDate(report.collectedSince) }} UTC−7。</span></p></details>
    </form>
    <p v-if="drillScope && error" class="admin-error" role="alert">{{ error }}</p>
    <section class="watch-kpis metric-tiles" aria-label="剧集用户观看分析" :aria-busy="busy">
      <article v-for="{name,value,hint,tone,icon} in kpis" :key="name" :data-metric="busy ? 'muted' : tone">
        <span><component :is="icon" :size="16" aria-hidden="true" />{{ name }}</span>
        <strong>{{ busy ? '…' : value }}</strong><small>{{ hint }}</small>
      </article>
    </section>
    <div v-if="drillScope" class="watch-actions">
      <button v-if="!drillScope.episode" type="button" :class="innerTab==='episodes'?'admin-primary':'admin-secondary'" @click="innerTab='episodes'">分集表现</button>
      <button v-if="can('watch.details')" type="button" :class="innerTab==='sessions'?'admin-primary':'admin-secondary'" @click="innerTab='sessions'">观看明细</button>
      <button type="button" :class="innerTab==='trend'?'admin-primary':'admin-secondary'" @click="innerTab='trend'">趋势与离开位置</button>
    </div>
    <div v-if="!drillScope || innerTab==='trend'" class="watch-charts">
      <section class="admin-card"><div class="section-head"><h2><ChartLine :size="18" />观看趋势</h2><select v-model="metric" aria-label="趋势指标"><option value="sessions">播放会话</option><option value="viewers">观看人数</option><option value="watchedSeconds">观看时长（秒）</option><option value="completed">播放结束次数</option><option value="exits">离开次数</option></select></div>
        <div v-if="trend.rows.length===1" class="watch-single">
          <span>{{ applied.from }}</span><strong>{{ number(trend.rows[0].value) }}</strong>
          <span>选择多天可查看变化趋势</span>
        </div>
        <div v-else class="watch-trend">
          <span>最高 {{ number(Math.max(0,...trend.rows.map(r=>r.value))) }}</span>
          <svg viewBox="30 30 900 150" preserveAspectRatio="none" role="img" aria-label="观看趋势图">
            <polygon :points="'30,180 ' + trend.points + ' 930,180'" fill="var(--ui-accent)" fill-opacity=".08"/>
            <polyline :points="trend.points" fill="none" stroke="var(--ui-accent)" stroke-width="2.5" stroke-linejoin="round" vector-effect="non-scaling-stroke"/>
            <rect v-for="(row, i) in trend.rows" :key="row.day" :x="30+(i-.5)*900/(trend.rows.length-1)" y="30"
              :width="900/(trend.rows.length-1)" height="150" fill="transparent">
              <title>{{ row.day }} · {{ number(row.value) }}</title>
            </rect>
          </svg>
          <div><span>{{ applied.from }}</span><span>{{ applied.to }}</span></div>
        </div>
      </section>
      <section class="admin-card"><h2><ChartBar :size="18" />离开时的播放位置</h2><p class="admin-hint">相对于当前分集总时长；不含正常结束和切集。</p><div v-for="item in positions" :key="item.key" class="watch-position"><span>{{ item.label }}</span><div><i :style="{ width: item.percent + '%' }"></i></div><b>{{ number(item.count) }}</b></div><div class="watch-state-tags"><span v-for="row in report?.states || []" :key="row.state">{{ watchStates[row.state] || row.state }} <b>{{ number(row.total) }}</b></span></div></section>
    </div>
    <section v-if="!drillScope || innerTab==='episodes'" class="admin-card"><div class="section-head"><div><h2><MonitorPlay :size="18" />剧集 / 分集表现</h2><p class="admin-hint">“查看”可深入该短剧或分集。观看人数按账户去重；同一人重复播放会产生多个会话。</p></div><div class="watch-actions"><select v-if="!drillScope" v-model="dimension" aria-label="观看分组" @change="loadGroups()"><option value="drama">按短剧</option><option value="episode">按分集</option></select><select v-model="groupSort" aria-label="分组排序" @change="loadGroups()"><option value="sessions">播放会话从高到低</option><option value="viewers">观看人数从高到低</option><option value="watched">观看时长从高到低</option><option value="exits">离开次数从高到低</option><option value="completion">播放结束率从高到低</option></select></div></div>
      <StudioTableFocus adaptive title="观看分组" :page="groups.page" :total="groups.total" :error="error">
      <div class="table-wrap" :aria-busy="groupBusy"><table><thead><tr><th>短剧 / 分集</th><th>观看人数</th><th>播放会话</th><th>观看时长</th><th>平均时长</th><th>播放结束率</th><th>到达 95% 位置</th><th>离开次数</th><th>平均离开位置</th><th>操作</th></tr></thead><tbody><tr v-for="row in groups.items" :key="row.dramaId + ':' + (row.episode || '')"><td class="watch-title">{{ watchDramaTitle(row) }}<small v-if="row.episode">EP.{{ row.episode }}</small></td><td :data-metric="metricTone('volume',row.viewers)">{{ number(row.viewers) }}</td><td>{{ number(row.sessions) }}</td><td>{{ watchTime(row.watchedSeconds) }}</td><td>{{ watchTime(row.averageSeconds) }}</td><td :data-metric="metricTone('income',row.sessions ? row.completed : null)">{{ watchPercent(row.completed, row.sessions) }}</td><td>{{ watchPercent(row.reached95, row.sessions) }}</td><td>{{ number(row.exits) }}</td><td>{{ row.averageExitPercent == null ? '—' : Number(row.averageExitPercent).toFixed(1) + '%' }}</td><td><button class="admin-secondary" aria-haspopup="dialog" @click="drill(row)">查看</button></td></tr><tr v-if="!groups.items.length"><td colspan="10" class="admin-hint">{{ groupBusy ? '正在查询…' : '此范围暂无观看数据' }}</td></tr></tbody></table></div><AdminPagination :page="groups.page" :size="groups.size" :total="groups.total" :busy="groupBusy || busy" @update:page="loadGroups($event)" @update:size="loadGroups(1, $event)" />
      </StudioTableFocus>
    </section>
    <section v-if="can('watch.details') && (!drillScope || innerTab==='sessions')" class="admin-card"><div class="section-head"><div><h2><Users :size="18" />用户观看明细</h2><p class="admin-hint">位置是视频内时间点，观看时长是该会话实际播放时间，两者可因拖动进度而不同。所有时间均为 UTC−7。</p></div><div class="watch-actions"><select v-model="sessionSort" aria-label="观看明细排序" @change="loadSessions()"><option value="started">最近开始</option><option value="exit">最近退出 / 上报</option><option value="watched">观看时长从高到低</option></select><button v-if="can('watch.export')" class="admin-secondary" :disabled="sessionBusy || !sessions.items.length" @click="exportPage">导出当前页</button></div></div>
      <StudioTableFocus adaptive title="观看会话" :page="sessions.page" :total="sessions.total" :error="error">
      <div class="table-wrap" :aria-busy="sessionBusy"><table><thead><tr><th>用户 / 账户类型</th><th>短剧 / 分集</th><th>开始时间</th><th>退出时间</th><th>最后上报</th><th>最后位置 / 视频时长</th><th>观看时长</th><th>离开方式 / 状态</th></tr></thead><tbody><tr v-for="row in sessions.items" :key="row.id"><td class="watch-title">{{ row.name }}<small>{{ row.email || row.subject }}</small><small>{{ ({ GUEST: '游客', EMAIL: '邮箱', GOOGLE: 'Google' })[row.accountKind] || row.accountKind }}</small></td><td class="watch-title">{{ watchDramaTitle(row) }}<small>EP.{{ row.episode }}</small></td><td>{{ watchDate(row.startedAt) }}</td><td>{{ watchDate(row.exitedAt) }}</td><td>{{ watchDate(row.lastSeenAt) }}</td><td>{{ watchTime(row.position) }} / {{ row.duration > 0 ? watchTime(row.duration) : '未知' }}</td><td>{{ watchTime(row.watchedSeconds) }}</td><td><span class="watch-state" :class="{ interrupted: row.state === 'INTERRUPTED', failed: row.state === 'ERROR' }" >{{ watchStates[row.state] || row.state }}</span></td></tr><tr v-if="!sessions.items.length"><td colspan="8" class="admin-hint">{{ sessionBusy ? '正在查询…' : '没有匹配的观看记录' }}</td></tr></tbody></table></div><AdminPagination :page="sessions.page" :size="sessions.size" :total="sessions.total" :busy="sessionBusy || busy" @update:page="loadSessions($event)" @update:size="loadSessions(1, $event)" />
      </StudioTableFocus>
    </section>
    <StudioDialog v-if="drilldown" :title="drilldown.title+' · 观看分析'" size="full" stable
      :subtitle="applied.from+' 至 '+applied.to+' · UTC−7'" @close="drilldown=null">
      <AdminWatchAnalytics :api="api" :dramas="props.dramas" :drill-scope="drilldown.scope"/>
    </StudioDialog>
  </div>
</template>

<style scoped>
.watch-analytics{display:grid;grid-template-columns:minmax(0,1fr);gap:16px;container:watch / inline-size;min-width:0;color:var(--ui-ink)}
.watch-analytics h2,.watch-actions,.watch-toolbar,.watch-periods,.watch-kpis span,.watch-state-tags,.watch-definition summary{display:flex;align-items:center;gap:8px;flex-wrap:wrap}
.watch-analytics h2{font-size:17px}
.watch-analytics h2 svg,.watch-definition summary{color:var(--ui-accent)}
.watch-toolbar{gap:12px;margin-bottom:16px;font-size:13px;color:var(--ui-muted)}
.watch-toolbar :deep(.admin-date-label){display:none}
.watch-periods{padding:3px;gap:2px;background:var(--ui-wash);border-radius:10px}
.watch-periods button{flex:1;padding:0 12px;height:32px;background:none;color:var(--ui-muted);border:0;border-radius:8px;font-size:14px;white-space:nowrap}
.watch-periods button:hover,.watch-periods button[aria-pressed=true]{color:var(--ui-accent)}
.watch-periods button[aria-pressed=true]{background:var(--ui-paper);box-shadow:0 1px 4px #1b31521a;font-weight:600}
.watch-filters{display:grid;grid-template-columns:minmax(0,1.5fr) minmax(0,.8fr) 1fr 1fr minmax(0,1.25fr) auto;align-items:end;gap:12px}
.watch-filters label{min-width:0;display:grid;gap:6px;font-size:13px;color:var(--ui-muted)}
.watch-analytics select,.watch-filters input{font:inherit;min-width:0;max-width:100%;height:38px;border-radius:9px;color:var(--ui-ink);border:1px solid var(--ui-line);background:var(--ui-paper);padding:7px 10px;margin:0}
.watch-analytics .section-head{flex-wrap:wrap}
.watch-actions select,.watch-analytics .section-head>select{width:auto;max-width:100%;font-size:14px}
.watch-definition{margin-top:13px;font-size:13px}
.watch-definition summary{cursor:pointer;width:fit-content}
.watch-definition p{margin:8px 0 0}
.watch-kpis{display:grid;grid-template-columns:repeat(6,minmax(0,1fr))}
.watch-kpis article{display:grid;align-content:start;gap:7px;overflow-wrap:anywhere}
.watch-kpis span,.watch-kpis small,.watch-trend,.watch-single,.watch-title small{color:var(--ui-muted);font-size:13px;line-height:1.5}
.watch-kpis span{gap:5px;font-size:14px}
.watch-kpis strong,.watch-single strong{font-size:clamp(21px,1.85cqi,29px);letter-spacing:-.025em;line-height:1.2;color:var(--ui-ink)}
.watch-charts{display:grid;grid-template-columns:minmax(0,1.45fr) minmax(0,1fr);gap:16px}
.watch-trend div,.watch-single{display:flex;align-items:center;justify-content:space-between;gap:8px;flex-wrap:wrap}
.watch-trend svg{display:block;width:100%;height:clamp(140px,17cqi,240px);margin:8px 0;background:repeating-linear-gradient(to top,var(--ui-line) 0 1px,transparent 1px 25%)}
.watch-trend svg rect:hover{fill:var(--ui-accent);fill-opacity:.06}
.watch-single{background:var(--ui-wash);padding:15px;border-radius:10px}
.watch-position{display:flex;align-items:center;gap:12px;margin:12px 0;color:var(--ui-muted);font-size:14px}
.watch-position>span{width:72px;flex:none}
.watch-position>div{flex:1;height:7px;background:var(--ui-wash);border-radius:5px;overflow:hidden}
.watch-position i{display:block;height:100%;background:var(--ui-teal);border-radius:inherit}
.watch-position b{min-width:28px;text-align:right;color:var(--ui-ink)}
.watch-state-tags{margin-top:16px}
.watch-state-tags span,.watch-state{background:var(--ui-wash);border-radius:7px;padding:5px 8px;font-size:13px;color:var(--ui-muted);white-space:nowrap}
.watch-state-tags b{margin-left:4px;color:var(--ui-ink)}
.watch-state.interrupted{background:var(--night-warning-soft,#fff4de);color:var(--night-warning,#8f5512)}
.watch-state.failed{background:var(--night-danger-soft,#ffedf1);color:var(--night-danger,#b92745)}
.watch-title{max-width:245px;white-space:normal;overflow-wrap:anywhere}
.watch-title small{display:block;margin-top:4px}
@container watch (max-width:1040px){
 .watch-filters,.watch-analytics .watch-kpis{grid-template-columns:repeat(3,minmax(0,1fr))}
 .watch-filters .watch-actions{flex-wrap:nowrap}
}
@container watch (max-width:760px){
 .watch-charts{grid-template-columns:minmax(0,1fr)}
 .watch-filters{grid-template-columns:repeat(2,minmax(0,1fr))}
 .watch-kpis small{font-size:12px}
}
@container watch (max-width:555px){
 .watch-periods,.watch-toolbar :deep(.admin-date-range){width:100%}
 .watch-periods button{font-size:13px;padding-inline:6px}
 .watch-analytics .watch-kpis{grid-template-columns:repeat(2,minmax(0,1fr))}
 .watch-filters>label:first-child,.watch-filters label:nth-child(4),.watch-filters label:nth-child(5),.watch-filters .watch-actions{grid-column:1/-1}
 .watch-filters .watch-actions button{flex:1}
 .watch-kpis span{font-size:13px}
 .watch-kpis strong{font-size:19px}
 .watch-actions{width:100%}
 .watch-actions select{flex:1 1 120px}
}
</style>
