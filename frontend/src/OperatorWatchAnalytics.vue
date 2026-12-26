<script setup>
import { MonitorPlay, RefreshCw } from '@lucide/vue'
import { onMounted, ref } from 'vue'
import AdminWatchAnalytics from './AdminWatchAnalytics.vue'

const props = defineProps({ api: { type: Function, required: true } })
const dramas = ref(null), error = ref(''), busy = ref(false)
async function load() {
  if (busy.value) return
  busy.value = true; error.value = ''
  try { dramas.value = await props.api('/api/admin/operator/watch-catalog') }
  catch (e) { error.value = e.message }
  finally { busy.value = false }
}
onMounted(load)
</script>

<template>
  <AdminWatchAnalytics v-if="dramas" :api="api" :dramas="dramas" />
  <section v-else class="admin-card watch-loader">
    <MonitorPlay aria-hidden="true" :size="24" /><p v-if="error" class="admin-error" role="alert">{{ error }}</p>
    <p v-else class="admin-hint" role="status">正在加载观看数据…</p>
    <button v-if="error" class="admin-secondary" :disabled="busy" @click="load"><RefreshCw :size="15" />重新加载</button>
  </section>
</template>

<style scoped>
.watch-loader{display:flex;flex-wrap:wrap;align-items:center;gap:12px;color:var(--ui-accent)}
.watch-loader p{margin:0}
.watch-loader button{margin-left:auto;display:inline-flex;align-items:center;gap:6px}
</style>
