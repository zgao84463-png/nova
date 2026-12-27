<script setup>
import { computed, ref } from 'vue'
import { CircleAlert, ChevronDown, ChevronRight } from '@lucide/vue'
import { accountFailures, siteFailures, failureLabel, rate, problem, declineSources, failureSources, chargeReason, intentOutcomes } from './stripe-monitor.js'
import { metricTone } from './admin-metrics.js'
import { adminDate } from './admin-time.js'
import StripeInitialOrders from './StripeInitialOrders.vue'

const props = defineProps({ api:Function, range:Object, charges: Object, events: Array, confirmations: { type: Array, default: () => [] } })
const emit=defineEmits(['charges','inspecting'])
const drill=ref(false)
function inspectEvents(open) {
  drill.value=open
  emit('inspecting',open)
}
const stage = ref('all'), expanded = ref(false), stripeOnly = ref(false)
const account = computed(() => !!props.charges)
const sources = computed(() => failureSources(props.charges?.rows))
const tabs = computed(() => account.value
  ? [['all','按原因'],['outcomes','失败后结果'],['recent','最近失败']]
  : [['all','全部'],['initial','初始支付'],['renewal','续费'],['other','其他']])
const ranking = computed(() => account.value ? accountFailures(props.charges) :
  siteFailures(props.events, stage.value, stripeOnly.value ? [] : props.confirmations))
const outcomes = computed(() => stage.value === 'outcomes' ? intentOutcomes(props.charges) : null)
const outcomeColumns = [
  ['count','意图数','failedIntents','volume'],
  ['recovered','后续成功','recovered','income'],
  ['unrecovered','未见成功','unrecovered','warning']
]
const formErrors = computed(() => props.confirmations.filter(row => Number(row.formError)))
const formCount = computed(() => formErrors.value.reduce((n,row) => n+Number(row.events),0))
const showSources = computed(() => !account.value && ['initial','all'].includes(stage.value))
const recent = computed(() => props.charges?.rows?.filter(row => row.status === 'failed').slice(0,5) || [])
const limit = computed(() => account.value ? 4 : 8)
const reasons = computed(() => (outcomes.value || ranking.value).items)
const visible = computed(() => expanded.value ? reasons.value : reasons.value.slice(0,limit.value))
const outcomeRows = computed(() => [
  { label:'全部原因', count:outcomes.value.total, recovered:outcomes.value.recovered, unrecovered:outcomes.value.unrecovered },
  ...visible.value
])
const date = value => value ? adminDate(value).slice(5,16) : '—'
const title = computed(() => account.value ? '扣款失败' : 'Stripe 失败事件')
const hint = computed(() => outcomes.value ? '近 24 小时 · 每个支付意图仅计一次' :
  account.value ? '近 24 小时 · 按扣款尝试统计' :
  stage.value === 'other' ? '含结账超时、支付取消等事件' :
  ranking.value.browser ? '浏览器上报未核验。相同订单已有初始失败回调时，只统计回调。' : '按本站收到的回调统计，同一订单可有多次失败')
</script>

