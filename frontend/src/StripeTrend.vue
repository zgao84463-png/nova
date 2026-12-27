<script setup>
import { computed, ref } from 'vue'
import { Bar } from 'vue-chartjs'
import { Chart, CategoryScale, LinearScale, BarElement, Tooltip } from 'chart.js'
import { money, rate } from './stripe-monitor.js'
import { adminDay } from './admin-time.js'

Chart.register(CategoryScale, LinearScale, BarElement, Tooltip)
const props = defineProps({ rows: Array, night: Boolean, currency: String, snapshot: Object })
const metric = ref('volume')
const byHour = computed(() => {
  const now = Date.parse(props.snapshot.generatedAt)
  const first = now - 86400000
  const rows = Array.from({ length: 24 }, (_, i) => {
    const instant = new Date(first + i * 3600000)
    return { label: new Date(+instant - 7 * 3600000).toISOString().slice(11,16),
      day: adminDay(instant), paid: 0, failed: 0, observed: !props.snapshot.charges.more }
  })
  let oldest = 24
  for (const item of props.snapshot.charges.rows) {
    const i = Math.max(0, Math.min(23, Math.floor((item.created * 1000 - first) / 3600000)))
    oldest = Math.min(oldest, i)
    if (item.status === 'succeeded') rows[i].paid++
    if (item.status === 'failed') rows[i].failed++
  }
  for (let i = oldest; i < 24; i++) rows[i].observed = true
  return rows
})
const isVolume = computed(() => metric.value === 'volume')
const chart = computed(() => {
  const account = !!props.snapshot
  const rows = account ? byHour.value : props.rows
  const good = props.night ? '#59cbb9' : '#138478'
  const contrast = props.night ? '#ff969e' : '#dd5d6d'
  const accent = props.night ? '#9cacf9' : '#586cd6'
  const data = (label, color, accessor) => ({ label, backgroundColor: color, borderRadius: 3,
    maxBarThickness: 36, data: rows.map(row => row.observed === false ? null : accessor(row)) })
  return {
    labels: rows.map(row => account ? row.label : row.day.slice(5)),
    datasets: account ? [data('扣款成功', good, r => r.paid), data('扣款失败', contrast, r => r.failed)] :
      isVolume.value ? [data('主动支付', accent, r => r.grossMinor - r.renewalMinor), data('自动续费', good, r => r.renewalMinor)] :
        [data('已付款', good, r => r.converted), data('未付款', contrast, r => r.submitted - r.converted)]
  }
})
const options = computed(() => {
  const color = props.night ? '#b8c4da' : '#5f6c81'
  const volume = !props.snapshot && isVolume.value
  return {
    responsive: true, maintainAspectRatio: false, animation: false, interaction: { intersect: false, mode: 'index' },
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
        return row.day + ' ' + row.label + ' 起一小时'
      },
      label: item => item.dataset.label + '  ' + (volume ? money(item.raw, props.currency) : item.raw + ' 笔'),
      footer: items => {
        if (props.snapshot || volume) return ''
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
    <div v-if="!snapshot" class="switcher">
      <button type="button" :aria-pressed="isVolume" @click="metric='volume'">收款额</button>
      <button type="button" :aria-pressed="!isVolume" @click="metric='submissions'">主动支付单</button>
    </div>
  </div>
  <div class="legends">
    <span v-for="ds in chart.datasets" :key="ds.label"><i :style="{background:ds.backgroundColor}"></i>{{ ds.label }}</span>
    <span>{{ snapshot ? '每小时 · UTC−7' : isVolume ? currency + ' · 付款日' : '创建日' }}</span>
  </div>
  <div class="trend-bars">
    <Bar :data="chart" :options="options" :aria-label="snapshot ? '按小时统计扣款成功和失败笔数' : '按日统计本站交易'" />
  </div>
</template>

<style scoped>
.trend-head,.legends,.legends span,.switcher{display:flex;align-items:center;flex-wrap:wrap;gap:8px}
.trend-head{justify-content:space-between}
h3{margin:0;font-size:16px;color:var(--ui-ink)}
.legends{margin:16px 0;font-size:13px;color:var(--ui-muted);gap:14px}
.legends i{width:10px;height:10px;border-radius:3px}
.legends span:last-child{margin-left:auto}
.trend-bars{height:202px;position:relative}
.switcher{gap:2px;background:var(--ui-wash);border-radius:8px;padding:3px}
.switcher button{color:var(--ui-muted);background:transparent;font-size:13px;border:none;padding:6px 9px;border-radius:6px}
.switcher [aria-pressed=true]{color:var(--ui-accent);background:var(--ui-paper);box-shadow:var(--ui-shadow);font-weight:600}
</style>
