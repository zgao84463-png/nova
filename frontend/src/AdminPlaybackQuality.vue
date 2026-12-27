<script setup>
import { qualityReference } from './admin-metrics.js'
import PlaybackFunnel from './PlaybackFunnel.vue'
import { computed, ref, watch, onMounted, onUnmounted } from 'vue'
import { CircleCheck, CircleAlert, ListFilter, RefreshCw, MonitorPlay, ChartColumn, Activity, CirclePlay, Timer, Gauge, Radio, ShieldAlert, Cloud } from '@lucide/vue'
const props = defineProps({ api: Function, site: String })
const emit = defineEmits(['alerts','locateLink'])
const dims = {channel:'渠道',device:'设备',country:'国家 / 地区',drama:'剧目 ID',link:'推广链接 ID',operator:'投手'}
const periods = {15:'15 分钟',60:'1 小时',1440:'24 小时',10080:'7 天'}
const minutes = ref(60), group = ref('channel'), filters = ref({}), data = ref(null)
const busy = ref(false), error = ref(''), page = ref(1)
const filterOpen = ref(false)
const conversion = ref(null)
function locateLink(row) {
  if (busy.value || !data.value || group.value!=='link' || !row.linkName || row.linkDeleted) return
  const {windowEnd,from,to}=data.value
  emit('locateLink',{linkId:String(row.label), minutes:minutes.value, windowEnd, from, to, name:row.linkName, visits:row.visits, plays:row.plays})
}
function openConversion(row) {
  if (!data.value || busy.value) return
  const values = { ...filters.value, minutes: minutes.value, windowEnd: data.value.windowEnd }
  if (row) values[group.value] = row.label
  const context = Object.entries(dims).filter(([k]) => values[k]).map(([k,label]) => label + ' ' + values[k])
  conversion.value = {
    query: new URLSearchParams(Object.entries(values).filter(([,value]) => value != null && value !== '')).toString(),
    label: [props.site, ...context].filter(Boolean).join(' · ')
  }
}
const filterCount = computed(()=>Object.values(filters.value).filter(Boolean).length)
const options = ref({})
const health = computed(() => data.value?.health)
const alerts = computed(() => Object.entries(health.value?.active || {}))
const total = computed(() => data.value?.total)
const rows = computed(() => data.value?.groups.slice((page.value-1)*20, page.value*20))
const pct = (n,d) => d ? (100*n/d).toFixed(1)+'%' : '—'
const secs = ms => ms == null ? '—' : (ms/1000).toFixed(2)+' s'
const metrics = [
  ['开播率','plays',CirclePlay,r=>pct(r.plays,r.visits),r=>r.plays+' / '+r.visits+' 次到访'],
  ['首帧中位数','median',Timer,r=>secs(r.median),r=>r.frames+' 次帧回调'],
  ['首帧 P90','p90',Gauge,r=>secs(r.p90),r=>'回调覆盖 '+pct(r.frames,r.visits)],
  ['前 10 秒卡顿率','stalled',Radio,r=>pct(r.stalled,r.observed),r=>r.stalled+' / '+r.observed+' 次可判断'],
  ['加载失败率','failed',CircleAlert,r=>pct(r.failed,r.visits),r=>r.failed+' 次出错'],
  ['自动播放拦截率','blocked',ShieldAlert,r=>pct(r.blocked,r.visits),r=>r.blocked+' 次被拦截'],
  ['首段缓存命中率','hits',Cloud,r=>pct(r.hits,r.cached),r=>r.hits+' / '+r.cached+' 次可读']
]
function presentMetrics(row) {
  return metrics.map(([name,key,icon,value,detail]) => ({
    name,key,icon,value:value(row),detail:detail(row),...qualityReference(key,row)
  }))
}
let version=0, timer, pending
async function refresh(reset=false) {
  const id=++version
  pending?.abort()
  pending = new AbortController()
  busy.value=true
  error.value=''
  if(reset) { data.value=null; page.value=1 }
  try {
    const query = new URLSearchParams({minutes:minutes.value,group:group.value,...Object.fromEntries(Object.entries(filters.value).filter(([,v])=>v))})
    const result = await props.api('/api/admin/playback-quality?'+query, { signal:pending.signal })
    if(id!==version) return
    data.value=result
    options.value=result.options
    if ((page.value-1)*20>=result.groups.length) page.value=1
    emit('alerts',result.health.stale?0:alerts.value.length)
  } catch(e) {
    if(id===version) { data.value=null; error.value=e.message }
  } finally { if(id===version) busy.value=false }
}
function visibleRefresh() { if(!document.hidden && !busy.value) refresh() }
watch([minutes,group,filters],()=>refresh(true),{deep:true})
onMounted(()=>{
  refresh()
  timer=setInterval(visibleRefresh,300000)
  document.addEventListener('visibilitychange',visibleRefresh)
})
onUnmounted(()=>{
  version++
  pending?.abort()
  clearInterval(timer)
  document.removeEventListener('visibilitychange',visibleRefresh)
})
</script>

