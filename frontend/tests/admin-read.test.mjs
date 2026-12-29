import assert from 'node:assert/strict'
import test from 'node:test'
import { getEventListeners } from 'node:events'
import { adminReadTimeout, fetchAdminJson } from '../src/admin-read.js'

const path = '/api/admin/marketing/report?day=1'
const hanging = signal => new Promise((resolve, reject) => {
  if (signal.aborted) reject(signal.reason)
  else signal.addEventListener('abort', () => reject(signal.reason), { once: true })
})

test('only selected bootstrap and workspace reads receive a deadline', () => {
  assert.equal(adminReadTimeout(path, 'GET'), 45000)
  for (const suffix of ['me', 'sites', 'catalog-titles', 'operator/permissions', 'marketing/options', 'marketing/exports']) {
    assert.equal(adminReadTimeout('/api/admin/' + suffix, 'GET'), 20000)
  }
  for (const suffix of ['login', 'marketing/exports/report', 'marketing/settings', 'marketing/spend']) {
    for (const method of ['POST', 'PUT', 'PATCH', 'DELETE']) {
      assert.equal(adminReadTimeout('/api/admin/' + suffix, method), 0)
    }
  }
  assert.equal(adminReadTimeout('/api/admin/billing/subscriptions', 'GET'), 0)
})

test('admin lists have bounded reads without adding timeouts to writes or transfers', () => {
  for (const suffix of ['orders/options', 'operator/watch-catalog', 'orders', 'orders/report',
    'search/users', 'search/jobs', 'operators', 'operators/links', 'comments', 'playback-quality', 'playback-quality/funnel']) {
    const url = '/api/admin/' + suffix + '?page=1'
    assert.equal(adminReadTimeout(url, 'GET'), ['orders/options', 'operator/watch-catalog'].includes(suffix) ? 20000 : 45000)
    for (const method of ['POST', 'PUT', 'PATCH', 'DELETE']) assert.equal(adminReadTimeout(url, method), 0)
  }
  assert.equal(adminReadTimeout('/api/admin/orders/export', 'GET'), 0)
  assert.equal(adminReadTimeout('/api/admin/comments/123/review', 'PUT'), 0)
})

test('read timeout covers connection and body, and performs no retries', async () => {
  for (const phase of ['headers', 'body']) {
    let attempts = 0
    const owner = new AbortController()
    await assert.rejects(fetchAdminJson(path, { signal: owner.signal }, 10, async (_, { signal }) => {
      attempts++
      if (phase === 'headers') return hanging(signal)
      return { ok: true, json: () => hanging(signal) }
    }), { name: 'TimeoutError' })
    assert.equal(attempts, 1)
    assert.equal(owner.signal.aborted, false)
    assert.equal(getEventListeners(owner.signal, 'abort').length, 0)
  }
})

test('user navigation and a superseded report remain ordinary cancellations', async () => {
  for (const already of [false, true]) {
    const owner = new AbortController()
    if (already) owner.abort()
    const request = fetchAdminJson(path, { signal: owner.signal }, 500,
      async (_, { signal }) => hanging(signal))
    if (!already) owner.abort()
    await assert.rejects(request, { name: 'AbortError' })
    assert.equal(getEventListeners(owner.signal, 'abort').length, 0)
  }
})

test('a server denial with a stalled body still invalidates the report', async () => {
  for (const status of [401, 403]) {
    const { response, payload } = await fetchAdminJson(path, {}, 10, async (_, { signal }) =>
      ({ status, ok: false, json: () => hanging(signal) }))
    assert.equal(response.status, status)
    assert.deepEqual(payload, {})
  }
})

test('normal reads release the listener and preserve the selected site and session', async () => {
  const owner = new AbortController()
  const init = { signal: owner.signal, credentials: 'include', headers: { 'X-Nova-Site': 'studio.invalid' } }
  const { payload } = await fetchAdminJson(path, init, 1000, async (url, options) => {
    assert.equal(url, path)
    assert.equal(options.credentials, init.credentials)
    assert.equal(options.headers, init.headers)
    return { ok: true, json: async () => ({ code: 0, data: 123 }) }
  })
  assert.equal(payload.data, 123)
  assert.equal(getEventListeners(owner.signal, 'abort').length, 0)
})
