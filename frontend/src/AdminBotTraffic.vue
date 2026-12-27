<script setup>
import { metricTone } from './admin-metrics.js'
import { computed, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { Activity, ArrowUpRight, ChartNoAxesColumn, CheckCircle2, ChevronRight, CircleHelp, ListFilter, RefreshCw, ShieldBan, ShieldCheck } from '@lucide/vue'
import AdminDateRange from './AdminDateRange.vue'
import StudioDialog from './StudioDialog.vue'
import AdminCopy from './AdminCopy.vue'
import BotTrendChart from './BotTrendChart.vue'
import BotTrafficRecords from './BotTrafficRecords.vue'
import SystemReadNotice from './SystemReadNotice.vue'
import { adminDate, adminRange } from './admin-time.js'
import { botCard, botDrill, botKindLabel, botPercent, formatCount } from './bot-traffic.js'
import { createSystemRead, queryUrl, changedFilters } from './system-query.js'
import './system-workspace.css'

const props = defineProps({ api: Function })
const tab = ref('overview'), ranking = ref('ip')
const range = reactive(adminRange(30))
const summary = createSystemRead(props.api, args => queryUrl('/api/admin/bot-traffic/summary', { ...args, view: 'overview' }))
const data = computed(() => summary.data)
const totals = computed(() => botCard(data.value?.range))
const stale = computed(() => summary.busy || !!summary.error || changedFilters(range, summary.applied))
const periods = [['today', '今日', 1], ['last7', '近 7 天', 7], ['last30', '近 30 天', 30]]
const kinds = [
  ['AI_AGENT', 'AI 抓取', 'agent', 'blocked'],
  ['CRAWLER_FAKE', '冒充爬虫', 'fake', 'blocked'],
  ['CRAWLER_VERIFIED', '已验证爬虫', 'verified', 'allowed'],
  ['CRAWLER_UNVERIFIED', '未验证爬虫', 'unverified', 'allowed'],
]
const ranks = { ip: ['IP 地址', 'topIps'], path: ['访问路径', 'topPaths'], q: ['User-Agent', 'topUas'] }
const rankArea = ref(null), rankVisible = ref(false)
const rankQueries = Object.fromEntries(Object.keys(ranks).map(key => [
  key, createSystemRead(props.api, args => queryUrl('/api/admin/bot-traffic/ranking', args))
]))
const activeRank = computed(() => rankQueries[ranking.value])
const rankItems = computed(() => data.value?.ranksDeferred
  ? activeRank.value.data?.items
  : data.value?.[ranks[ranking.value][1]])
const rankRows = computed(() => (rankItems.value || []).map(row => ({
  ...row, value: row[ranking.value === 'q' ? 'ua' : ranking.value] || '',
})))
const dropped = computed(() => Number(data.value?.dropped || 0) + Number(data.value?.writeFailures || 0))
const details = ref(null), initial = ref(null), drilldown = ref(null), rulesOpen = ref(false)
const loading = computed(() => tab.value === 'overview' ? summary.busy : details.value?.busy)
function loadSummary(fresh = false) {
  return summary.run({ ...range, fresh: fresh === true ? 1 : undefined })
}
function choosePeriod(days) {
  Object.assign(range, adminRange(days))
  return loadSummary()
}
function matches(days) {
  const period = adminRange(days)
  return period.from === range.from && period.to === range.to
}
function navigate(next) {
  if (tab.value === next) return
  if (next === 'detail' && (!initial.value || changedFilters(range, initial.value))) {
    initial.value = { ...range }
  }
  tab.value = next
}
function overviewPeriod() {
  return { from: summary.applied.from, to: summary.applied.to, throughId: data.value?.throughId }
}
function openTotal() {
  if (!stale.value) drilldown.value = overviewPeriod()
}
function refresh() {
  if (tab.value === 'overview') void loadSummary(true)
  else void details.value?.refresh()
}
function drill(key, value) {
  if (!summary.applied || stale.value) return
  drilldown.value = botDrill(key, value, overviewPeriod())
}
// The summary is immediately usable while only the visible ranking loads.
// A new overview invalidates all three lists, including in-flight responses.
let observer
function clearRanks() {
  for (const query of Object.values(rankQueries)) query.clear()
}
watch(data, clearRanks)
watch(rankArea, target => {
  observer?.disconnect()
  rankVisible.value = false
  if (!target) return
  if (typeof IntersectionObserver === 'undefined') { rankVisible.value = true; return }
  observer = new IntersectionObserver(([entry]) => {
    if (entry.target === rankArea.value) rankVisible.value = entry.isIntersecting
  }, { rootMargin: '180px 0px' })
  observer.observe(target)
}, { flush: 'post' })
watch([rankVisible, tab, data, ranking, stale], () => {
  if (tab.value !== 'overview' || !rankVisible.value || stale.value ||
      !data.value?.ranksDeferred || !totals.value.total) return
  const query = activeRank.value
  if (query.applied || query.busy || query.error) return
  void query.run({ ...overviewPeriod(), by: ranking.value === 'q' ? 'ua' : ranking.value })
}, { flush: 'post' })
onMounted(() => { void loadSummary() })
onUnmounted(() => {
  observer?.disconnect()
  clearRanks()
  summary.clear()
})
</script>

<template>
  <section class="sys-page bot-traffic">
    <div class="sys-nav">
      <nav class="sys-tabs" aria-label="机器人拦截视图">
        <button type="button" :aria-pressed="tab === 'overview'" @click="navigate('overview')"><Activity :size="16"/>流量概览</button>
        <button type="button" :aria-pressed="tab === 'detail'" @click="navigate('detail')"><ListFilter :size="16"/>判定明细</button>
      </nav>
      <div class="sys-actions bot-actions">
        <button class="sys-quiet bot-rules-link" aria-label="查看判定规则" title="查看判定规则" aria-haspopup="dialog" @click="rulesOpen=true"><CircleHelp :size="16"/><span>查看判定规则</span></button>
        <button class="admin-secondary" :disabled="loading" @click="refresh"><RefreshCw :size="15"/>{{ loading ? '刷新中…' : '刷新' }}</button>
      </div>
    </div>

    <div v-show="tab === 'overview'" class="bot-overview">
      <section class="admin-card sys-panel bot-summary" :aria-busy="summary.busy">
        <div class="sys-row bot-period">
          <div class="sys-controls">
            <AdminDateRange v-model:from="range.from" v-model:to="range.to" label="统计日期" :max-days="366" @change="loadSummary()"/>
          </div>
          <div class="sys-switch bot-windows" role="group" aria-label="快捷日期与判定总数">
            <button v-for="[key, label, days] in periods" :key="key" :aria-pressed="matches(days)" type="button" @click="choosePeriod(days)">
              {{ label }}<b v-if="data?.[key]">{{ formatCount(data[key].total) }}</b>
            </button>
          </div>
          <span v-if="summary.updated" class="sys-caption bot-update">{{ adminDate(summary.updated).slice(-8) }} 更新 · UTC−7</span>
        </div>
        <SystemReadNotice :query="summary" label="判定概览"/>
        <p v-if="summary.applied && stale" class="sys-dirty" role="status">当前显示 {{ summary.applied.from }} 至 {{ summary.applied.to }} 的结果{{ summary.busy ? '，正在更新…' : '。' }}</p>
        <div v-if="data" class="bot-metrics">
          <button type="button" class="bot-metric" :disabled="stale" aria-haspopup="dialog" @click="openTotal">
            <span><Activity :size="16"/>总判定<ArrowUpRight :size="14"/></span>
            <strong :data-metric="metricTone('volume',totals.total)">{{ formatCount(totals.total) }}</strong><small>所选日期内的记录</small>
          </button>
          <button type="button" class="bot-metric blocked" :disabled="stale" aria-haspopup="dialog" @click="drill('kind','BLOCKED')">
            <span><ShieldBan :size="16"/>已拦截<ArrowUpRight :size="14"/></span>
            <strong>{{ formatCount(totals.blocked) }}</strong><small>返回 HTTP 403</small>
          </button>
          <button type="button" class="bot-metric allowed" :disabled="stale" aria-haspopup="dialog" @click="drill('kind','ALLOWED')">
            <span><CheckCircle2 :size="16"/>已放行<ArrowUpRight :size="14"/></span>
            <strong>{{ formatCount(totals.allowed) }}</strong><small>不计入业务统计</small>
          </button>
          <div class="bot-metric">
            <span><ChartNoAxesColumn :size="16"/>拦截率</span>
            <strong :data-metric="metricTone('rate',totals.total ? totals.blocked : null)">{{ botPercent(totals.blocked, totals.total) }}</strong>
            <div class="bot-split" aria-hidden="true">
              <i :style="{ flexGrow: totals.blocked }"></i><i :style="{ flexGrow: totals.allowed }"></i>
            </div>
          </div>
        </div>
        <div v-else-if="summary.busy" class="bot-wait" role="status">正在读取判定概览…</div>
      </section>

      <template v-if="data">
        <div class="bot-insights">
          <div class="admin-card sys-panel"><BotTrendChart :rows="data.trend" :disabled="stale" @day="drill('day', $event)"/></div>
          <section class="admin-card sys-panel bot-breakdown">
            <div class="sys-row"><h2 class="sys-title">机器人类型</h2><span class="sys-caption">次数 / 占比</span></div>
            <div class="bot-types">
              <button v-for="[kind, name, field, tone] in kinds" :key="kind" :class="tone" :title="botKindLabel(kind)"
                :disabled="stale" aria-haspopup="dialog" @click="drill('kind', kind)">
                <span>{{ name }}</span><b>{{ formatCount(totals[field]) }}</b>
                <small>{{ botPercent(totals[field], totals.total) }}</small><ChevronRight :size="14"/>
                <span class="bot-bar"><i :style="{ width: (totals.total ? Math.min(100, totals[field]*100/totals.total) : 0)+'%' }"></i></span>
              </button>
            </div>
          </section>
        </div>
        <section ref="rankArea" class="admin-card sys-panel bot-ranking">
          <div class="sys-row">
            <h2 class="sys-title">来源排行 <small>前 10 名</small></h2>
            <div class="sys-switch rank-options" role="group" aria-label="排行维度">
              <button v-for="([name], key) in ranks" :key="key" type="button" :aria-pressed="ranking === key" @click="ranking = key">{{ name }}</button>
            </div>
          </div>
          <SystemReadNotice :query="activeRank" :label="ranks[ranking][0] + '排行'"/>
          <div v-if="!activeRank.error" class="table-wrap sys-table rank-grid" :aria-busy="activeRank.busy" role="region" :aria-label="ranks[ranking][0] + '排行'" tabindex="0">
            <table>
              <thead><tr>
                <th class="rank-position">排名</th><th>{{ ranks[ranking][0] }}{{ ranking === 'ip' ? ' / 国家' : '' }}</th>
                <th class="rank-value">判定次数</th><th class="rank-value">已拦截</th><th class="rank-value">已放行</th>
                <th class="rank-last">最近判定 · UTC−7</th>
              </tr></thead>
              <tbody>
                <tr v-for="(row,i) in rankRows" :key="ranking + '-' + i" class="rank-item">
                  <td class="rank-position"><b>{{ i+1 }}</b></td>
                  <td class="rank-name">
                    <div v-if="row.value" class="sys-line">
                      <button type="button" :disabled="stale" class="bot-link sys-link sys-cut" :title="row.value" aria-haspopup="dialog" @click="drill(ranking, row.value)">{{ row.value }}</button>
                      <AdminCopy :value="row.value" :label="ranks[ranking][0]"/>
                    </div>
                    <span v-else class="sys-muted">未知</span>
                    <small v-if="ranking === 'ip'">{{ row.country || '国家未知' }}</small>
                  </td>
                  <td class="rank-value rank-total"><small>判定 </small><b>{{ formatCount(row.total) }}</b></td>
                  <td class="rank-value rank-blocked"><small>拦截 </small>{{ formatCount(row.blocked) }}</td>
                  <td class="rank-value rank-allowed"><small>放行 </small>{{ formatCount(row.allowed) }}</td>
                  <td class="rank-last"><small>最近 </small>{{ adminDate(row.last_at) }}</td>
                </tr>
                <tr v-if="!rankRows.length"><td colspan="6" class="sys-empty">
                  <span v-if="data.ranksDeferred && totals.total && !activeRank.applied" role="status">{{ activeRank.busy ? '正在统计' + ranks[ranking][0] + '排行…' : '等待加载排行' }}</span>
                  <span v-else>所选日期没有排行记录</span>
                </td></tr>
              </tbody>
            </table>
          </div>
          <p class="sys-caption rank-note">点击{{ ranks[ranking][0] }}可精确查看该项的判定记录。</p>
        </section>
      </template>
    </div>
    <BotTrafficRecords v-if="initial" v-show="tab === 'detail'" ref="details" :key="initial.from + initial.to" :api="api" :initial="initial"/>

    <p v-if="data" class="sys-caption bot-retention">
      <ShieldCheck :size="15"/> 判定记录保留 {{ data.retentionDays || 90 }} 天。国家信息仅供参考，不参与判定。
      <span v-if="dropped" class="sys-dirty">本次服务启动以来有 {{ formatCount(dropped) }} 条未写入，拦截不受影响。</span>
    </p>
    <StudioDialog v-if="drilldown" class="bot-drilldown" size="full" stable title="机器人判定明细" @close="drilldown=null">
      <BotTrafficRecords :api="api" :initial="drilldown" embedded/>
    </StudioDialog>
    <StudioDialog v-if="rulesOpen" title="机器人判定规则" size="medium" @close="rulesOpen=false">
      <dl class="sys-data bot-rules">
        <dt>已拦截</dt><dd>Meta 的 AI 抓取（meta-externalagent）和冒充 Meta 爬虫的请求返回 403。后者自称 Meta 爬虫，但来源不属于已验证的 Meta 网段。</dd>
        <dt>已放行</dt><dd>广告审核和链接预览等已验证爬虫正常放行。网段表不可用时单独标示未验证的爬虫。</dd>
        <dt>统计范围</dt><dd>放行的机器人请求不计入访问、注册和 ROI 统计，不回传像素或 CAPI。Facebook 和 Instagram 内置浏览器的正常用户访问不列在这里。</dd>
        <dt>统计更新</dt><dd>今天和昨天实时查询。近 30 天内更早日期的汇总最多复用 5 分钟，点击刷新重新统计。各排行按需读取，使用本次概览的记录范围。</dd>
        <dt>时间与国家</dt><dd>日期和时间按 UTC−7 显示。国家信息来自 Cloudflare，仅作参考。</dd>
      </dl>
    </StudioDialog>
  </section>
</template>

<style scoped>
.bot-traffic{--bot-red:var(--night-danger,#c74056);--bot-green:var(--night-success,#0d8b78)}
.bot-overview{display:grid;gap:16px;grid-template-columns:minmax(0,1fr)}
.bot-period .sys-controls{flex:0 1 252px}
.bot-period .sys-controls :deep(.admin-date-range){width:100%}
.bot-period .sys-controls :deep(.admin-date-label){display:none}
.bot-period .sys-controls :deep(.admin-date-trigger){gap:6px}
.bot-period .bot-update{margin-left:auto}
.bot-period .bot-windows{gap:5px;flex:1 1 auto}
.bot-windows b{font-weight:600;font-size:14px}
.bot-windows button{gap:8px;padding-inline:13px}
.bot-metrics{display:grid;grid-template-columns:repeat(4,minmax(0,1fr));margin-top:17px;border-top:1px solid var(--ui-line);padding-top:18px}
.bot-metrics .bot-metric{min-width:0;padding:1px clamp(12px,2.2cqi,34px);display:grid;gap:5px;align-content:center;background:transparent;border:0;border-left:1px solid var(--ui-line);color:var(--ui-ink);text-align:left}
.bot-metrics .bot-metric:first-child{padding-left:2px;border-left:none}
.bot-metric>span{display:flex;align-items:center;gap:7px;font-weight:500;font-size:14px;color:var(--ui-muted)}
.bot-metric span svg:first-child{color:var(--ui-accent)}
.bot-metric span svg:nth-child(2){opacity:.65}
.bot-metric strong{font-size:clamp(24px,2.6cqi,34px);line-height:1.24;font-weight:660;letter-spacing:-.02em;overflow-wrap:anywhere;color:var(--ui-ink)}
.bot-metric.blocked :is(strong,span svg:first-child),.rank-grid .rank-blocked{color:var(--bot-red)}
.bot-metric strong[data-metric]{color:var(--metric-ink)}
.bot-metric.allowed :is(strong,span svg:first-child),.rank-grid .rank-allowed{color:var(--bot-green)}
.bot-metrics button.bot-metric:hover>span{color:var(--ui-accent)}
.bot-metric small{color:var(--ui-muted);font-size:13px}
.bot-split,.bot-bar{border-radius:7px;background:var(--ui-track);overflow:hidden}
.bot-split{display:flex;height:7px;margin-block:6px;max-width:190px}
.bot-split i:first-child,.blocked .bot-bar i{background:var(--bot-red)}
.bot-split i:last-child,.allowed .bot-bar i{background:var(--bot-green)}
.bot-insights{display:grid;gap:16px;grid-template-columns:minmax(0,1.8fr) minmax(282px,1fr)}
.bot-insights .bot-breakdown{display:flex;flex-direction:column;gap:13px}
.bot-types{flex:1;display:grid;gap:4px}
.bot-types button{display:grid;grid-template-columns:minmax(0,1fr) auto minmax(50px,auto) 14px;align-content:center;align-items:center;column-gap:9px;row-gap:8px;color:var(--ui-ink);font:inherit;font-size:14px;border:none;background:none;text-align:left;padding:9px 0;border-radius:6px}
.bot-types button:hover{color:var(--ui-accent)}
.bot-types button b{font-weight:620}
.bot-types button small,.bot-types button svg,.bot-ranking h2 small{color:var(--ui-muted);font-size:13px;font-weight:400;text-align:right}
.bot-types .bot-bar{grid-column:1/-1;height:6px;display:block}
.bot-bar i{height:100%;display:block;border-radius:inherit}
.bot-wait{padding:35px 0;text-align:center;color:var(--ui-muted)}
.bot-traffic .rank-grid{margin-top:14px;max-height:none}
.rank-grid .rank-value{text-align:right;width:13%}
.rank-grid .rank-item .rank-blocked{color:var(--bot-red)}
.rank-grid .rank-item .rank-allowed{color:var(--bot-green)}
.rank-grid .rank-position{width:66px;text-align:center}
.rank-grid .rank-position b{display:inline-grid;place-items:center;min-width:25px;height:25px;font-size:13px;color:var(--ui-muted);background:var(--ui-wash);border-radius:7px;font-weight:550}
.rank-grid .rank-item:nth-child(-n+3) .rank-position b{color:var(--ui-accent);background:var(--ui-tint)}
.rank-grid .rank-last{width:204px;text-align:right}
.rank-grid .rank-item :is(.rank-last,.rank-value) small{display:none}
.rank-grid .rank-name .bot-link{display:block;text-align:left}
.rank-grid .rank-name small{display:block}
.rank-grid .rank-name,.rank-grid .rank-name .sys-line{min-width:0}
.rank-note{margin-top:12px}
.bot-retention svg{vertical-align:-3px;color:var(--ui-teal)}
.bot-rules dd{line-height:1.8}
@container sys-table (max-width:760px){
  .rank-grid .rank-item{display:grid;grid-template-columns:25px repeat(3,minmax(0,1fr));align-items:center;gap:6px 9px;grid-template-areas:'n title title title' 'n all blocked allowed' 'n recent recent recent'}
  .rank-grid .rank-position{grid-area:n;align-self:start}
  .rank-grid .rank-name{grid-area:title;display:flex;align-items:center;gap:8px}
  .rank-grid .rank-total{grid-area:all}
  .rank-grid .rank-blocked{grid-area:blocked}
  .rank-grid .rank-allowed{grid-area:allowed}
  .rank-grid .rank-last{grid-area:recent}
  .rank-grid .rank-item .rank-name small{flex:none}
  .rank-grid .rank-item :is(.rank-value,.rank-last){text-align:left}
  .rank-grid .rank-item :is(.rank-last,.rank-value) small{display:inline}
}
@container sys-page (max-width:820px){
  .bot-insights{grid-template-columns:minmax(0,1fr)}
  .bot-period .bot-update{display:none}
  .bot-period .sys-controls :deep(.admin-date-label){display:block}
  .bot-period .bot-windows{flex:0 1 auto}
  .bot-windows button{padding-inline:8px}
}
@container sys-page (max-width:640px){
  .bot-metrics{grid-template-columns:repeat(2,minmax(0,1fr));row-gap:20px;padding-top:15px;margin-top:11px}
  .bot-metrics .bot-metric:nth-child(3){padding-left:2px;border:none}
  .bot-metrics .bot-metric:nth-child(even){padding-right:0;padding-left:18px}
  .bot-metric>span,.bot-metric small{font-size:12px;gap:4px}
  .bot-actions{margin-left:auto}
  .bot-period .sys-controls,.bot-period .bot-windows{flex:1 0 100%}
  .bot-windows button{flex:1;padding-inline:5px;gap:4px;flex-flow:column nowrap;font-size:12px}
  .bot-ranking .rank-options{flex:1 0 100%}
  .rank-options button{flex:auto}
}
@container sys-page (max-width:460px){
  .bot-traffic .sys-nav{gap:6px}
  .bot-traffic .sys-tabs{flex:1}
  .bot-traffic .sys-tabs button{flex:1}
  .bot-traffic .bot-actions{gap:4px}
  .bot-rules-link span{display:none}
  .bot-traffic .bot-actions .bot-rules-link{width:34px;height:36px}
  .bot-traffic .bot-actions .bot-rules-link svg{width:18px;height:18px}
  .bot-actions button{padding:6px 8px;font-size:13px!important}
  .bot-traffic .sys-title{font-size:15px}
}
</style>
