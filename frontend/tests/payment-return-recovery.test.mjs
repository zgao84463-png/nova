import test from 'node:test'
import assert from 'node:assert/strict'
import { createPaymentReturnRecovery } from '../src/payment-return-recovery.js'

const id = 'a'.repeat(32), otherId = 'b'.repeat(32), owner = 'customer@example.test'
function fixture(options = {}) {
  const values = options.values || new Map(), timers = new Map(), calls = [], accounts = [], completions = [], terminals = [], states = []
  let seq = 0, reconciles = 0
  const api = async (path, request = {}) => {
    calls.push([path, request.method || 'GET'])
    if (options.api) return options.api(path, request)
    if (path === '/api/billing/account') {
      if (options.accountError) throw Error('Account unavailable')
      return { coins: 999, unlocks: [] }
    }
    if (path.endsWith('/pay')) return { id, mode: 'stripe_test', status: ++reconciles >= (options.paidAt || 2) ? 'PAID' : 'PENDING' }
    return { id, mode: options.mode || 'stripe_test', status: options.status || 'PENDING' }
  }
  const recovery = createPaymentReturnRecovery({ api,
    storage: { getItem: key => values.get(key), setItem: (key, value) => values.set(key, value), removeItem: key => values.delete(key) },
    onChange: value => states.push(value), applyAccount: account => accounts.push(account),
    onComplete: value => completions.push(value), onTerminal: value => terminals.push(value),
    schedule: fn => { timers.set(++seq, fn); return seq }, cancel: key => timers.delete(key), delays: [1, 2], ...options.controller
  })
  const tick = async () => { const entry = timers.entries().next().value; assert.ok(entry, 'scheduled recheck'); timers.delete(entry[0]); entry[1](); await recovery.check() }
  return { recovery, values, timers, calls, accounts, completions, terminals, states, tick }
}

test('delayed paid return reconciles the same Stripe order and refreshes account before completion', async () => {
  const f = fixture(); f.recovery.start(id, owner); await f.recovery.check()
  assert.equal(f.recovery.state.orderId, id); assert.equal(f.completions.length, 0)
  await f.tick()
  assert.equal(f.recovery.state.orderId, ''); assert.equal(f.completions.length, 1); assert.equal(f.accounts.length, 1)
  assert.deepEqual(f.calls.map(x => x[0]), [`/api/billing/orders/${id}`, `/api/billing/orders/${id}/pay`, `/api/billing/orders/${id}`, `/api/billing/orders/${id}/pay`, '/api/billing/account'])
  assert.equal(f.values.size, 0); assert.equal(f.timers.size, 0)
})

test('automatic retries stop at budget; manual status checking remains available', async () => {
  const f = fixture({ paidAt: 99 }); f.recovery.start(id, owner); await f.recovery.check(); await f.tick(); await f.tick()
  assert.equal(f.recovery.state.exhausted, true); assert.equal(f.timers.size, 0)
  const before = f.calls.length; await f.recovery.resume(); assert.equal(f.calls.length, before)
  await f.recovery.check({ manual: true }); assert.equal(f.calls.length, before + 2)
  assert.equal(f.recovery.state.orderId, id)
})

test('refresh preserves unresolved order and retry budget; another account cannot inherit it', async () => {
  const f = fixture({ paidAt: 99 }); f.recovery.start(id, owner); await f.recovery.check(); f.recovery.dispose()
  const g = fixture({ values: f.values }); assert.equal(g.recovery.restore(owner), true); await g.recovery.check()
  assert.equal(JSON.parse([...g.values.values()][0]).attempts, 2)
  const h = fixture({ values: g.values }); assert.equal(h.recovery.restore('another@example.test'), false); assert.equal(h.values.size, 0)
})

test('network error retains pending and later recovers without creating or confirming a new charge', async () => {
  let attempt = 0
  const f = fixture({ api: async path => {
    if (path === '/api/billing/account') return { coins: 100 }
    if (++attempt === 1) throw Error('Timeout')
    return { id, mode: 'stripe_test', status: 'PAID' }
  } })
  f.recovery.start(id, owner); await f.recovery.check(); assert.equal(f.recovery.state.phase, 'unavailable')
  await f.tick(); assert.equal(f.completions.length, 1)
  assert.ok(f.calls.every(([path, method]) => method === 'GET'))
})

