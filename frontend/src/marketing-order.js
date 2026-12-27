// Keep customer data out of navigation URLs, history and persistent storage.
// Only the open, authorized source dialog answers this random same-origin channel.
const namespace = key => 'nova-order-' + key
const validDate = s => /^\d{4}-\d{2}-\d{2}$/.test(s) && Number.isFinite(Date.parse(s))
const validKey = key => /^[a-f0-9]{32}$/.test(key)
export const sourceExpired = '订单来源已失效或当前账号无权查看，请回到原报表重新打开。'

export function shareOrder(read) {
  if (!globalThis.BroadcastChannel || !globalThis.crypto?.getRandomValues) return null
  const key = Array.from(crypto.getRandomValues(new Uint8Array(16)), n => n.toString(16).padStart(2, '0')).join('')
  const channel = new BroadcastChannel(namespace(key))
  channel.onmessage = ({ data }) => {
    if (data !== 'read') return
    try { channel.postMessage(read()) } catch { channel.postMessage(null) }
  }
  return { key, close: () => channel.close() }
}

export function receiveOrder(key, timeout = 4000) {
  if (!validKey(key) || !globalThis.BroadcastChannel) return Promise.resolve(null)
  return new Promise(resolve => {
    const channel = new BroadcastChannel(namespace(key))
    const timer = setTimeout(() => finish(null), timeout)
    function finish(value) {
      clearTimeout(timer)
      channel.close()
      resolve(value)
    }
    channel.onmessage = event => finish(event.data)
    channel.postMessage('read')
  })
}

// Only transfer the report filters and pagination. Never copy result rows,
// authentication state, response snapshots or another workspace's preferences.
export function orderContext(source, expectedScope) {
  if (!source || source.scope !== expectedScope) return null
  const { order, state } = source
  if (!order || !/^[a-zA-Z0-9_-]{1,100}$/.test(order.orderId || '') ||
      !validDate(order.from) || order.from !== order.to || !/^[A-Z]{3}$/.test(order.currency || '')) return null
  if (!state?.applied || !validDate(state.applied.from) || !validDate(state.applied.to) ||
      state.applied.from > state.applied.to || !Number.isSafeInteger(state.page) || state.page < 1 ||
      ![10,20,50,100].includes(state.size)) return null
  const fields = ['from','to','dimension','operatorId','dramaId','accountId','currency','sort']
  const pick = obj => Object.fromEntries(fields.filter(k => ['number','string'].includes(typeof obj[k])).map(k => [k, obj[k]]))
  return {
    order: { from: order.from, to: order.to, orderId: order.orderId, currency: order.currency },
    state: { applied: pick(state.applied), filter: pick(state.filter || state.applied), page: state.page, size: state.size }
  }
}
