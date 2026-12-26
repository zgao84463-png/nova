<script setup>
import StudioDialog from './StudioDialog.vue'
import { ShieldCheck, RefreshCw, Info, ChartColumn, ListFilter } from '@lucide/vue'
import { onMounted, reactive, ref } from 'vue'
import AdminDateRange from './AdminDateRange.vue'
import AdminPagination from './AdminPagination.vue'
import MarketingChart from './MarketingChart.vue'
import { adminDate, adminRange, ADMIN_TIME_LABEL } from './admin-time.js'
import { BOT_KINDS, BOT_ACTIONS, botActionLabel, botCard, botKindLabel, botQuery, formatCount } from './bot-traffic.js'
const props = defineProps({ api: Function, detailFilter: Object })
const range = reactive(adminRange(30))
const filters = reactive({ ...adminRange(7), kind: '', ip: '', q: '', path: '', ...props.detailFilter })
const summary = ref(null), rows = ref({ items: [], page: 1, size: 20, total: 0 })
const summaryBusy = ref(false), busy = ref(false), error = ref('')
const periods = [['today', '今日'], ['last7', '近 7 天'], ['last30', '近 30 天'], ['range', '所选范围']]
async function loadSummary() {
  if (summaryBusy.value) return
  summaryBusy.value = true; error.value = ''
  try { summary.value = await props.api('/api/admin/bot-traffic/summary?' + new URLSearchParams({ from: range.from, to: range.to })) }
  catch (e) { error.value = e.message } finally { summaryBusy.value = false }
}
async function load(page = 1, size = rows.value.size) {
  if (busy.value) return
  busy.value = true; error.value = ''
  try { rows.value = await props.api('/api/admin/bot-traffic?' + botQuery(filters, page, size)) }
  catch (e) { error.value = e.message } finally { busy.value = false }
}
const drilldown=ref(null)
function drill(key,value) {
  drilldown.value={ from:range.from, to:range.to, [key]:value }
}
function refresh() { loadSummary(); load(rows.value.page) }
onMounted(() => { if(!props.detailFilter) loadSummary(); load() })
</script>
<template>
  <section class="admin-card bot-traffic">
    <template v-if="!detailFilter">
    <div class="section-head">
      <div>
        <h2><ShieldCheck :size="18"/>机器人拦截</h2>
        <details class="bot-rules"><summary><Info :size="15"/>查看判定规则</summary><p class="admin-hint">记录 Meta（Facebook）机器人流量的每次判定：<b>meta-externalagent（AI 抓取）</b>与<b>冒充 Meta 爬虫</b>（自称 facebookexternalhit 等但 IP 不在 Meta 网段）直接返回 403；<b>真 Meta 爬虫</b>（广告审核、链接预览）正常放行，但不计入访问、注册、ROI 统计，也不回传像素 / CAPI。FB / Instagram 内置浏览器是真人，不会出现在这里。时间按 {{ ADMIN_TIME_LABEL }} 显示。</p></details>
      </div>
      <div class="bot-actions"><button class="admin-secondary" :disabled="busy || summaryBusy" @click="refresh"><RefreshCw :size="15"/>刷新</button></div>
    </div>
    <p v-if="error" class="bot-error" role="alert">{{ error }}</p>

    <form class="bot-filters" @submit.prevent="loadSummary">
      <AdminDateRange v-model:from="range.from" v-model:to="range.to" :label="`趋势与排行日期（${ADMIN_TIME_LABEL}）`" :max-days="366" :disabled="summaryBusy" />
      <button class="admin-primary" :disabled="summaryBusy">{{ summaryBusy ? '查询中…' : '查询' }}</button>
    </form>

    <div class="bot-cards">
      <article v-for="[key, name] in periods" :key="key" class="bot-card">
        <h3>{{ name }}<small v-if="key === 'range' && summary">{{ summary.from }} 至 {{ summary.to }}</small></h3>
        <template v-if="summary">
          <p class="bot-total">{{ formatCount(botCard(summary[key]).total) }}<span>次判定</span></p>
          <div class="bot-split" aria-hidden="true">
            <i v-for="kind in ['blocked','allowed']" :key="kind" :class="kind" :style="{flexGrow:botCard(summary[key])[kind]}"/>
          </div>
          <p class="bot-blocked">已拦截 {{ formatCount(botCard(summary[key]).blocked) }}<small>AI 抓取 {{ formatCount(botCard(summary[key]).agent) }} · 冒充爬虫 {{ formatCount(botCard(summary[key]).fake) }}</small></p>
          <p class="bot-allowed">放行不计统计 {{ formatCount(botCard(summary[key]).allowed) }}<small>真爬虫 {{ formatCount(botCard(summary[key]).verified) }}<template v-if="botCard(summary[key]).unverified"> · 未验证 {{ formatCount(botCard(summary[key]).unverified) }}</template></small></p>
        </template>
        <p v-else class="admin-hint">{{ summaryBusy ? '正在加载…' : '暂无数据' }}</p>
      </article>
    </div>

    <div class="bot-charts" v-if="summary">
      <div><h3><ChartColumn :size="17"/>每日拦截（403）</h3><MarketingChart :rows="summary.trend" field="blocked" label="每日拦截次数" count color="#c2455a" /></div>
      <div><h3><ChartColumn :size="17"/>每日放行（真爬虫，不计统计）</h3><MarketingChart :rows="summary.trend" field="allowed" label="每日放行次数" count color="#099b85" /></div>
    </div>

    <div class="bot-tops" v-if="summary">
      <div class="table-wrap"><h3>Top IP</h3><table><thead><tr><th>IP / 国家</th><th>次数</th><th>拦截 / 放行</th><th>最近</th></tr></thead><tbody>
        <tr v-for="row in summary.topIps" :key="row.ip"><td><button type="button" class="bot-link" aria-haspopup="dialog" @click="drill('ip', row.ip)">{{ row.ip || '未知' }}</button><small>{{ row.country || '国家未知' }}</small></td><td>{{ formatCount(row.total) }}</td><td>{{ formatCount(row.blocked) }} / {{ formatCount(row.allowed) }}</td><td>{{ adminDate(row.last_at) }}</td></tr>
        <tr v-if="!summary.topIps.length"><td colspan="4">暂无记录</td></tr>
      </tbody></table></div>
      <div class="table-wrap"><h3>Top User-Agent</h3><table><thead><tr><th>User-Agent</th><th>次数</th><th>拦截 / 放行</th></tr></thead><tbody>
        <tr v-for="row in summary.topUas" :key="row.ua"><td class="bot-ua"><button type="button" class="bot-link" aria-haspopup="dialog" @click="drill('q', row.ua)">{{ row.ua || '（空）' }}</button></td><td>{{ formatCount(row.total) }}</td><td>{{ formatCount(row.blocked) }} / {{ formatCount(row.allowed) }}</td></tr>
        <tr v-if="!summary.topUas.length"><td colspan="3">暂无记录</td></tr>
      </tbody></table></div>
      <div class="table-wrap"><h3>Top 路径</h3><table><thead><tr><th>路径</th><th>次数</th><th>拦截 / 放行</th></tr></thead><tbody>
        <tr v-for="row in summary.topPaths" :key="row.path"><td class="bot-ua"><button type="button" class="bot-link" aria-haspopup="dialog" @click="drill('path', row.path)">{{ row.path || '/' }}</button></td><td>{{ formatCount(row.total) }}</td><td>{{ formatCount(row.blocked) }} / {{ formatCount(row.allowed) }}</td></tr>
        <tr v-if="!summary.topPaths.length"><td colspan="3">暂无记录</td></tr>
      </tbody></table></div>
    </div>

    <StudioDialog v-if="drilldown" size="full" stable title="机器人判定明细"
      :subtitle="drilldown.ip || drilldown.q || drilldown.path" @close="drilldown=null">
      <AdminBotTraffic :api="api" :detail-filter="drilldown" />
    </StudioDialog>
    </template>
    <p v-if="detailFilter && error" role="alert" class="bot-error">{{ error }}</p>
    <h3 v-if="!detailFilter" class="bot-detail-title"><ListFilter :size="17"/>判定明细</h3>
    <form class="bot-filters" @submit.prevent="load()">
      <AdminDateRange v-model:from="filters.from" v-model:to="filters.to" :label="`判定日期（${ADMIN_TIME_LABEL}）`" :max-days="366" :disabled="busy" />
      <label>类型<select v-model="filters.kind"><option value="">全部类型</option><option v-for="(name, key) in BOT_ACTIONS" :key="key" :value="key">{{ name }}</option><option v-for="(item, key) in BOT_KINDS" :key="key" :value="key">{{ item.label }}</option></select></label>
      <label>IP<input v-model.trim="filters.ip" maxlength="64" placeholder="IP 或前缀，如 69.171." /></label>
      <label>UA 关键词<input v-model.trim="filters.q" maxlength="200" placeholder="如 facebookexternalhit" /></label>
      <label>路径前缀<input v-model.trim="filters.path" maxlength="200" placeholder="如 /api/" /></label>
      <button class="admin-primary" :disabled="busy">{{ busy ? '查询中…' : '查询' }}</button>
    </form>
    <div class="table-wrap"><table class="bot-table"><thead><tr><th>时间（{{ ADMIN_TIME_LABEL }}）</th><th>结果 / 类型</th><th>IP / 国家</th><th>请求</th><th>状态码</th><th>User-Agent</th></tr></thead><tbody>
      <tr v-for="row in rows.items" :key="row.id">
        <td>{{ adminDate(row.created_at) }}</td>
        <td><span :class="row.action === 'BLOCKED' ? 'bot-blocked' : 'bot-allowed'">{{ botActionLabel(row.action) }}</span><small>{{ botKindLabel(row.kind) }}</small></td>
        <td>{{ row.ip || '未知' }}<small>{{ row.country || '国家未知' }}</small></td>
        <td><code>{{ row.method }}</code> {{ row.path }}<small v-if="row.host">{{ row.host }}</small></td>
        <td>{{ row.status || '—' }}</td>
        <td class="bot-ua">{{ row.ua || '（空）' }}</td>
      </tr>
      <tr v-if="!rows.items.length"><td colspan="6">{{ busy ? '正在加载…' : '此条件下暂无判定记录' }}</td></tr>
    </tbody></table></div>
    <AdminPagination :page="rows.page" :size="rows.size" :total="rows.total" :busy="busy" @update:page="load($event)" @update:size="load(1, $event)" />
    <p class="admin-hint" v-if="summary">从功能上线后开始记录，保留 {{ summary.retentionDays }} 天后自动清理。国家取自 Cloudflare 的 CF-IPCountry，仅供参考，不参与判定。<template v-if="summary.dropped || summary.writeFailures"> 因流量过大或写库失败未记录 {{ formatCount(Number(summary.dropped) + Number(summary.writeFailures)) }} 条（自服务启动起），拦截本身不受影响。</template></p>
  </section>
