<script setup>
import { computed, nextTick, onMounted, onUnmounted, ref, watch } from 'vue'
import { initializeTraffic, trackPaywall, trackCheckout } from './traffic.js'
import { billingText, money } from './billing-text.js'
import { coinBonus } from './public-text.js'
import { legalHref } from './legal-routes.js'
import { billingScreens, nextBillingStep } from './billing-flow.js'
import { displayPrice, initialPrice, vipLabel, billingCycle, phasedRenewal } from './billing-price.js'
import { planPriceDisplay } from './plan-price-display.js'
import './billing.css'
import './billing-retention.css'
import CloseIcon from './CloseIcon.vue'
import StripeCheckout from './StripeCheckout.vue'
import StripePreloadedCard from './StripePreloadedCard.vue'
import PaymentFormSkeleton from './PaymentFormSkeleton.vue'
import { warmStripeClient, warmStripeScript, prepareStripeCheckout, discardStripeCheckout } from './stripe-loader.js'

const props = defineProps({ api: Function, loadBillingProducts: Function, prepareGuestCheckout: Function, open: { type: Boolean, default: true }, preloadedCatalog: Object, account: Object, locale: String, authenticated: Boolean, dramaId: { default: 0 }, episode: { default: 0 } })
const emit = defineEmits(['close', 'paid', 'login', 'checkout-ready'])
const bt = computed(() => billingText('en'))
const stage = ref('plans'), step = ref(0), products = ref([]), paymentMode = ref('unavailable')
const order = ref(null), busy = ref(false), loading = ref(true), error = ref(''), modal = ref(null)
const stripeCheckout = ref(null), stripeReady = ref(false), captureReady = ref(false)
const prepareStripeShell = computed(() => (props.preloadedCatalog?.mode || paymentMode.value).startsWith('stripe') || !!stripeCheckout.value)
const showStripeShell = computed(() => stage.value === 'checkout' && !captureReady.value && (!error.value || !!stripeCheckout.value))
const readyCards = ref(new Map()), selectedCard = ref(null)
const limitDialog = ref(null), limitNotice = ref(null)
// The server identifies the $4.90 offer across all screens and counts paid initial orders.
const isLimitedOffer = product => Number(product.purchase_limit) === 3
const atLimit = product => isLimitedOffer(product) && product.purchase_limit_reached === true
function showLimit(product) {
  if (disposed) return
  error.value = ''
  stage.value = 'plans'
  limitNotice.value = {
    id: product.id,
    message: `You can buy the ${displayPrice(product)} offer up to ${product.purchase_limit} times per account.`
  }
  nextTick(() => {
    if (disposed || !props.open || !limitNotice.value || limitDialog.value?.open) return
    if (limitDialog.value?.showModal) limitDialog.value.showModal()
    else {
      window.alert(limitNotice.value.message)
      restoreOfferFocus()
    }
  })
}
function restoreOfferFocus() {
  // A close event may be delivered after a rapid second selection has reopened the dialog.
  if (limitDialog.value?.open) return
  const id = limitNotice.value?.id
  limitNotice.value = null
  if (!id || !modal.value) return
  const trigger = [...modal.value.querySelectorAll('[data-product-id]')].find(el => el.dataset.productId === String(id))
  trigger?.focus({ preventScroll: true })
}
function closeLimit() {
  limitDialog.value?.close()
  restoreOfferFocus()
}
function handleLimitConflict(failure) {
  // A prefetched catalog can predate the third purchase in a different tab.
  if (failure.status !== 409 || failure.purchaseLimit !== 3) return false
  const product = products.value.find(p => p.id === requestProduct)
  if (!product || !isLimitedOffer(product)) return false
  products.value = products.value.map(p => isLimitedOffer(p) ? { ...p, purchase_limit_reached: true } : p)
  showLimit(product)
  return true
}
function cardConfig(product, key, amount = initialPrice(product)) {
  const mode = product.checkout_type === 'SUBSCRIPTION' ? 'subscription' : 'payment'
  const currency = product.currency?.toLowerCase()
  return { key, mode, amount, currency, id: JSON.stringify([product.id, key, mode, amount, currency]) }
}
const cardConfigs = computed(() => {
  const catalog = props.preloadedCatalog
  if (!catalog?.publishableKey || !catalog.mode?.startsWith('stripe')) return []
  return billingScreens(catalog.items).flatMap(({ coins, passes }) => [...coins, ...passes])
    .filter(product => product.cycle_configured !== false && !atLimit(product))
    .map(product => cardConfig(product, catalog.publishableKey))
    .filter(({ amount, currency }) => Number.isSafeInteger(amount) && amount > 0 && /^[a-z]{3}$/.test(currency))
})
const checkoutCard = computed(() => {
  const card = selectedCard.value, checkout = stripeCheckout.value
  if (!card || !checkout || !order.value) return null
  const { mode, amount, currency, key } = card.config
  const current = cardConfig(order.value, checkout.publishableKey, Number(order.value.price_minor))
  return mode === current.mode && amount === current.amount && currency === current.currency && key === current.key ? card : null
})
const visibleCard = computed(() => {
  if (!props.open || stage.value !== 'checkout' || captureReady.value) return null
  return stripeCheckout.value ? checkoutCard.value : selectedCard.value
})
const recurring = p => p.checkout_type === 'SUBSCRIPTION'
const cycle = billingCycle
const screens = computed(() => billingScreens(products.value))
const screen = computed(() => screens.value[step.value])
const hasPlans = computed(() => screen.value.coins.length || screen.value.passes.length)
const title = computed(() => ['More coins. More stories.', 'Exclusive Gift', 'Surprise Bonus'][step.value])
const count = value => Number(value).toLocaleString('en-US')
const passLabel = p => { const label = vipLabel(p); return label === '90 days' ? 'Quarterly' : label }
let requestKey = '', requestProduct = ''
let checkoutRequest = null, checkoutOrderId = '', preparedCheckout = null, disposed = false
function clearCheckoutPreparation() {
  if (!stripeCheckout.value || stripeCheckout.value.clientSecret !== preparedCheckout?.clientSecret) discardStripeCheckout(preparedCheckout)
  preparedCheckout = null; checkoutRequest = null; checkoutOrderId = ''
}
function prepareOrderCheckout(currentOrder) {
  if (checkoutRequest && checkoutOrderId === currentOrder.id) return checkoutRequest
  checkoutOrderId = currentOrder.id
  const pending = props.api(`/api/billing/orders/${currentOrder.id}/checkout`, { method: 'POST' }).then(checkout => {
    if (!disposed && order.value?.id === currentOrder.id && checkoutRequest === pending) {
      preparedCheckout = checkout
      if (checkout.action === 'stripe_elements') void prepareStripeCheckout(checkout).catch(() => {})
    }
    return checkout
  }).catch(error => { if (checkoutRequest === pending) checkoutRequest = null; throw error })
  checkoutRequest = pending
  return pending
}
const viewedSteps = new Set()
const checkoutOrders = new Set()
function trackPaymentEntry() {
  const id = order.value?.id
  if (!id || checkoutOrders.has(id)) return
  checkoutOrders.add(id)
  // A purchase click records checkout only after a payment destination is available.
  // The server deduplicates per account, link and UTC−7 day.
  void trackCheckout(id, crypto.randomUUID())
}
function stripeBusy(value) {
  busy.value = value
}
// Each retention display gets one five-minute browsing timer. It never changes purchase eligibility.
const previewDeadlines = ref({}), previewNow = ref(Date.now())
let previewTimer
const previewSeconds = computed(() => Math.max(0, Math.ceil(((previewDeadlines.value[step.value] || previewNow.value) - previewNow.value) / 1000)))
const previewClock = computed(() => String(Math.floor(previewSeconds.value / 60)).padStart(2, '0') + ':' + String(previewSeconds.value % 60).padStart(2, '0'))
watch([loading, step, stage, hasPlans], () => {
  if (loading.value || stage.value !== 'plans' || !hasPlans.value || step.value === 0 || paymentMode.value === 'unavailable') return
  previewNow.value = Date.now()
  if (!previewDeadlines.value[step.value]) previewDeadlines.value[step.value] = previewNow.value + 300000
  if (!previewTimer) previewTimer = setInterval(() => { previewNow.value = Date.now() }, 1000)
}, { flush: 'post' })
onUnmounted(() => clearInterval(previewTimer))
onUnmounted(() => { disposed = true; clearCheckoutPreparation() })

