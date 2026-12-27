<script setup>
import { computed, ref } from 'vue'
import { CircleAlert, ChevronDown } from '@lucide/vue'
import { accountFailures, siteFailures, failureLabel, rate, problem } from './stripe-monitor.js'
import { adminDate } from './admin-time.js'
import StripeInitialOrders from './StripeInitialOrders.vue'
import StripeChargeList from './StripeChargeList.vue'

const props = defineProps({ api:Function, profile:String, test:Boolean, range:Object, charges: Object, events: Array, confirmations: { type: Array, default: () => [] } })
const drill=ref(false)
const stage = ref('all'), expanded = ref(false), stripeOnly = ref(false)
const account = computed(() => !!props.charges)
const tabs = computed(() => account.value
  ? [['all','按原因'],['recent','最近失败']]
  : [['all','全部'],['initial','初始支付'],['renewal','续费'],['other','其他']])
const ranking = computed(() => account.value ? accountFailures(props.charges) :
  siteFailures(props.events, stage.value, stripeOnly.value ? [] : props.confirmations))
const formErrors = computed(() => props.confirmations.filter(row => Number(row.formError)))
const formCount = computed(() => formErrors.value.reduce((n,row) => n+Number(row.events),0))
const showSources = computed(() => !account.value && ['initial','all'].includes(stage.value))
const recent = computed(() => props.charges?.rows?.filter(row => row.status === 'failed').slice(0,5) || [])
const limit = computed(() => account.value ? 4 : 8)
const visible = computed(() => expanded.value ? ranking.value.items : ranking.value.items.slice(0,limit.value))
const date = value => value ? adminDate(value).slice(5,16) : '—'
const title = computed(() => account.value ? '扣款失败' : 'Stripe 失败事件')
const hint = computed(() => account.value ? '近 24 小时 · 按扣款尝试统计' :
  stage.value === 'other' ? '含结账超时、支付取消等事件' :
  ranking.value.browser ? '浏览器上报未核验。相同订单已有初始失败回调时，只统计回调。' : '按本站收到的回调统计，同一订单可有多次失败')
</script>

<template>
  <article class="sm-panel failure-panel">
    <h3><CircleAlert :size="17"/>{{ title }} <b :data-metric="ranking.total ? 'danger' : 'muted'">{{ charges?.error ? '—' : ranking.total }}</b></h3>
    <p v-if="charges?.error" class="sm-empty">{{ problem(charges.error) }}</p>
    <template v-else>
      <div class="failure-tabs" :aria-label="title + '分类'" role="group">
        <button v-for="[key,label] in tabs" :key="key" type="button" :aria-pressed="stage===key" @click="stage=key;expanded=false">{{ label }}</button>
      </div>
      <div v-if="showSources" class="failure-origin">
        <span>Stripe 回调 {{ ranking.stripe }} 次<template v-if="!stripeOnly"> · 浏览器确认 {{ ranking.browser }} 次</template></span>
        <label><input v-model="stripeOnly" type="checkbox" @change="expanded=false"/>仅看回调</label>
      </div>
      <p>{{ hint }}</p>
      <button v-if="account ? charges?.rows?.length : ranking.total" type="button" class="failure-more drill-link"
        aria-haspopup="dialog" @click="drill=true">{{ account ? '查看全部扣款明细' : '逐单查看'+({all:'全部失败',initial:'初始支付',renewal:'续费',other:'其他事件'})[stage]+'详情' }}</button>
      <StripeChargeList v-if="drill && account" :api="api" :charges="charges" :profile="profile" :test="test" @close="drill=false"/>
      <StripeInitialOrders v-else-if="drill" :api="api" :range="range" :stripe-only="stripeOnly" :stage="stage" @close="drill=false"/>
      <p v-if="!ranking.total" class="sm-empty">{{ stripeOnly && showSources ? '当前范围没有对应的 Stripe 失败回调' : '当前范围没有符合条件的失败记录' }}</p>
      <template v-else-if="stage==='recent'">
        <div v-for="(row,i) in recent" :key="i" class="recent-row">
          <span>{{ failureLabel(row.failure, charges.reasons?.[row.failure]) }}<small>{{ row.failure || 'unknown' }}</small></span>
          <time>{{ date(row.created*1000) }}</time>
        </div>
        <p>显示最近 {{ recent.length }} 笔 · UTC−7</p>
      </template>
      <template v-else>
        <div v-for="item in visible" :key="(item.browser?'browser:':'stripe:')+item.code" class="failure-item">
          <div class="reason-head"><strong>{{ item.label || '其他原因' }}</strong><span>{{ item.count }} 次 · {{ rate(item.count, ranking.total) }}</span></div>
          <div class="failure-track"><span :style="{width:(100*item.count/ranking.total)+'%'}"></span></div>
          <div class="reason-head"><small><em v-if="item.browser">浏览器上报</em>{{ item.code || '未提供失败码' }}</small><small>最近 {{ date(item.last) }}</small></div>
          <small v-if="item.counts && stage==='all'">初始支付 {{ item.counts.initial }} · 续费 {{ item.counts.renewal }} · 其他 {{ item.counts.other }}</small>
        </div>
        <button v-if="ranking.items.length > limit" type="button" class="failure-more" :aria-expanded="expanded" @click="expanded=!expanded">
          {{ expanded ? '收起' : '展开全部 ' + ranking.items.length + ' 种原因' }}<ChevronDown :size="15"/>
        </button>
      </template>
      <details v-if="showSources && !stripeOnly && formCount" class="validation-reports">
        <summary>另有 {{ formCount }} 次表单校验错误，未计入失败次数</summary>
        <div v-for="f in formErrors" :key="f.failureCode" class="recent-row"><span>{{ f.reason }}</span><span>{{ f.events }} 次</span></div>
      </details>
    </template>
  </article>
</template>

<style scoped>
.failure-panel{min-width:0}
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
