<script setup>
import { ref, onBeforeUnmount } from 'vue'
import { Activity, RefreshCw, ChevronDown } from '@lucide/vue'
const props = defineProps({ api: Function, events: Object })
const data = ref(null), busy = ref(false), error = ref(''), checked = ref('')
let request = 0
const count = value => Number(value || 0).toLocaleString('zh-CN')
const delay = value => value == null ? '—' : value < 60 ? value + ' 秒' : (value / 60).toFixed(1) + ' 分钟'
const rate = row => {
  const total = Number(row.sent) + Number(row.failed)
  return total ? (100 * row.sent / total).toFixed(1) + '%' : '—'
}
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
  <details class="delivery-health" @toggle="$event.target.open && refresh()">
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
        <div><dt>到期待发</dt><dd>{{ count(data.due) }}</dd></div>
        <div><dt>待重试</dt><dd>{{ count(data.retries) }}</dd></div>
        <div><dt>发送中</dt><dd>{{ count(data.sending) }}</dd></div>
        <div><dt>最久已等</dt><dd>{{ delay(data.oldestSeconds) }}</dd></div>
      </dl>
      <p class="admin-hint">待重试计入排队总数，含未到重试时间的任务。下表取最新 1,000 条任务，接收率仅统计已接收与最终失败的任务，平均耗时从事件发生算至平台接收。</p>
      <div v-if="data.groups?.length" class="table-wrap">
        <table><thead><tr><th>平台</th><th>事件</th><th>样本</th><th>已接收</th><th>失败</th><th>重试中</th><th>接收率</th><th>平均耗时</th></tr></thead>
          <tbody><tr v-for="g in data.groups" :key="g.platform + '/' + g.eventName">
            <td>{{ ({facebook:"Facebook",tiktok:"TikTok",google:"Google"})[g.platform] || g.platform }}</td><td>{{ events[g.eventName] || g.eventName }}</td><td data-label="样本">{{ count(g.samples) }}</td>
            <td data-label="已接收">{{ count(g.sent) }}</td><td data-label="失败">{{ count(g.failed) }}</td><td data-label="重试中">{{ count(g.retrying) }}</td><td data-label="接收率">{{ rate(g) }}</td><td data-label="平均耗时">{{ delay(g.meanSeconds) }}</td>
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
@media(max-width:620px) {
  .delivery-health { padding-inline:10px }
  .delivery-health dl { grid-template-columns:repeat(2,minmax(0,1fr)) }
  .delivery-health dl div { padding:10px }
  .delivery-health dl div:last-child { grid-column:1/-1;display:flex;align-items:center;justify-content:space-between }
  .delivery-health dl div:last-child dd { margin:0 }
  .delivery-health .table-wrap { border:0 }
  .delivery-health table { display:block; min-width:0; white-space:normal }
  .delivery-health thead { display:none }
  .delivery-health tbody { display:grid; gap:8px }
  .delivery-health tr { display:grid;grid-template-columns:repeat(2,minmax(0,1fr));border:1px solid var(--line);border-radius:10px;overflow:hidden }
  .delivery-health td { display:block; padding:8px 10px; text-align:left; font-weight:600; white-space:normal; overflow-wrap:anywhere }
  .delivery-health td:nth-child(-n+2) { background:color-mix(in srgb,currentColor 5%,transparent) }
  .delivery-health td[data-label]::before { content:attr(data-label);display:block;color:var(--muted);font-weight:400;font-size:11px }
}
</style>