<template>
  <section class="admin-card quality-panel" :aria-busy="busy">
    <div class="quality-line">
      <div><h2><MonitorPlay :size="18" />{{ site }} · 推广首集</h2>
        <small>{{ data ? data.from+' 至 '+data.to+' · UTC−7' : 'UTC−7' }} · 每 5 分钟刷新 · 略去最近 30 秒</small>
      </div>
      <div class="quality-line">
        <select v-model.number="minutes" aria-label="统计周期"><option v-for="(v,k) in periods" :key="k" :value="Number(k)">近 {{ v }}</option></select>
        <button class="admin-secondary quality-toggle" aria-controls="quality-filters" :aria-expanded="filterOpen" @click="filterOpen=!filterOpen">
          <ListFilter :size="15" />筛选{{ filterCount?' ('+filterCount+')':'' }}
        </button>
        <button v-if="data" class="admin-secondary" :disabled="busy" @click="openConversion()"><ChartColumn :size="15"/>查看转化</button>
        <button class="admin-secondary quality-refresh" :disabled="busy" :aria-label="busy?'更新中':'刷新'" @click="refresh()">
          <RefreshCw :size="15" /><span>{{ busy?'更新中…':'刷新' }}</span>
        </button>
      </div>
    </div>
    <p v-if="error" role="alert" class="warning">{{ error }}</p>
    <div v-if="health" class="health" :class="{warning:health.stale || alerts.length}" role="status">
      <component :is="health.stale || alerts.length ? CircleAlert : CircleCheck" aria-hidden="true" :size="16" />
      <strong>{{ health.stale?'等待有效巡检结果':alerts.length?alerts.length+' 项告警':health.visits<30?'样本积累中':'暂无连续异常' }}</strong>
      <span>全站推广 · 近 30 分钟 {{ health.visits }} 次到访 · {{ health.checked || '尚未巡检' }} · 不随下方筛选变化</span>
      <ul v-if="!health.stale && alerts.length"><li v-for="[k,v] in alerts" :key="k">{{ k }}　{{ v }}</li></ul>
    </div>
    <div id="quality-filters" class="quality-filters" :class="{expanded:filterOpen}">
      <label v-for="(v,k) in dims" :key="k">{{ v }}
        <select v-model="filters[k]">
          <option :value="undefined">全部</option>
          <option v-for="item in options[k] || []" :key="item" :value="item">{{ item }}</option>
          <option v-if="filters[k] && !options[k]?.includes(filters[k])" :value="filters[k]">{{ filters[k] }}</option>
        </select>
      </label>
      <button class="admin-secondary" @click="filters={}">重置筛选</button>
    </div>
    <p v-if="busy && !data" class="admin-hint" role="status">正在加载播放数据…</p>
    <template v-if="total">
      <p v-if="!total.visits" class="health">所选范围暂无有效推广到访。仅统计启用监控后、已归因的首集直达访问。</p>
      <div class="cards">
        <article v-for="item in presentMetrics(total)" :key="item.key" :data-metric="item.tone">
          <span><component :is="item.icon" :size="16" aria-hidden="true" />{{ item.name }}</span>
          <strong>{{ item.value }}<em v-if="item.flag">{{ item.flag }}</em></strong>
          <small>{{ item.detail }}</small>
        </article>
      </div>
      <div v-for="kind in ['groups','trend']" :key="kind">
        <div class="quality-line">
          <h3><component :is="kind==='groups'?ChartColumn:Activity" :size="17"/>{{ kind==='groups'?'分组对比':'时间趋势' }}</h3>
          <select v-if="kind==='groups'" v-model="group" aria-label="分组维度"><option v-for="(v,k) in dims" :key="k" :value="k">按{{ v }}</option></select>
          <small v-else>每 {{ data.step }} 分钟 · 最新在前</small>
        </div>
        <div class="quality-scroll" tabindex="0" role="region" :aria-label="(kind==='groups'?'分组对比':'时间趋势')+'，可横向滚动'">
          <table>
            <thead><tr><th>{{ kind==='groups'?dims[group]:'开始时间' }}</th><th>到访</th><th>帧样本</th><th v-for="[name] in metrics" :key="name">{{ name }}</th></tr></thead>
            <tbody>
              <tr v-for="row in kind==='groups'?rows:[...data.trend].reverse()" :key="row.label">
                <th scope="row">
                  <template v-if="kind==='groups' && group==='link'">
                    <strong>{{row.linkName || '无可用链接'}}</strong>
                    <small>{{row.operatorName || '未分配'}} · {{row.trafficSuffix ? '…'+row.trafficSuffix : '无投流 ID'}}</small>
                    <button v-if="row.linkName && !row.linkDeleted" type="button" class="quality-drill" :disabled="busy" @click="locateLink(row)">定位链接 #{{row.label}}</button>
                    <small v-else-if="row.linkDeleted">链接已删除</small>
                  </template>
                  <button v-if="kind==='groups'" class="quality-drill" :disabled="busy" :aria-label="row.label+' · 查看转化'" @click="openConversion(row)">{{ group==='link' ? '查看转化' : row.label }} ↗</button><template v-else>{{ row.label }}</template></th><td>{{ row.visits }}</td><td>{{ row.frames }}</td>
                <td v-for="item in presentMetrics(row)" :key="item.key" :title="item.detail">
                  <span :data-metric="item.tone" :class="{ 'metric-tag': item.flag }">
                    {{ item.value }}<em v-if="item.flag">{{ item.flag }}</em>
                  </span>
                </td>
              </tr>
              <tr v-if="kind==='groups' && !rows.length"><td colspan="10">暂无样本</td></tr>
            </tbody>
          </table>
        </div>
        <div v-if="kind==='groups' && data.groups.length>20" class="quality-line">
          <button class="admin-secondary" :disabled="page===1" @click="page--">上一页</button>
          {{ page }} / {{ Math.ceil(data.groups.length/20) }}
          <button class="admin-secondary" :disabled="page*20>=data.groups.length" @click="page++">下一页</button>
        </div>
      </div>
      <details><summary>统计口径和告警阈值</summary>
        <p>偏高、偏低按当前筛选结果与下列参考值比较。单项样本不足 30 时不标记，连续告警以页首巡检结果为准。</p>
        <p>按推广访问去重。开播指收到 playing 事件。首帧从页面导航计时，仅采纳浏览器前台视频帧回调，播放兜底和未上报样本不计入耗时。未收到播放信号的到访仍计入分母。</p>
        <p>开播后 10 秒内连续缓冲至少 400 毫秒算卡顿。提前离开、暂停、拖动或切集且尚未卡顿的访问不计入卡顿率分母。失败含目录、取流和媒体报错，重试成功仍保留错误。首段命中率仅统计能读取 Cloudflare 状态的公开首段。— 表示无有效样本。</p>
        <p>每 5 分钟检查全站及剧目、渠道与设备组合。近 30 分钟对应指标至少 30 个样本，连续两次超限才告警。开播率低于 85%、首帧中位数超过 2.5 秒、P90 超过 5 秒、卡顿率超过 5%、加载失败率超过 2%、自动播放拦截率超过 5%、首段命中率低于 90%。</p>
      </details>
    </template>
    <PlaybackFunnel v-if="conversion" :api="api" :selection="conversion" @close="conversion=null"/>
  </section>
