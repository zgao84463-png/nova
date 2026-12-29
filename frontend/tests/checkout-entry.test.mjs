import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import vm from 'node:vm'
import { webcrypto } from 'node:crypto'

// Execute the real modal setup with a fake payment destination and event transport.
// No Stripe calls, card data, ad delivery or real orders are involved.
const file = await readFile(new URL('../src/BillingModal.vue', import.meta.url), 'utf8')
const setup = file.match(/<script setup>([\s\S]*?)<\/script>/)[1].replace(/^import .*$/gm, '')
function fixture({ action = 'stripe_elements', failOrder = false, failCheckout = false, failTracking = false, conflict } = {}) {
  const events = [], redirects = [], payments = [], requests = []
  let next = 0
  const props = { open: true, dramaId: 1, episode: 1, api: async (path, options) => {
    requests.push(path)
    if (path === '/api/billing/orders') {
      if (conflict?.at === 'order') throw conflict
      if (failOrder) throw Error('Order unavailable')
      return { id: 'order-' + ++next, status: 'PENDING', mode: 'stripe_test' }
    }
    if (path.endsWith('/checkout')) {
      if (conflict?.at === 'checkout') throw conflict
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
    watch: () => {}, onMounted: () => {}, onUnmounted: () => {}, nextTick: callback => Promise.resolve().then(callback),
    displayPrice: () => '$4.90',
    billingCycle: () => '', vipLabel: () => '', billingScreens: () => [],
    initializeTraffic: async () => {}, prepareStripeCheckout: async () => {}, discardStripeCheckout: () => {},
    trackCheckout: (id, key) => { events.push({ id, key }); return Promise.resolve(!failTracking) },
    crypto: webcrypto, sessionStorage: { setItem() {} },
    window: { location: { assign: url => redirects.push(url) } }, URL, Date, Set,
    setInterval, clearInterval
  })
  vm.runInContext(setup + '\nglobalThis.modalTest = {choose, retryPayment, pay, stripeBusy, paymentMode, stripeReady, order, busy, error, products, stage, limitDialog, limitNotice, dismiss, restoreOfferFocus};', context)
  context.modalTest.paymentMode.value = 'stripe_test'
  const dialog = { open: false, showModal() { this.open = true }, close() { this.open = false } }
  context.modalTest.limitDialog.value = dialog
  return { ...context.modalTest, events, redirects, payments, requests, dialog }
}
const plan = { id: 'weekly', cycle_configured: true }

const offer = { id: 'intro', currency: 'USD', price_minor: 2999, initial_price_minor: 490, purchase_limit: 3 }

test('the fourth selection only explains the cap and leaves a pending order for another offer untouched', async () => {
  const f = fixture()
  const limited = { ...offer, purchase_limit_reached: true }
  f.products.value = [limited, plan]
  const previous = { id: 'other-pending', status: 'PENDING' }
  f.order.value = previous
  await f.choose(limited)
  assert.ok(f.dialog.open)
  assert.match(f.limitNotice.value.message, /\$4\.90.*3 times.*account/)
  assert.equal(f.stage.value, 'plans')
  assert.equal(f.order.value, previous)
  assert.deepEqual([f.requests, f.events, f.payments], [[], [], []])
  f.dismiss()
  assert.equal(f.dialog.open, false)
  assert.equal(f.stage.value, 'plans')
})

test('stale catalog limit conflicts at order or checkout show the same dialog and protect other choices', async () => {
  for (const at of ['order', 'checkout']) {
    const f = fixture({ conflict: { status: 409, purchaseLimit: 3, message: 'server limit', at } })
    const available = { ...offer, purchase_limit_reached: false }
    f.products.value = [available, { ...available, id: 'another-offer' }, plan]
    await f.choose(available)
    assert.equal(f.dialog.open, true)
    assert.equal(f.error.value, '')
    assert.equal(f.stage.value, 'plans')
    assert.equal(f.events.length, 0)
    assert.equal(f.payments.length, 0)
    assert.equal(f.requests.length, at === 'order' ? 1 : 2)
    f.dialog.close()
    f.restoreOfferFocus()
    await f.choose(f.products.value[1])
    assert.equal(f.dialog.open, true)
    assert.equal(f.requests.length, at === 'order' ? 1 : 2)
    assert.equal(f.products.value[2].purchase_limit_reached, undefined)
  }
})

test('a different pending checkout is not reported as three successful purchases', async () => {
  const f = fixture({ conflict: { status: 409, message: 'Another $4.90 checkout is pending.', at: 'order' } })
  f.products.value = [offer]
  await f.choose(offer)
  assert.equal(f.dialog.open, false)
  assert.equal(f.error.value, 'Another $4.90 checkout is pending.')
  assert.equal(f.limitNotice.value, null)
})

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
