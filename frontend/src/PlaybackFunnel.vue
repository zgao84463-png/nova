<script setup>
import { onMounted, onBeforeUnmount, ref } from 'vue'
import StudioDialog from './StudioDialog.vue'
const props = defineProps({ api: Function, selection: Object })
defineEmits(['close'])
const data = ref(null), loading = ref(false), error = ref('')
const labels = ['2.5 秒以内','2.5 至 5 秒','超过 5 秒','缺少首帧信号','未收到开播信号']
const stages = [['plays','开播'],['episode2','观看第 2 集'],['episode3','观看第 3 集'],['paywalls','套餐弹窗'],['checkouts','发起结账'],['paid','主动成交']]
const number = value => Number(value || 0).toLocaleString('zh-CN')
const share = (value, visits) => visits ? (100 * value / visits).toFixed(1) + '%' : '—'
let request
async function read() {
  request?.abort()
  const current = request = new AbortController()
  loading.value = true
  error.value = ''
  try {
    const result = await props.api('/api/admin/playback-quality/funnel?' + props.selection.query, {signal:current.signal})
    if (!current.signal.aborted) data.value = result
  } catch (e) {
    if (!current.signal.aborted) error.value = e.message || '读取转化数据失败'
  } finally {
    if (!current.signal.aborted) loading.value = false
  }
}
onMounted(read)
onBeforeUnmount(() => request?.abort())
</script>

<template>
  <StudioDialog title="首播与转化" size="wide" :error="error" @close="$emit('close')">
    <div class="conversion">
      <p class="context">{{ selection.label }}<span v-if="data"> · {{ data.from }} 至 {{ data.to }} UTC−7</span></p>
      <p v-if="loading" role="status">正在汇总同次推广访问…</p>
      <button v-else-if="error" class="admin-secondary" @click="read">重试</button>
      <template v-else-if="data?.total?.visits">
        <h3>推广到访 <strong>{{ number(data.total.visits) }}</strong> 次</h3>
        <div v-for="[key,name] in stages" :key="key" class="metric">
          <span>{{ name }}</span>
          <span class="track"><i :class="{paid:key==='paid'}" :style="{width:share(data.total[key],data.total.visits)}"></i></span>
          <b>{{ number(data.total[key]) }}</b>
          <span>{{ share(data.total[key],data.total.visits) }}</span>
        </div>
        <h3>不同首帧耗时下的到访转化</h3>
        <div class="table-wrap" tabindex="0" role="region" aria-label="分组转化，可横向滚动">
          <table><thead><tr><th>首帧耗时</th><th>到访</th><th>第 2 集</th><th>第 3 集</th><th>弹窗</th><th>结账</th><th>成交</th><th>成交占比</th></tr></thead>
            <tbody><tr v-for="row in data.groups" :key="row.bucket">
              <th scope="row">{{ labels[row.bucket] }}</th><td data-label="到访">{{ number(row.visits) }}</td>
              <td v-for="[key,name] in stages.slice(1)" :key="key" :data-label="name">{{ number(row[key]) }}</td>
              <td data-label="成交占比"><b>{{ share(row.paid,row.visits) }}</b></td>
            </tr></tbody>
          </table>
        </div>
        <p class="context">各项按推广访问去重，占比以到访为分母。第 2、3 集限定落地剧目，其他行为统计同次访问内已记录的真实事件。各环节可跳过，近期访问仍可能转化。</p>
        <p class="context">成交按有真实主动付款订单的成交事件计数，受事件去重规则影响，不能代替订单对账。不同设备与投放来源会影响结果，组间差异不代表因果关系。</p>
      </template>
      <p v-else>所选范围暂无推广访问。</p>
    </div>
  </StudioDialog>
</template>

<style scoped>
.conversion { min-width:0; color:var(--ink); font-variant-numeric:tabular-nums }
.context { font-size:12px; line-height:1.75; margin:10px 0; color:var(--muted); overflow-wrap:anywhere }
.conversion h3 { font-size:15px; margin:20px 0 14px }
.conversion strong { color:var(--brand,#5265d5) }
.metric { display:grid; grid-template-columns:100px 1fr minmax(60px,auto) 62px; gap:10px; align-items:center; margin:13px 0; font-size:13px }
.metric b,.metric span:last-child { text-align:right }
.track { background:color-mix(in srgb, currentColor 8%, transparent); height:9px; border-radius:8px; overflow:hidden }
.track i { display:block; height:100%; border-radius:inherit; background:#6672db }
.track .paid { background:#0aab92 }
.table-wrap { max-width:100%; overflow:auto }
.conversion table { width:100%; min-width:620px; font-size:13px; white-space:nowrap }
.conversion :is(td,th) { padding:10px; text-align:right }
.conversion th:first-child { text-align:left }
@media(max-width:700px) {
  .conversion .table-wrap { border:0 }
  .conversion table { display:block; min-width:0; white-space:normal }
  .conversion thead { display:none }
  .conversion tbody { display:grid; gap:10px }
  .conversion tr { display:grid; grid-template-columns:repeat(2,minmax(0,1fr)); border:1px solid var(--ui-line,var(--line)); border-radius:10px; overflow:hidden }
  .conversion tbody th { grid-column:1/-1; background:color-mix(in srgb,currentColor 5%,transparent) }
  .conversion td[data-label] { display:block; text-align:left; padding:8px 10px }
  .conversion td[data-label]::before { content:attr(data-label); display:block; font-size:11px; color:var(--muted) }
  .conversion td:last-child { grid-column:1/-1; display:flex; justify-content:space-between; align-items:center }
}
@media(max-width:530px) {
  .metric { grid-template-columns:1fr auto 58px; gap:6px }
  .track { grid-area:2 / 1 / 3 / 4; height:6px }
}
</style>
