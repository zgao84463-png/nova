<script setup>
import { metricTone, roiTone } from './admin-metrics.js'
import StudioTableFocus from './StudioTableFocus.vue'
import { Download, ChartColumn } from '@lucide/vue' 
import { onUnmounted, ref, watch } from 'vue'
import AdminPagination from './AdminPagination.vue'
import { adminDay, adminDate } from './admin-time.js'
import { usePaymentAccess } from './staff-access.js'
import { useOperatorPermission } from './operator-permissions.js'

const props = defineProps({ api: Function, query: Object, exporting: Boolean, daily: Object, readOnly: Boolean, entryDisabled: Boolean })
const emit = defineEmits(['edit','export'])
const can = useOperatorPermission()
const { isAdmin } = usePaymentAccess()
const data = ref(null), loading = ref(false), error = ref(''), page = ref(1), size = ref(10)
let version = 0
const params = q => new URLSearchParams(Object.entries(q).filter(([, v]) => v !== '' && v != null))
const rate = new Intl.NumberFormat('zh-CN', { style: 'percent', maximumFractionDigits: 2 })
const percent = value => value == null ? '—' : rate.format(value)
const stateLabel = row => ({ TODAY: '今日统计中', MISSING: '历史未录', PARTIAL: '部分未录', ZERO: '已确认零消耗' }[row.spendState])
const amounts = new Intl.NumberFormat('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 })
const money = value => amounts.format(Number(value || 0) / 100)
const label = () => '当日 ROI'
let target
async function load(next = 1, limit = size.value) {
  target = { next, limit }
  const current = ++version; loading.value = true; error.value = ''
  try {
    if (props.daily) {
      size.value = limit
      const items = props.daily.items
      const currentPage = Math.max(1, Math.min(next, Math.ceil(items.length / size.value)))
      const start = (currentPage - 1) * size.value
      data.value = { ...props.daily, page: currentPage, pageSize: size.value, items: items.slice(start, start + size.value) }
      page.value = currentPage
      return
    }
    const result = await props.api('/api/admin/marketing/roi-summary?' + params({ ...props.query, page: next, size: limit }))
    if (current === version) { data.value = result; page.value = result.page; size.value = limit }
  } catch (e) { if (current === version) {
      if ([401,403].includes(e.status)) data.value = null
      error.value = e.status ? e.message : '无法刷新汇总，请检查网络后重试。'
    } }
  finally { if (current === version) loading.value = false }
}
// The main report may replace an expired snapshot while the user is reading a
// different daily page. Its transport mode and sort do not change the daily filters.
function sameSelection(next, previous) {
  if (!previous) return false
  return ['from','to','currency','dimension','operatorId','accountId','dramaId','resourceId','exactResource']
    .every(key => String(next[key] ?? '') === String(previous[key] ?? ''))
}
watch(() => props.query, (next, previous) => {
  const keepPage = props.daily && sameSelection(next, previous)
  if (!keepPage) data.value = null
  // load() clamps the requested page against the fresh result (including empty days).
  void load(keepPage ? page.value : 1)
}, { immediate: true })
onUnmounted(() => { version++ })
</script>

<template>
  <section class="roi-summary" :aria-busy="loading" aria-label="ROI 汇总数据">
    <StudioTableFocus title="ROI 汇总数据" :subtitle="data ? data.from+' 至 '+data.to+' · UTC−7 · '+data.currency : ''" :page="page" :disabled="!data">
    <template #heading><div class="roi-heading"><div><h3><ChartColumn :size="18" />ROI 汇总数据</h3><p>按支付日期汇总 · <template v-if="data">{{ data.from }} — {{ data.to }} · {{ data.currency }} · </template>UTC−7<template v-if="data?.historyAsOf"> · 历史到账汇总于 {{ adminDate(data.historyAsOf) }}</template></p></div><button v-if="can('marketing.export')" :disabled="!data || loading || readOnly || !!error || exporting" @click="emit('export')"><Download :size="15" />{{ exporting ? '导出中…' : '导出 ROI 汇总' }}</button></div></template>
    <p v-if="error" class="roi-error" role="alert">{{ error }} <button @click="load(target.next, target.limit)">重试</button></p>
    <div v-if="data" class="roi-scroll" :class="{ 'roi-loading': loading }" tabindex="0" role="region" aria-label="ROI 回报率与回款明细，可横向滚动">
      <table>
        <thead><tr><th class="roi-date">统计日期</th><th data-metric="spend">账户消耗</th><th data-metric="people">新增客户</th><th data-metric="rate" v-for="n in data.days" :key="n" :title="!isAdmin ? '当日主动充值到账 / 当日账户消耗' : '当日实际到账充值（不含自动续订）/ 当日账户消耗'">{{ label(n) }}<small>{{ !isAdmin ? '仅主动充值' : '不含续订' }}</small></th><th v-if="can('marketing.entry')">修改消耗</th></tr></thead>
        <tbody>
          <tr v-for="row in data.items" :key="row.day"><th class="roi-date" scope="row">{{ row.day }}</th><td class="roi-spend" :data-metric="metricTone('spend',row.spendRecorded === false ? null : row.spendMinor)">{{ row.spendRecorded===false?'—':money(row.spendMinor) }}</td><td :data-metric="metricTone('people',row.customers)">{{ row.customers.toLocaleString() }}</td><td v-for="cell in row.windows" :key="cell.dayIndex"><div class="roi-cell" :class="{ pending: !cell.mature }"><strong class="roi-rate" :data-metric="cell.mature === false ? 'muted' : roiTone(cell.roi)">{{ percent(cell.roi) }}</strong><span class="roi-revenue" :data-metric="metricTone('income',cell.revenueMinor)">{{ money(cell.revenueMinor) }}</span><small v-if="stateLabel(row)">{{ stateLabel(row) }}</small>
            <small v-if="row.spendState === 'PARTIAL'">已核对到账 {{ money(cell.checkedRevenueMinor) }}</small></div></td><td v-if="can('marketing.entry')"><button v-if="row.day < adminDay() && row.spendState !== 'TODAY' && String(query.operatorId) !== '0'" :disabled="entryDisabled || readOnly || !!error" @click="emit('edit', {day:row.day})">{{ row.spendRecorded===false || row.spendState === 'PARTIAL'?'补录消耗':'修改消耗' }}</button><span v-else>—</span></td></tr>
          <tr v-if="!data.items.length"><td :colspan="data.days.length + (can('marketing.entry') ? 4 : 3)" class="roi-empty">{{ can('marketing.entry') ? '暂无批次数据，录入消耗后即可查看汇总。' : '暂无批次数据，请核对日期和筛选条件。' }}</td></tr>
        </tbody>
        <tfoot v-if="data.total"><tr><th class="roi-date" scope="row">筛选合计<small>ROI 仅计已核对</small></th><td class="roi-spend" :data-metric="metricTone('spend',data.summary.spendMinor)">{{ money(data.summary.spendMinor) }}</td><td :data-metric="metricTone('people',data.summary.customers)">{{ data.summary.customers.toLocaleString() }}</td><td v-for="cell in data.summary.windows" :key="cell.dayIndex"><div class="roi-cell" :title="`计算消耗 ${money(cell.spendMinor)} ${data.currency}；已核对 ${cell.matureBatches} 天，缺项 ${cell.missingDays} 天，统计中 ${cell.pendingBatches} 天`"><strong class="roi-rate" :data-metric="cell.mature === false ? 'muted' : roiTone(cell.roi)">{{ percent(cell.roi) }}</strong><span class="roi-revenue" :data-metric="metricTone('income',cell.checkedRevenueMinor)">{{ money(cell.checkedRevenueMinor) }}</span>
          <small>已核对 {{ cell.matureBatches }} 天</small>
          <small v-if="cell.missingDays">有缺项 {{ cell.missingDays }} 天</small></div></td><td v-if="can('marketing.entry')">—</td></tr></tfoot>
      </table>
    </div>
    <p v-else-if="loading" class="roi-empty" role="status">正在加载 ROI 汇总…</p>
    <AdminPagination v-if="data" :page="page" :size="size" :total="data.total" :busy="loading" @update:page="load($event)" @update:size="load(1, $event)" />
    </StudioTableFocus>
    <p v-if="data" class="roi-note">{{ data.note }}</p>
  </section>
</template>

<style scoped>
.roi-summary{min-width:0;padding:var(--mk-pad);background:var(--mk-paper);border:1px solid var(--mk-line);border-radius:16px;color:var(--mk-ink)}
.roi-heading,.roi-heading h3,.roi-summary button{display:flex;align-items:center;gap:8px}
.roi-heading{justify-content:space-between;margin-bottom:16px;flex-wrap:wrap}
.roi-heading h3{font-size:17px;margin:0 0 4px}
.roi-heading svg{color:var(--mk-accent)}
.roi-heading p,.roi-note{font-size:13px;color:var(--mk-muted);line-height:1.6;margin:0}
.roi-summary button{padding:8px 12px;border:1px solid var(--mk-line);border-radius:9px;font:inherit;color:var(--mk-accent);background:var(--mk-paper);cursor:pointer;display:inline-flex}
.roi-summary button:hover:not(:disabled){background:var(--indigo-2);border-color:var(--indigo-7)}
.roi-summary button:disabled{opacity:.5;cursor:default}
.roi-scroll{max-width:100%;overflow:auto;border:1px solid var(--mk-line);border-radius:10px;position:relative;max-height:min(66vh,670px)}
.roi-loading{opacity:.55;pointer-events:none}
.roi-summary table{width:100%;min-width:580px;border-collapse:separate;border-spacing:0;white-space:nowrap;text-align:right;font-size:14px}
.roi-summary th,.roi-summary td{padding:10px 15px;border-bottom:1px solid var(--mk-line)}
.roi-summary thead th{color:var(--mk-muted);background:var(--mk-wash);font-weight:600;font-size:13px;position:sticky;top:0;z-index:2}
.roi-summary th small{display:block;font-weight:400;font-size:12px;color:var(--mk-muted);margin-top:3px}
.roi-summary .roi-date{position:sticky;left:0;background:var(--mk-paper);z-index:1;text-align:left;min-width:110px;font-weight:550;border-right:1px solid var(--mk-line)}
.roi-summary thead .roi-date{z-index:3;background:var(--mk-wash)}
.roi-spend{font-weight:600}
.roi-cell{display:grid;gap:3px;min-width:90px;justify-items:end}
.roi-rate{color:var(--metric-ink);font-weight:650;font-size:16px}
.roi-revenue{color:var(--metric-ink);font-weight:550}
.roi-cell small{font-size:12px;color:var(--mk-muted)}
.roi-cell.pending small{color:var(--night-warning,#91540b)}
.roi-summary tfoot th,.roi-summary tfoot td{background:var(--mk-wash);border-bottom:0}
.roi-summary tbody tr:hover td,.roi-summary tbody tr:hover th{background:var(--indigo-2)}
.roi-summary td.roi-empty{text-align:center;padding:30px;color:var(--mk-muted)}
.roi-note{margin-top:14px}
.roi-error{color:var(--night-danger,#a2374a);background:var(--night-danger-soft,#fff0f1);padding:12px;border-radius:8px}
@container marketing (max-width:620px){
 .roi-summary th,.roi-summary td{padding:8px 10px}
 .roi-summary table,.roi-summary button{font-size:13px}
 .roi-summary .roi-date{min-width:92px}
 .roi-rate{font-size:14px}
}
</style>