</template>
<style scoped>
.quality-panel .quality-drill { cursor:pointer; border:0; background:transparent; padding:4px 0; color:var(--ui-accent); font:inherit; text-decoration:underline; text-underline-offset:3px }
.quality-panel{container:quality / inline-size;display:grid;gap:16px;grid-template-columns:minmax(0,1fr);min-width:0;font-variant-numeric:tabular-nums}
.quality-line,.quality-filters{display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;gap:10px}
.quality-panel h2,.quality-panel h3{margin:0 0 6px}
.quality-panel small,.quality-filters label,.quality-panel details{font-size:12px;color:var(--night-text,#58677b);line-height:1.7}
.quality-filters{align-items:end}
.quality-filters label{display:grid;flex:1 1 110px;min-width:0;gap:4px}
.quality-panel select{background:var(--night-surface,white);border:1px solid var(--night-line,#d7dfe9);border-radius:8px;min-width:0;max-width:100%;padding:7px 8px;font:inherit;color:var(--night-ink,#20304a);height:36px}
.quality-panel .quality-line>select{width:auto;min-width:128px}
.quality-panel .quality-line>.quality-line{justify-content:flex-start}
.health,.warning{margin:0;background:var(--night-subtle,#eef7f5);color:var(--night-success,#126753);border-radius:10px;padding:12px 16px;font-size:13px;line-height:1.8}
.health strong{margin-right:16px}
.warning{background:var(--night-warning-soft,#fff2e5);color:var(--night-warning,#974314)}

.quality-panel h2,.quality-panel h3,.cards article span{display:flex;align-items:center;gap:7px}
.quality-panel h2 svg,.quality-panel h3 svg{color:var(--ui-accent)}
.quality-panel h2{font-size:17px}
.quality-panel h3{font-size:16px}
.quality-panel .health svg{vertical-align:-3px}
.quality-panel .quality-filters label{font-size:13px;color:var(--ui-muted)}
.quality-filters label select{margin-top:0}
.cards{display:grid;grid-template-columns:repeat(7,minmax(0,1fr));row-gap:18px;padding:18px 0;border-block:1px solid var(--ui-line)}
.cards article{display:grid;gap:6px;align-content:start;min-width:0;border-left:1px solid var(--ui-line);padding:0 clamp(10px,1.2cqi,24px);color:var(--ui-muted);font-size:13px;overflow-wrap:anywhere}
.cards article:first-child{padding-left:0;border-left:0}
.cards article:last-child{padding-right:0}
.cards article span{line-height:1.45;gap:5px}
.cards strong{font-size:clamp(22px,1.9cqi,29px);font-weight:650;color:var(--ui-ink);letter-spacing:-.025em;line-height:1.25}
.cards article[data-metric] strong{color:var(--metric-ink);display:flex;flex-wrap:wrap;align-items:center;gap:2px 0}
.cards article[data-metric="danger"] strong,.cards article[data-metric="warning"] strong{
  background:var(--metric-soft);border-radius:6px;padding:2px 7px;justify-self:start
}
.quality-panel td [data-metric]{color:var(--metric-ink)}
.quality-panel td [data-metric]:not([data-metric="muted"]){font-weight:650}
.quality-panel :is(.cards,.quality-scroll) em{margin-left:5px;white-space:nowrap;font-size:12px;letter-spacing:0;font-weight:600;font-style:normal}
.cards article small{color:var(--ui-muted);line-height:1.4}
@container quality (max-width:1110px){
 .cards{grid-template-columns:repeat(3,minmax(0,1fr))}
 .cards article:first-child{grid-column:1/-1;display:flex;align-items:center;gap:10px;flex-wrap:wrap;padding:12px 14px;background:var(--ui-wash);border-radius:10px}
 .cards article:nth-child(3n+2){border-left:0;padding-left:0}
}
@container quality (max-width:550px){
 .cards{grid-template-columns:repeat(2,minmax(0,1fr))}
 .cards article:nth-child(even){border-left:0;padding-left:0}
 .cards article:nth-child(odd):not(:first-child){border-left:1px solid var(--ui-line);padding:0 0 0 10px}
 .cards article span{font-size:12px}
 .cards strong{font-size:20px}
 .cards article:first-child small{margin-left:auto}
}
.quality-scroll{overflow:auto;max-height:390px;margin:10px 0;border:1px solid var(--night-line,#e1e6ed);border-radius:10px}
.quality-scroll table{width:100%;border-collapse:separate;border-spacing:0;font-size:13px;white-space:nowrap}
.quality-scroll :is(td,th){padding:11px 13px;text-align:right;border-bottom:1px solid var(--night-line,#edf1f5)}
.quality-scroll :is(td,th):first-child{text-align:left}
.quality-scroll thead th{background:var(--night-raised,#f4f7fb);position:sticky;top:0;color:var(--night-text,#45536a);z-index:1}
.quality-scroll :is(tr:hover,tr:hover th[scope=row]) {background:var(--indigo-2)}
.quality-scroll th[scope=row] {font-weight:500;background:var(--night-surface,white)}
.quality-scroll :is(td,th):first-child {
  position:sticky;left:0;max-width:clamp(100px,20vw,220px);white-space:normal;overflow-wrap:anywhere;
  box-shadow:1px 0 var(--slate-6)
}
.quality-scroll thead th:first-child {z-index:2}
.quality-panel .health svg {margin-right:6px}
.quality-panel .quality-line button.quality-toggle {display:none}
.quality-panel .quality-refresh,.quality-panel .quality-toggle {gap:6px}
@media(max-width:720px){
  .quality-panel {gap:15px}
  .quality-panel .quality-line .quality-line {width:100%;gap:8px}
  .quality-panel .quality-line .quality-line select {flex:1;min-width:96px}
  .quality-panel .quality-line button.quality-toggle {display:inline-flex}
  .quality-panel .quality-line :is(select,button) {height:40px}
  .quality-panel .quality-line :is(.quality-toggle,.quality-refresh) {padding-inline:10px;min-width:40px;justify-content:center}
  .quality-refresh span {display:none}
  .quality-filters:not(.expanded) {display:none}
  .health {padding:10px 12px;line-height:1.5}
  .health span {display:block;margin-top:3px;font-size:12px}
  .quality-scroll :is(td,th){padding:10px}
}
@media(max-width:360px){
  .quality-panel .quality-toggle svg {display:none}
  .quality-panel .quality-line :is(.quality-toggle,.quality-refresh) {padding-inline:6px}
}
.quality-panel summary{cursor:pointer;font-weight:600;color:var(--ui-accent)}
.quality-scroll th[scope=row] :is(strong,small){display:block;max-width:220px;overflow-wrap:anywhere;white-space:normal}
.quality-scroll .quality-drill+.quality-drill{margin-inline-start:8px}
</style>
