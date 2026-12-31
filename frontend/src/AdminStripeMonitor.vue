<script setup>
import { amountTone, metricTone } from './admin-metrics.js'
import { ref, computed, onMounted, onBeforeUnmount } from 'vue'
import { Activity, ArrowUpRight, Banknote, BellRing, CalendarClock, ChevronRight, CircleAlert, CircleCheck, CreditCard, Landmark, RefreshCw, RotateCcw, ShieldAlert, Wallet, Webhook } from '@lucide/vue'
import AdminDateRange from './AdminDateRange.vue'
import StripeFailurePanel from './StripeFailurePanel.vue'
import StripeChargeList from './StripeChargeList.vue'
import StripeDisputeList from './StripeDisputeList.vue'
import StripeTrend from './StripeTrend.vue'
import { adminDate, adminDay, adminRange } from './admin-time.js'
import { accountReport, amounts, dailyReport, money, problem, rate, resources, stripeAccess } from './stripe-monitor.js'

const props = defineProps({ api: Function, site: String, night: Boolean })
defineEmits(['navigate'])
const view = ref('account'), profile = ref(''), profiles = ref([]), currency = ref('USD'), currencies = ref(['USD'])
const range = ref(adminRange(7)), today = ref(adminDay()), followToday = ref(true), auto = ref(true)
const data = ref(null), busy = ref(false), error = ref(''), stale = ref(false)
const chargeSelection=ref(null), inspectingEvents=ref(false)
const attemptTiles=[
  ['failedIntents','发生失败的支付意图','笔'],['recovered','其中后续成功','笔','income'],
  ['repeatFailures','重复失败','次','warning'],['unlinkedFailures','无法关联','次']
]
const snapshot = computed(() => data.value?.snapshot)
const account = computed(() => snapshot.value && !snapshot.value.error ? accountReport(snapshot.value) : null)
const report = computed(() => data.value && view.value === 'site' ? dailyReport(data.value) : null)
const total = computed(() => report.value?.total)
const updated = computed(() => snapshot.value?.generatedAt || data.value?.generatedAt)
const status = { paid:'已打款', pending:'待处理', in_transit:'在途', canceled:'已取消', failed:'失败', succeeded:'成功', requires_action:'待处理' }
const stamp = seconds => seconds ? adminDate(seconds * 1000).slice(5,16) : '未提供'
const count = section => section?.rows ? section.rows.length + (section.more ? '+' : '') : '—'
const displayAmount = (section, rows, key) => {
  if (!section || section.error) return '—'
  if (!rows?.length) return '暂无'
  return amounts(rows, key).join(' / ') || '—'
}
const cards = computed(() => {
  if (account.value) {
    const {balance, charges, refunds} = snapshot.value
    const {succeeded, returned} = account.value
    return [
      [Wallet, '可用余额', displayAmount(balance, balance.available), 'Stripe 账户当前可用金额', amountTone('income',balance,balance.available)],
      [CalendarClock, '待结算余额', displayAmount(balance, balance.pending), '尚未转为可用', amountTone('warning',balance,balance.pending)],
      [Banknote, '成功实扣额', displayAmount(charges, succeeded, 'captured'), succeeded ? '近 24 小时 · 成功 ' + succeeded.length + ' 笔' : '扣款数据不可用', amountTone('income',charges,succeeded,'captured')],
      [RotateCcw, '成功退款额', displayAmount(refunds, returned), returned ? '近 24 小时 · 成功 ' + returned.length + ' 笔 · 失败 ' + failedRefunds.value + ' 笔' : '退款数据不可用', amountTone('spend',refunds,returned)]
    ]
  }
  if (!total.value) return []
  const t = total.value
  return [
    [Wallet, '本站收款额', money(t.grossMinor, currency.value), '按付款时间 · 未扣除退款及手续费', metricTone('income',t.grossMinor)],
    [CreditCard, '已付订单', t.paid + ' 笔', '含自动续费 ' + t.renewals + ' 笔', metricTone('orders',t.paid)],
    [RotateCcw, '自动续费额', money(t.renewalMinor, currency.value), '已计入本站收款额', metricTone('income',t.renewalMinor)],
    [Activity, '主动支付成功率', rate(t.converted, t.submitted), '已付 ' + t.converted + ' / 主动订单 ' + t.submitted + ' 笔', metricTone('rate',t.submitted ? t.converted : null)]
  ]
})
const accountErrors = computed(() => account.value?.errors.join('，'))
const clipped = computed(() => [['charges','扣款'],['refunds','退款'],['events','事件'],['disputes','争议']]
  .filter(([key]) => snapshot.value?.[key]?.more)
  .map(([key,name]) => name + '仅取最近 ' + snapshot.value[key].rows.length + ' 条').join('，'))
