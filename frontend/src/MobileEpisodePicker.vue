<script setup>
import { computed, nextTick, ref, watch } from 'vue'
import CloseIcon from './CloseIcon.vue'

const props = defineProps({ title: String, description: String, episodes: Array, currentEpisode: Number, available: Function, saved: Boolean, liked: Boolean, likeCount: Number, favoriteCount: Number, likeBase: Number, favoriteBase: Number, commentCount: Number, likeBusy: Boolean, favoriteBusy: Boolean, locale: String })
const emit = defineEmits(['select', 'save', 'like', 'batch', 'share', 'comments'])
const open = ref(false), group = ref(0), trigger = ref(null), sheet = ref(null)
const currentIndex = computed(() => props.episodes.findIndex(e => e.number === props.currentEpisode))
const groups = computed(() => Array.from({ length: Math.ceil(props.episodes.length / 30) }, (_, index) => {
  const items = props.episodes.slice(index * 30, index * 30 + 30)
  return { index, label: `${items[0].number}–${items[items.length - 1].number}`, items }
}))
const currentGroup = computed(() => Math.max(0, Math.floor(currentIndex.value / 30)))
const visible = computed(() => groups.value[group.value]?.items || [])
const hasLocked = computed(() => props.episodes.some(e => !props.available(e.number)))
async function show() {
  group.value = currentGroup.value
  open.value = true
  await nextTick()
  sheet.value?.focus({ preventScroll: true })
  alignGroup()
}
function alignGroup() {
  if (!open.value || !sheet.value) return
  const container = sheet.value.querySelector('.mobile-sheet-grid')
  if (container) container.scrollTop = 0
  const active = sheet.value.querySelector('.mobile-sheet-groups [aria-pressed="true"]')
  active?.scrollIntoView({ block: 'nearest', inline: 'nearest' })
  sheet.value.querySelector('[aria-current="true"]')?.scrollIntoView({ block: 'nearest', inline: 'nearest' })
}
function dismiss() {
  if (!open.value) return false
  open.value = false; nextTick(() => trigger.value?.focus({ preventScroll: true })); return true
}
function choose(number) { dismiss(); emit('select', number) }
function batch() { dismiss(); emit('batch') }
watch(currentGroup, value => { group.value = value })
watch([group, () => props.currentEpisode], alignGroup, { flush: 'post' })
defineExpose({ dismiss, get isOpen() { return open.value } })
function compact(value) {
  const count = Math.max(0, Number(value) || 0)
  const unit = count >= 1e9 ? [1e9, 'B'] : count >= 1e6 ? [1e6, 'M'] : count >= 1e3 ? [1e3, 'K'] : [1, '']
  return unit[0] === 1 ? String(count) : `${Number((count / unit[0]).toFixed(1))}${unit[1]}`
}
</script>

<template>
  <div class="mobile-watch-controls">
    <nav class="mobile-watch-social" aria-label="Drama actions">
      <button type="button" :aria-label="locale === 'zh-CN' ? '打开评论' : 'Open comments'" :title="`${locale === 'zh-CN' ? '评论' : 'Comments'} · ${commentCount || 0}`" aria-haspopup="dialog" @click="emit('comments')"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M21 11a9 9 0 0 1-9 9H4l-2 2V11a9 9 0 1 1 19 0ZM7 10h10M7 14h6" /></svg><span>{{ compact(commentCount) }}</span></button>
      <button type="button" :class="{ liked }" :disabled="likeBusy" :aria-pressed="liked" :aria-label="`${liked ? 'Unlike' : 'Like'} · ${likeCount || 0} likes`" @click="emit('like')"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M12 21 3.4 12.5a5.5 5.5 0 0 1 7.8-7.8l.8.8.8-.8a5.5 5.5 0 0 1 7.8 7.8Z"/></svg><span>{{ compact(likeCount) }}</span></button>
      <button type="button" :class="{ saved }" :disabled="favoriteBusy" :aria-pressed="saved" :aria-label="`${saved ? 'Remove from saved' : 'Save'} · ${favoriteCount || 0} saves`" @click="emit('save')"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="m12 3 2.8 5.7 6.2.9-4.5 4.4 1.1 6.2L12 17.3 6.4 20.2l1.1-6.2L3 9.6l6.2-.9Z" /></svg><span>{{ compact(favoriteCount) }}</span></button>
      <button type="button" aria-label="Share this episode" aria-haspopup="dialog" @click="emit('share')"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M12 16V3m-5 5 5-5 5 5M5 13v6a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2v-6" /></svg><span>Share</span></button>
      <button ref="trigger" type="button" :disabled="!episodes.length" aria-haspopup="dialog" :aria-expanded="open" aria-controls="mobile-episode-sheet" aria-label="Choose episodes" @click="show"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="m12 3 10 5-10 5L2 8Zm-10 9 10 5 10-5M2 16l10 5 10-5"/></svg><span>Episodes</span></button>
    </nav>
  </div>
  <div v-if="open" class="mobile-episode-overlay" @click.self="dismiss">
    <section id="mobile-episode-sheet" ref="sheet" class="mobile-episode-sheet" role="dialog" aria-modal="true" aria-labelledby="mobile-episode-title" tabindex="-1">
      <span class="mobile-sheet-handle" aria-hidden="true"></span>
      <header><div><h2 id="mobile-episode-title">Episodes <small>{{ episodes.length }} total</small></h2><p>{{ title }}</p></div><button type="button" class="mobile-sheet-close" aria-label="Close episodes" @click="dismiss"><CloseIcon /></button></header>
      <div class="mobile-sheet-status"><button v-if="group !== currentGroup" type="button" class="jump-current" @click="group = currentGroup">Go to EP.{{ currentEpisode }}</button>
        <span v-else class="mobile-sheet-current">Playing EP.{{ currentEpisode }}</span><span v-if="hasLocked"><svg viewBox="0 0 16 16" aria-hidden="true"><rect x="3" y="7" width="10" height="7" rx="2"/><path d="M5 7V5a3 3 0 0 1 6 0v2"/></svg> Unlock to watch</span></div>
      <nav v-if="groups.length > 1" class="mobile-sheet-groups" aria-label="Episode ranges"><button v-for="item in groups" :key="item.index" type="button" :class="{ active: group === item.index }" :aria-pressed="group === item.index" @click="group = item.index">{{ item.label }}</button></nav>
      <div class="mobile-sheet-grid"><button v-for="episode in visible" :key="episode.number" type="button" :class="{ active: episode.number === currentEpisode, locked: !available(episode.number) }" :aria-current="episode.number === currentEpisode ? 'true' : undefined" :aria-label="`Episode ${episode.number}${available(episode.number) ? '' : ' · Unlock to watch'}`" @click="choose(episode.number)"><span>{{ episode.number }}</span><svg v-if="!available(episode.number)" viewBox="0 0 16 16" aria-hidden="true"><rect x="3" y="7" width="10" height="7" rx="2"/><path d="M5 7V5a3 3 0 0 1 6 0v2"/></svg><svg v-else-if="episode.number === currentEpisode" viewBox="0 0 16 16" aria-hidden="true"><path d="M3 8v5M6 4v9M9 6v7M12 3v10"/></svg></button></div>
      <footer v-if="hasLocked"><button type="button" @click="batch">Unlock multiple episodes <span>↗</span></button></footer>
    </section>
  </div>
</template>
