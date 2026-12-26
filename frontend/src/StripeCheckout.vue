<script setup>
import { computed, nextTick, onMounted, onBeforeUnmount, ref, watch } from 'vue'
import { prepareStripeCheckout, discardStripeCheckout } from './stripe-loader.js'
import PaymentFormSkeleton from './PaymentFormSkeleton.vue'
import { createFailureReporter } from './payment-failures.js'
import { cardFailurePrompt } from './payment-retry.js'
import { renewalPrice } from './billing-price.js'
const props = defineProps({ checkout: Object, order: Object, api: Function, preloadedCard: Object, waitingForOrder: Boolean, collectReceiptEmail: Boolean })
const emit = defineEmits(['paid', 'busy', 'ready', 'reload'])
const target = ref(null), walletTarget = ref(null), walletReady = ref(false), ready = ref(false), busy = ref(false), error = ref(''), awaitingVerification = ref(false)
const walletAvailability = ref({ applePay: false, googlePay: false })
const hasWallet = computed(() => walletAvailability.value.applePay || walletAvailability.value.googlePay)
const bothWallets = computed(() => walletAvailability.value.applePay && walletAvailability.value.googlePay)
const invalidSubscription = computed(() => {
  const order = props.order
  if (order?.checkout_type !== 'SUBSCRIPTION') return false
  const positive = n => Number.isSafeInteger(Number(n)) && Number(n) > 0
  const price = Number(order.price_minor), renewal = renewalPrice(order)
  const first = Number(order.first_renewal_days ?? 0), second = Number(order.second_renewal_days ?? 0)
  return order.price_minor == null || !Number.isSafeInteger(price) || price < 0 ||
    !Number.isSafeInteger(renewal) || renewal < 0 || !/^[A-Z]{3}$/.test(order.currency || '') ||
    !['day', 'week', 'month', 'year'].includes(order.billing_interval) || !positive(order.interval_count) ||
    ((first !== 0 || second !== 0) && !(positive(first) && positive(second)))
})
const loadFailed = ref(false)
const receiptEmail = ref('')
const needsReceiptEmail = computed(() => Boolean(props.collectReceiptEmail && props.checkout && !props.checkout.emailLocked && !props.checkout.email))
const failureDialog = ref(null), failurePrompt = ref(null)
async function showCardFailure(cause) {
  const prompt = cardFailurePrompt(cause)
  if (!prompt || disposed) return
  failurePrompt.value = prompt
  await nextTick()
  if (!disposed && !failureDialog.value.open) failureDialog.value.showModal()
}
function dismissCardFailure() {
  failureDialog.value?.close()
  failurePrompt.value = null
}
let paymentElement, walletElement, actions, disposed = false, loadTimer, reportFailure
function cardReady() {
  if (disposed) return
  clearTimeout(loadTimer)
  ready.value = true
  if (loadFailed.value) error.value = ''
  loadFailed.value = false
  emit('ready')
}
function releaseCheckout(checkout) {
  clearTimeout(loadTimer)
  walletElement?.destroy?.()
  paymentElement?.destroy?.()
  paymentElement = walletElement = actions = null
  discardStripeCheckout(checkout)
}
async function loadCheckout(checkout, previous) {
  releaseCheckout(previous)
  ready.value = walletReady.value = loadFailed.value = awaitingVerification.value = false
  walletAvailability.value = { applePay: false, googlePay: false }
  error.value = ''
  receiptEmail.value = ''
  if (!checkout || !props.order) return
  const isCurrent = () => !disposed && props.checkout === checkout
  reportFailure = createFailureReporter(props.api, props.order.id)
  const report = reportFailure
  if (invalidSubscription.value) {
    report('FORM_LOAD', null, 'validation_error')
    error.value = 'Subscription details are unavailable. Please choose another offer.'
    return
  }
  loadTimer = setTimeout(() => { if (isCurrent() && !ready.value) { loadFailed.value = true; report('FORM_TIMEOUT', null, 'form_load_timeout'); error.value = 'The secure form is taking longer than expected. Please try again.' } }, 20000)
  try {
    const stripeSession = await prepareStripeCheckout(checkout)
    if (!isCurrent()) return
    actions = stripeSession
    if (props.preloadedCard) cardReady()
    else {
      paymentElement = stripeSession.createPaymentElement({ fields: { billingDetails: { name: 'never', email: 'never', phone: 'never', address: 'never' } }, terms: { card: 'never' } })
      paymentElement.on('ready', () => { if (isCurrent()) cardReady() })
      paymentElement.on('loaderror', event => { if (isCurrent()) { clearTimeout(loadTimer); ready.value = false; loadFailed.value = true; report('FORM_LOAD', event, 'form_load_error'); error.value = 'Unable to load the secure payment form. Please try again.' } })
      paymentElement.mount(target.value)
    }
    // Allow supported browsers to offer wallet setup even without an existing saved card.
    try {
      walletElement = stripeSession.createExpressCheckoutElement({ buttonHeight: 48,
        buttonTheme: { applePay: 'black', googlePay: 'black' },
        buttonType: { applePay: 'plain', googlePay: 'plain' },
        paymentMethods: { applePay: 'always', googlePay: 'always', link: 'never', amazonPay: 'never', paypal: 'never', klarna: 'never' } })
      walletElement.on('ready', event => { if (isCurrent()) { walletAvailability.value = { applePay: Boolean(event.availablePaymentMethods?.applePay), googlePay: Boolean(event.availablePaymentMethods?.googlePay) }; walletReady.value = true } })
      walletElement.on('loaderror', event => { if (isCurrent()) { report('WALLET_LOAD', event, 'wallet_load_error'); walletAvailability.value = { applePay: false, googlePay: false }; walletReady.value = true } })
      walletElement.on('confirm', event => { if (isCurrent()) void confirm(event) })
      walletElement.mount(walletTarget.value)
    } catch (e) { report('WALLET_LOAD', e, 'wallet_load_error'); walletReady.value = true; walletElement?.destroy?.(); walletElement = null }
  } catch (e) { if (isCurrent()) { report('FORM_LOAD', e, 'form_load_error'); clearTimeout(loadTimer); walletReady.value = true; loadFailed.value = true; error.value = e.message } }
}
onMounted(() => { watch(() => props.checkout, loadCheckout, { immediate: true, flush: 'post' }) })
async function verify() {
  if (busy.value) return
  busy.value = true; emit('busy', true); error.value = ''
  try {
    const order = await props.api(`/api/billing/orders/${props.order.id}/pay`, { method: 'POST' })
    if (order.status === 'PAID') emit('paid', { mode: order.mode })
    else { awaitingVerification.value = true; error.value = 'Payment is still processing. Check again shortly; do not pay again.' }
  } catch (e) { reportFailure('VERIFY', e); error.value = e.message } finally { busy.value = false; emit('busy', false) }
}
async function confirm(walletEvent = null) {
  if (!props.checkout || !actions || props.waitingForOrder) return
  if ((walletEvent ? !walletReady.value || !hasWallet.value : !ready.value) || busy.value || awaitingVerification.value || failurePrompt.value) return
  busy.value = true; emit('busy', true); error.value = ''
  let confirmationStarted = false
  const email = (props.checkout.email || receiptEmail.value).trim()
  try {
    if (!props.checkout.emailLocked) {
      const emailResult = await actions.updateEmail(email)
      if (emailResult?.type === 'error') throw Object.assign(new Error(emailResult.error?.message || 'Enter a valid email address.'), { code: emailResult.error?.code || 'invalid_email', type: emailResult.error?.type })
    }
    let confirmationOptions
    if (walletEvent) confirmationOptions = { expressCheckoutConfirmEvent: walletEvent }
    else if (props.preloadedCard) {
      const method = await props.preloadedCard.paymentMethod(email)
      if (method.error) throw Object.assign(new Error(method.error.message || 'Check your card details.'), { code: method.error.code, type: method.error.type })
      confirmationOptions = { paymentMethod: method.paymentMethod.id, redirect: 'if_required' }
    }
    confirmationStarted = true
    const result = await actions.confirm(confirmationOptions)
    if (result?.type === 'error') throw Object.assign(new Error(result.error?.message || 'Payment could not be completed.'), { code: result.error?.code, decline_code: result.error?.decline_code, type: result.error?.type })
    awaitingVerification.value = true; busy.value = false; await verify()
  } catch (e) {
    reportFailure('CONFIRM', e); error.value = e.message
    // Once confirm receives the wallet event, Stripe owns its completion callback.
    // Only failures before that handoff (such as email validation) need our callback.
    if (walletEvent && !confirmationStarted) {
      try { await walletEvent.paymentFailed?.({ reason: 'fail', message: e.message }) } catch { /* Preserve the original payment error and recovery prompt. */ }
    }
    await showCardFailure(e)
  } finally { busy.value = false; emit('busy', false) }
}
onBeforeUnmount(() => { disposed = true; releaseCheckout(props.checkout) })
</script>
<template>
  <form class="stripe-checkout-form" lang="en" @submit.prevent="confirm()">
    <p v-if="checkout?.test" class="billing-disclosure">Stripe sandbox · Test payments only</p>
    <div v-if="!invalidSubscription && !preloadedCard" v-show="!loadFailed" class="stripe-card-slot" :class="{ 'stripe-card-loading': !ready }" :aria-busy="!ready && !loadFailed">
      <PaymentFormSkeleton v-if="!ready && !loadFailed" class="stripe-card-skeleton" />
      <div ref="target" class="stripe-payment-element"></div>
    </div>
    <label v-if="needsReceiptEmail" class="stripe-receipt-email">
      <span>Email for receipt</span>
      <input v-model="receiptEmail" type="email" autocomplete="email" required :disabled="busy || awaitingVerification" />
    </label>
    <p v-if="error" class="billing-error" role="alert">{{ error }}</p>
    <button v-if="loadFailed && !awaitingVerification" type="button" class="billing-decline" :disabled="busy" @click="emit('reload')">Try again</button>
    <button type="submit" class="billing-primary" :disabled="waitingForOrder || !ready || busy || awaitingVerification">{{ busy ? 'Processing…' : 'Pay' }}</button>
    <div class="stripe-wallet-options" :inert="waitingForOrder || busy || awaitingVerification || undefined">
      <p class="stripe-wallet-divider">Or pay with</p>
      <div class="stripe-wallet-buttons">
        <div v-show="!walletReady || hasWallet" class="stripe-native-wallets" :class="{ 'stripe-native-both': !walletReady || bothWallets, 'stripe-native-google': walletReady && !walletAvailability.applePay }"><div ref="walletTarget"></div></div>
        <button v-if="!walletAvailability.applePay" class="stripe-wallet-unavailable stripe-wallet-apple" type="button" disabled aria-label="Apple Pay"><svg viewBox="0 0 24 24" aria-hidden="true"><path fill="currentColor" d="M17.05 20.28c-.98.95-2.05.8-3.08.35-1.09-.46-2.09-.48-3.24 0-1.44.62-2.2.44-3.06-.35C2.79 15.25 3.42 7.59 8.92 7.31c1.34.07 2.27.76 3.05.82 1.17-.24 2.29-.95 3.54-.86 1.5.12 2.63.72 3.38 1.8-3.1 1.87-2.36 5.98.48 7.13-.57 1.5-1.31 2.99-2.32 4.08zM12.03 7.25c-.15-2.23 1.66-4.07 3.74-4.25.29 2.58-2.34 4.5-3.74 4.25z"/></svg><span>Pay</span></button>
        <button v-if="!walletAvailability.googlePay" class="stripe-wallet-unavailable stripe-wallet-google" type="button" disabled aria-label="Google Pay"><svg viewBox="0 0 24 24" aria-hidden="true"><path fill="#4285F4" d="M21.6 12.23c0-.71-.06-1.39-.18-2.05H12v3.88h5.38a4.6 4.6 0 0 1-1.99 3.02v2.51h3.22c1.89-1.74 2.99-4.3 2.99-7.36z"/><path fill="#34A853" d="M12 22c2.7 0 4.96-.9 6.61-2.41l-3.22-2.51c-.9.6-2.04.96-3.39.96-2.6 0-4.81-1.76-5.6-4.12H3.08v2.59A10 10 0 0 0 12 22z"/><path fill="#FBBC05" d="M6.4 13.92a6 6 0 0 1 0-3.84V7.49H3.08a10 10 0 0 0 0 9.02l3.32-2.59z"/><path fill="#EA4335" d="M12 5.96c1.47 0 2.79.51 3.82 1.51l2.87-2.87A9.6 9.6 0 0 0 12 2a10 10 0 0 0-8.92 5.49l3.32 2.59c.79-2.36 3-4.12 5.6-4.12z"/></svg><span>Pay</span></button>
      </div>
    </div>
    <button v-if="awaitingVerification" type="button" class="billing-decline" :disabled="busy" @click="verify">Check payment status</button>
    <dialog ref="failureDialog" class="stripe-failure-dialog" role="alertdialog" aria-modal="true" aria-labelledby="stripe-failure-title" aria-describedby="stripe-failure-message stripe-failure-note" @close="failurePrompt = null">
      <template v-if="failurePrompt">
        <h2 id="stripe-failure-title">{{ failurePrompt.title }}</h2>
        <p id="stripe-failure-message">{{ failurePrompt.message }}</p>
        <p id="stripe-failure-note" class="stripe-failure-note">{{ failurePrompt.virtualCardNote }}</p>
        <button type="button" class="billing-primary" autofocus @click="dismissCardFailure">Try another card</button>
      </template>
    </dialog>
  </form>
