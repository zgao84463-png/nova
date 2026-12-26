<script setup>
import { AlertCircle, LoaderCircle, RefreshCw } from '@lucide/vue'
const props = defineProps({ error: [Object,String], message: { type: String, default:'正在加载页面…' }, retryable: Boolean })
const emit = defineEmits(['retry'])
function retry() {
  if (props.retryable) emit('retry')
  else window.location.reload()
}
</script>
<template>
  <div class="studio-panel-status" :class="{ failed: error }" :role="error?'alert':'status'">
    <template v-if="error">
      <AlertCircle :size="19" aria-hidden="true" />
      <span>{{ retryable ? error : '页面资源未加载，请检查网络后刷新。' }}</span>
      <button type="button" class="admin-secondary" @click="retry"><RefreshCw :size="14" />{{ retryable ? '重试' : '刷新页面' }}</button>
    </template>
    <template v-else>
      <LoaderCircle class="panel-spinner" :size="19" aria-hidden="true" />
      {{ message }}
    </template>
  </div>
</template>
<style scoped>
.studio-panel-status {
  display:flex; align-items:center; justify-content:center; gap:10px;
  flex-wrap:wrap; padding:30px 18px; min-height:120px; overflow-wrap:anywhere;
  border:1px solid var(--slate-6); border-radius:16px;
  color:var(--slate-11); background:var(--night-surface,white); font-size:14px;
}
.studio-panel-status.failed {color:var(--red-11)}
.panel-spinner {color:var(--indigo-11)}
@media (prefers-reduced-motion:no-preference) {
  .panel-spinner {animation:panel-spin 1s linear infinite}
  @keyframes panel-spin {to{transform:rotate(1turn)}}
}
</style>
