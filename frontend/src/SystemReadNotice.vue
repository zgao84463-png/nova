<script setup>
defineProps({ query: { type: Object, required: true }, label: String })
</script>

<template>
  <div v-if="query.error" role="alert" class="sys-notice">
    <span>{{ label ? label + ' · ' : '' }}{{ query.error }}
      <template v-if="query.applied">仍显示上次结果<template v-if="query.data?.page">（第 {{ query.data.page }} 页）</template>。</template>
    </span>
    <button v-if="query.failed" type="button" class="admin-secondary" :disabled="query.busy" @click="query.retry()">重试</button>
  </div>
</template>
