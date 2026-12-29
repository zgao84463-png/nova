<script setup>
import StudioMetricLegend from './StudioMetricLegend.vue'
import { changedFilters } from './system-query.js'
import { downloadCsv } from './admin-csv.js'
import { useReportPage } from './report-page.js'
import { metricTone, fieldTone, metricCategory } from './admin-metrics.js'
import StudioTableFocus from './StudioTableFocus.vue'
import StudioDialog from './StudioDialog.vue'
import { Users, CirclePlay, Clock3, Timer, CircleCheck, LogOut, ChartLine, ChartBar, MonitorPlay, Info } from '@lucide/vue'
import AdminDateRange from './AdminDateRange.vue'
import { adminDay, adminRange } from './admin-time.js'
import { computed, inject, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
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
const review = inject('trafficReview', null)
const inherited = !props.drillScope && review?.watch
const collectedDay = computed(()=>adminDay(report.value?.collectedSince || null))
const filters = reactive({...defaults(), ...inherited, ...props.drillScope}), applied = ref(defaults()), report = ref(null)
const groupPage = useReportPage(props.api, '/api/admin/watch/groups')
const sessionPage = useReportPage(props.api, '/api/admin/watch/sessions')
const {result:groups, busy:groupBusy, error:groupError} = groupPage
const {result:sessions, busy:sessionBusy, error:sessionError} = sessionPage
const draft = computed(() => ({ ...filters, q: filters.q.trim() }))
const dirty = computed(() => changedFilters(draft.value, applied.value))
const groupBlocked = computed(() => dirty.value || groupPage.blocked.value)
const sessionBlocked = computed(() => dirty.value || sessionPage.blocked.value)
const dimension = ref(props.drillScope ? 'episode' : 'drama'), groupSort = ref('sessions'), sessionSort = ref('started')
const busy = ref(false), error = ref(''), metric = ref('sessions')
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
    {name:'观看人数', icon:Users, value:number(s.viewers), hint:'按账户去重，含游客', tone:fieldTone('viewers',s.viewers)},
    {name:'播放会话', icon:CirclePlay, value:number(s.sessions), hint:'实际开始播放后计入', tone:fieldTone('sessions',s.sessions)},
    {name:'总观看时长', icon:Clock3, value:watchTime(s.watchedSeconds), hint:'前台实际播放时间', tone:fieldTone('watchedSeconds',s.watchedSeconds)},
    {name:'平均观看时长', icon:Timer, value:watchTime(s.averageSeconds), hint:'每个播放会话平均', tone:fieldTone('averageSeconds',s.averageSeconds)},
    {name:'播放结束率', icon:CircleCheck, value:watchPercent(s.completed,s.sessions), hint:number(s.completed)+' 次播到结尾', tone:metricTone('rate',s.sessions ? s.completed : null)},
    {name:'离开 / 切后台', icon:LogOut, value:number(s.exits), hint:'不含正常结束及切集', tone:fieldTone('exits',s.exits)},
  ]
})
const trend = computed(() => {
  const data = new Map((report.value?.trend || []).map(row => [String(row.day).slice(0, 10), row])), rows = []
  for (let time = Date.parse(applied.value.from + 'T00:00:00Z'), end = Date.parse(applied.value.to + 'T00:00:00Z'); time <= end && rows.length < 366; time += 86400000) {
    const day = new Date(time).toISOString().slice(0, 10)
    const known = data.has(day) || (collectedDay.value && day>=collectedDay.value)
    rows.push({ day, value: known ? Number(data.get(day)?.[metric.value] || 0) : null })
  }
  const max = Math.max(1,...rows.map(row=>row.value ?? 0))
  const samples = rows.map((row,i)=>({ ...row, x:30+i*900/Math.max(1,rows.length-1) })).filter(row=>row.value!=null)
  const points = samples.map(row=>row.x+','+(180-row.value/max*145)).join(' ')
  return {rows,max,points,firstX:samples[0]?.x,lastX:samples.at(-1)?.x,missing:rows.length-samples.length,
    only:samples.length===1 ? samples[0] : null}
})
const positions = computed(() => {
  const values = new Map((report.value?.exitPositions || []).map(row => [row.bucket, Number(row.total)])), total = [...values.values()].reduce((a, b) => a + b, 0)
  return ['0-25', '25-50', '50-75', '75-95', '95-100', 'UNKNOWN'].map(key => ({ key, label: key === 'UNKNOWN' ? '时长未知' : key + '%', count: values.get(key) || 0, percent: total ? (values.get(key) || 0) / total * 100 : 0 }))
})
let generation = 0
const params = extra => new URLSearchParams({ ...applied.value, ...extra })
function loadGroups(page = 1, size = groups.value.size, clear = false) {
  return groupPage.load(params({ dimension: dimension.value, sort: groupSort.value, page, size }),clear)
}
function loadSessions(page = 1, size = sessions.value.size, clear = false) {
  if (can('watch.details')) return sessionPage.load(params({ sort: sessionSort.value, page, size }),clear)
}
async function loadSummary() {
  const version = ++generation
  busy.value = true
  error.value = ''
  report.value = null
  try {
    const value = await props.api('/api/admin/watch/report?' + params({}))
    if (!value?.summary) throw new Error('观看汇总暂不可用')
    if (version === generation) report.value = value
  } catch (e) {
    if (version === generation) error.value = e.message || '观看汇总暂不可用'
  } finally { if (version === generation) busy.value = false }
}
function query() {
  if (!filters.from || !filters.to || filters.to < filters.from || Date.parse(filters.to) - Date.parse(filters.from) > 365 * 86400000) {
    error.value = '请选择一年内的有效日期范围'
    return
  }
  applied.value = draft.value
  if(!props.drillScope && review) review.watch={from:filters.from,to:filters.to,dramaId:filters.dramaId}
  return Promise.all([loadSummary(), loadGroups(1,groups.value.size,true), loadSessions(1,sessions.value.size,true)])
}
function reset() { Object.assign(filters, defaults()); dimension.value = 'drama'; void query() }
function quick(days, ago = 0) { Object.assign(filters, adminRange(days, ago)); void query() }
function drill(row) {
  if (groupBlocked.value) return
  const scope={...applied.value, dramaId:String(row.dramaId),episode:row.episode || applied.value.episode || ''}
  drilldown.value={title:watchDramaTitle(row)+(scope.episode?' · 第 '+scope.episode+' 集':''),scope}
}
function exportPage() {
  if (!can('watch.export') || sessionBlocked.value || !sessions.value.items.length) return
  const columns = ['用户','邮箱','账户类型','短剧','集数','开始时间UTC−7','退出时间UTC−7','最后上报UTC−7','退出位置秒','视频时长秒','观看时长秒','离开方式']
  const rows = sessions.value.items.map(row => [row.name,row.email,row.accountKind,watchDramaTitle(row),row.episode,watchDate(row.startedAt),watchDate(row.exitedAt),watchDate(row.lastSeenAt),row.position,row.duration,row.watchedSeconds,watchStates[row.state] || row.state])
  downloadCsv([columns, ...rows], '观看明细-' + applied.value.from + '.csv')
}
onMounted(query)
onBeforeUnmount(() => { generation++ })
</script>