<template>
  <article class="sm-panel failure-panel">
    <h3><CircleAlert :size="17"/>{{ title }} <b :data-metric="ranking.total ? 'danger' : 'muted'">{{ charges?.error ? '—' : ranking.total }}<template v-if="outcomes && !charges?.error"> 次</template></b></h3>
    <p v-if="charges?.error" class="sm-empty">{{ problem(charges.error) }}</p>
    <template v-else>
      <div class="failure-tabs" :aria-label="title + '分类'" role="group">
        <button v-for="[key,label] in tabs" :key="key" type="button" :aria-pressed="stage===key" @click="stage=key;expanded=false">{{ label }}</button>
      </div>
      <div v-if="showSources" class="failure-origin">
        <span>Stripe 回调 {{ ranking.stripe }} 次<template v-if="!stripeOnly"> · 浏览器确认 {{ ranking.browser }} 次</template></span>
        <label><input v-model="stripeOnly" type="checkbox" @change="expanded=false"/>仅看回调</label>
      </div>
      <div class="failure-hint">
        <p>{{ hint }}</p>
        <button v-if="account && charges.rows?.length" type="button" class="failure-more drill-link" aria-haspopup="dialog"
          @click="emit('charges',{stage:'all'})">查看全部扣款明细<ChevronRight :size="14"/></button>
      </div>
      <div v-if="account && !outcomes && sources.length" class="failure-sources" aria-label="按失败来源查看">
        <button v-for="[key,count] of sources" :key="key" :class="key" type="button" aria-haspopup="dialog"
          @click="emit('charges',{source:key})">
          <span>{{ declineSources[key] }}</span><strong>{{ count }} 次</strong><ChevronRight :size="14"/>
        </button>
      </div>
      <button v-if="!account && ranking.total" type="button" class="failure-more drill-link"
        aria-haspopup="dialog" @click="inspectEvents(true)">逐单查看{{ ({all:'全部失败',initial:'初始支付',renewal:'续费',other:'其他事件'})[stage] }}详情</button>
      <StripeInitialOrders v-if="drill" :api="api" :range="range" :stripe-only="stripeOnly && showSources" :stage="stage" @close="inspectEvents(false)"/>
      <p v-if="!ranking.total" class="sm-empty">{{ stripeOnly && showSources ? '当前范围没有对应的 Stripe 失败回调' : '当前范围没有符合条件的失败记录' }}</p>
      <template v-else-if="outcomes">
        <template v-if="outcomes.total">
          <div class="outcome-rate">失败后成功占比 <strong :data-metric="metricTone('rate',outcomes.recovered)">{{ rate(outcomes.recovered,outcomes.total) }}</strong></div>
          <table class="outcome-table" aria-label="按首次失败原因统计支付意图">
            <thead><tr>
              <th scope="col">首次失败原因</th>
              <th v-for="[key,label] in outcomeColumns" :key="key" scope="col">{{ label }}</th>
            </tr></thead>
            <tbody>
              <tr v-for="item in outcomeRows" :key="item.code || ''">
                <th scope="row">{{ item.label || item.code }}<small v-if="item.code">{{ item.code }}</small></th>
                <td v-for="[key,label,metric,tone] in outcomeColumns" :key="key">
                  <button type="button" aria-haspopup="dialog" :disabled="!item[key]" :data-metric="metricTone(tone,item[key])"
                    :aria-label="(item.label || item.code)+' · '+label+' '+item[key]+' 笔'"
                    @click="emit('charges',item.code ? {metric,reason:item.code} : {metric})">{{ item[key] }}</button>
                </td>
              </tr>
            </tbody>
          </table>
          <p>仅统计已读记录。未见成功的支付意图仍可能在此后成功。<template v-if="outcomes.sameSecond">后续成功含 {{ outcomes.sameSecond }} 笔同秒记录，无法确定先后。</template></p>
        </template>
        <p v-else class="sm-empty">没有可关联支付意图的失败记录</p>
        <button v-if="outcomes.unlinked" type="button" class="failure-more" aria-haspopup="dialog"
          @click="emit('charges',{metric:'unlinkedFailures'})">另有 {{ outcomes.unlinked }} 次失败无法关联支付意图<ChevronRight :size="14"/></button>
      </template>
      <template v-else-if="stage==='recent'">
        <button v-for="(row,i) in recent" :key="row.detailRef || i" type="button" class="recent-row" aria-haspopup="dialog"
          @click="emit('charges',{reason:chargeReason(row),focus:row.detailRef})">
          <span>{{ failureLabel(chargeReason(row), charges.reasons?.[chargeReason(row)]) }}<small>{{ chargeReason(row) }}</small></span>
          <time>{{ date(row.created*1000) }} <ChevronRight :size="13"/></time>
        </button>
        <p>显示最近 {{ recent.length }} 笔 · UTC−7</p>
      </template>
      <template v-else>
        <div v-for="item in visible" :key="(item.browser?'browser:':'stripe:')+item.code" class="failure-item">
          <div class="reason-head">
            <button v-if="account" type="button" class="reason-link" aria-haspopup="dialog"
              :aria-label="'查看'+(item.label||item.code)+'的 '+item.count+' 次失败'" @click="emit('charges',{reason:item.code})">
              {{ item.label || '其他原因' }}<ChevronRight :size="14"/>
            </button>
            <strong v-else>{{ item.label || '其他原因' }}</strong><span>{{ item.count }} 次 · {{ rate(item.count, ranking.total) }}</span>
          </div>
          <div class="failure-track"><span :style="{width:(100*item.count/ranking.total)+'%'}"></span></div>
          <div class="reason-head"><small><em v-if="item.browser">浏览器上报</em>{{ item.code || '未提供失败码' }}</small><small>最近 {{ date(item.last) }}</small></div>
          <small v-if="item.counts && stage==='all'">初始支付 {{ item.counts.initial }} · 续费 {{ item.counts.renewal }} · 其他 {{ item.counts.other }}</small>
        </div>
      </template>
      <button v-if="stage!=='recent' && reasons.length > limit" type="button" class="failure-more" :aria-expanded="expanded" @click="expanded=!expanded">
        {{ expanded ? '收起' : '展开全部 ' + reasons.length + ' 种原因' }}<ChevronDown :size="15"/>
      </button>
      <details v-if="showSources && !stripeOnly && formCount" class="validation-reports">
        <summary>另有 {{ formCount }} 次表单校验错误，未计入失败次数</summary>
        <div v-for="f in formErrors" :key="f.failureCode" class="recent-row"><span>{{ f.reason }}</span><span>{{ f.events }} 次</span></div>
      </details>
    </template>
  </article>
</template>

