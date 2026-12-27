import { label as disputeLabel, isOpen } from './dispute-review.js'
import { adminDate, adminDay } from './admin-time.js'

export function disputeReason(reason) {
  return ({ fraudulent:'涉嫌欺诈', duplicate:'重复扣款', subscription_canceled:'取消订阅后仍收费' })[reason] || disputeLabel(reason,true)
}

export function stripeLink(kind,id,test=false) {
  const valid = kind==='payments' ? /^pi_[a-zA-Z0-9]+$/ : kind==='disputes' ? /^(?:dp|du)_[a-zA-Z0-9]+$/ :
    kind==='invoices' ? /^in_[a-zA-Z0-9]+$/ : null
  if (!valid || !valid.test(id || '')) return ''
  return 'https://dashboard.stripe.com/' + (test ? 'test/' : '') + kind + '/' + id
}

// Stripe amounts use API minor units. ISK and UGX keep two places for backwards compatibility.
const whole = new Set('BIF CLP DJF GNF JPY KMF KRW MGA PYG RWF VND VUV XAF XOF XPF'.split(' '))
const thousandths = new Set(['BHD', 'JOD', 'KWD', 'OMR', 'TND'])
export function money(minor, currency) {
  const code = String(currency || '').toUpperCase()
  if (minor == null || !Number.isSafeInteger(Number(minor)) || !/^[A-Z]{3}$/.test(code)) return '—'
  const digits = whole.has(code) ? 0 : thousandths.has(code) ? 3 : 2
  return (Number(minor) / 10 ** digits).toLocaleString('en-US', { minimumFractionDigits: digits, maximumFractionDigits: digits }) + ' ' + code
}

export function amounts(rows, field = 'amount') {
  if (!rows) return []
  const totals = new Map()
  for (const row of rows) {
    const code = row.currency?.toUpperCase()
    if (row[field] == null || !code) continue
    totals.set(code, (totals.get(code) || 0) + Number(row[field]))
  }
  return [...totals.keys()].sort().map(code => money(totals.get(code), code))
}

export const rate = (n, total) => total > 0 ? (100 * n / total).toFixed(1) + '%' : '—'

// A local receipt is current evidence, not a claim about which retry succeeded.
export function receiptTiming(item, to) {
  if (!item.paidAt) return ''
  if (adminDay(item.paidAt) > to) return '选期后入账'
  if (Date.parse(item.paidAt) < Date.parse(item.firstAt)) return '早于本组首次失败'
  return ''
}

export function settlementOptions(summary, renewal) {
  const group = renewal ? '账单' : '订单'
  return [
    {id:'all', label:'全部'+group, count:summary.groupsTotal, tone:'volume'},
    {id:'paid', label:'本站已入账', count:summary.paid, tone:'income'},
    {id:'unmatched', label:'未匹配入账', count:summary.unmatched, tone:'warning'}
  ]
}

export function dailyReport(site) {
  const payments = new Map(site.payments.map(item => [item.day, item]))
  const submissions = new Map(site.submissions.map(item => [item.day, item]))
  const rows = []
  const total = { paid: 0, grossMinor: 0, renewals: 0, renewalMinor: 0, submitted: 0, converted: 0 }
  for (let time = Date.parse(site.from); time <= Date.parse(site.to); time += 86400000) {
    const day = new Date(time).toISOString().slice(0, 10)
    const row = { day }
    const data = { ...payments.get(day), ...submissions.get(day) }
    for (const key of Object.keys(total)) {
      row[key] = Number(data[key] || 0)
      total[key] += row[key]
    }
    rows.push(row)
  }
  return { rows, total }
}

export const resources = {
  access: '账户状态', balance: '账户余额', charges: '扣款', refunds: '退款',
  payouts: '提现', disputes: '争议', events: 'Webhook 事件'
}
export const stripeAccess = {
  access: 'Accounts', balance: 'Balance', charges: 'Charges', refunds: 'Refunds',
  payouts: 'Payouts', disputes: 'Disputes', events: 'Events'
}

// Charge.outcome.reason can be more specific than the issuer's decline_code.
// A matched custom rule alone doesn't identify a particular rule or issuer decision.
export function failureLabel(code, label) {
  if (code === 'previously_declined_do_not_retry') return '重试过多，Stripe 已拦截'
  if (code === 'rule') return '命中 Stripe 自定义规则'
  return typeof label === 'string' && label ? label : '未提供明确原因'
}