const attempts = computed(() => snapshot.value?.charges?.attempts)
function openCharges(filters) {
  // Keep this dialog on the exact snapshot the operator clicked, even when
  // an in-flight refresh completes in the background.
  if (snapshot.value?.charges?.rows?.length) {
    chargeSelection.value={ filters, charges:snapshot.value.charges, generatedAt:snapshot.value.generatedAt,
      profile:data.value.profile, test:data.value.environment==='test' }
  }
}
const blockedRetries = computed(() => account.value?.failed?.filter(row => row.failure === 'previously_declined_do_not_retry').length || 0)
const failedRefunds = computed(() => snapshot.value?.refunds?.rows?.filter(r => r.status === 'failed').length)
const enabled = state => state == null ? '未知' : state ? '正常' : '暂停'
let request, timer, lastRead = 0
async function load(reset = false) {
  request?.abort()
  const controller = new AbortController()
  request = controller
  if (reset || data.value?.snapshot?.partial) {
    chargeSelection.value=null
    inspectingEvents.value=false
    data.value = null
    stale.value = false
  }
  busy.value = true
  error.value = ''
  lastRead = Date.now()
  today.value = adminDay()
  const accountView = view.value === 'account'
  const period = followToday.value ? adminRange(7) : range.value
  if (!accountView && !data.value) range.value = period
  const params = accountView ? {profile:profile.value, preview:'true'} : {...period, currency:currency.value}
  try {
    let next = await props.api('/api/admin/stripe-monitor/' + view.value + '?' + new URLSearchParams(params), {signal:controller.signal})
    if (controller.signal.aborted) return
    if (accountView && (next.snapshot?.partial || next.snapshot?.refreshing)) {
      profiles.value = next.profiles
      profile.value = next.profile
      // Keep an existing complete view during a manual refresh. Never reuse it after an account switch.
      if (!data.value || data.value.profile !== next.profile || data.value.environment !== next.environment || next.snapshot.refreshing)
        data.value = next
      stale.value = !!next.snapshot.refreshing
      const bound = next.profile
      next = await props.api('/api/admin/stripe-monitor/account?' + new URLSearchParams({profile:bound}), {signal:controller.signal})
      if (controller.signal.aborted) return
      if (next.profile !== bound || next.environment !== data.value.environment) {
        data.value = null
        throw new Error('账户或环境已变更，请刷新')
      }
    }
    if (!accountView) range.value = {from:next.from, to:next.to}
    data.value = next
    stale.value = false
    if (next.profiles) { profiles.value = next.profiles; profile.value = next.profile }
    if (next.currencies) currencies.value = [...new Set(['USD', ...next.currencies, currency.value])]
  } catch (e) {
    if (!controller.signal.aborted) {
      error.value = e.message || '读取失败，请重试'
      stale.value = !!data.value
    }
  } finally {
    if (!controller.signal.aborted) busy.value = false
  }
}
function switchView(next) {
  if (view.value === next) return
  view.value = next
  load(true)
}
function tick() {
  if (document.hidden) return
  today.value = adminDay()
  if (updated.value && Date.now() - Date.parse(updated.value) > 360000) stale.value = true
  if (auto.value && !busy.value && !chargeSelection.value && !inspectingEvents.value && Date.now() - lastRead >= 300000) load()
}
onMounted(() => {
  load()
  timer = setInterval(tick, 15000)
  document.addEventListener('visibilitychange',tick)
})
onBeforeUnmount(() => {
  request?.abort()
  clearInterval(timer)
  document.removeEventListener('visibilitychange',tick)
})
</script>

