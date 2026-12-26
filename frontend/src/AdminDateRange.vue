<script setup>
import { computed, ref, shallowRef, onBeforeUnmount, watch } from 'vue'
import { parseDate } from '@internationalized/date'
import { CalendarRoot, CalendarGrid, CalendarGridHead, CalendarGridBody, CalendarGridRow, CalendarHeadCell, CalendarCell, CalendarCellTrigger, CalendarPrev, CalendarNext, DialogRoot, DialogPortal, DialogOverlay, DialogContent, DialogTitle, DialogDescription } from 'reka-ui'
import { CalendarDays, ChevronDown, ChevronLeft, ChevronRight, X } from '@lucide/vue'
import { adminDay } from './admin-time.js'
import { datePresets } from './admin-date-presets.js'

const props = defineProps({ from: String, to: String, modelValue: String, single: Boolean, calendarOnly: Boolean, min: String, max: String, disabled: Boolean, optional: Boolean, label: { type: String, default: '日期范围' }, maxDays: { type: Number, default: 0 } })
const emit = defineEmits(['update:from', 'update:to', 'update:modelValue', 'change'])
const trigger = ref(null), open = ref(false), start = ref(''), end = ref(''), pickingEnd = ref(false), error = ref('')
const target = shallowRef(null), month = shallowRef(parseDate(adminDay())), today = ref(adminDay())
const caption = computed(() => props.single ? props.modelValue || '选择日期' : props.from || props.to ? (props.from || '不限开始') + ' 至 ' + (props.to || '不限结束') : '不限日期')
const narrow = globalThis.window?.matchMedia?.('(max-width: 690px)')
const small = ref(!!narrow?.matches)
function resize() { small.value = narrow.matches }
narrow?.addEventListener('change',resize)
onBeforeUnmount(() => narrow?.removeEventListener('change',resize))
watch(() => props.disabled, disabled => { if (disabled) open.value = false })
const presets = computed(() => datePresets(today.value, props.single, props.calendarOnly))
const title = computed(() => props.label.replace(/（UTC−7）$/, ''))
const outside = day => !!day && ((!!props.min && day < props.min) || (!!props.max && day > props.max))
function show() {
  if (props.disabled) return
  target.value = trigger.value.closest('dialog[open]') || document.body
  start.value = (props.single ? props.modelValue : props.from) || ''
  end.value = props.single ? '' : props.to || ''
  today.value = adminDay()
  const first = start.value || end.value || today.value
  month.value = parseDate(outside(first) ? (props.min && first < props.min ? props.min : props.max) : first)
  pickingEnd.value = false
  error.value = ''
  open.value = true
}
function choose(date) {
  const day = date?.toString() || start.value
  if (!day || outside(day)) return
  error.value = ''
  if (props.single) { start.value = day; return }
  if (!pickingEnd.value || !start.value) {
    start.value = end.value = day
    pickingEnd.value = true
  } else {
    end.value = day < start.value ? start.value : day
    if (day < start.value) start.value = day
    pickingEnd.value = false
  }
}
function jump(value) {
  if (value && !outside(value)) month.value = parseDate(value)
  error.value = ''
}
function apply() {
  const a = start.value, b = end.value
  if (outside(a) || outside(b)) { error.value = '所选日期超出允许范围'; return }
  if (props.single) {
    if (!a) { error.value = '请选择日期'; return }
    emit('update:modelValue',a)
  } else {
    if ((!props.optional && (!a || !b)) || (a && b && b < a)) { error.value = '请检查开始和结束日期'; return }
    if (props.maxDays && a && b && (Date.parse(b)-Date.parse(a))/86400000 >= props.maxDays) { error.value = '日期范围最多 ' + props.maxDays + ' 天'; return }
    emit('update:from',a)
    emit('update:to',b)
  }
  emit('change')
  open.value = false
}
function quick(from,to) {
  start.value = from
  end.value = props.single ? '' : to
  pickingEnd.value = false
  jump(from)
}
function disabledPreset(from,to) {
  return outside(from) || outside(to) || (!!props.maxDays && Date.parse(to)-Date.parse(from) >= props.maxDays*86400000)
}
function state(date) {
  const d = date.toString()
  return {edge:d===start.value || d===end.value,between:!!start.value && d>start.value && d<end.value,today:d===today.value}
}
</script>