export const chargeReason = row => row.failure || 'unknown'

export function accountFailures(charges) {
  const groups = new Map()
  for (const row of charges?.rows || []) {
    if (row.status !== 'failed') continue
    const code = chargeReason(row)
    const reason = charges.reasons?.[code]
    const item = groups.get(code) || { code, label: failureLabel(code, reason), count: 0, last: 0 }
    item.count++
    item.last = Math.max(item.last, row.created * 1000)
    groups.set(code, item)
  }
  return ranked([...groups.values()])
}

// Attribute each intent to the first failure in this snapshot, even if the
// reasons on later attempts changed. Use the same predicates as the drilldown.
export function intentOutcomes(charges) {
  const rows = charges?.rows || []
  const pick = metric => filterCharges(rows, {stage:'failed', metric})
  const first = pick('failedIntents')
  const recovered = pick('recovered')
  const byReason = new Map(accountFailures({rows:recovered}).items.map(r => [r.code, r.count]))
  const items = accountFailures({rows:first, reasons:charges?.reasons}).items.map(({code,label,count}) => {
    const seen = byReason.get(code) || 0
    return {code, label, count, recovered:seen, unrecovered:count-seen}
  }).sort((a,b) => b.unrecovered - a.unrecovered)
  return {
    total:first.length, recovered:recovered.length, unrecovered:first.length-recovered.length,
    unlinked:pick('unlinkedFailures').length, sameSecond:recovered.filter(r => r.recoveredAt===r.created).length,
    items
  }
}

// Stripe's inclusive time limits are in seconds. The chart and its drilldown
// use the same boundaries, including the last second of the snapshot.
export function chargeHours(snapshot) {
  const end = Math.floor(Date.parse(snapshot?.generatedAt)/1000)
  if (!Number.isFinite(end)) return []
  const first = end-86400
  const hours = Array.from({length:24},(_,index)=>{
    const from=first+index*3600, date=adminDate(from*1000)
    return {from, until:index===23 ? end : from+3599, day:date.slice(0,10), label:date.slice(11,16),
      paid:0, failed:0, pending:0, count:0, observed:!snapshot.charges.more, partial:false,
      sources:{issuer_declined:0,blocked:0,other:0}}
  })
  let oldest=24
  for (const row of snapshot.charges.rows) {
    if (!Number.isFinite(row.created) || row.created<first || row.created>end) continue
    const index=Math.min(23,Math.floor((row.created-first)/3600))
    const hour=hours[index]
    oldest=Math.min(oldest,index)
    hour.count++
    if (row.status==='succeeded') hour.paid++
    if (row.status==='pending') hour.pending++
    if (row.status==='failed') {
      hour.failed++
      hour.sources[declineSource(row)]++
    }
  }
  for (let i=oldest; i<24; i++) hours[i].observed=true
  if (snapshot.charges.more && hours[oldest]) hours[oldest].partial=true
  return hours
}
export const chargesInHour=(rows,hour)=>hour ? rows.filter(row=>row.created>=hour.from && row.created<=hour.until) : rows

export const declineSources = {issuer_declined:'发卡行拒绝',blocked:'Stripe 拦截',other:'其他结果'}
export const attemptFilters = {
  failedIntents:'首次失败（按意图）', recovered:'失败后成功', unrecovered:'未见成功（按意图）',
  repeatFailures:'重复失败', unlinkedFailures:'无法关联支付意图'
}
export const declineSource = row => ['issuer_declined','blocked'].includes(row.type) ? row.type : 'other'
export function failureSources(rows) {
  const totals = { issuer_declined:0, blocked:0, other:0 }
  for (const r of rows || []) if (r.status==='failed') totals[declineSource(r)]++
  return Object.entries(totals).filter(([,n]) => n>0)
}

