<script setup>
import CloseIcon from './CloseIcon.vue'
import { computed, onUnmounted, ref, watch } from 'vue'
import './billing.css'

const props = defineProps({ api: Function, dramaId: Number, title: String, episodes: Array, selected: Array, currentEpisode: Number })
const emit = defineEmits(['update:selected', 'close', 'recharge', 'completed'])
const quote = ref(null), loading = ref(false), busy = ref(false), error = ref(''), group = ref(0)
const episodeGrid = ref(null)
watch(group, () => { if (episodeGrid.value) episodeGrid.value.scrollTop = 0 }, { flush: 'post' })
let revision = 0, timer, disposed = false
const numbers = computed(() => props.episodes.map(e => e.number))
const available = computed(() => new Set(numbers.value))
const selection = computed(() => [...new Set(props.selected)].filter(n => available.value.has(n)).sort((a,b) => a-b))
const groups = computed(() => Math.max(1, Math.ceil(props.episodes.length / 50)))
const visible = computed(() => props.episodes.slice(group.value * 50, (group.value + 1) * 50))
const count = value => Number(value).toLocaleString('en-US')
function dismiss() { if (!busy.value) emit('close') }
defineExpose({ dismiss })
function select(value) { if (!busy.value) emit('update:selected', value) }
function toggle(number) { select(selection.value.includes(number) ? selection.value.filter(n => n !== number) : [...selection.value, number]) }
async function loadQuote(token) {
  try {
    const data = await props.api(`/api/billing/dramas/${props.dramaId}/episodes/batch-quote`, { method: 'POST', body: JSON.stringify({ episodes: selection.value }) })
    if (token === revision && !disposed) quote.value = data
  } catch(e) { if (token === revision && !disposed) error.value = e.message }
  finally { if (token === revision && !disposed) loading.value = false }
}
watch([selection, () => props.dramaId], () => {
  const token = ++revision; clearTimeout(timer); quote.value = null; error.value = ''
  loading.value = selection.value.length > 0
  if (loading.value) timer = setTimeout(() => loadQuote(token), 150)
}, { immediate: true })
watch(groups, value => { group.value = Math.min(group.value, value - 1) })
async function purchase() {
  if (busy.value || loading.value || !quote.value || !quote.value.affordable || !quote.value.payableEpisodes.length) return
  busy.value = true; error.value = ''
  try {
    const account = await props.api(`/api/billing/dramas/${props.dramaId}/episodes/batch-unlock`, { method: 'POST', body: JSON.stringify({ episodes: selection.value, expectedCost: quote.value.totalCoins, expectedCoinPrice: quote.value.coinPrice }) })
    emit('completed', account)
  } catch(e) {
    error.value = e.message
    if (e.status === 409 || e.status === 402) {
      loading.value = true
      await loadQuote(++revision)
    }
  } finally { busy.value = false }
}
onUnmounted(() => { disposed = true; revision++; clearTimeout(timer) })
</script>

<template>
  <div class="modal-backdrop billing-backdrop" @click.self="dismiss">
    <section class="billing-modal batch-unlock-modal" role="dialog" aria-modal="true" aria-labelledby="batch-title" tabindex="-1" :aria-busy="busy || loading">
      <button type="button" class="billing-close" :disabled="busy" aria-label="Close" @click="dismiss"><CloseIcon /></button>
      <p class="billing-eyebrow">KEEP THE STORY GOING</p><h2 id="batch-title">Unlock multiple episodes</h2>
      <p class="batch-drama-title">{{ title }}</p>
      <p class="billing-intro">Choose episodes from this drama and unlock them together. Free and already unlocked episodes are excluded.</p>
      <div class="batch-selection-actions">
        <button type="button" :disabled="busy" @click="select(numbers)">Select all ({{ numbers.length }})</button>
        <button type="button" :disabled="busy" @click="select(numbers.filter(n => n >= currentEpisode).slice(0,10))">Next 10</button>
        <button type="button" :disabled="busy || !selection.length" @click="select([])">Clear</button>
      </div>
      <div ref="episodeGrid" class="batch-episode-grid" role="group" aria-label="Episodes to unlock">
        <label v-for="episode in visible" :key="episode.number" :class="{ selected: selection.includes(episode.number) }"><input type="checkbox" :checked="selection.includes(episode.number)" :disabled="busy" :aria-label="'Episode ' + episode.number" @change="toggle(episode.number)" /><span>{{ episode.number }}</span></label>
      </div>
      <p v-if="!numbers.length" class="billing-disclosure">All episodes are available to you. No purchase is needed.</p>
      <nav v-if="groups > 1" class="batch-pagination" aria-label="Episode pages"><button type="button" :disabled="busy || group === 0" @click="group--">Previous</button><span>{{ group + 1 }} / {{ groups }}</span><button type="button" :disabled="busy || group + 1 >= groups" @click="group++">Next</button></nav>
      <div class="batch-price-summary" aria-live="polite">
        <span>{{ selection.length }} episodes selected</span>
        <template v-if="quote"><span>{{ quote.payableEpisodes.length }} paid episodes × {{ count(quote.coinPrice) }} coins</span><strong>{{ count(quote.totalCoins) }} <small>coins total</small></strong><span>Balance: {{ count(quote.balance) }} coins</span><span v-if="quote.skippedCount">{{ quote.skippedCount }} already available · no charge</span></template>
        <p v-else>{{ loading ? 'Calculating your total…' : 'Select at least one episode to see the total.' }}</p>
      </div>
      <p v-if="error" class="billing-error" role="alert">{{ error }}</p>
      <button v-if="quote && !quote.affordable" type="button" class="billing-primary" :disabled="busy || loading" @click="emit('recharge')">Get coins · {{ count(quote.totalCoins - quote.balance) }} more needed</button>
      <button v-else type="button" class="billing-primary batch-confirm" :disabled="busy || loading || !quote || !quote.payableEpisodes.length" @click="purchase">{{ busy ? 'Unlocking…' : quote?.payableEpisodes.length ? 'Confirm unlock · ' + count(quote.totalCoins) + ' coins' : 'Select episodes to unlock' }}</button>
      <p class="billing-disclosure">Coins are deducted only after confirmation. This unlocks the selected episodes permanently while the content remains available. Time passes do not spend coins.</p>
    </section>
  </div>
</template>
