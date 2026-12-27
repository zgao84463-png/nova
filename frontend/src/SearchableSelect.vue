<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, useId, watch } from 'vue'
import { normalizeSearch, searchWords, matchesCatalog } from './catalog-search.js'
import AdminIcon from './AdminIcon.vue'
import { dramaOption, useDramaTitle } from './catalog-titles.js'
const displayDramaTitle = useDramaTitle(true)

defineOptions({ inheritAttrs: false })
const props = defineProps({
  modelValue: { type: [String, Number], default: '' },
  options: { type: Array, default: () => [] },
  placeholder: { type: String, default: '请选择' },
  searchPlaceholder: { type: String, default: '搜索名称或编号…' },
  drama: Boolean,
  disabled: Boolean,
  required: Boolean,
})
const emit = defineEmits(['update:modelValue', 'change'])
const id = useId(), trigger = ref(null), panel = ref(null), searchInput = ref(null)
const opened = ref(false), query = ref(''), activeIndex = ref(-1), invalid = ref(false), position = ref({})
const sameValue = (a, b) => String(a ?? '') === String(b ?? '')
const choices = computed(() => props.drama ? props.options.map(option => dramaOption(option, displayDramaTitle)) : props.options)
const selected = computed(() => choices.value.find(option => sameValue(option.value, props.modelValue)))
const filtered = computed(() => {
  const words = searchWords(query.value)
  return choices.value.filter(option => {
    const text = normalizeSearch([option.label, option.value, option.keywords].join(' '))
    return matchesCatalog(text, words, props.drama ? option.value : null)
  })
})
const activeId = computed(() => activeIndex.value < 0 ? undefined : `${id}-option-${activeIndex.value}`)

// 浮层挂到 body，避免被弹窗或卡片的滚动区域裁切。
function place() {
  if (!trigger.value) return
  const rect = trigger.value.getBoundingClientRect(), gap = 6, edge = 12
  const height = window.visualViewport?.height || window.innerHeight
  const width = Math.min(Math.max(rect.width, 260), window.innerWidth - edge * 2)
  const below = height - rect.bottom - edge, above = rect.top - edge
  const upwards = below < 190 && above > below
  const maxHeight = Math.max(100, Math.min(360, (upwards ? above : below) - gap))
  position.value = {
    left: `${Math.max(edge, Math.min(rect.left, window.innerWidth - width - edge))}px`,
    width: `${width}px`, '--select-height': `${maxHeight}px`,
    ...(upwards ? { bottom: `${window.innerHeight - rect.top + gap}px` } : { top: `${rect.bottom + gap}px` }),
  }
}
async function revealActive() {
  await nextTick()
  const item=activeId.value && document.getElementById(activeId.value)
  const list=item?.closest?.('[role="listbox"]')
  if(!list)return
  const option=item.getBoundingClientRect(), viewport=list.getBoundingClientRect()
  if(option.top<viewport.top)list.scrollTop+=option.top-viewport.top
  else if(option.bottom>viewport.bottom)list.scrollTop+=option.bottom-viewport.bottom
}
async function open() {
  if (props.disabled || opened.value) return
  query.value = ''; opened.value = true; place()
  await nextTick()
  activeIndex.value = filtered.value.findIndex(option => sameValue(option.value, props.modelValue) && !option.disabled)
  searchInput.value?.focus({preventScroll:true}); void revealActive()
}
function close(restoreFocus = false) {
  opened.value = false
  if (restoreFocus) trigger.value?.focus({preventScroll:true})
}
function choose(option) {
  if (props.disabled || option.disabled) return
  invalid.value = false
  emit('update:modelValue', option.value)
  emit('change', option.value)
  close(true)
}
function move(step) {
  const options = filtered.value
  for (let count = 0, index = activeIndex.value; count < options.length; count++) {
    index = (index + step + options.length) % options.length
    if (!options[index].disabled) { activeIndex.value = index; void revealActive(); return }
  }
}
function tabAway(event) {
  const scope = trigger.value.closest('dialog[open],[role="dialog"]') || document
  const controls = [...scope.querySelectorAll('button,input,select,textarea,a[href],[tabindex]')]
    .filter(node => node.tabIndex >= 0 && !node.disabled && node.getClientRects().length && !node.closest('[aria-hidden="true"]'))
  const index = controls.indexOf(trigger.value), step = event.shiftKey ? -1 : 1
  close()
  const next = scope === document ? controls[index + step] : controls[(index + step + controls.length) % controls.length]
  ;(next || trigger.value)?.focus()
}
function keydown(event) {
  if (event.isComposing) return
  if (['ArrowDown', 'ArrowUp'].includes(event.key)) {
    event.preventDefault(); event.stopPropagation()
    if (!opened.value) void open()
    else move(event.key === 'ArrowDown' ? 1 : -1)
  } else if (event.key === 'Enter' && opened.value) {
    event.preventDefault(); event.stopPropagation()
    const option = filtered.value[activeIndex.value]
    if (option) choose(option)
  } else if (event.key === 'Escape' && opened.value) {
    event.preventDefault(); event.stopPropagation(); close(true)
  } else if (event.key === 'Tab' && opened.value) {
    event.preventDefault(); event.stopPropagation(); tabAway(event)
  }
}
function outside(event) {
  if (opened.value && !panel.value?.contains(event.target) && !trigger.value?.contains(event.target)) close()
}
function onScroll(event) { if (opened.value && !panel.value?.contains(event.target)) place() }
async function checkRequired(event) {
  invalid.value = true
  const form = event.target.form
  // Browsers emit invalid on every invalid field. Open only the first one.
  if (form && form.querySelector(':invalid') !== event.target) return
  await nextTick()
  trigger.value?.scrollIntoView({block:'center',inline:'nearest',behavior:'instant'})
  await nextTick()
  await open()
  place()
}
watch(query, () => { activeIndex.value = filtered.value.findIndex(option => !option.disabled) })
watch(() => props.disabled, value => { if (value) close() })
watch(() => props.modelValue, () => { invalid.value = false })
watch(() => props.options, () => {
  if (opened.value) {
    if (activeIndex.value < 0 || activeIndex.value >= filtered.value.length || filtered.value[activeIndex.value]?.disabled)
      activeIndex.value = filtered.value.findIndex(option => !option.disabled)
    place()
  }
})
onMounted(() => {
  document.addEventListener('pointerdown', outside)
  window.addEventListener('resize', place)
  window.addEventListener('scroll', onScroll, true)
  window.visualViewport?.addEventListener('resize', place)
})
onBeforeUnmount(() => {
  document.removeEventListener('pointerdown', outside)
  window.removeEventListener('resize', place)
  window.removeEventListener('scroll', onScroll, true)
  window.visualViewport?.removeEventListener('resize', place)
})
</script>