<template>
  <div class="admin-date-range">
    <span class="admin-date-label">{{ title }} <small>UTC−7</small></span>
    <button ref="trigger" type="button" class="admin-date-trigger" :disabled="disabled" :aria-label="label + '：' + caption" :aria-expanded="open" aria-haspopup="dialog" @click="show"><CalendarDays :size="17"/><span>{{ caption }}</span><ChevronDown :size="15"/></button>
  </div>
  <DialogRoot v-model:open="open">
    <DialogPortal v-if="open" :to="target">
      <DialogOverlay class="studio-scrim"/>
      <DialogContent class="studio-popup studio-dates" :class="{one:single}" @close-auto-focus.prevent="trigger?.focus({preventScroll:true})" @escape-key-down.prevent="open=false">
        <header><DialogTitle>{{ single ? title : '选择日期范围' }}</DialogTitle><DialogDescription>UTC−7</DialogDescription><button type="button" aria-label="关闭日期选择" @click="open=false"><X :size="18"/></button></header>
        <div class="date-presets"><button v-for="[text,from,to] in presets" :key="text" type="button" :disabled="disabledPreset(from,to)" :aria-pressed="start===from && (single || end===to)" @click="quick(from,to)">{{ text }}</button>
          <button v-if="optional && !single" type="button" @click="start='';end='';pickingEnd=false;error=''">不限日期</button>
        </div>
        <div class="date-inputs">
          <label :class="{current:!pickingEnd}">{{ single ? '日期' : '开始日期' }}<input v-model="start" type="date" :min="min" :max="max" @focus="pickingEnd=false" @change="jump(start)"/></label>
          <label v-if="!single" :class="{current:pickingEnd}">结束日期<input v-model="end" type="date" :min="start || min" :max="max" @focus="pickingEnd=true" @change="jump(end)"/></label>
        </div>
        <CalendarRoot v-slot="{grid}" v-model:placeholder="month" :model-value="start ? parseDate(start) : undefined" :number-of-months="single || small ? 1 : 2" :min-value="min ? parseDate(min) : undefined" :max-value="max ? parseDate(max) : undefined" locale="zh-CN" :week-starts-on="1" fixed-weeks class="date-grid" @update:model-value="choose">
          <CalendarPrev type="button" aria-label="上个月"><ChevronLeft :size="17"/></CalendarPrev>
          <CalendarNext type="button" aria-label="下个月"><ChevronRight :size="17"/></CalendarNext>
          <section v-for="part in grid" :key="part.value.toString()">
            <strong>{{ part.value.year }} 年 {{ part.value.month }} 月</strong>
            <CalendarGrid>
              <CalendarGridHead><CalendarGridRow><CalendarHeadCell v-for="name in '一二三四五六日'" :key="name">{{ name }}</CalendarHeadCell></CalendarGridRow></CalendarGridHead>
              <CalendarGridBody><CalendarGridRow v-for="(week,i) in part.rows" :key="i">
                <CalendarCell v-for="day in week" :key="day.toString()" :date="day">
                  <CalendarCellTrigger v-if="day.month===part.value.month" :day="day" :month="part.value" :class="state(day)" :aria-label="day.toString()">{{ day.day }}</CalendarCellTrigger>
                </CalendarCell>
              </CalendarGridRow></CalendarGridBody>
            </CalendarGrid>
          </section>
        </CalendarRoot>
        <footer><span aria-live="polite" :class="{invalid:error}">{{ error || (single ? start : pickingEnd ? '请选择结束日期' : start && end && start<=end ? (Math.round((Date.parse(end)-Date.parse(start))/86400000)+1)+' 天' : '请选择日期') }}</span><button type="button" @click="open=false">取消</button><button type="button" class="studio-accept" @click="apply">应用日期</button></footer>
      </DialogContent>
    </DialogPortal>
  </DialogRoot>
</template>
