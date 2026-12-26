<script setup>
import { ref, onBeforeUnmount } from 'vue'
import { Activity, RefreshCw, ChevronDown } from '@lucide/vue'
const props = defineProps({ api: Function, events: Object })
const data = ref(null), busy = ref(false), error = ref(''), checked = ref('')
let request = 0
const count = value => Number(value || 0).toLocaleString('zh-CN')
const delay = value => value == null ? '—' : value < 60 ? value + ' 秒' : (value / 60).toFixed(1) + ' 分钟'
const rate = row => row.sent + row.failed ? (100 * row.sent / (row.sent + row.failed)).toFixed(1) + '%' : '—'
async function refresh() {
  const current = ++request
  busy.value = true
  error.value = ''
  try {
    const result = await props.api('/api/admin/traffic/delivery-health')
    if (request !== current) return
    data.value = result
    checked.value = new Date().toLocaleTimeString('zh-CN', {hour12:false, timeZone:'Etc/GMT+7'})
  } catch (e) {
    if (request === current) error.value = e.message || '暂时无法读取回传队列'
  } finally {
    if (request === current) busy.value = false
  }
}
onBeforeUnmount(() => request++)
</script>

<template>
  <details class="delivery-health" @toggle="if ($event.target.open) refresh()">
    <summary><Activity :size="17"/>回传队列<span>当前站点 · 全部链接</span><ChevronDown :size="16"/></summary>
    <div class="dh-actions">
      <span v-if="data">{{ !data.queueEnabled ? '队列已停止' : !data.deliveryEnabled ? '发送已暂停' : '回传已启用' }} · 每轮最多 {{ data.batch }} 条 · {{ checked }} UTC−7</span>
      <span v-else role="status">{{ busy ? '正在读取队列…' : '未读取队列' }}</span>
      <button type="button" class="admin-secondary" :disabled="busy" @click="refresh"><RefreshCw :size="14"/>刷新队列</button>
    </div>
    <p v-if="error" role="alert">{{ error }}</p>
    <template v-if="data">
      <dl>
        <div><dt>排队总数</dt><dd>{{ count(data.queued) }}</dd></div>
        <div><dt>已到发送时间</dt><dd>{{ count(data.due) }}</dd></div>
        <div><dt>待重试</dt><dd>{{ count(data.retries) }}</dd></div>
        <div><dt>发送中</dt><dd>{{ count(data.sending) }}</dd></div>
        <div><dt>最长到期等待</dt><dd>{{ delay(data.oldestSeconds) }}</dd></div>
      </dl>
      <p class="admin-hint">待重试计入排队总数，含未到重试时间的任务。下表取最新 1,000 条任务，接收率仅统计已接收与最终失败的任务，平均耗时从事件发生算至平台接收。</p>
      <div v-if="data.groups?.length" class="table-wrap">
        <table><thead><tr><th>平台</th><th>事件</th><th>样本</th><th>已接收</th><th>失败</th><th>重试中</th><th>接收率</th><th>平均耗时</th></tr></thead>
          <tbody><tr v-for="g in data.groups" :key="g.platform + '/' + g.eventName">
            <td>{{ g.platform }}</td><td>{{ events[g.eventName] || g.eventName }}</td><td>{{ count(g.samples) }}</td>
            <td>{{ count(g.sent) }}</td><td>{{ count(g.failed) }}</td><td>{{ count(g.retrying) }}</td><td>{{ rate(g) }}</td><td>{{ delay(g.meanSeconds) }}</td>
          </tr></tbody>
        </table>
      </div>
      <p v-else class="admin-hint">本站暂无回传任务。</p>
    </template>
  </details>
</template>

<style scoped>
.delivery-health { min-width:0; margin:0 0 18px; border:1px solid var(--line); border-radius:12px; padding:0 14px; color:var(--ink) }
.delivery-health summary, .dh-actions { display:flex; align-items:center; flex-wrap:wrap; gap:9px; padding:13px 0 }
.delivery-health summary { list-style:none; cursor:pointer; font-weight:700; font-size:14px }
.delivery-health summary::-webkit-details-marker { display:none }
.delivery-health summary span,.dh-actions,.delivery-health dt { color:var(--muted); font-weight:400; font-size:12px }
.delivery-health summary svg:last-child { margin-left:auto }
.delivery-health[open] summary svg:last-child { transform:rotate(180deg) }
.dh-actions { border-top:1px solid var(--line); justify-content:space-between }
.delivery-health dl { display:grid; grid-template-columns:repeat(auto-fit,minmax(min(100%,126px),1fr)); gap:8px; margin:0 0 12px }
.delivery-health dl div { padding:12px; background:color-mix(in srgb, currentColor 5%, transparent); border-radius:9px }
.delivery-health dd { margin:6px 0 0; font-weight:700; font-size:18px; font-variant-numeric:tabular-nums }
.delivery-health .table-wrap { overflow:auto; margin:12px 0 }
.delivery-health table { min-width:690px; width:100%; white-space:nowrap }
</style>
