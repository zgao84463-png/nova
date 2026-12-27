<script setup>
import { computed, ref } from 'vue'
import { Bar } from 'vue-chartjs'
import { Chart, CategoryScale, LinearScale, BarElement, Tooltip } from 'chart.js'
import { chargeHours, declineSources, money, rate } from './stripe-monitor.js'

Chart.register(CategoryScale, LinearScale, BarElement, Tooltip)
const props = defineProps({ rows: Array, night: Boolean, currency: String, snapshot: Object })
const metric = ref('volume')
const bySource = ref(false)
const emit = defineEmits(['hour'])
const byHour = computed(() => chargeHours(props.snapshot))
const partialHour = computed(() => byHour.value.find(hour => hour.partial))
function chooseHour(index, source = '') {
  const hour = byHour.value[index]
  if (!hour?.observed || !hour.count) return
  if (!bySource.value) emit('hour', { hour, stage: 'all' })
  else if (hour.failed && (!source || hour.sources[source])) emit('hour', { hour, stage: 'failed', source })
}
function selectHour(event) {
  if (event.target.value !== '') chooseHour(Number(event.target.value))
  event.target.value = ''
}
function hourSummary(hour) {
  if (!hour.observed) return '未覆盖'
  const summary = bySource.value
    ? '失败 ' + hour.failed
    : '成功 ' + hour.paid + ' / 失败 ' + hour.failed + (hour.pending ? ' / 处理中 ' + hour.pending : '')
  return (hour.partial ? '部分覆盖 · ' : '') + summary
}
const isVolume = computed(() => metric.value === 'volume')
const chart = computed(() => {
  const account = !!props.snapshot
  const rows = account ? byHour.value : props.rows
  const good = props.night ? '#59cbb9' : '#138478'
  const contrast = props.night ? '#ff969e' : '#dd5d6d'
  const accent = props.night ? '#9cacf9' : '#586cd6'
  const warning = props.night ? '#f4bf69' : '#ce840e'
  const data = (label, color, accessor, source = '') => ({ label, source, backgroundColor: color, borderRadius: 3,
    maxBarThickness: 36, data: rows.map(row => row.observed === false ? null : accessor(row)) })
  const sourceColors = { issuer_declined: contrast, blocked: warning, other: accent }
  const accountSeries = () => bySource.value
    ? Object.entries(declineSources).map(([key, label]) => data(label, sourceColors[key], r => r.sources[key], key))
    : [data('扣款成功', good, r => r.paid), data('扣款失败', contrast, r => r.failed), data('处理中', accent, r => r.pending)]
  return {
    labels: rows.map(row => account ? row.label : row.day.slice(5)),
    datasets: account ? accountSeries() :
      isVolume.value ? [data('主动支付', accent, r => r.grossMinor - r.renewalMinor), data('自动续费', good, r => r.renewalMinor)] :
        [data('已付款', good, r => r.converted), data('未付款', contrast, r => r.submitted - r.converted)]
  }
})
const options = computed(() => {
  const color = props.night ? '#b8c4da' : '#5f6c81'
  const volume = !props.snapshot && isVolume.value
  return {
    responsive: true, maintainAspectRatio: false, animation: false,
    // A click targets a single bar segment. The tooltip still summarizes the entire hour.
    interaction: { intersect: !!props.snapshot, mode: 'index' },
    hover: props.snapshot ? { mode: 'point', intersect: true } : {},
    onClick: (event, points, instance) => {
      if (!props.snapshot) return
      const hit = points.find(p => instance.data.datasets[p.datasetIndex].data[p.index] > 0)
      if (hit) chooseHour(hit.index, instance.data.datasets[hit.datasetIndex].source)
    },
    onHover: (event, points, instance) => {
      if (props.snapshot) instance.canvas.style.cursor = points.some(p => instance.data.datasets[p.datasetIndex].data[p.index] > 0) ? 'pointer' : 'default'
    },
    scales: {
      x: { stacked: true, grid: { display: false }, ticks: { color, maxTicksLimit: 7, maxRotation: 0 } },
      y: { stacked: true, beginAtZero: true, suggestedMax: 1, border: { display: false },
        grid: { color: props.night ? '#38435a' : '#edf0f5' },
        ticks: { color, precision: 0, maxTicksLimit: 5, callback: n => volume ? money(n, props.currency).split(' ')[0] : n } }
    },
    plugins: { tooltip: { callbacks: {
      title: items => {
        const index = items[0].dataIndex
        if (!props.snapshot) return props.rows[index].day
        const row = byHour.value[index]
        return row.day + ' ' + row.label + ' 起' + (row.partial ? ' · 部分覆盖' : '')
      },
      label: item => item.dataset.label + '  ' + (volume ? money(item.raw, props.currency) : item.raw + ' 笔'),
      footer: items => {
        if (props.snapshot) {
          const { paid, failed } = byHour.value[items[0].dataIndex]
          const total = paid + failed
          return ['尝试成功率  ' + rate(paid, total) + '（' + paid + ' / ' + total + '）', '分母为成功和失败次数，不含处理中']
        }
        if (volume) return ''
        const row = props.rows[items[0].dataIndex]
        return '成功率  ' + rate(row.converted, row.submitted)
      }
    } } }
  }
})
</script>

