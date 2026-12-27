<script setup>
import { computed } from 'vue'
const props = defineProps({ rows: { type: Array, default: () => [] }, field: String, label: String, currency: { type: String, default: 'USD' }, ratio: Boolean, count: Boolean, color: { type: String, default: 'var(--night-accent,#5065dd)' } })
const width = 1000, height = 240, left = 70, right = 20, top = 20, bottom = 36
const data = computed(() => props.rows.filter(r => !r.future).map(row =>
  props.field === 'spendMinor' && row.spendRecorded === false
    ? { ...row, spendMinor: null } : row))
const max = computed(() => Math.max(props.ratio ? 1 : props.count ? 4 : 100, ...data.value.map(r => Number(r[props.field]) || 0)) * 1.12)
const x = i => left + i / Math.max(1, data.value.length - 1) * (width - left - right)
const y = value => height - bottom - (Number(value) || 0) / max.value * (height - bottom - top)
const segments = computed(() => { let parts = '', active = false; data.value.forEach((row, i) => { if (row[props.field] == null) { active = false; return } parts += `${active ? 'L' : 'M'}${x(i)},${y(row[props.field])} `; active = true }); return parts })
const axisFormat = computed(() => props.count
  ? new Intl.NumberFormat('zh-CN', { maximumFractionDigits: 0 })
  : new Intl.NumberFormat('en-US', { style: 'currency', currency: props.currency, maximumFractionDigits: 0 }))
const percent = new Intl.NumberFormat('zh-CN', { style: 'percent', maximumFractionDigits: 2 })
const format = value => props.ratio ? percent.format(value) : axisFormat.value.format(props.count ? value : value / 100)
const singleValue = computed(() => {
  const n = data.value[0]?.[props.field]
  if (n == null) return props.ratio ? '暂无可计算的 ROI' : '无数据'
  return props.ratio || props.count ? format(n) : new Intl.NumberFormat('en-US',{style:'currency',currency:props.currency}).format(n / 100)
})
const ticks = computed(() => [...new Set([0, Math.floor((data.value.length - 1) / 2), data.value.length - 1])].filter(i => i >= 0))
</script>
<template>
  <div class="marketing-chart">
    <p v-if="data.length===1" class="single-value"><span>{{ data[0].day }}</span><strong :style="{color}">{{ singleValue }}</strong><span>选择多天可查看趋势</span></p>
    <div v-else-if="data.length" class="plot" tabindex="0" role="region" :aria-label="label"><svg :viewBox="`0 0 ${width} ${height}`" role="img" :aria-label="label">
    <g v-for="n in [0, 1, 2, 3]" :key="n"><line :x1="left" :x2="width - right" :y1="y(max * n / 3)" :y2="y(max * n / 3)" stroke="var(--ui-line,var(--slate-6))" /><text :x="left - 10" :y="y(max * n / 3) + 4" text-anchor="end">{{ format(max * n / 3) }}</text></g>
    <path :d="segments" :stroke="color" fill="none" stroke-width="3" stroke-linejoin="round" stroke-linecap="round" />
    <circle v-for="(row, i) in data" :key="row.day" :cx="x(i)" :cy="y(row[field])" :r="data.length > 40 ? 2 : 4" :fill="row[field] == null ? 'transparent' : color"><title>{{ row.day }} · {{ row[field] == null ? (ratio ? '暂无可计算的 ROI' : field === 'spendMinor' ? '未录入消耗' : '无数据') : format(row[field]) }}</title></circle>
    <text v-for="i in ticks" :key="i" :x="x(i)" :y="height - 10" :text-anchor="i === 0 ? 'start' : i === data.length - 1 ? 'end' : 'middle'">{{ data[i]?.day }}</text>
  </svg></div><p v-else>暂无已发生日期的数据</p></div>
</template>
<style scoped>
.marketing-chart{width:100%;min-width:0;color:var(--ui-muted,var(--slate-11))}
.plot{overflow:auto}
.marketing-chart svg{width:100%;min-width:510px;max-height:280px;display:block}
.marketing-chart text{font-size:16px;fill:currentColor}
.marketing-chart p{text-align:center;margin:0;font-size:13px;background:var(--ui-wash,var(--slate-3));border-radius:10px;padding:15px}
.marketing-chart .single-value{display:flex;align-items:center;gap:6px 16px;flex-wrap:wrap;text-align:left}
.single-value strong{font-size:21px}
</style>