test('paid with failed wallet refresh stays blocked until account refresh succeeds', async () => {
  let unavailable = true
  const f = fixture({ api: async path => {
    if (path === '/api/billing/account') { if (unavailable) throw Error('Timeout'); return { coins: 100 } }
    return { id, status: 'PAID', mode: 'stripe_test' }
  } })
  f.recovery.start(id, owner); await f.recovery.check(); assert.equal(f.recovery.state.orderId, id); assert.equal(f.completions.length, 0)
  unavailable = false; await f.tick(); assert.equal(f.completions.length, 1)
})

test('non-Stripe pending orders are queried only, never captured automatically', async () => {
  for (const mode of ['mock', 'paypal', '', 'stripeish']) {
    const f = fixture({ mode: mode || 'unavailable' }); f.recovery.start(id, owner); await f.recovery.check()
    assert.ok(f.calls.every(([, method]) => method === 'GET')); assert.equal(f.accounts.length, 0)
  }
})

test('server terminal states release pending, but not before reconciliation for Stripe', async () => {
  for (const status of ['CANCELLED', 'EXPIRED', 'FAILED']) {
    const f = fixture({ api: async () => ({ id, mode: 'stripe_test', status }) })
    f.recovery.start(id, owner); await f.recovery.check()
    assert.equal(f.calls.length, 2); assert.equal(f.terminals.length, 1); assert.equal(f.completions.length, 0); assert.equal(f.recovery.state.orderId, '')
  }
})

test('expired local order can still reconcile as paid at Stripe', async () => {
  const f = fixture({ status: 'EXPIRED', paidAt: 1 }); f.recovery.start(id, owner); await f.recovery.check()
  assert.equal(f.completions.length, 1); assert.equal(f.terminals.length, 0)
})

test('hidden tabs stop timers and foreground rechecks; concurrent events share one request', async () => {
  let release
  const f = fixture({ api: path => new Promise(resolve => { release = () => resolve({ id, mode: 'mock', status: 'PENDING' }) }) })
  f.recovery.start(id, owner)
  const first = f.recovery.check(), second = f.recovery.check({ manual: true })
  assert.equal(first, second); assert.equal(f.calls.length, 1)
  release(); await first; assert.equal(f.timers.size, 1)
  f.recovery.pause(); assert.equal(f.timers.size, 0)
  const resumed = f.recovery.resume(); assert.equal(f.calls.length, 2); release(); await resumed
})

test('logout/disposal during a response cannot apply stale user entitlements', async () => {
  for (const stop of ['forget', 'suspend', 'dispose']) {
    let release
    const f = fixture({ api: () => new Promise(resolve => { release = resolve }) })
    f.recovery.start(id, owner); const check = f.recovery.check(); f.recovery[stop]()
    release({ id, mode: 'stripe_test', status: 'PAID' }); await check
    assert.equal(f.accounts.length, 0); assert.equal(f.completions.length, 0); assert.equal(f.timers.size, 0)
  }
})

test('session expiry suspends active work but the same user can recover after signing in again', async () => {
  const f = fixture(); f.recovery.start(id, owner); await f.recovery.check(); f.recovery.suspend()
  assert.equal(f.recovery.state.orderId, ''); assert.equal(f.values.size, 1)
  assert.equal(f.recovery.restore(owner), true); await f.recovery.check(); assert.equal(f.completions.length, 1)
})

test('invalid and mismatched order IDs cannot verify or grant entitlements', async () => {
  const f = fixture({ api: async () => ({ id: otherId, status: 'PAID', mode: 'stripe_test' }) })
  assert.equal(f.recovery.start('../bad', owner), false); await f.recovery.check(); assert.equal(f.calls.length, 0)
  f.recovery.start(id, owner); await f.recovery.check(); assert.equal(f.accounts.length, 0); assert.equal(f.recovery.state.phase, 'unavailable')
})

test('denied ownership/authentication stops automatic attempts and retains manual status UI', async () => {
  const f = fixture({ api: async () => { throw Object.assign(Error('Forbidden'), { status: 403 }) } })
  f.recovery.start(id, owner); await f.recovery.check()
  assert.equal(f.timers.size, 0); assert.equal(f.recovery.state.exhausted, true); assert.equal(f.recovery.state.orderId, id)
})

test('unavailable browser storage does not prevent return recovery', async () => {
  const f = fixture({ paidAt: 1, controller: { storage: { getItem() { throw Error() }, setItem() { throw Error() }, removeItem() { throw Error() } } } })
  f.recovery.start(id, owner); await f.recovery.check(); assert.equal(f.completions.length, 1)
})