</template>
<style scoped>
.bot-traffic{min-width:0;container:bot / inline-size;font-variant-numeric:tabular-nums}
.bot-traffic h2,.bot-charts h3,.bot-detail-title,.bot-actions button,.bot-rules summary{display:flex;align-items:center;gap:7px}
.bot-traffic h2 svg,.bot-charts h3 svg,.bot-detail-title svg,.bot-rules summary{color:var(--ui-accent)}
.bot-traffic .section-head{align-items:flex-start;flex-wrap:wrap}
.bot-rules summary{font-size:13px;margin-top:8px;cursor:pointer;width:fit-content}
.bot-actions button{white-space:nowrap}
.bot-error{color:var(--night-danger,#b62448)}
.bot-cards{display:grid;grid-template-columns:repeat(4,minmax(0,1fr));row-gap:18px;margin:20px 0;padding:20px 0;border-block:1px solid var(--ui-line)}
.bot-traffic .bot-card{border:0;border-left:1px solid var(--ui-line);border-radius:0;box-shadow:none;padding:0 clamp(13px,2cqi,30px);min-width:0;overflow-wrap:anywhere}
.bot-traffic .bot-card:first-child{border-left:0;padding-left:0}
.bot-traffic .bot-card:last-child{padding-right:0}
.bot-card h3{display:flex;flex-wrap:wrap;align-items:baseline;gap:4px 9px;margin:0 0 7px;font-size:15px;color:var(--ui-ink)}
.bot-card h3 small{font-size:12px;font-weight:400}
.bot-card p{margin:8px 0 0}
.bot-card small{display:block;font-size:12px;color:var(--ui-muted);margin-top:2px;line-height:1.6}
.bot-total{font-size:clamp(24px,2.1cqi,30px);font-weight:650;color:var(--ui-ink)}
.bot-total span{font-size:13px;color:var(--ui-muted);margin-left:6px;font-weight:400}
.bot-split{display:flex;overflow:hidden;background:var(--ui-wash);height:7px;border-radius:7px;margin:13px 0}
.bot-split .blocked{background:var(--night-danger,#d95469)}
.bot-split .allowed{background:var(--night-success,#099b85)}
.bot-blocked{color:var(--night-danger,#b22a42)}
.bot-allowed{color:var(--night-success,#067460)}
.bot-filters{display:flex;flex-wrap:wrap;align-items:end;gap:12px;margin:16px 0}
.bot-filters label{display:grid;gap:6px;font-size:13px;color:var(--ui-muted);flex:1 1 145px;min-width:0}
.bot-filters label input,.bot-filters label select{font:inherit;min-width:0;margin:0;height:38px;border:1px solid var(--ui-line);border-radius:9px;background:var(--ui-paper);color:var(--ui-ink);padding:8px 10px}
.bot-charts,.bot-tops{display:grid;gap:16px}
.bot-charts{grid-template-columns:repeat(auto-fit,minmax(min(100%,380px),1fr))}
.bot-tops{grid-template-columns:repeat(auto-fit,minmax(min(100%,320px),1fr));margin-top:14px}
.bot-charts>div,.bot-tops>div{min-width:0}
.bot-charts h3,.bot-tops h3,.bot-detail-title{font-size:16px;color:var(--ui-ink);margin:12px 0}
.bot-detail-title{border-top:1px solid var(--ui-line);padding-top:20px;margin-top:24px}
.bot-tops table{width:100%;font-size:14px}
.bot-traffic td{vertical-align:top;overflow-wrap:anywhere}
.bot-traffic td small{display:block;margin-top:4px;color:var(--ui-muted);font-size:13px}
.bot-table{min-width:1100px;font-size:14px}
.bot-ua{max-width:420px;font-size:13px;color:var(--ui-muted)}
.bot-link{background:none;border:0;padding:0;color:var(--ui-accent);cursor:pointer;font:inherit;text-align:left;overflow-wrap:anywhere}
.bot-link:hover{text-decoration:underline}
@container bot (max-width:900px){
 .bot-cards{grid-template-columns:repeat(2,minmax(0,1fr))}
 .bot-traffic .bot-card:nth-child(odd){padding-left:0;border-left:0}
}
@container bot (max-width:460px){
 .bot-cards{grid-template-columns:1fr}
 .bot-traffic .bot-card{padding:0 0 13px;border:0;border-bottom:1px solid var(--ui-line);display:grid;gap:8px;grid-template-columns:1fr 1fr;align-items:center}
 .bot-traffic .bot-card:last-child{border-bottom:0;padding-bottom:0}
 .bot-card h3,.bot-card p{margin:0}
 .bot-card .bot-total{text-align:right}
 .bot-split{grid-column:1/-1;margin:3px 0}
 .bot-filters button,.bot-filters label,.bot-filters :deep(.admin-date-range){width:100%;flex-basis:100%}
}
</style>
