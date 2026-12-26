import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import vm from 'node:vm'
import { webcrypto } from 'node:crypto'

// Execute the real modal setup with a fake payment destination and event transport.
// No Stripe calls, card data, ad delivery or real orders are involved.
const file = await readFile(new URL('../src/BillingModal.vue', import.meta.url), 'utf8')
const setup = file.match(/<script setup>([\s\S]*?)<\/script>/)[1].replace(/^import .*$/gm, '')
function fixture({ action = 'stripe_elements', failOrder = false, failCheckout = false, failTracking = false } = {}) {
  const events = [], redirects = [], payments = []
  let next = 0
  const props = { dramaId: 1, episode: 1, api: async (path, options) => {
    if (path === '/api/billing/orders') {
      if (failOrder) throw Error('Order unavailable')
      return { id: 'order-' + ++next, status: 'PENDING', mode: 'stripe_test' }
    }
    if (path.endsWith('/checkout')) {
      if (failCheckout) throw Error('Checkout unavailable')
      return { action, clientSecret: path, checkoutUrl: 'https://checkout.example.test/pay' }
    }
    if (path.endsWith('/pay')) { payments.push(path); return { status: 'PENDING' } }
    if (path.endsWith('/cancel')) return {}
    throw Error('Unexpected path ' + path)
  } }
  const context = vm.createContext({
    defineProps: () => props, defineEmits: () => () => {}, defineExpose: () => {},
    ref: value => ({ value }), computed: get => ({ get value() { return get() } }),
    watch: () => {}, onMounted: () => {}, onUnmounted: () => {}, nextTick: async () => {},
    billingCycle: () => '', vipLabel: () => '', billingScreens: () => [],
    initializeTraffic: async () => {}, prepareStripeCheckout: async () => {}, discardStripeCheckout: () => {},
    trackCheckout: (id, key) => { events.push({ id, key }); return Promise.resolve(!failTracking) },
    crypto: webcrypto, sessionStorage: { setItem() {} },
    window: { location: { assign: url => redirects.push(url) } }, URL, Date, Set,
    setInterval, clearInterval
  })
  vm.runInContext(setup + '\nglobalThis.modalTest = {choose, retryPayment, pay, stripeBusy, paymentMode, stripeReady, order, busy, error};', context)
  context.modalTest.paymentMode.value = 'stripe_test'
  return { ...context.modalTest, events, redirects, payments }
}
const plan = { id: 'weekly', cycle_configured: true }

test('opening a modal does not report checkout; purchase entering the form does', async () => {
  const f = fixture()
  assert.equal(f.events.length, 0)
  await f.choose(plan)
  assert.equal(f.events.length, 1)
  assert.equal(f.events[0].id, 'order-1')
  assert.match(f.events[0].key, /^[a-f0-9-]{36}$/)
  assert.equal(f.payments.length, 0)
})
test('reopening, reloading, card/wallet submit and verification do not emit additional events', async () => {
  const f = fixture()
  await f.choose(plan)
  f.stripeReady.value = true
  await f.choose(plan)
  await f.retryPayment()
  f.stripeBusy(true); f.stripeBusy(false)
  f.stripeBusy(true); f.stripeBusy(false)
  assert.equal(f.events.length, 1)
})
test('order and checkout failures, disabled plans and unknown destinations do not report checkout', async () => {
  for (const options of [{ failOrder: true }, { failCheckout: true }, { action: 'unavailable' }]) {
    const f = fixture(options); await f.choose(plan); assert.equal(f.events.length, 0)
  }
  const f = fixture(); await f.choose({ ...plan, cycle_configured: false }); assert.equal(f.events.length, 0)
})
test('redirect checkout reports before navigation without charging', async () => {
  const f = fixture({ action: 'redirect' }); await f.choose(plan)
  assert.equal(f.events.length, 1); assert.equal(f.redirects.length, 1); assert.equal(f.payments.length, 0)
})
test('mock capture reports on entry and not on pay; tracking outage does not block checkout', async () => {
  const f = fixture({ action: 'capture', failTracking: true }); await f.choose(plan)
  assert.equal(f.events.length, 1); assert.equal(f.busy.value, false)
  await f.pay(); assert.equal(f.events.length, 1); assert.equal(f.payments.length, 1)
})