<template>
  <div class="searchable-select" :class="$attrs.class" :style="$attrs.style">
    <button :id="$attrs.id || id" ref="trigger" type="button" class="searchable-select-trigger" :class="{ 'is-placeholder': !selected, 'is-open': opened, 'is-invalid': invalid }"
      role="combobox" aria-haspopup="listbox" :aria-label="$attrs['aria-label']" :aria-expanded="opened" :aria-controls="`${id}-list`" :aria-required="required || undefined" :aria-invalid="invalid || undefined"
      :disabled="disabled" @click="opened ? close() : open()" @keydown="keydown">
      <span>{{ selected?.label || (modelValue !== '' ? String(modelValue) : placeholder) }}</span>
      <svg viewBox="0 0 20 20" aria-hidden="true"><path d="m6 8 4 4 4-4" /></svg>
    </button>
    <!-- 保留浏览器表单 required 校验，提交和选择值的类型沿用原有业务。 -->
    <select class="searchable-select-validation" aria-hidden="true" tabindex="-1" :name="$attrs.name" :value="modelValue" :required="required" :disabled="disabled" @invalid.prevent="checkRequired">
      <option v-if="!choices.some(option => sameValue(option.value, ''))" value="">{{ placeholder }}</option>
      <option v-for="option in choices" :key="option.value" :value="option.value" :disabled="option.disabled">{{ option.label }}</option>
    </select>
    <small v-if="invalid" class="searchable-select-error">请先选择一个选项</small>
    <Teleport :to="trigger?.closest('dialog') || 'body'">
      <div v-if="opened" ref="panel" class="searchable-select-panel" :style="position" @keydown="keydown">
        <div class="searchable-select-search"><AdminIcon name="search" :size="17" />
          <input ref="searchInput" v-model="query" type="search" :placeholder="searchPlaceholder" :aria-label="searchPlaceholder" role="combobox" aria-autocomplete="list" aria-expanded="true" :aria-controls="`${id}-list`" :aria-activedescendant="activeId" autocomplete="off" />
        </div>
        <ul :id="`${id}-list`" class="searchable-select-options" role="listbox" :aria-label="$attrs['aria-label'] || placeholder">
          <li v-for="(option, index) in filtered" :id="`${id}-option-${index}`" :key="option.value" role="option" :aria-selected="sameValue(option.value, modelValue)" :aria-disabled="option.disabled || undefined"
            :class="{ 'is-active': index === activeIndex, 'is-selected': sameValue(option.value, modelValue), 'is-disabled': option.disabled }"
            @pointermove="activeIndex = index" @mousedown.prevent @click="choose(option)">
            <span>{{ option.label }}</span><AdminIcon v-if="sameValue(option.value, modelValue)" name="check" :size="16" />
          </li>
          <li v-if="!filtered.length" class="searchable-select-empty" role="presentation">没有匹配的选项，请换个关键词</li>
        </ul>
        <div class="searchable-select-footer" role="status">{{ filtered.length }} 个选项<span>↑ ↓ 选择 · Enter 确认</span></div>
      </div>
    </Teleport>
  </div>