<template>
  <section class="stripe-monitor" aria-label="Stripe 监控">
    <div class="sm-toolbar">
      <div class="sm-tabs">
        <button type="button" :aria-pressed="view==='account'" @click="switchView('account')"><Landmark :size="16"/>Stripe 账户</button>
        <button type="button" :aria-pressed="view==='site'" @click="switchView('site')"><Activity :size="16"/>{{ site }} 交易</button>
      </div>
      <div class="sm-inline">
        <label class="sm-auto"><input v-model="auto" type="checkbox" @change="tick"/>每 5 分钟刷新</label>
        <button type="button" class="sm-refresh" :disabled="busy" @click="load()"><RefreshCw :size="15"/>{{ busy ? '读取中' : '刷新' }}</button>
      </div>
    </div>
    <div class="sm-panel sm-tools">
      <div class="sm-inline">
        <template v-if="view==='account'">
          <label v-if="profiles.length">查看账户
            <select v-model="profile" aria-label="查看收款账户" @change="load(true)">
              <option v-for="item in profiles" :key="item.id" :value="item.id">{{ item.name }}{{ item.active ? ' · 当前收款' : '' }}</option>
            </select>
          </label>
          <span class="sm-caption">整个 Stripe 账户，可能包含多个站点。选择账户只影响查看范围。</span>
        </template>
        <template v-else>
          <AdminDateRange v-model:from="range.from" v-model:to="range.to" :max-days="31" :max="today" @change="followToday=false;load(true)"/>
          <label>币种<select v-model="currency" @change="load(true)"><option v-for="item in currencies" :key="item">{{ item }}</option></select></label>
          <span class="sm-caption">仅 {{ site }} · 全部收款账户</span>
        </template>
      </div>
      <div class="sm-inline">
        <span v-if="snapshot?.dedicated" class="sm-pill" title="仅用于查看所选账户的数据，不改变收款配置">独立监控密钥</span>
        <span v-if="data" class="sm-pill" :class="{warn:data.environment==='test'}">{{ data.environment==='live' ? '正式环境' : '测试环境' }}</span>
        <span v-if="updated" class="sm-caption" :class="{warn:stale}">{{ stale ? '旧数据' : '更新于' }} {{ adminDate(updated).slice(5) }} UTC−7</span>
      </div>
    </div>
    <p v-if="error" class="sm-notice bad" role="alert">{{ error }}{{ data ? '，保留上次读取结果' : '' }}</p>
    <p v-if="busy && !data && view==='site'" class="sm-panel sm-empty" role="status">正在读取本站订单与订阅…</p>
    <div v-if="busy && !data && view==='account'" class="sm-metrics" role="status" aria-label="正在读取账户概况">
      <article v-for="label in ['可用余额','待结算余额','成功实扣额','成功退款额']" :key="label" class="sm-panel sm-metric">
        <h3>{{ label }}</h3><span class="sm-skeleton" aria-hidden="true"></span><small>正在读取</small>
      </article>
    </div>
    <div v-if="snapshot?.error" class="sm-panel sm-empty" role="alert">
      <CircleAlert :size="22"/>{{ problem(snapshot.error) }}
      <button v-if="snapshot.error==='unconfigured'" class="sm-link" @click="$emit('navigate','billing')">查看收款配置 <ArrowUpRight :size="15"/></button>
    </div>

    <template v-if="account || report">
      <div v-if="account" class="sm-health">
        <span v-for="[label,flag] in [['收款',snapshot.access.chargesEnabled],['提现',snapshot.access.payoutsEnabled]]" :key="label" :class="flag==null?'':flag?'good':'bad'">
          <component :is="flag ? CircleCheck : CircleAlert" :size="16"/>{{ label }}{{ enabled(flag) }}</span>
        <span v-if="snapshot.access.due!=null">待补资料 {{ snapshot.access.due }} 项 <template v-if="snapshot.access.deadline">· 截止 {{ stamp(snapshot.access.deadline) }}</template></span>
        <span v-if="account.succeeded">扣款成功率 {{ rate(account.succeeded.length,account.succeeded.length+account.failed.length) }} · 成功 {{ account.succeeded.length }} / 失败 {{ account.failed.length }}</span>
      </div>
      <p v-if="account?.alerts.length" class="sm-notice bad" role="alert"><BellRing :size="17"/>{{ account.alerts.join('，') }}</p>
      <p v-if="accountErrors" class="sm-notice warn" role="status"><CircleAlert :size="17"/>{{ accountErrors }}</p>
      <details v-if="account?.missing.length" class="sm-grants" :key="profile">
        <summary>如何补齐 {{ account.missing.length }} 项只读权限</summary>
        <p>请由账户管理员核对所选{{ data.environment === 'live' ? '正式' : '测试' }}账户的受限密钥。下列资源只需读取权限，其他权限保持原样。</p>
        <ul><li v-for="name in account.missing" :key="name">{{ resources[name] }} · {{ stripeAccess[name] }} → Read</li></ul>
        <p>无需在此输入密钥。权限生效后，等 60 秒再刷新。<a href="https://docs.stripe.com/keys" target="_blank" rel="noopener noreferrer">Stripe 权限说明 <ArrowUpRight :size="14"/></a></p>
      </details>
      <p v-if="clipped" class="sm-notice warn" role="status">{{ clipped }}，相关图表和汇总仅覆盖这些记录。</p>
      <div class="sm-metrics metric-tiles">
        <article v-for="([icon,label,value,note,tone],i) in cards" :key="label" class="sm-panel sm-metric" :data-metric="tone">
          <h3><component :is="icon" :size="17"/>{{ label }}</h3>
          <template v-if="snapshot?.partial && i>=2">
            <span v-if="busy" class="sm-skeleton" aria-hidden="true"></span>
            <small>{{ busy ? '正在汇总近 24 小时交易' : '交易暂未加载' }}</small>
          </template>
          <template v-else><strong>{{ value }}</strong><small>{{ note }}</small></template>
        </article>
      </div>
      <p v-if="snapshot?.partial" class="sm-panel sm-caption" role="status">
        {{ busy ? '账户概况已更新，正在汇总扣款、退款、提现、争议和回调。' : '当前仅显示账户概况，请刷新重试。' }}
      </p>
      <template v-else-if="account">
        <div class="sm-grid">
          <article class="sm-panel">
            <div v-if="snapshot.charges.error || !snapshot.charges.rows.length" class="sm-empty">近 24 小时{{ snapshot.charges.error ? '扣款数据不可用' : '没有扣款' }}</div>
            <StripeTrend v-else :snapshot="snapshot" :night="night" @hour="openCharges"/>
            <div v-if="attempts" class="sm-attempts">
              <button v-for="[key,label,unit,tone] in attemptTiles" :key="key" type="button" aria-haspopup="dialog"
                :disabled="!attempts[key]" @click="openCharges({metric:key})">
                <small>{{ label }}</small>
                <strong :data-metric="tone ? metricTone(tone,attempts[key]) : undefined">{{ attempts[key] }} {{ unit }}<ChevronRight v-if="attempts[key]" :size="14"/></strong>
              </button>
            </div>
            <p v-if="blockedRetries" class="sm-blocked">
              <button type="button" aria-haspopup="dialog" @click="openCharges({reason:'previously_declined_do_not_retry'})">Stripe 因重试过多拦截了 {{ blockedRetries }} 次扣款 <ChevronRight :size="14"/></button>
              限制可能涉及更早的尝试，与窗口内的重复失败分开统计。
              <a href="https://support.stripe.com/questions/payment-blocked-due-to-excessive-retries" target="_blank" rel="noopener noreferrer">查看拦截说明 <ArrowUpRight :size="14"/></a>
            </p>
            <details class="sm-definition">
              <summary>成功率和重复失败怎么算</summary>
              <p>成功率按成功与失败的扣款尝试计算。一个支付意图（PaymentIntent）失败三次再成功，计为一个失败过的支付意图、两次重复失败和一次后续成功。</p>
              <p>仅在已读取的 24 小时记录内关联。同一订单可能有多个支付意图。缺少关联编号的失败单列，不推算为不同用户。实扣与退款分别按各自创建时间统计。</p>
            </details>
          </article>
          <StripeFailurePanel :key="profile" :charges="snapshot.charges" @charges="openCharges"/>
          <StripeChargeList v-if="chargeSelection" :api="api" :charges="chargeSelection.charges" :profile="chargeSelection.profile"
            :generated-at="chargeSelection.generatedAt" :test="chargeSelection.test" :selection="chargeSelection.filters" @close="chargeSelection=null"/>
        </div>
        <div class="sm-thirds">
          <article class="sm-panel">
            <h3><Webhook :size="17"/>Webhook 投递异常 <b :data-metric="metricTone('danger', snapshot.events.rows?.length)">{{ count(snapshot.events) }}</b></h3>
            <p class="sm-foot">近 24 小时至少一个端点待投递或已失败的事件。具体端点需在 Stripe 核对。</p>
            <p v-if="snapshot.events.error || !snapshot.events.rows.length" class="sm-empty">{{ snapshot.events.error ? problem(snapshot.events.error) : '未发现待投递或失败事件' }}</p>
            <div v-for="(event,i) in snapshot.events.rows?.slice(0,5)" :key="i" class="sm-row">
              <div>{{ event.type }}<small>待投递端点 {{ event.pending ?? '—' }}</small></div><span>{{ stamp(event.created) }}</span>
            </div>
          </article>
          <article class="sm-panel">
            <h3><Landmark :size="17"/>最近提现</h3>
            <p class="sm-foot">最近 5 笔 · Stripe 预计到账日期</p>
            <p v-if="snapshot.payouts.error || !snapshot.payouts.rows.length" class="sm-empty">{{ snapshot.payouts.error ? problem(snapshot.payouts.error) : '暂无提现' }}</p>
            <div v-for="(p,i) in snapshot.payouts.rows" :key="i" class="sm-row">
              <div><strong>{{ money(p.amount,p.currency) }}</strong><small>{{ p.arrival ? adminDay(p.arrival*1000) : '—' }} {{ p.failure }}</small></div>
              <span :class="{bad:p.status==='failed',good:p.status==='paid'}">{{ status[p.status] || p.status }}</span>
            </div>
          </article>
          <StripeDisputeList :key="profile" :api="api" :profile="profile" :disputes="snapshot.disputes" :pending="account.pending" :updated="updated" :test="data.environment==='test'" @review="$emit('navigate','disputes')" />
        </div>
        <p class="sm-caption">60 秒内复用账户快照。刷新期间可先显示 5 分钟内的上次结果，金额按原币种列出。完整流水以 Stripe 为准。</p>
      </template>

      <template v-else-if="report">
        <div class="sm-grid">
          <article class="sm-panel">
            <StripeTrend :rows="report.rows" :currency="currency" :night="night"/>
            <p class="sm-foot">主动订单按创建日统计，含已提交支付和仅会话过期的订单。同一单重试只算一笔，自动续费单独统计。</p>
          </article>
          <article class="sm-panel">
            <h3><Activity :size="17"/>本站订阅与回调</h3>
            <p class="sm-foot">当前状态 · 全币种，独立于上方日期筛选</p>
            <div class="sm-row"><span>生效中 / 试用中</span><strong>{{ data.subscriptions.active }} / {{ data.subscriptions.trialing }}</strong></div>
            <div class="sm-row"><span>逾期或未付</span><strong :class="{bad:data.subscriptions.overdue>0}">{{ data.subscriptions.overdue }}</strong></div>
            <div class="sm-row"><span>到期取消</span><strong>{{ data.subscriptions.ending }}</strong></div>
            <div class="sm-row"><span>近 24 小时已处理回调</span><strong>{{ data.webhooks.processed }}</strong></div>
            <p class="sm-foot">{{ data.webhooks.lastAt ? '最后处理于 ' + adminDate(data.webhooks.lastAt) : '近 24 小时无处理记录' }}</p>
          </article>
        </div>
        <div class="sm-grid">
          <article class="sm-panel">
            <div class="sm-title"><h3><CalendarClock :size="17"/>每日交易</h3><button class="sm-link" @click="$emit('navigate','orders')">订单管理 <ChevronRight :size="15"/></button></div>
            <div class="sm-scroll">
              <table>
                <thead><tr><th>日期</th><th data-metric="income">收款额</th><th data-metric="orders">已付</th><th data-metric="orders">续费</th><th data-metric="rate">主动支付<br/>成功率</th></tr></thead>
                <tbody>
                  <tr v-for="row in [...report.rows].reverse()" :key="row.day">
                    <td>{{ row.day.slice(5) }}</td>
                    <td :data-metric="metricTone('income',row.grossMinor)">{{ money(row.grossMinor,currency).split(' ')[0] }}<small>{{ currency }}</small></td>
                    <td :data-metric="metricTone('orders',row.paid)">{{ row.paid }}</td><td :data-metric="metricTone('orders',row.renewals)">{{ row.renewals }}</td><td :data-metric="metricTone('rate',row.submitted ? row.converted : null)">{{ rate(row.converted,row.submitted) }}<small>{{ row.converted }} / {{ row.submitted }}</small></td>
                  </tr>
                </tbody>
              </table>
            </div>
          </article>
          <StripeFailurePanel :api="api" :range="data" :events="data.failures" :confirmations="data.confirmations" @inspecting="inspectingEvents=$event"/>
        </div>
      </template>
    </template>
  </section>
