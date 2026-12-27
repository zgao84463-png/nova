<script setup>
import { onMounted, ref } from 'vue'
import AdminTrafficAnalytics from './AdminTrafficAnalytics.vue'

const props = defineProps({ api: Function })
const options = ref(null), error = ref(''), busy = ref(false)
const scopedApi = (path, init) => props.api(path.replace('/api/admin/traffic/analytics/', '/api/admin/operator/analytics/'), init)

async function loadOptions() {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try {
    options.value = await scopedApi('/api/admin/traffic/analytics/options')
  } catch (e) {
    error.value = e.message
  } finally {
    busy.value = false
  }
}

onMounted(loadOptions)
</script>

<template>
  <AdminTrafficAnalytics v-if="options" :api="scopedApi" :dramas="options.dramas" :initial-options="options" :products="[]" restricted />
  <section v-else class="admin-card">
    <p v-if="error" class="admin-error" role="alert">{{ error }}</p>
    <p v-else class="admin-hint" role="status">正在加载投流数据…</p>
    <button v-if="error" class="admin-secondary" :disabled="busy" @click="loadOptions">重新加载</button>
  </section>
</template>
