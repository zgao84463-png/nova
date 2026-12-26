import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'

// Exercise the actual transport with a fake network; never contacts an ad platform.
const source = (await readFile(new URL('../src/traffic.js', import.meta.url), 'utf8'))
  .replace("(import.meta.env.VITE_API_BASE||'')", "''")
async function fixture(respond) {
  globalThis.location = { href: 'https://example.test/?traffic_id=fixture' }
  const requests = []
  globalThis.fetch = async (url, options) => {
    requests.push({ url, ...options, body: options?.body ? JSON.parse(options.body) : undefined })
    const value = await respond(url, options, requests)
    return { ok: true, status: 200, json: async () => ({ data: url.endsWith('/csrf') ? { token: 'fixture' } : value }) }
  }
  return { requests, tracker: await import('data:text/javascript;base64,' + Buffer.from(source + '\n// ' + Math.random()).toString('base64')) }
}

test('initialization and browsing never submit checkout; submission uses a keepalive request with only server-owned order identity', async () => {
  const { tracker, requests } = await fixture(() => '')
  await tracker.initializeTraffic()
  await tracker.trackPaywall('COINS')
  assert.equal(requests.filter(r => r.url.endsWith('/checkout')).length, 0)
  assert.equal(await tracker.trackCheckout('order-1', 'submission-1'), true)
  const checkout = requests.filter(r => r.url.endsWith('/checkout'))
  assert.equal(checkout.length, 1)
  assert.equal(checkout[0].keepalive, true)
  assert.deepEqual(checkout[0].body, { orderId: 'order-1', requestKey: 'submission-1' })
  assert.equal(checkout[0].headers['X-XSRF-TOKEN'], 'fixture')
  assert.equal(requests.some(r => /purchase|subscribe|registration/.test(r.url)), false)
})

test('network retry retains the exact submission key and returns success even for an empty backend event id', async () => {
  let failures = 1
  const { tracker, requests } = await fixture(url => {
    if (url.endsWith('/checkout') && failures-- > 0) throw new Error('Temporary offline')
    return ''
  })
  assert.equal(await tracker.trackCheckout('order-2', 'submission-2'), true)
  const checkout = requests.filter(r => r.url.endsWith('/checkout'))
  assert.equal(checkout.length, 2)
  assert.deepEqual(checkout[0].body, checkout[1].body)
})

test('tracking outage is bounded and returns failure without blocking payment', async () => {
  const { tracker, requests } = await fixture(url => {
    if (url.endsWith('/checkout')) throw new Error('Offline')
    return ''
  })
  assert.equal(await tracker.trackCheckout('order-3', 'submission-3'), false)
  assert.equal(requests.filter(r => r.url.endsWith('/checkout')).length, 3)
})