watch([stage, step, stripeCheckout], () => {
  if (!modal.value) return
  modal.value.scrollTop = 0
  modal.value.closest('.billing-backdrop')?.scrollTo(0, 0)
  modal.value.querySelector('.billing-close')?.focus({ preventScroll: true })
}, { flush: 'post' })
// Checkout/back/cancel never duplicate a display event for an already shown offer.
watch([loading, step, stage], () => {
  if (!props.open || loading.value || stage.value !== 'plans' || !hasPlans.value || viewedSteps.has(step.value)) return
  viewedSteps.add(step.value)
  const kind = screen.value.passes.length ? 'TIME' : 'COINS'
  const { dramaId, episode } = props
  if (props.prepareGuestCheckout) void props.prepareGuestCheckout().then(() => trackPaywall(kind, dramaId, episode)).catch(() => {})
  else void trackPaywall(kind, dramaId, episode)
}, { flush: 'post' })

function dismiss() {
  if (limitDialog.value?.open) { closeLimit(); return }
  if (busy.value) return
  if (stage.value === 'checkout') { if (!stripeReady.value) stripeCheckout.value = null; stage.value = 'plans'; error.value = ''; return }
  if (!loading.value && paymentMode.value !== 'unavailable') {
    const next = nextBillingStep(step.value, screens.value)
    if (next !== -1) { void leaveOffer(next); return }
  }
  void leaveOffer(-1)
}
defineExpose({ dismiss })

