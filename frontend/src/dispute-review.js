const statusLabels = {
  warning_needs_response: ['Inquiry · respond','查询待回应'], warning_under_review: ['Inquiry in review','查询审核中'],
  warning_closed: ['Inquiry closed','查询关闭'], needs_response: ['Needs response','待回应'],
  under_review: ['Under review','审核中'], appeal_needs_response: ['Appeal · respond','申诉待回应'],
  appeal_under_review: ['Appeal in review','申诉审核中'], won: ['Won','胜诉'], lost: ['Lost','败诉'], prevented: ['Prevented','已阻止拒付'],
  resolution:['Resolution','争议预处理'], block:['Blocked','已拦截'], chargeback:['Chargeback','拒付'], compliance:['Compliance','合规争议'], inquiry:['Inquiry','查询'],
  fraudulent:['Fraudulent','欺诈'], duplicate:['Duplicate','重复扣款'], subscription_canceled:['Subscription canceled','订阅已取消'],
  credit_not_processed:['Credit not processed','退款未到账'],product_unacceptable:['Product unacceptable','商品不符'],product_not_received:['Product not received','未收到商品'],
  general:['General','其他'], unrecognized:['Unrecognized','不认识此笔付款'], visa:['Visa','Visa'],mastercard:['Mastercard','Mastercard']
}
export function label(value,zh=false) {
  return statusLabels[value]?.[zh?1:0] || (value ? value.replaceAll('_',' ').replace(/^./,x=>x.toUpperCase()) : '—')
}
export function price(amount,currency) {
  if (amount==null || !/^[a-z]{3}$/i.test(currency||'')) return '—'
  const code=currency.toUpperCase()
  const divisor=['BIF','CLP','DJF','GNF','JPY','KMF','KRW','MGA','PYG','RWF','VND','VUV','XAF','XOF','XPF'].includes(code)?1:['BHD','JOD','KWD','OMR','TND'].includes(code)?1000:100
  return new Intl.NumberFormat('en-US',{style:'currency',currency:code,currencyDisplay:'code'}).format(Number(amount)/divisor)
}
export const isOpen = status => ['needs_response','warning_needs_response','appeal_needs_response'].includes(status)
export function guidance(reason,zh=false) {
  const guide={
    fraudulent:['Verify authentication, purchase receipt and account access after payment. Check any additional network requirements.','核对验证结果、交易收据和付款后的账户使用记录，并确认卡组织的额外要求。'],
    duplicate:['Compare each receipt, transaction reference and service period. Document separate purchases or an existing refund.','对照两笔收据、交易编号和服务周期，提供独立购买或已退款记录。'],
    subscription_canceled:['Compare the renewal date with the cancellation request and effective date. Review the original terms, notices and subsequent service usage.','核对续费、取消申请和生效日期，复核订阅条款、通知及服务使用记录。'],
    credit_not_processed:['Check the refund date, amount, reference, refund terms and communications. Verify settlement before any further credit.','核对退款日期、金额、参考号、退款条款及沟通记录，避免重复退款。'],
    product_not_received:['Check the digital delivery date, entitlement or coin credit, and activity after purchase. Confirm access issues with support records.','核对数字权益交付时间、金币入账以及购买后的使用记录，结合客服记录确认访问问题。'],
    product_unacceptable:['Compare the product description with the service delivered, applicable policies and support conversations.','比对购买时的商品描述、实际交付、适用条款和客服记录。']
  }
  return (guide[reason]||['Check the reason code, receipt, delivery records, relevant terms and customer correspondence.','核对原因码、收据、服务交付、相关条款和客户沟通记录。'])[zh?1:0]
}