</template>

<style scoped>
.stripe-monitor{display:grid;gap:16px;min-width:0;color:var(--ui-ink);font-size:14px;line-height:1.5;overflow-wrap:anywhere;grid-template-columns:minmax(0,1fr)}
.sm-toolbar,.sm-inline,.sm-auto,.sm-tabs,.sm-tabs button,.sm-refresh,.sm-tools,.sm-health,.sm-health span,.sm-notice,.sm-panel h3,.sm-link,.sm-title,.sm-row{display:flex;align-items:center;flex-wrap:wrap;gap:10px;min-width:0}
.sm-toolbar,.sm-tools,.sm-title,.sm-row{justify-content:space-between}
.sm-panel{padding:19px 20px;min-width:0;background:var(--ui-paper);border:1px solid var(--ui-line);box-shadow:var(--ui-shadow);border-radius:14px}
.sm-panel h3{margin:0;color:var(--ui-ink);font-size:16px;font-weight:650;gap:8px}
.sm-panel h3 svg{color:var(--ui-accent)}
.sm-panel h3 b,.sm-pill{font-size:13px;font-weight:600;border-radius:7px;background:var(--ui-tint);color:var(--ui-accent);padding:3px 8px}
.sm-panel h3 b{margin-left:auto}
.sm-panel h3 b[data-metric]{color:var(--metric-ink);background:var(--metric-soft)}
.sm-tabs{gap:3px;background:var(--ui-track);border-radius:11px;padding:4px}
.sm-tabs button,.sm-refresh,.sm-link{font:inherit;cursor:pointer;font-weight:600;border:none;gap:7px;min-height:36px;background:transparent;border-radius:8px;padding:7px 14px;color:var(--ui-muted)}
.sm-tabs [aria-pressed=true]{color:var(--ui-accent);background:var(--ui-paper);box-shadow:0 1px 4px #253d6d17}
.sm-refresh{background:var(--ui-accent);color:var(--ui-paper)}
.sm-link{padding:4px 0;color:var(--ui-accent);gap:3px}
.sm-link:hover{text-decoration:underline}
.sm-auto{font-size:13px;color:var(--ui-muted);gap:6px;cursor:pointer}
.sm-auto input{accent-color:var(--ui-accent);width:15px;height:15px;margin:0}
.sm-tools{padding:14px 18px}
.sm-tools label{display:flex;gap:8px;align-items:center;font-weight:600;color:var(--ui-ink);min-width:0;max-width:100%}
.sm-tools select{font:inherit;color:var(--ui-ink);border:1px solid var(--ui-line);border-radius:8px;min-width:0;max-width:240px;padding:9px 12px;background:var(--ui-wash)}
.sm-tools .sm-inline{gap:14px}
.sm-caption,.sm-foot,.sm-panel small{display:block;font-size:13px;color:var(--ui-muted);margin:0;font-weight:400}
.sm-foot{margin-top:12px}
.sm-health{gap:12px 24px}
.sm-health span{gap:6px}
.sm-health span:last-child{margin-left:auto}
.sm-notice{background:color-mix(in srgb,currentColor 6%,var(--ui-paper));font-weight:550;margin:0;padding:12px 15px;border:1px solid color-mix(in srgb,currentColor 20%,var(--ui-paper));border-radius:10px}
.good{color:var(--ui-teal)}
.bad{color:var(--ui-danger)}
.warn{color:var(--ui-warning)}
.sm-empty{display:grid;gap:12px;justify-items:center;align-content:center;text-align:center;color:var(--ui-muted);min-height:100px;margin:0}
.sm-metrics,.sm-grid,.sm-thirds{display:grid;gap:14px;grid-template-columns:repeat(4,minmax(0,1fr));min-width:0}
.sm-metric{display:flex;flex-direction:column;gap:10px}
.sm-metric h3{font-size:14px;color:var(--ui-ink);font-weight:550}
.sm-metric h3 svg,.sm-metric[data-metric] strong{color:var(--metric-ink)}
.sm-metric strong{font-size:clamp(18px,1.6vw,26px);line-height:1.3;color:var(--ui-ink);letter-spacing:-.02em}
.sm-metric small{margin-top:auto}
.sm-grid{grid-template-columns:minmax(0,1.65fr) minmax(310px,1fr)}
.sm-thirds{grid-template-columns:repeat(3,minmax(0,1fr))}
.sm-row{padding:12px 0;border-bottom:1px solid var(--ui-line);font-size:14px;flex-wrap:nowrap}
.sm-row:last-child{border-bottom:0}
.sm-row>*{min-width:0}
.sm-row>:last-child{text-align:right;flex-shrink:0;max-width:50%}
.sm-row small{margin-top:3px}
.sm-scroll{overflow-x:auto;margin-top:10px}
.sm-scroll table{border-collapse:collapse;width:100%;white-space:nowrap;font-size:14px}
.sm-scroll td,.sm-scroll th{padding:9px 10px;border-bottom:1px solid var(--ui-line);text-align:right}
.sm-scroll th{color:var(--ui-muted);font-size:13px;background:var(--ui-wash);font-weight:550}
.sm-scroll td:first-child,.sm-scroll th:first-child{text-align:left}
@media(max-width:1220px){.sm-metrics{grid-template-columns:repeat(2,minmax(0,1fr))}.sm-thirds{grid-template-columns:1fr 1fr}.sm-health span:last-child{margin-left:0}}
@media(max-width:1020px){.sm-grid,.sm-thirds{grid-template-columns:minmax(0,1fr)}}
@media(max-width:650px){.stripe-monitor,.sm-metrics,.sm-grid,.sm-thirds{gap:10px}.sm-panel{padding:14px}.sm-tabs{width:100%;display:grid;grid-template-columns:1fr 1fr}.sm-tabs button{justify-content:center;font-size:13px;padding:7px 2px}.sm-toolbar>.sm-inline{width:100%;justify-content:space-between}.sm-health{font-size:13px;gap:8px 14px}.sm-health span:last-child{width:100%}.sm-metric{gap:7px;padding:12px}.sm-metric h3{font-size:13px}.sm-metric small{font-size:12px}.sm-tools select{max-width:180px}.sm-tools .sm-inline{gap:10px}.sm-tools .sm-caption{font-size:12px}}
@media(max-width:650px){.sm-scroll td,.sm-scroll th{font-size:12px;padding:8px 3px}.sm-scroll td small{font-size:11px}}
.sm-grants,.sm-definition{color:var(--ui-muted);font-size:13px}
.sm-grants{padding:10px 15px;background:var(--ui-paper);border:1px solid var(--ui-line);border-radius:10px}
.sm-grants summary,.sm-definition summary{color:var(--ui-accent);cursor:pointer;font-weight:600;list-style:revert}
.sm-definition{margin-top:12px}
.sm-skeleton{display:block;background:var(--ui-track);width:72%;height:26px;border-radius:6px}
.sm-blocked{color:var(--ui-warning);font-size:13px;margin:12px 0 0}
.sm-blocked a{color:var(--ui-accent);display:inline-flex;align-items:center;gap:4px}
.sm-grants p,.sm-definition p{margin:8px 0 0}
.sm-grants ul{margin:8px 0;padding-left:20px}
.sm-grants a{color:var(--ui-accent);display:inline-flex;gap:4px;align-items:center}
.sm-blocked button{background:transparent;border:0;color:inherit;font:inherit;font-weight:600;padding:2px 0;cursor:pointer;display:inline-flex;align-items:center}
.sm-blocked button:hover{text-decoration:underline}
.sm-attempts{display:grid;grid-template-columns:repeat(4,minmax(0,1fr));gap:4px;padding:5px;margin-top:16px;background:var(--ui-wash);border-radius:9px}
.sm-attempts button{border:0;background:transparent;border-radius:7px;padding:8px;text-align:left;color:var(--ui-ink);font:inherit;min-width:0}
.sm-attempts button:enabled{cursor:pointer}
.sm-attempts button:disabled{opacity:1}
.sm-attempts button:enabled:hover,.sm-attempts button:focus-visible{background:var(--ui-paper);box-shadow:var(--ui-shadow)}
.sm-attempts svg{color:var(--ui-accent);vertical-align:middle;margin-left:4px}
.sm-attempts small{font-size:12px}
.sm-attempts strong{display:block;margin-top:4px;font-size:17px}
@media(max-width:1240px){.sm-attempts{grid-template-columns:repeat(2,minmax(0,1fr))}}
</style>