<template>
  <div class="trend-head">
    <h3>{{ snapshot ? '近 24 小时扣款' : '本站交易趋势' }}</h3>
    <div v-if="snapshot" class="switcher" role="group" aria-label="扣款趋势分类">
      <button type="button" :aria-pressed="!bySource" @click="bySource=false">扣款结果</button>
      <button type="button" :aria-pressed="bySource" @click="bySource=true">失败来源</button>
    </div>
    <select v-if="snapshot" class="hour-picker" aria-label="按小时查看扣款明细" @change="selectHour">
      <option value="">{{ bySource ? '按小时查看失败' : '按小时查看明细' }}</option>
      <option v-for="(hour,i) in byHour" :key="hour.from" :value="i" :disabled="!hour.observed || !(bySource ? hour.failed : hour.count)">
        {{ hour.day.slice(5) }} {{ hour.label }} 起 · {{ hourSummary(hour) }}
      </option>
    </select>
    <div v-else class="switcher">
      <button type="button" :aria-pressed="isVolume" @click="metric='volume'">收款额</button>
      <button type="button" :aria-pressed="!isVolume" @click="metric='submissions'">主动支付单</button>
    </div>
  </div>
  <div class="legends">
    <span v-for="ds in chart.datasets" :key="ds.label"><i :style="{background:ds.backgroundColor}"></i>{{ ds.label }}</span>
    <span>{{ snapshot ? (bySource ? '点色块查看来源 · UTC−7' : '点选柱形查看 · UTC−7') : isVolume ? currency + ' · 付款日' : '创建日' }}</span>
  </div>
  <p v-if="snapshot && partialHour" class="trend-coverage">
    {{ partialHour.day.slice(5) }} {{ partialHour.label }} 起的时段仅部分覆盖{{ partialHour.from > byHour[0].from ? '，更早时段未覆盖' : '' }}。
  </p>
  <div class="trend-bars">
    <Bar :data="chart" :options="options" :aria-label="snapshot ? (bySource ? '按小时统计扣款失败来源' : '按小时统计扣款成功、失败和处理中笔数') : '按日统计本站交易'" />
  </div>
</template>

<style scoped>
.trend-head,.legends,.legends span,.switcher{display:flex;align-items:center;flex-wrap:wrap;gap:8px}
.trend-head{justify-content:space-between}
.hour-picker{min-width:0;width:138px;max-width:100%;cursor:pointer;color:var(--ui-accent);background:var(--ui-wash);border:1px solid var(--ui-line);border-radius:7px;font-size:13px;padding:6px}
.hour-picker option{color:var(--ui-ink);background:var(--ui-paper)}
.hour-picker option:disabled{color:var(--ui-muted)}
.trend-coverage{font-size:12px;margin:0 0 8px;color:var(--ui-warning)}
h3{margin:0;font-size:16px;color:var(--ui-ink)}
.legends{margin:16px 0;font-size:13px;color:var(--ui-muted);gap:14px}
.legends i{width:10px;height:10px;border-radius:3px}
.legends span:last-child{margin-left:auto}
.trend-bars{height:202px;position:relative}
.switcher{gap:2px;background:var(--ui-wash);border-radius:8px;padding:3px}
.switcher button{color:var(--ui-muted);background:transparent;font-size:13px;border:none;padding:6px 9px;border-radius:6px}
.switcher [aria-pressed=true]{color:var(--ui-accent);background:var(--ui-paper);box-shadow:var(--ui-shadow);font-weight:600}
</style>
