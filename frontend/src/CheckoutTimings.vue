<script setup>
import { ref, onBeforeUnmount } from 'vue'
import { Timer, RefreshCw } from '@lucide/vue'
import StudioDialog from './StudioDialog.vue'
const props = defineProps({ api: Function })
const opened = ref(false), test = ref(false), data = ref(null), busy = ref(false), error = ref('')
const metrics = [
  ['total','收银台总耗时','含同一订单并发等待、业务检查、平台请求和会话保存。'],
  ['provider','支付平台等待','同一次打开收银台期间，所有 Stripe 请求的累计时间。'],
  ['commit','会话入库','最终事务的连接、等待行锁、检查和写入耗时。']
]
const latency = n => n == null ? '—' : n >= 1000 ? (n / 1000).toFixed(2) + ' 秒' : n + ' 毫秒'
let controller
function close() {
  controller?.abort()
  opened.value = false
}
async function load() {
  controller?.abort()
  const req = controller = new AbortController()
  opened.value = true
  busy.value = true
  error.value = ''
  data.value = null
  try {
    const res = await props.api('/api/admin/orders/checkout-timings?test=' + test.value, {signal:req.signal})
    if (!req.signal.aborted) data.value = res
  } catch (e) {
    if (!req.signal.aborted) error.value = e.message || '读取收银台耗时失败'
  } finally {
    if (!req.signal.aborted) busy.value = false
  }
}
onBeforeUnmount(close)
</script>

<template>
  <button type="button" class="admin-secondary" @click="load"><Timer :size="15"/>收银台耗时</button>
  <StudioDialog v-if="opened" title="收银台耗时" size="medium" :error="error" @close="close">
    <div class="timings">
      <div class="timing-controls">
        <select v-model="test" aria-label="收银台环境" @change="load">
          <option :value="false">正式环境</option><option :value="true">测试环境</option>
        </select>
        <button class="admin-secondary" type="button" :disabled="busy" @click="load"><RefreshCw :size="14"/>刷新</button>
      </div>
      <p>本站当前服务进程近 30 分钟的请求，最多保留 512 次，重启后重新统计。独立于订单页筛选条件。</p>
      <p v-if="busy" role="status">正在读取…</p>
      <template v-else-if="data?.count">
        <h3>请求 {{ data.count }} 次 · 未能打开 {{ data.failed }} 次</h3>
        <section v-for="[key,title,hint] in metrics" :key="key">
          <h4>{{ title }} <small>{{ data[key].count }} 次</small></h4>
          <div class="timing-values">
            <span>中位数 <b>{{ latency(data[key].p50) }}</b></span>
            <span>P95 <b>{{ latency(data[key].p95) }}</b></span>
          </div>
          <p>{{ hint }}</p>
        </section>
        <p>P95 表示约 95% 的请求耗时不超过该值。各阶段只统计进入该阶段的请求，分位数不能相加。未能打开包含取消、超时等情况，不等同于付款失败。</p>
      </template>
      <p v-else-if="!error">这个环境近 30 分钟暂无收银台请求。</p>
    </div>
  </StudioDialog>
</template>

<style scoped>
.timing-controls,.timing-values,.timings h4 { display:flex; gap:12px; align-items:center; flex-wrap:wrap; justify-content:space-between }
.timings section { border:1px solid var(--ui-line,var(--line)); border-radius:12px; padding:14px; margin:10px 0 }
.timings h3,.timings h4 { font-size:14px; margin:12px 0 }
.timings h4 { margin-top:0 }
.timings p,.timings small { color:var(--ui-muted,var(--muted)); font-size:12px; line-height:1.7; margin:8px 0 0; font-weight:400 }
.timing-values { font-size:13px; font-variant-numeric:tabular-nums }
.timing-values b { font-size:17px; display:block; margin-top:5px }
</style>