</template>
<style scoped>
.stripe-checkout-form{margin-top:20px}.stripe-payment-element{min-height:100px}
.stripe-receipt-email{display:grid;gap:6px;margin-top:14px;font-size:13px}
.stripe-receipt-email input{width:100%;box-sizing:border-box;padding:11px 12px;border:1px solid #494949;border-radius:8px;background:#101010;color:inherit;font:inherit}
.stripe-failure-dialog{position:fixed;inset:0;box-sizing:border-box;width:calc(100% - 40px);max-width:380px;max-height:calc(100dvh - 40px);margin:auto;padding:24px;border:2px solid #d7b46d;border-radius:16px;background:#101010;color:#fff;box-shadow:0 20px 70px #0009;overflow:auto;text-align:left}
.stripe-failure-dialog::backdrop{background:#000b}.stripe-failure-dialog h2{margin:0 0 14px;font-size:22px;line-height:1.3;color:#efd49e}.stripe-failure-dialog p{margin:0 0 16px;font-size:16px;line-height:1.5}.stripe-failure-dialog .stripe-failure-note{font-size:13px;color:#c7c0b4}.stripe-failure-dialog .billing-primary{width:100%;min-height:48px;margin-top:6px;padding:12px;border:2px solid #ffe8b9;border-radius:10px;background:linear-gradient(135deg,#ffe4ac,#eac178);color:#23190c;font-size:15px;font-weight:750;cursor:pointer}.stripe-failure-dialog .billing-primary:focus-visible{outline:2px solid #f0ce8c;outline-offset:3px}
.stripe-card-slot{position:relative}.stripe-card-loading{min-height:278px}.stripe-card-skeleton{position:absolute;inset:0;z-index:1}.stripe-card-loading .stripe-payment-element{min-height:278px}
.stripe-wallet-options{margin:18px 0 0}.stripe-wallet-divider{display:flex;align-items:center;gap:12px;color:#a8a39a;font-size:11px;margin:0 0 12px}.stripe-wallet-divider:before,.stripe-wallet-divider:after{content:'';height:1px;background:#393328;flex:1}
.stripe-wallet-buttons{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:8px;padding:6px 8px;border:1px solid #514630;border-radius:11px;background:#101010;min-width:0}
.stripe-native-wallets{grid-column:1;grid-row:1;min-width:0;z-index:1}.stripe-native-both{grid-column:1/-1}.stripe-native-google{grid-column:2}
.stripe-wallet-unavailable{grid-row:1;z-index:2;display:flex;align-items:center;justify-content:center;gap:2px;min-width:0;height:48px;padding:0 8px;background:#000;border:1px solid #494949;border-radius:8px;color:#fff;font-family:Arial,sans-serif;font-size:24px;font-weight:500;line-height:1;opacity:.5;cursor:not-allowed}
.stripe-wallet-unavailable svg{width:24px;height:24px;flex:0 0 24px}.stripe-wallet-apple{grid-column:1}.stripe-wallet-google{grid-column:2}
</style>