<style scoped>
.failure-panel{min-width:0}
.failure-hint{display:flex;flex-wrap:wrap;align-items:center;justify-content:space-between;gap:2px 8px;margin:10px 0}
.failure-hint p,.failure-hint .drill-link{margin:0}
.failure-sources{display:flex;gap:7px;flex-wrap:wrap}
.failure-sources button{display:grid;grid-template-columns:1fr auto;align-items:center;gap:4px 2px;flex:1 1 84px;min-width:0;border:1px solid var(--ui-line);background:var(--ui-wash);border-radius:9px;padding:7px 8px;text-align:left;cursor:pointer;color:var(--ui-ink);font-size:12px}
.failure-sources button span{grid-column:1/-1}
.failure-sources strong{font-size:16px;font-weight:650;grid-column:1;color:var(--ui-accent)}
.failure-sources .blocked strong{color:var(--ui-warning)}
.failure-sources .issuer_declined strong{color:var(--ui-danger)}
.failure-sources svg{grid-column:2;grid-row:2;color:var(--ui-muted)}
.failure-sources button:hover,.failure-sources button:focus-visible{border-color:var(--ui-accent)}
.outcome-rate{display:flex;align-items:center;justify-content:space-between;gap:8px;padding:8px 10px;background:var(--ui-wash);border-radius:9px;font-size:13px}
.outcome-rate strong{font-size:18px;color:var(--metric-ink)}
.outcome-table{width:100%;border-collapse:collapse;margin-top:6px;font-size:13px;font-variant-numeric:tabular-nums}
.outcome-table th,.outcome-table td{text-align:center;padding:8px 2px;border-bottom:1px solid var(--ui-line)}
.outcome-table th{font-weight:550}
.outcome-table th:first-child{text-align:left;overflow-wrap:anywhere}
.outcome-table small{display:block;font-weight:400}
.outcome-table thead th{font-size:12px;color:var(--ui-muted)}
.outcome-table thead th:not(:first-child){white-space:nowrap}
.outcome-table button{font:inherit;font-weight:650;border:0;min-width:36px;min-height:32px;padding:3px 6px;border-radius:7px;background:var(--metric-soft);color:var(--metric-ink)}
.outcome-table button:disabled{opacity:1;background:transparent}
.outcome-table button:enabled:hover{text-decoration:underline}
.reason-link,button.recent-row{background:transparent;border:0;cursor:pointer;text-align:left;color:var(--ui-ink);padding:0;font:inherit;font-size:13px}
.reason-link{font-weight:650}
.reason-link svg,button.recent-row svg{vertical-align:middle;color:var(--ui-accent)}
button.recent-row{width:100%;padding:8px 0;border-bottom:1px solid var(--ui-line)}
.reason-link:hover,button.recent-row:hover{color:var(--ui-accent)}
.failure-origin,.failure-origin label{display:flex;align-items:center;flex-wrap:wrap;gap:7px}
.failure-origin{font-size:13px;justify-content:space-between;margin-top:12px}
.failure-origin input{width:15px;height:15px;margin:0;accent-color:var(--ui-accent)}
.failure-origin label,.validation-reports summary{color:var(--ui-accent);cursor:pointer}
.validation-reports{font-size:13px;margin-top:14px;padding:12px;background:var(--ui-wash);border-radius:8px}
.validation-reports summary{list-style:revert}
.failure-item em{margin-right:5px;color:var(--ui-warning);font-style:normal}
.failure-panel h3{display:flex;align-items:center;gap:8px;color:var(--ui-ink);margin:0;font-size:16px;font-weight:650}
.failure-panel h3 svg{color:var(--ui-accent)}
.failure-panel h3 b{margin-left:auto;padding:3px 8px;border-radius:7px;background:var(--ui-wash);font-size:13px}
.failure-panel p.sm-empty{padding:24px 0;text-align:center}
.failure-panel p,.failure-panel small,.failure-panel time{margin:8px 0 0;font-size:12px;color:var(--ui-muted)}
.failure-panel small{margin:0}
.failure-tabs{display:flex;align-items:center;gap:2px;margin-top:14px;border-radius:9px;padding:3px;background:var(--ui-wash)}
.failure-tabs button,.failure-more{border:0;cursor:pointer;background:transparent;color:var(--ui-muted);font:inherit;font-size:13px;padding:6px 4px;flex:1;min-width:0;white-space:nowrap;border-radius:7px}
.failure-tabs button[aria-pressed=true]{background:var(--ui-paper);box-shadow:var(--ui-shadow);color:var(--ui-accent);font-weight:600}
.failure-item{display:grid;gap:4px;margin-top:14px;min-width:0}
.reason-head,.recent-row{display:flex;gap:6px;justify-content:space-between;align-items:baseline;min-width:0}
.reason-head>:first-child,.recent-row span{min-width:0;overflow-wrap:anywhere}
.reason-head>:last-child,.recent-row time{white-space:nowrap;flex-shrink:0}
.reason-head strong,.reason-head span{font-size:13px}
.failure-track{height:5px;background:var(--ui-track);border-radius:4px;overflow:hidden}
.failure-track span{display:block;height:100%;background:var(--ui-danger);border-radius:4px}
.failure-more{margin-top:10px;display:flex;align-items:center;gap:4px;color:var(--ui-accent)}
.failure-more[aria-expanded=true] svg{transform:rotate(180deg)}
.recent-row{border-bottom:1px solid var(--ui-line);padding:8px 0}
.recent-row small{display:block}
@media(max-width:390px){.failure-tabs button{font-size:12px}}
</style>