async function choose(product) {
  if (busy.value || limitDialog.value?.open || paymentMode.value === 'unavailable' || product.cycle_configured === false) return
  if (atLimit(product)) { showLimit(product); return }
  const card = props.preloadedCatalog && readyCards.value.get(cardConfig(product, props.preloadedCatalog.publishableKey).id)
  if (selectedCard.value && selectedCard.value !== card) selectedCard.value.clear()
  selectedCard.value = card || null
  busy.value = true; error.value = ''
  stage.value = 'checkout'
  try {
    if (props.prepareGuestCheckout) await props.prepareGuestCheckout()
    if (disposed) return
    const reusable = order.value?.status === 'PENDING' && requestProduct === product.id && (!order.value.expires_at || Date.parse(order.value.expires_at) > Date.now())
    if (reusable && stripeCheckout.value && stripeReady.value) { trackPaymentEntry(); return }
    stripeCheckout.value = null; stripeReady.value = false; captureReady.value = false
    if (!reusable) {
      await discardPendingOrder()
      if (disposed) return
      if (requestProduct !== product.id || !requestKey) { requestKey = crypto.randomUUID(); requestProduct = product.id }
      await initializeTraffic()
      order.value = await props.api('/api/billing/orders', { method: 'POST', body: JSON.stringify({ productId: product.id, requestKey }) })
    }
    if (!disposed) await openPayment()
  } catch (e) {
    if (!handleLimitConflict(e)) {
      error.value = e.message
      if (!order.value) stage.value = 'plans'
    }
  } finally { busy.value = false }
}
async function openPayment() {
  const checkout = await prepareOrderCheckout(order.value)
  if (disposed) return
  if (checkout.action === 'stripe_elements') {
    emit('checkout-ready', order.value.id)
    sessionStorage.setItem('nova-return-drama', props.dramaId)
    sessionStorage.setItem('nova-return-episode', props.episode)
    stripeCheckout.value = checkout; trackPaymentEntry(); return
  }
  if (checkout.action === 'redirect' && checkout.checkoutUrl) {
    const target = new URL(checkout.checkoutUrl)
    if (target.protocol !== 'https:') throw new Error('Invalid payment destination.')
    emit('checkout-ready', order.value.id)
    sessionStorage.setItem('nova-return-drama', props.dramaId)
    sessionStorage.setItem('nova-return-episode', props.episode)
    trackPaymentEntry(); window.location.assign(target.href); return
  }
  if (checkout.action !== 'capture') throw new Error('Payment is currently unavailable.')
  captureReady.value = true
  trackPaymentEntry()
}
async function retryPayment() {
  if (busy.value || !order.value) return
  busy.value = true; error.value = ''
  try { await openPayment() } catch (e) { if (!handleLimitConflict(e)) error.value = e.message } finally { busy.value = false }
}
async function reloadStripeForm() {
  if (busy.value) return
  selectedCard.value?.clear()
  selectedCard.value = null
  stripeReady.value = false; stripeCheckout.value = null
  await nextTick()
  await retryPayment()
}
async function discardPendingOrder() {
  if (!order.value) return
  if (checkoutRequest && checkoutOrderId === order.value.id) await checkoutRequest.catch(() => {})
  await props.api(`/api/billing/orders/${order.value.id}/cancel`, { method: 'POST' })
  clearCheckoutPreparation()
  stripeCheckout.value = null; stripeReady.value = false; captureReady.value = false; order.value = null; requestKey = ''; requestProduct = ''
}
async function leaveOffer(next) {
  busy.value = true; error.value = ''
  try {
    await discardPendingOrder()
    if (disposed) return
    requestKey = ''; requestProduct = ''
    if (next === -1) emit('close')
    else { step.value = next; stage.value = 'plans' }
  } catch (e) { error.value = e.message } finally { busy.value = false }
}
async function pay() {
  if (busy.value || !order.value || !captureReady.value) return
  busy.value = true; error.value = ''
  try {
    const paid = await props.api(`/api/billing/orders/${order.value.id}/pay`, { method: 'POST' })
    if (paid.status && paid.status !== 'PAID') throw new Error('Payment is still processing. Please check again shortly.')
    emit('paid', { mode: order.value.mode, id: order.value.id })
  } catch (e) { if (!handleLimitConflict(e)) error.value = e.message } finally { busy.value = false }
}
async function loadProducts() {
  loading.value = true; error.value = ''
  if (props.prepareGuestCheckout) void props.prepareGuestCheckout().catch(() => {})
  else void initializeTraffic()
  try {
    const data = await (props.loadBillingProducts ? props.loadBillingProducts() : props.api('/api/billing/products'))
    products.value = data.items || []; paymentMode.value = data.mode
    if (paymentMode.value.startsWith('stripe')) {
      const warmup = data.publishableKey ? warmStripeClient(data.publishableKey) : warmStripeScript()
      void warmup.catch(() => {})
    }
    if (!hasPlans.value) {
      const next = nextBillingStep(step.value, screens.value)
      if (next !== -1) step.value = next
    }
  } catch (e) { error.value = e.message } finally { loading.value = false }
}
onMounted(() => { if (props.open) void loadProducts() })
watch(() => props.open, open => { if (open) void loadProducts() })
</script>

