<script setup>
import { computed, onBeforeUnmount, onMounted, ref, useId, watch } from 'vue'
import { ArrowUpRight } from '@lucide/vue'
import { formatCount } from './bot-traffic.js'

const props = defineProps({ rows: Array, disabled: Boolean })
const emit = defineEmits(['day'])
const plot = ref(null), width = ref(600), index = ref(0)
const gradient = useId()
const days = computed(() => (props.rows || []).filter(row => !row.future))
const last = computed(() => days.value.length - 1)
const current = computed(() => days.value[index.value])
watch(days, () => { index.value = Math.max(0, last.value) }, { immediate: true })
const series = [['blocked', '已拦截', 'var(--bot-red)'], ['allowed', '已放行', 'var(--bot-green)']]
const height = 188
const left = computed(() => Math.min(92, Math.max(30, formatCount(step.value * 4).length * 7.4 + 10)))
const right = computed(() => width.value - 10)
const step = computed(() => {
  const max = Math.max(1, ...days.value.flatMap(row => [Number(row.blocked) || 0, Number(row.allowed) || 0]))
  const unit = 10 ** Math.floor(Math.log10(max / 4))
  return Math.max(1, Math.ceil(max / (4 * unit)) * unit)
})
const x = i => left.value + (right.value - left.value) * (last.value > 0 ? i / last.value : .5)
const y = value => height - (Number(value) || 0) * (height - 10) / (step.value * 4)
const axis = computed(() => {
  const slots = Math.max(1, Math.floor((right.value - left.value) / 74))
  return [...new Set(Array.from({ length: slots + 1 }, (_, i) => Math.round(i * last.value / slots)))]
})
const lines = computed(() => series.map(([key, label, color]) => ({
  key, label, color, path: days.value.map((day,i) => (i ? 'L' : 'M') + x(i) + ',' + y(day[key])).join(' ')
})))
function change(event) {
  const keys = { ArrowLeft: -1, ArrowDown: -1, ArrowRight: 1, ArrowUp: 1, Home: -last.value, End: last.value }
  if (!Object.hasOwn(keys, event.key)) return
  event.preventDefault()
  index.value = Math.min(last.value, Math.max(0, index.value + keys[event.key]))
}
function pick(event) {
  const pixel = event.clientX - event.currentTarget.getBoundingClientRect().left
  const day = Math.round((pixel - left.value) * last.value / Math.max(1, right.value - left.value))
  index.value = Math.min(last.value, Math.max(0, day))
}
let observer
onMounted(() => {
  width.value = plot.value.clientWidth || 600
  if (typeof ResizeObserver !== 'undefined') {
    observer = new ResizeObserver(([entry]) => { if (entry.contentRect.width) width.value = entry.contentRect.width })
    observer.observe(plot.value)
  }
})
onBeforeUnmount(() => observer?.disconnect())
</script>

<template>
  <section ref="plot" class="bot-plot">
    <div class="sys-row">
      <h2 class="sys-title">每日判定趋势</h2>
      <button v-if="current" class="sys-link trend-open" :disabled="disabled" aria-haspopup="dialog" @click="emit('day', current.day)">查看当日明细<ArrowUpRight :size="14"/></button>
    </div>
    <template v-if="current">
      <div class="sys-line trend-key">
        <time>{{ current.day }}</time>
        <span v-for="line in lines" :key="line.key"><i :style="{ background: line.color }"></i>{{ line.label }} <b>{{ formatCount(current[line.key]) }}</b></span>
      </div>
      <div class="bot-canvas" tabindex="0" role="slider" aria-label="按日期查看拦截与放行次数"
        :aria-valuemin="1" :aria-valuemax="days.length" :aria-valuenow="index + 1"
        :aria-valuetext="current.day + '，已拦截 ' + current.blocked + '，已放行 ' + current.allowed"
        @keydown="change" @pointermove="pick" @pointerdown="pick">
        <svg :viewBox="'0 0 ' + width + ' ' + (height + 28)" aria-hidden="true">
          <defs>
            <linearGradient :id="gradient" x1="0" x2="0" y1="0" y2="1">
              <stop offset="0" stop-color="var(--bot-red)" stop-opacity=".13"/>
              <stop offset="1" stop-color="var(--bot-red)" stop-opacity=".01"/>
            </linearGradient>
          </defs>
          <g v-for="n in [0,1,2,3,4]" :key="n">
            <line :x1="left" :x2="right" :y1="y(n * step)" :y2="y(n * step)" stroke="var(--ui-line)" :stroke-dasharray="n ? '4 4' : ''"/>
            <text :x="left - 8" :y="y(n * step) + 4" text-anchor="end">{{ formatCount(n * step) }}</text>
          </g>
          <path v-if="last > 0" :d="lines[0].path + ' L' + right + ',' + height + ' L' + left + ',' + height + ' Z'" :fill="'url(#' + gradient + ')'"/>
          <line :x1="x(index)" :x2="x(index)" y1="10" :y2="height" stroke="var(--ui-muted)" stroke-dasharray="3 4"/>
          <g v-for="line in lines" :key="line.key">
            <path :d="line.path" :stroke="line.color" fill="none" stroke-width="2.25" stroke-linejoin="round" stroke-linecap="round"/>
            <circle :cx="x(index)" :cy="y(current[line.key])" r="4.5" :stroke="line.color" stroke-width="2.5" fill="var(--ui-paper)"/>
          </g>
          <text v-for="i in axis" :key="i" :x="x(i)" :y="height+21" :text-anchor="!last ? 'middle' : i===0 ? 'start' : i===last ? 'end' : 'middle'">{{ days[i].day.slice(5) }}</text>
        </svg>
      </div>
    </template>
    <p v-else class="sys-caption empty-trend">所选范围内暂无已发生日期。</p>
  </section>
</template>

<style scoped>
.bot-plot{min-width:0}
.sys-page .trend-open{font-size:13px}
.sys-page .trend-key{font-size:13px;gap:9px 16px;flex-wrap:wrap;margin:16px 0 9px;color:var(--ui-muted)}
.trend-key span{display:inline-flex;gap:6px;align-items:center}
.trend-key i{width:8px;height:8px;border-radius:50%}
.trend-key b{color:var(--ui-ink);font-weight:600}
.bot-canvas{cursor:crosshair;touch-action:pan-y;border-radius:6px}
.bot-canvas:focus-visible{outline:2px solid var(--indigo-8);outline-offset:3px}
.bot-canvas svg{width:100%;height:216px;display:block}
.bot-canvas text{fill:var(--ui-muted);font-size:12px;user-select:none}
.empty-trend{padding:72px 0;text-align:center}
@container sys-page (max-width:480px){
  .sys-page .trend-key{font-size:12px;gap:4px 10px}
  .trend-key time{flex-basis:100%}
}
</style>
