const STORAGE_KEY = 'nova-pending-payment-return'
const validId = value => typeof value === 'string' && /^[a-f0-9]{32}$/.test(value)
const terminal = new Set(['CANCELLED', 'CANCELED', 'EXPIRED', 'FAILED'])

// /pay only reconciles existing Stripe orders. Never call it automatically for
// another provider: those providers may use the same endpoint to capture money.
export function createPaymentReturnRecovery({ api, storage, onChange, applyAccount, onComplete, onTerminal,
  schedule = setTimeout, cancel = clearTimeout, delays = [2000, 4000, 8000, 15000, 20000, 30000, 30000] }) {
  let pending = null, timer = null, flight = null, generation = 0, paused = false, disposed = false
  let state = { orderId: '', busy: false, phase: '', exhausted: false }
  const publish = patch => { state = { ...state, ...patch }; onChange({ ...state }) }
  const stopTimer = () => { if (timer !== null) cancel(timer); timer = null }
  function persist() { try { storage?.setItem(STORAGE_KEY, JSON.stringify(pending)) } catch { /* URL also preserves an unresolved return. */ } }
  function forget() {
    generation++; stopTimer(); pending = null; flight = null
    try { storage?.removeItem(STORAGE_KEY) } catch { /* Private browsers can deny storage. */ }
    publish({ orderId: '', busy: false, phase: '', exhausted: false })
  }
  function queue() {
    stopTimer()
    if (!pending || paused || disposed) return
    const index = pending.attempts - 1
    if (index >= delays.length) { publish({ exhausted: true }); return }
    timer = schedule(() => { timer = null; void check() }, delays[Math.max(0, index)])
  }
  function start(orderId, owner) {
    if (disposed || !validId(orderId) || !owner) return false
    if (pending?.orderId === orderId && pending.owner === owner) return true
    generation++; stopTimer(); flight = null
    let saved
    try { saved = JSON.parse(storage?.getItem(STORAGE_KEY) || 'null') } catch { /* Use the verified return ID instead. */ }
    pending = { orderId, owner, attempts: saved?.orderId === orderId && saved.owner === owner && Number.isSafeInteger(saved.attempts) ? Math.max(0, saved.attempts) : 0 }
    persist(); publish({ orderId, busy: false, phase: 'pending', exhausted: pending.attempts >= delays.length + 1 })
    return true
  }
  function restore(owner) {
    let saved
    try { saved = JSON.parse(storage?.getItem(STORAGE_KEY) || 'null') } catch { return false }
    if (!saved) return false
    if (saved.owner !== owner || !validId(saved.orderId)) { forget(); return false }
    return start(saved.orderId, owner)
  }
  function check({ manual = false } = {}) {
    if (!pending || disposed) return Promise.resolve()
    if (flight) return flight
    if (!manual && (paused || pending.attempts >= delays.length + 1)) return Promise.resolve()
    stopTimer()
    const task = pending, version = generation
    const current = () => !disposed && generation === version && pending === task
    task.attempts++; persist(); publish({ busy: true, phase: 'checking' })
    const request = (async () => {
      try {
        let order = await api(`/api/billing/orders/${task.orderId}`)
        if (!current()) return
        if (order.id !== task.orderId) throw Error('Payment order mismatch')
        if (order.status !== 'PAID' && /^stripe(?:_|$)/.test(order.mode || '')) {
          order = await api(`/api/billing/orders/${task.orderId}/pay`, { method: 'POST' })
          if (!current()) return
          if (order.id !== task.orderId) throw Error('Payment order mismatch')
        }
        if (order.status === 'PAID') {
          publish({ phase: 'refreshing' })
          const account = await api('/api/billing/account')
          if (!current()) return
          applyAccount(account); forget(); onComplete(order)
        } else if (terminal.has(order.status)) { forget(); onTerminal(order) }
        else publish({ phase: 'pending' })
      } catch (error) {
        if (!current()) return
        // Network/authorization errors are not proof that a payment failed.
        if ([401, 403, 404].includes(error.status)) task.attempts = Math.max(task.attempts, delays.length + 1)
        persist(); publish({ phase: 'unavailable' })
      } finally {
        if (current()) { flight = null; publish({ busy: false }); queue() }
      }
    })()
    flight = request
    return request
  }
  return {
    start, restore, check, forget,
    get state() { return { ...state } },
    suspend() {
      generation++; stopTimer(); pending = null; flight = null
      publish({ orderId: '', busy: false, phase: '', exhausted: false })
    },
    pause() { paused = true; stopTimer() },
    resume() { paused = false; return check() },
    dispose() { disposed = true; generation++; stopTimer(); pending = null; flight = null }
  }
}