<template>
  <div class="modal-backdrop billing-backdrop" :class="{ 'billing-backdrop-preloading': !open }" :inert="!open || undefined" @click.self="dismiss">
    <section ref="modal" class="billing-modal" :class="stage === 'checkout' ? 'billing-payment' : ['billing-campaign', 'billing-campaign-' + screen.id]" :data-offer-step="step + 1" :role="open ? 'dialog' : undefined" :aria-modal="open || undefined" aria-labelledby="billing-title" tabindex="-1" :aria-busy="busy || loading">
      <button v-if="open" class="billing-close" type="button" :disabled="busy" :aria-label="stage === 'checkout' ? 'Back to offers' : bt('close')" @click="dismiss"><CloseIcon /></button>
      <div class="billing-payment-body" :class="{ 'billing-payment-body-preloading': stage !== 'checkout' }">
        <h2 v-if="stage === 'checkout'" id="billing-title">Payment</h2>
        <StripePreloadedCard v-for="config in cardConfigs" :key="config.id" :config="config" :active="visibleCard?.config.id === config.id" @ready="readyCards.set(config.id, $event)" @unavailable="readyCards.delete(config.id)" />
        <StripeCheckout v-if="prepareStripeShell" v-show="showStripeShell" :checkout="stripeCheckout" :order="order" :api="api" :preloaded-card="stripeCheckout ? checkoutCard : visibleCard" :waiting-for-order="!stripeCheckout || busy" :collect-receipt-email="!!prepareGuestCheckout" @paid="emit('paid', { ...$event, id: order?.id })" @busy="stripeBusy" @ready="stripeReady = true" @reload="reloadStripeForm" />
        <template v-if="stage === 'checkout' && !(prepareStripeShell && showStripeShell)">
          <PaymentFormSkeleton v-if="busy && !captureReady && !visibleCard" class="billing-payment-loading" actions />
          <p v-if="error" class="billing-error" role="alert">{{ error }}</p>
          <button v-if="captureReady" class="billing-primary" :disabled="busy" @click="pay">{{ busy ? bt('processing') : 'Pay ' + money(order.price_minor, order.currency) }}</button>
          <button v-else-if="error" class="billing-primary" :disabled="busy" @click="retryPayment">Try again</button>
        </template>
      </div>
      <template v-if="open && stage === 'plans'">
        <header class="campaign-header">
          <div v-if="step === 0" class="campaign-lock" aria-hidden="true"><svg viewBox="0 0 24 24"><path d="M7 10V7a5 5 0 0 1 10 0v3M5 10h14v11H5z"/><path d="M12 14v3"/></svg></div>
          <div v-else-if="step === 1" class="campaign-gift-art" aria-hidden="true"><span></span><span></span><i>✦</i><i>✧</i></div>
          <div v-else class="campaign-bonus-art" aria-hidden="true"><span>✦</span><i>✧</i><i>✦</i></div>
          <p class="campaign-kicker">{{ ['YOUR NEXT CHAPTER', 'A LITTLE EXTRA, JUST FOR YOU', 'MORE TO ENJOY'][step] }}</p>
          <h2 id="billing-title">{{ title }}</h2>
          <p class="campaign-subtitle">{{ step === 0 ? 'Unlock your next favorite short drama.' : step === 1 ? 'Find your perfect coin bundle or VIP pass.' : 'A little top-up. A lot more to watch.' }}</p>
          <div v-if="step > 0 && !loading && hasPlans && paymentMode !== 'unavailable'" class="campaign-countdown"><span>OFFER PREVIEW</span><time role="timer" aria-label="Offer preview countdown" aria-live="off">{{ previewClock }}</time></div>
        </header>
        <p v-if="loading" class="campaign-empty" role="status">{{ bt('processing') }}</p>
        <template v-else-if="hasPlans">
          <div class="campaign-coins" :class="step === 0 ? 'campaign-rows' : 'campaign-grid'" role="group" aria-label="Coin bundles">
            <button v-for="(p, index) in screen.coins" :key="p.id" :data-product-id="p.id" type="button" class="campaign-pack" :class="{ 'campaign-pack-featured': index === 0 }" :aria-haspopup="atLimit(p) ? 'dialog' : undefined" :disabled="busy || paymentMode === 'unavailable' || p.cycle_configured === false" @click="choose(p)">
              <span v-if="!isLimitedOffer(p) && (p.purchase_limit || p.limit_once)" class="campaign-hot campaign-limit">Limit {{ p.purchase_limit || 1 }} per account</span>
              <span v-else-if="!isLimitedOffer(p) && (index === 0 || step === 0)" class="campaign-hot">{{ index === 0 ? 'POPULAR' : 'BONUS' }}</span>
              <span v-if="coinBonus(p).bonus" class="campaign-bonus">+{{ coinBonus(p).percent }}%<span v-if="step === 0"> More</span></span>
              <span v-else class="campaign-bonus campaign-standard">{{ bt('coins') }}</span>
              <span class="campaign-amount"><i aria-hidden="true">✦</i><strong>{{ count(coinBonus(p).base) }}</strong><small v-if="step === 0 && coinBonus(p).bonus">+{{ count(coinBonus(p).bonus) }}</small></span>
              <span class="campaign-extra">{{ coinBonus(p).bonus ? '+ ' + count(coinBonus(p).bonus) + ' bonus coins' : 'Coins to unlock more' }}</span>
              <b class="campaign-price">{{ displayPrice(p) }}</b>
              <span class="campaign-pack-total">{{ count(p.coins) }} total coins{{ recurring(p) ? phasedRenewal(p) ? ' / payment' : ' / ' + cycle(p) : '' }}{{ p.cycle_configured === false ? ' · Unavailable' : '' }}</span>
            </button>
          </div>
          <div v-if="screen.passes.length" class="campaign-passes" role="group" aria-label="VIP passes">
            <button v-for="p in screen.passes" :key="p.id" type="button" class="campaign-pass" :class="{ 'campaign-pass-coin-style': p.price_display_style === 'COIN' }" :data-product-id="p.id" :aria-haspopup="atLimit(p) ? 'dialog' : undefined" :disabled="busy || paymentMode === 'unavailable' || p.cycle_configured === false" @click="choose(p)">
              <i v-if="!isLimitedOffer(p) && (p.purchase_limit || p.limit_once)" class="campaign-hot campaign-limit">Limit {{ p.purchase_limit || 1 }} per account</i>
              <span><small>Unlimited access to all series</small><strong>{{ passLabel(p) }} VIP</strong></span><b>{{ planPriceDisplay(p) }}</b>
            </button>
            <p v-if="!screen.passes.some(recurring)" class="campaign-pass-note">{{ bt('noRenew') }}</p>
          </div>
          <p v-if="screen.coins.length" class="campaign-bonus-note">Bonus coins are included in the total.</p>
        </template>
        <p v-else-if="!error" class="campaign-empty">No offers are available right now.</p>
        <p v-if="error" class="billing-error" role="alert">{{ error }} <button v-if="!loading && !products.length" type="button" @click="loadProducts">Try again</button></p>
        <p class="campaign-terms">By continuing, you agree to our <a :href="legalHref('privacy', 'en')" target="_blank" rel="noopener">Privacy Policy</a> and <a :href="legalHref('terms', 'en')" target="_blank" rel="noopener">User Agreement</a>.</p>
        <p class="campaign-payment-note">{{ paymentMode === 'mock' ? bt('mock') : paymentMode === 'stripe_test' ? 'Stripe sandbox · Test payments only' : paymentMode === 'unavailable' ? bt('unavailable') : 'Secure payment by Stripe' }}</p>
        <button v-if="step > 0" type="button" class="campaign-decline" :disabled="busy" @click="dismiss">{{ step === 2 ? 'No thanks, return to watching' : 'Not now' }}</button>
      </template>
    </section>
    <dialog ref="limitDialog" class="offer-limit-dialog" role="alertdialog" aria-modal="true"
      aria-labelledby="offer-limit-title" aria-describedby="offer-limit-description" @keydown.stop @cancel.prevent="closeLimit" @close="restoreOfferFocus">
      <template v-if="limitNotice">
        <h2 id="offer-limit-title">Purchase limit reached</h2>
        <p id="offer-limit-description">{{ limitNotice.message }}</p>
        <button type="button" class="billing-primary" autofocus @click="closeLimit">Got it</button>
      </template>
    </dialog>
  </div>
</template>

<style scoped>
.offer-limit-dialog {
  position: fixed;
  inset: 0;
  width: min(380px, calc(100% - 36px));
  max-height: calc(100dvh - 40px);
  box-sizing: border-box;
  margin: auto;
  padding: 26px 22px 22px;
  border: 1px solid #b99a60;
  border-radius: 20px;
  background: #111;
  color: #faf8f2;
  box-shadow: 0 20px 70px #000b;
  text-align: center;
  overflow: auto;
}
.offer-limit-dialog::backdrop { background: #000b }
.offer-limit-dialog h2 { margin: 0 0 12px; color: #f4d28b; font-size: 22px; line-height: 1.25 }
.offer-limit-dialog p { margin: 0 0 22px; color: #e5e2dc; font-size: 16px; line-height: 1.5 }
.offer-limit-dialog .billing-primary {
  width: 100%;
  min-height: 48px;
  margin: 0;
  border-radius: 12px;
  background: #f4d28b;
  color: #1b1305;
  font-weight: 750;
}
.offer-limit-dialog button:focus-visible { outline: 2px solid white; outline-offset: 3px }
</style>
