<script setup>
import { computed, ref } from 'vue'
import { CircleAlert, ChevronDown } from '@lucide/vue'
import { accountFailures, siteFailures, failureLabel, rate, problem } from './stripe-monitor.js'
import { adminDate } from './admin-time.js'

const props = defineProps({ charges: Object, events: Array })
const stage = ref('all'), expanded = ref(false)
const account = computed(() => !!props.charges)
const tabs = computed(() => account.value
  ? [['all','按原因'],['recent','最近失败']]
  : [['all','全部'],['initial','初始支付'],['renewal','续费'],['other','其他']])
const ranking = computed(() => account.value ? accountFailures(props.charges) : siteFailures(props.events, stage.value))
const recent = computed(() => props.charges?.rows?.filter(row => row.status === 'failed').slice(0,5) || [])
const limit = computed(() => account.value ? 4 : 8)
const visible = computed(() => expanded.value ? ranking.value.items : ranking.value.items.slice(0,limit.value))
const date = value => value ? adminDate(value).slice(5,16) : '—'
const title = computed(() => account.value ? '扣款失败' : 'Stripe 失败事件')
const hint = computed(() => account.value ? '近 24 小时 · 按扣款尝试统计' :
  stage.value === 'other' ? '含结账超时、支付取消等事件' : '按本站记录的事件统计，同一订单可有多次失败')
</script>

<template>
  <article class="sm-panel failure-panel">
    <h3><CircleAlert :size="17"/>{{ title }} <b :data-metric="ranking.total ? 'danger' : 'muted'">{{ charges?.error ? '—' : ranking.total }}</b></h3>
    <p v-if="charges?.error" class="sm-empty">{{ problem(charges.error) }}</p>
    <template v-else>
      <div class="failure-tabs" :aria-label="title + '分类'" role="group">
        <button v-for="[key,label] in tabs" :key="key" type="button" :aria-pressed="stage===key" @click="stage=key;expanded=false">{{ label }}</button>
      </div>
      <p>{{ hint }}</p>
      <p v-if="!ranking.total" class="sm-empty">当前范围没有失败记录</p>
      <template v-else-if="stage==='recent'">
        <div v-for="(row,i) in recent" :key="i" class="recent-row">
          <span>{{ failureLabel(row.failure, charges.reasons?.[row.failure]) }}<small>{{ row.failure || 'unknown' }}</small></span>
          <time>{{ date(row.created*1000) }}</time>
        </div>
        <p>显示最近 {{ recent.length }} 笔 · UTC−7</p>
      </template>
      <template v-else>
        <div v-for="item in visible" :key="item.code" class="failure-item">
          <div class="reason-head"><strong>{{ item.label || '其他原因' }}</strong><span>{{ item.count }} 次 · {{ rate(item.count, ranking.total) }}</span></div>
          <div class="failure-track"><span :style="{width:(100*item.count/ranking.total)+'%'}"></span></div>
          <div class="reason-head"><small>{{ item.code || '未提供失败码' }}</small><small>最近 {{ date(item.last) }}</small></div>
          <small v-if="item.counts && stage==='all'">初始支付 {{ item.counts.initial }} · 续费 {{ item.counts.renewal }} · 其他 {{ item.counts.other }}</small>
        </div>
        <button v-if="ranking.items.length > limit" type="button" class="failure-more" :aria-expanded="expanded" @click="expanded=!expanded">
          {{ expanded ? '收起' : '展开全部 ' + ranking.items.length + ' 种原因' }}<ChevronDown :size="15"/>
        </button>
      </template>
    </template>
  </article>
</template>

<style scoped>
.failure-panel{min-width:0}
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
