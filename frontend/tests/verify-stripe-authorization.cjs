// Use a local Stripe fixture to exercise the same checkout component as the storefront.
const assert = require('node:assert/strict')
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || 'playwright')

async function verifyCheckout(browser, label, orderOverrides, verifyWallet = false) {
  const page = await browser.newPage({ viewport: { width: 390, height: 844 } })
  const errors = []
  page.on('pageerror', error => errors.push(error.message))
  try {
    await page.addInitScript(overrides => {
      const probes = window.probes = {
        orderOverrides: overrides,
        confirmations: 0,
        verifications: 0,
        paid: 0,
        busy: [],
        handlers: {}
      }
      window.Stripe = () => ({
        initCheckout: async () => ({
          createPaymentElement(options) {
            probes.cardOptions = options
            const handlers = {}
            return {
              on(name, handler) { handlers[name] = handler },
              mount(element) {
                element.textContent = 'Secure card form'
                queueMicrotask(() => handlers.ready())
              },
              destroy() {}
            }
          },
          createExpressCheckoutElement() {
            return {
              on(name, handler) { probes.handlers[name] = handler },
              mount(element) {
                element.textContent = 'Google Pay'
                queueMicrotask(() => probes.handlers.ready({ availablePaymentMethods: { googlePay: true } }))
              },
              destroy() {}
            }
          },
          async updateEmail() { return {} },
          async confirm() { probes.confirmations++; return {} },
          destroy() {}
        })
      })
    }, orderOverrides)

    const origin = process.env.STRIPE_FIXTURE_ORIGIN || 'http://127.0.0.1:5194'
    await page.goto(origin + '/tests/stripe-wallet.html')
    const form = page.locator('.stripe-checkout-form')
    await page.waitForFunction(() => document.querySelector('.stripe-checkout-form .billing-primary')?.disabled === false)
    assert.equal(await form.locator('.stripe-subscription-authorization').count(), 0)
    assert.doesNotMatch(await form.innerText(), /Auto-renewal:/i)
    assert.equal(await form.locator('.billing-primary').innerText(), 'Pay')
    assert.equal(await form.locator('.stripe-payment-element').innerText(), 'Secure card form')
    assert.equal(await form.locator('.stripe-native-wallets').innerText(), 'Google Pay')
    assert.deepEqual(await page.evaluate(() => window.probes.cardOptions.terms), { card: 'never' })
    assert.equal(await page.evaluate(() => window.probes.confirmations), 0)
    if (verifyWallet) {
      await page.evaluate(() => window.probes.handlers.confirm({ paymentFailed() {} }))
      await page.waitForFunction(() => window.probes.verifications === 1 && !window.probes.busy.at(-1))
      assert.deepEqual(await page.evaluate(() => [window.probes.confirmations, window.probes.paid]), [1, 0])
    }
    assert.deepEqual(errors, [])
    console.log(`${label}: checkout renders without the custom renewal line`)
  } finally {
    await page.close()
  }
}

async function main() {
  const browser = await chromium.launch({ channel: 'chrome', headless: true })
  try {
    await verifyCheckout(browser, 'Phased subscription', {
      billing_interval: 'day', interval_count: 7, first_renewal_days: 3, second_renewal_days: 7, renewal_price_minor: 237
    }, true)
    await verifyCheckout(browser, 'Regular subscription', {
      billing_interval: 'month', interval_count: 1, renewal_price_minor: 999
    })
    await verifyCheckout(browser, 'One-time purchase', { checkout_type: 'ONE_TIME' })
  } finally {
    await browser.close()
  }
}

main().catch(error => { console.error(error); process.exitCode = 1 })
