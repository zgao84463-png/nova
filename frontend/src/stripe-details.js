import { adminDate, adminInstant } from './admin-time.js'
import { money, failureLabel, disputeReason } from './stripe-monitor.js'

const labels={
  succeeded:'成功', failed:'失败', pending:'处理中', paid:'已付', open:'待支付', void:'已作废',
  draft:'草稿', uncollectible:'无法收回', available:'可用', subscription_create:'订阅创建',
  subscription_cycle:'周期续费', subscription_update:'订阅变更', manual:'手动账单',
  card:'银行卡', apple_pay:'Apple Pay', google_pay:'Google Pay', link:'Link', card_present:'线下银行卡',
  issuer_declined:'发卡行拒绝', blocked:'Stripe 拦截', invalid:'支付信息无效', authorized:'已授权',
  manual_review:'人工审核', normal:'正常', elevated:'较高', highest:'最高', not_assessed:'未评估', unknown:'未知',
  approved_by_network:'卡组织已批准', declined_by_network:'卡组织已拒绝', not_sent_to_network:'未送达卡组织',
  reversed_after_approval:'授权后已撤销', authenticated:'验证通过', attempt_acknowledged:'已尝试验证',
  exempted:'豁免', not_supported:'不支持', processing_error:'处理错误', do_not_try_again:'请勿重试',
  confirm_card_data:'核对卡片信息', try_again_later:'稍后重试',
  INITIAL:'初始支付', RENEWAL:'续费', CONFIRM:'付款确认', SESSION_EXPIRED:'结账过期', PAYMENT_CANCELED:'支付取消',
  CHECKOUT_REQUEST:'结账请求', STRIPE_API:'Stripe 接口', VERIFY:'核对支付状态', WALLET_LOAD:'钱包加载',
  FORM_LOAD:'表单加载', FORM_TIMEOUT:'表单超时'
}
export const detailLabel=key=>labels[key] || key || '未提供'
// Only retry transient reads. A stale reference needs a new list, and a rate
// limit or identity mismatch cannot be fixed by repeating the same request.
export const canRetryRead=code=>['unavailable','timeout','busy','interrupted'].includes(code)
export function evidenceStatus(d) {
  if (d?.submissions>0) return '已提交 '+d.submissions+' 次'
  if (d?.hasEvidence===true) return d.submissions===0 ? '已备材料，未提交' : '已有材料，提交状态未知'
  if (d?.submissions===0 && d.hasEvidence===false) return '暂未提供材料'
  return '未提供举证状态'
}
export function chargeSummary(c) {
  return [c.brand?.toUpperCase() || detailLabel(c.method), c.wallet && detailLabel(c.wallet),
    c.auth && '3DS '+detailLabel(c.auth)].filter(Boolean).join(' · ')
}
export function orderTimeline(result) {
  if (!result) return []
  const events=[]
  function add(value,title,note,tone='',selected=false) {
    const at=typeof value==='number' ? value*1000 : adminInstant(value)?.getTime()
    if (!Number.isFinite(at)) return
    events.push({ at, time:adminDate(at), title, note, tone, selected })
  }
  const order=result.order
  if(order) {
    add(order.createdAt,'本站创建订单',order.title)
    if(order.status==='PAID') add(order.paidAt,'本站确认到账',money(order.amount,order.currency),'success')
  }
  for(const local of result.local||[]) {
    const source=({BROWSER:'浏览器上报 · 未核验',STRIPE:'Stripe 回调',BACKEND:'服务端记录'})[local.source] || '本站记录'
    const next=local.retryAt ? ' · 当时计划重试 '+adminDate(local.retryAt) : ''
    const attempt=local.attempt ? ' · 第 '+local.attempt+' 次' : ''
    add(local.at,detailLabel(local.stage)+' · '+source,(local.reason || '原因未知')+attempt+next,'local',local.selected)
  }
  for (const c of result.provider?.history||[]) {
    const failure=c.status==='failed'
    const reason=failure ? ' · '+failureLabel(c.reason,c.label) : ''
    add(c.at,'Stripe 扣款'+detailLabel(c.status),money(failure?c.amount:c.captured,c.currency)+reason+' · '+chargeSummary(c),
      failure?'failed':c.status==='succeeded'?'success':'')
  }
  for (const d of result.provider?.disputes||[])
    add(d.created,'持卡人提出争议',disputeReason(d.reason)+' · '+money(d.amount,d.currency),'failed')
  return events.sort((a,b)=>b.at-a.at)
}