// The server numbers failures in the current snapshot only. No PaymentIntent ID
// needs to be sent to the browser to drill from a counter to its exact members.
export function filterCharges(rows, {stage, source, reason, metric}) {
  return rows.filter(r => {
    if (stage!=='failed') return stage==='all' || r.status===stage
    if (r.status!=='failed' || (reason && reason!==chargeReason(r)) || (source && source!==declineSource(r))) return false
    switch(metric) {
      case 'failedIntents': return r.failureIndex===1
      case 'repeatFailures': return r.failureIndex>1
      case 'unlinkedFailures': return r.failureIndex===0
      case 'recovered': return r.failureIndex===1 && r.recoveredAt!=null
      case 'unrecovered': return r.failureIndex===1 && r.recoveredAt==null
      default: return true
    }
  })
}

export function siteFailures(rows, stage = 'all', confirmations = []) {
  const items = rows.map(row => {
    const initial = Number(row.initialEvents || 0), renewal = Number(row.renewalEvents || 0)
    const counts = { all: Number(row.events), initial, renewal, other: Number(row.events) - initial - renewal }
    const time = stage === 'all' ? row.lastAt : row[stage + 'At']
    return { code: row.failureCode, label: failureLabel(row.failureCode, row.reason), count: counts[stage], last: time, counts }
  })
  const stripe = items.reduce((sum,row) => sum + row.count, 0)
  const client = ['all','initial'].includes(stage) ? confirmations.filter(row => !Number(row.formError)).map(row => ({
    code: row.failureCode, label: row.reason, count: Number(row.events), last: row.lastAt, browser: true,
    counts: { initial: Number(row.events), renewal: 0, other: 0 }
  })) : []
  const report = ranked([...items, ...client])
  return { ...report, stripe, browser: report.total - stripe }
}

function ranked(rows) {
  const items = rows.filter(row => row.count > 0).sort((a,b) => b.count - a.count || a.code.localeCompare(b.code))
  return { items, total: items.reduce((sum, row) => sum + row.count, 0) }
}
export const problem = code => ({
  permission: '缺少读取权限', authentication: '密钥验证失败', limited: '读取频率受限', timeout: '读取超时',
  unconfigured: '未配置当前环境的 Stripe 密钥', mismatch: '密钥与所选账户不匹配',
  order_mismatch: '支付记录和订单归属不一致，已停止显示该笔 Stripe 数据',
  expired_record: '该记录的查看凭证已失效，请刷新账户后重新选择',
  ambiguous_invoice: '存在多条账单关联，未自动选择',
  monitor_credential: '独立监控密钥配置不可用，请检查服务器加密配置。收款配置未变更。',
  monitor_identity: '暂时无法确认监控密钥与收款账户一致，请稍后刷新或检查账户读取权限。',
  busy: '读取任务繁忙，请稍后再试', interrupted: '读取中断'
})[code] || '暂时无法读取'

export function accountReport(snapshot) {
  const { access, balance, charges, refunds, payouts, disputes, events } = snapshot
  const succeeded = charges?.rows?.filter(c => c.status === 'succeeded')
  const failed = charges?.rows?.filter(c => c.status === 'failed')
  const returned = refunds?.rows?.filter(r => r.status === 'succeeded')
  const pending = disputes?.rows?.filter(d => isOpen(d.status))
    .sort((a, b) => (a.due ?? Infinity) - (b.due ?? Infinity))
  const alerts = []
  if (access?.chargesEnabled === false) alerts.push('账户已暂停收款')
  if (access?.payoutsEnabled === false) alerts.push('账户已暂停提现')
  if (access?.overdue > 0) alerts.push(access.overdue + ' 项资料已逾期')
  if (balance?.available?.some(b => b.amount < 0)) alerts.push('存在负数可用余额')
  if (pending?.length) alerts.push(pending.length + ' 笔争议待回复')
  if (payouts?.rows?.some(p => p.status === 'failed')) alerts.push('近期存在提现失败')
  if (refunds?.rows?.some(r => r.status === 'failed')) alerts.push('近期存在退款失败')
  if (events?.rows?.length) alerts.push(events.rows.length + (events.more ? '+' : '') + ' 个事件有投递未成功')
  const errors = Object.keys(resources).filter(key => snapshot[key]?.error)
    .map(key => resources[key] + ' · ' + problem(snapshot[key].error))
  const missing = Object.keys(resources).filter(key => snapshot[key]?.error === 'permission')
  return { succeeded, failed, returned, pending, alerts, errors, missing }
}
