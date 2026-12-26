const token = value => /^[a-zA-Z0-9_.:-]{1,100}$/.test(String(value || '')) ? String(value) : ''
export function safeFailureMessage(value) {
  return String(value || '').slice(0,2000)
    .replace(/(?:sk|rk|pk)_(?:live|test)_[a-zA-Z0-9]+|(?:cs|pi|seti)_[a-zA-Z0-9_]*_secret_[a-zA-Z0-9]+/g,'[REDACTED]')
    .replace(/[A-Z0-9._%+-]+@[A-Z0-9.-]+\.[A-Z]{2,}/gi,'[EMAIL]')
    .replace(/https?:\/\/[^\s]+/g,'[URL]')
    .replace(/\b(?:\d[ -]?){12,19}\b/g,'[CARD REDACTED]')
    .replace(/(cvc|cvv|security.?code)\s*[:=]\s*\d{3,4}/gi,'$1 [REDACTED]').slice(0,600)
}
export function createFailureReporter(api,orderId) {
  return (stage,error,fallback='unknown') => {
    const detail = error?.error || error || {}
    const attemptId = globalThis.crypto?.randomUUID?.() || `payment-${Date.now()}-${Math.random().toString(36).slice(2)}`
    const body = { attemptId,stage,code:token(detail.code)||fallback,declineCode:token(detail.decline_code),type:token(detail.type),message:safeFailureMessage(detail.message) }
    // No raw payment objects, card fields, advertising events or automatic payment retries.
    void Promise.resolve().then(()=>api(`/api/billing/orders/${orderId}/failures`,{method:'POST',body:JSON.stringify(body)})).catch(()=>{})
  }
}