<template>
  <div class="watch-analytics">
    <form v-if="!drillScope" class="admin-card" @submit.prevent="query">
      <p class="admin-hint">全站观看数据，未限定投手或投流链接。<span v-if="inherited">从投流报表仅带入日期和短剧。</span></p>
      <div class="watch-toolbar">
        <AdminDateRange v-model:from="filters.from" v-model:to="filters.to" label="日期范围" :disabled="busy" :max-days="366" @change="query" />
        <div class="watch-periods" role="group" aria-label="快捷日期">
          <button v-for="[label,days,ago] in watchPeriods" :key="label" type="button"
            :aria-pressed="isApplied(days,ago)" :disabled="busy" @click="quick(days,ago)">{{ label }}</button>
        </div>
        <span>按播放开始日统计 · UTC−7</span>
      </div>
      <div class="watch-filters"><label>短剧<SearchableSelect drama v-model="filters.dramaId" :options="dramas" placeholder="全部短剧" @update:model-value="filters.episode = ''" /></label><label>分集编号<input v-model="filters.episode" type="number" min="1" step="1" placeholder="全部分集" /></label><label>账户类型<select v-model="filters.accountKind"><option value="">全部账户</option><option value="GUEST">游客</option><option value="EMAIL">邮箱</option><option value="GOOGLE">Google</option></select></label><label>离开方式 / 状态<select v-model="filters.state"><option value="">全部状态</option><option v-for="(name, key) in watchStates" :key="key" :value="key">{{ name }}</option></select></label><label>用户 / 邮箱 / 剧名<input v-model="filters.q" maxlength="255" placeholder="输入关键词" /></label><div class="watch-actions"><button class="admin-primary" :disabled="busy">查询</button><button type="button" class="admin-secondary" :disabled="busy" @click="reset">重置</button></div></div>

      <p v-if="dirty" class="admin-hint" role="status">筛选已修改，请查询后再查看明细、翻页或导出。</p>
      <details class="watch-definition"><summary><Info :size="15" />观看统计口径</summary><p class="admin-hint">新功能上线后开始采集，历史播放进度不计入本报表。退出信号可能因断网或浏览器被强制关闭而丢失。超过 2 分钟未上报的会话标记为“未收到退出信号”，最后上报时间不等于退出时间。切到后台单独标记。<span v-if="report?.collectedSince">首次采集：{{ watchDate(report.collectedSince) }} UTC−7。</span></p></details>
    </form>
    <p v-if="error" class="admin-error" role="alert">
      {{ error }} <button v-if="!report" class="admin-secondary" type="button" @click="loadSummary">重试汇总</button>
    </p>
    <StudioMetricLegend :items="['people', 'volume', 'duration', 'rate']" />
    <section class="watch-kpis metric-tiles" aria-label="剧集用户观看分析" :aria-busy="busy">
      <article v-for="{name,value,hint,tone,icon} in kpis" :key="name" :data-metric="!report ? 'muted' : tone">
        <span><component :is="icon" :size="16" aria-hidden="true" />{{ name }}</span>
        <strong>{{ busy ? '…' : report ? value : '暂不可用' }}</strong><small v-if="report">{{ hint }}</small>
      </article>
    </section>
    <div v-if="drillScope" class="watch-actions">
      <button v-if="!drillScope.episode" type="button" :class="innerTab==='episodes'?'admin-primary':'admin-secondary'" @click="innerTab='episodes'">分集表现</button>
      <button v-if="can('watch.details')" type="button" :class="innerTab==='sessions'?'admin-primary':'admin-secondary'" @click="innerTab='sessions'">观看明细</button>
      <button type="button" :class="innerTab==='trend'?'admin-primary':'admin-secondary'" @click="innerTab='trend'">趋势与离开位置</button>
    </div>
    <div v-if="report && (!drillScope || innerTab==='trend')" class="watch-charts">
      <section class="admin-card"><div class="section-head"><h2><ChartLine :size="18" />观看趋势</h2><select v-model="metric" aria-label="趋势指标"><option value="sessions">播放会话</option><option value="viewers">观看人数</option><option value="watchedSeconds">观看时长（秒）</option><option value="completed">播放结束次数</option><option value="exits">离开次数</option></select></div>
        <p class="admin-hint watch-origin">
          {{ collectedDay ? '本站首次采集 '+watchDate(report.collectedSince)+'（UTC−7）' : '本站暂无首次采集时间' }}。
          <template v-if="trend.missing">{{trend.missing}} 天缺少采集记录，留空表示未知，不计作零播放。</template>
          <template v-else>采集开始后，未匹配到会话的日期显示为零。</template>
        </p>
        <p v-if="!trend.points" class="admin-hint">所选区间暂无可用观看记录。</p>
        <div v-else-if="trend.rows.length===1" class="watch-single">
          <span>{{ applied.from }}</span><strong :data-metric="fieldTone(metric,trend.rows[0].value)">{{ number(trend.rows[0].value) }}</strong>
          <span>选择多天可查看变化趋势</span>
        </div>
        <div v-else class="watch-trend">
          <span>最高 {{ number(Math.max(0,...trend.rows.map(r=>r.value))) }}</span>
          <svg :data-metric="metricCategory(metric)" viewBox="30 30 900 150" preserveAspectRatio="none" role="img" aria-label="观看趋势图">
            <polygon :points="trend.firstX+',180 '+trend.points+' '+trend.lastX+',180'" fill="var(--metric-ink)" fill-opacity=".08"/>
            <polyline :points="trend.points" fill="none" stroke="var(--metric-ink)" stroke-width="2.5" stroke-linejoin="round" vector-effect="non-scaling-stroke"/>
            <circle v-if="trend.only" :cx="trend.only.x" :cy="180-trend.only.value/trend.max*145" r="4" fill="var(--metric-ink)" />
            <rect v-for="(row, i) in trend.rows" :key="row.day" :x="30+(i-.5)*900/(trend.rows.length-1)" y="30"
              :width="900/(trend.rows.length-1)" height="150" fill="transparent">
              <title>{{ row.day }} · {{ row.value==null?'缺少采集记录':number(row.value) }}</title>
            </rect>
          </svg>
          <div><span>{{ applied.from }}</span><span>{{ applied.to }}</span></div>
        </div>
      </section>
      <section class="admin-card"><h2><ChartBar :size="18" />离开时的播放位置</h2><p class="admin-hint">相对于当前分集总时长；不含正常结束和切集。</p><div v-for="item in positions" :key="item.key" class="watch-position"><span>{{ item.label }}</span><div><i :style="{ width: item.percent + '%' }"></i></div><b :data-metric="metricTone('volume',item.count)">{{ number(item.count) }}</b></div><div class="watch-state-tags"><span v-for="row in report?.states || []" :key="row.state">{{ watchStates[row.state] || row.state }} <b :data-metric="metricTone('volume',row.total)">{{ number(row.total) }}</b></span></div></section>
    </div>
    <section v-if="!drillScope || innerTab==='episodes'" class="admin-card"><div class="section-head"><div><h2><MonitorPlay :size="18" />剧集 / 分集表现</h2><p class="admin-hint">“查看”可深入该短剧或分集。观看人数按账户去重；同一人重复播放会产生多个会话。</p></div><div class="watch-actions"><select v-if="!drillScope" v-model="dimension" aria-label="观看分组" :disabled="dirty" @change="loadGroups()"><option value="drama">按短剧</option><option value="episode">按分集</option></select><select v-model="groupSort" aria-label="分组排序" :disabled="dirty" @change="loadGroups()"><option value="sessions">播放会话从高到低</option><option value="viewers">观看人数从高到低</option><option value="watched">观看时长从高到低</option><option value="exits">离开次数从高到低</option><option value="completion">播放结束率从高到低</option></select></div></div>
      <StudioTableFocus adaptive title="观看分组" :page="groups.page" :total="groups.total" :error="error">
      <p v-if="groupError" class="admin-error" role="alert">
        分组读取失败，{{ groupError }} <span v-if="groupPage.query">以下为上次结果，暂不可操作。</span>
        <button v-if="groupPage.canRetry" type="button" class="admin-secondary" @click="groupPage.retry">重试分组</button>
      </p>
      <div class="table-wrap" :aria-busy="groupBusy"><table><thead><tr><th>短剧 / 分集</th><th data-metric="people">观看人数</th><th data-metric="volume">播放会话</th><th data-metric="duration">观看时长</th><th data-metric="duration">平均时长</th><th data-metric="rate">播放结束率</th><th data-metric="rate">到达 95% 位置</th><th data-metric="volume">离开次数</th><th data-metric="rate">平均离开位置</th><th>操作</th></tr></thead><tbody><tr v-for="row in groups.items" :key="row.dramaId + ':' + (row.episode || '')"><td class="watch-title">{{ watchDramaTitle(row) }}<small v-if="row.episode">EP.{{ row.episode }}</small></td><td :data-metric="fieldTone('viewers',row.viewers)">{{ number(row.viewers) }}</td><td :data-metric="fieldTone('sessions',row.sessions)">{{ number(row.sessions) }}</td><td :data-metric="fieldTone('watchedSeconds',row.watchedSeconds)">{{ watchTime(row.watchedSeconds) }}</td><td :data-metric="fieldTone('averageSeconds',row.averageSeconds)">{{ watchTime(row.averageSeconds) }}</td><td :data-metric="metricTone('rate',row.sessions ? row.completed : null)">{{ watchPercent(row.completed, row.sessions) }}</td><td :data-metric="metricTone('rate',row.sessions ? row.reached95 : null)">{{ watchPercent(row.reached95, row.sessions) }}</td><td :data-metric="fieldTone('exits',row.exits)">{{ number(row.exits) }}</td><td :data-metric="metricTone('rate',row.averageExitPercent)">{{ row.averageExitPercent == null ? '—' : Number(row.averageExitPercent).toFixed(1) + '%' }}</td><td><button class="admin-secondary" :disabled="groupBlocked" aria-haspopup="dialog" @click="drill(row)">查看</button></td></tr><tr v-if="!groups.items.length"><td colspan="10" class="admin-hint">{{ groupBusy ? '正在查询…' : groupError ? '分组暂不可用' : '此范围暂无观看数据' }}</td></tr></tbody></table></div><AdminPagination :page="groups.page" :size="groups.size" :total="groups.total" :busy="groupBlocked || busy" @update:page="loadGroups($event)" @update:size="loadGroups(1, $event)" />
      </StudioTableFocus>
    </section>
    <section v-if="can('watch.details') && (!drillScope || innerTab==='sessions')" class="admin-card"><div class="section-head"><div><h2><Users :size="18" />用户观看明细</h2><p class="admin-hint">位置是视频内时间点，观看时长是该会话实际播放时间，两者可因拖动进度而不同。所有时间均为 UTC−7。</p></div><div class="watch-actions"><select v-model="sessionSort" aria-label="观看明细排序" :disabled="dirty" @change="loadSessions()"><option value="started">最近开始</option><option value="exit">最近退出 / 上报</option><option value="watched">观看时长从高到低</option></select><button v-if="can('watch.export')" class="admin-secondary" :disabled="sessionBlocked || !sessions.items.length" @click="exportPage">导出当前页</button></div></div>
      <StudioTableFocus adaptive title="观看会话" :page="sessions.page" :total="sessions.total" :error="error">
      <p v-if="sessionError" class="admin-error" role="alert">
        明细读取失败，{{ sessionError }} <span v-if="sessionPage.query">以下为上次结果，暂不可操作。</span>
        <button v-if="sessionPage.canRetry" type="button" class="admin-secondary" @click="sessionPage.retry">重试明细</button>
      </p>
      <div class="table-wrap" :aria-busy="sessionBusy"><table><thead><tr><th>用户 / 账户类型</th><th>短剧 / 分集</th><th>开始时间</th><th>退出时间</th><th>最后上报</th><th data-metric="duration">最后位置 / 视频时长</th><th data-metric="duration">观看时长</th><th>离开方式 / 状态</th></tr></thead><tbody><tr v-for="row in sessions.items" :key="row.id"><td class="watch-title">{{ row.name }}<small>{{ row.email || row.subject }}</small><small>{{ ({ GUEST: '游客', EMAIL: '邮箱', GOOGLE: 'Google' })[row.accountKind] || row.accountKind }}</small></td><td class="watch-title">{{ watchDramaTitle(row) }}<small>EP.{{ row.episode }}</small></td><td>{{ watchDate(row.startedAt) }}</td><td>{{ watchDate(row.exitedAt) }}</td><td>{{ watchDate(row.lastSeenAt) }}</td><td :data-metric="metricTone('duration',row.duration || row.position)">{{ watchTime(row.position) }} / {{ row.duration > 0 ? watchTime(row.duration) : '未知' }}</td><td :data-metric="fieldTone('watchedSeconds',row.watchedSeconds)">{{ watchTime(row.watchedSeconds) }}</td><td><span class="watch-state" :class="{ interrupted: row.state === 'INTERRUPTED', failed: row.state === 'ERROR' }" >{{ watchStates[row.state] || row.state }}</span></td></tr><tr v-if="!sessions.items.length"><td colspan="8" class="admin-hint">{{ sessionBusy ? '正在查询…' : sessionError ? '明细暂不可用' : '没有匹配的观看记录' }}</td></tr></tbody></table></div><AdminPagination :page="sessions.page" :size="sessions.size" :total="sessions.total" :busy="sessionBlocked || busy" @update:page="loadSessions($event)" @update:size="loadSessions(1, $event)" />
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
.watch-kpis strong,.watch-single strong{font-size:clamp(21px,1.85cqi,29px);letter-spacing:-.025em;line-height:1.2;color:var(--metric-ink,var(--ui-ink))}
.watch-charts{display:grid;grid-template-columns:minmax(0,1.45fr) minmax(0,1fr);gap:16px}
.watch-trend div,.watch-single{display:flex;align-items:center;justify-content:space-between;gap:8px;flex-wrap:wrap}
.watch-trend svg{display:block;width:100%;height:clamp(140px,17cqi,240px);margin:8px 0;background:repeating-linear-gradient(to top,var(--ui-line) 0 1px,transparent 1px 25%)}
.watch-trend svg rect:hover{fill:var(--ui-accent);fill-opacity:.06}
.watch-single{background:var(--ui-wash);padding:15px;border-radius:10px}
.watch-position{display:flex;align-items:center;gap:12px;margin:12px 0;color:var(--ui-muted);font-size:14px}
.watch-position>span{width:72px;flex:none}
.watch-position>div{flex:1;height:7px;background:var(--ui-wash);border-radius:5px;overflow:hidden}
.watch-position i{display:block;height:100%;background:var(--cyan-10);border-radius:inherit}
.watch-position b{min-width:28px;text-align:right;color:var(--metric-ink)}
.watch-state-tags{margin-top:16px}
.watch-state-tags span,.watch-state{background:var(--ui-wash);border-radius:7px;padding:5px 8px;font-size:13px;color:var(--ui-muted);white-space:nowrap}
.watch-state-tags b{margin-left:4px;color:var(--metric-ink)}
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