</template>

<style scoped>
.searchable-select{position:relative;display:block;min-width:0;margin-top:7px;width:100%;font:inherit}
.searchable-select .searchable-select-trigger{display:flex;align-items:center;justify-content:space-between;gap:12px;width:100%;min-height:39px;margin:0;padding:10px 12px;border:1px solid var(--night-line,#e4dcea);border-radius:8px;background:var(--night-raised,#fbfafd);color:var(--night-text,#55465f);text-align:left;font:inherit;font-size:15px;cursor:pointer;box-sizing:border-box}
.searchable-select-trigger>span{min-width:0;overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.searchable-select-trigger>svg{flex:none;width:17px;height:17px;fill:none;stroke:var(--night-muted,#9a86aa);stroke-width:1.6;transition:transform .15s}
.searchable-select-trigger.is-open>svg{transform:rotate(180deg)}
.searchable-select .searchable-select-trigger:focus-visible,.searchable-select .searchable-select-trigger.is-open{outline:none;border-color:var(--night-accent-border,#b295dd);box-shadow:0 0 0 3px #b595e619;background:var(--night-surface,#fff)}
.searchable-select-trigger.is-placeholder{color:var(--night-muted,#a18dab)}.searchable-select-trigger:disabled{cursor:not-allowed;opacity:.55;background:var(--night-subtle,#f3eff6)}
.searchable-select .searchable-select-trigger.is-invalid{border-color:var(--night-danger-border,#cb788c)}
.searchable-select .searchable-select-validation{position:absolute!important;inset:0 auto auto 0!important;width:1px!important;height:1px!important;min-height:0!important;padding:0!important;margin:0!important;opacity:0;clip-path:inset(50%);pointer-events:none}
.searchable-select-error{display:block;margin:6px 0 0;color:var(--night-danger,#bc647b);font-size:14px}
.searchable-select-panel{position:fixed;z-index:1200;display:flex;flex-direction:column;max-height:var(--select-height);overflow:hidden;box-sizing:border-box;background:var(--night-surface,#fff);border:1px solid var(--night-line,#e7dced);border-radius:12px;box-shadow:0 14px 45px #35204624;font-family:inherit;font-size:15px;color:var(--night-text,#55465f)}
.searchable-select-search{display:flex;align-items:center;gap:9px;flex:none;padding:12px 14px;border-bottom:1px solid var(--night-line,#eee6f4);color:var(--night-muted,#a088b2);background:var(--night-raised,#fcfafe)}
.searchable-select-search>input{width:100%;min-width:0;min-height:24px;margin:0;padding:0;border:0;outline:0;background:transparent;color:var(--night-text,#55465f);font:inherit;box-shadow:none}
.searchable-select-search>input::placeholder{color:var(--night-muted,#ad99b8)}
.searchable-select-options{flex:1;min-height:0;overflow-y:auto;overscroll-behavior:contain;list-style:none;padding:5px;margin:0}
.searchable-select-options>li{display:flex;align-items:center;justify-content:space-between;gap:10px;margin:2px 0;padding:10px 11px;border-radius:7px;line-height:1.5;cursor:pointer;overflow-wrap:anywhere}
.searchable-select-options>li>span{min-width:0}.searchable-select-options>li>svg{flex:none}
.searchable-select-options>.is-active{background:var(--night-subtle,#f6f0fb)}.searchable-select-options>.is-selected{background:var(--night-accent-soft,#f0e6fa);color:var(--night-accent,#8055a2);font-weight:600}
.searchable-select-options>.is-disabled{color:var(--night-muted,#b5a8bf);cursor:not-allowed}
.searchable-select-options>.searchable-select-empty{padding:24px 12px;justify-content:center;color:var(--night-muted,#a08cac);cursor:default;text-align:center}
.searchable-select-footer{display:flex;justify-content:space-between;gap:10px;flex:none;padding:10px 14px;border-top:1px solid var(--night-line,#eee6f4);color:var(--night-muted,#aa95b6);font-size:13px}
@media(max-width:720px){.searchable-select-footer>span{display:none}.searchable-select-trigger{min-height:42px}.searchable-select-options>li{min-height:24px}}
@media(prefers-reduced-motion:reduce){.searchable-select-trigger>svg{transition:none}}
</style>
