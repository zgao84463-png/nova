<script setup>
import './public-layout.css'
import { takeHomeRequest } from './home-bootstrap.js'
import { takeViewerReturn, viewerSignal } from './viewer-request.js'
import { computed, shallowRef, defineAsyncComponent, h, onMounted, onUnmounted, ref, watch, nextTick } from 'vue'
import { siteName } from './site-brand.js'
import { googleLoginUrl, completeFrontendLogin } from './frontend-login.js'
import { useSiteLanguage } from './site-i18n.js'
import { legalKeys, legalHref } from './legal-routes.js'
import HlsPlayer from './HlsPlayer.vue'
import { isFacebookBrowser } from './facebook-inline.js'
import PlaybackLoading from './PlaybackLoading.vue'
import PlaybackStartPrompt from './PlaybackStartPrompt.vue'
import { createEpisodePreloader } from './episode-preload.js'
import { isFirstEpisodeLanding, warmHls } from './hls-loader.js'
import { androidRendition } from './android-stream.js'
import { imageUrl } from './image-url.js'
import './billing.css'
import PaymentReturnStatus from './PaymentReturnStatus.vue'
import { createPaymentReturnRecovery } from './payment-return-recovery.js'
import { warmStripeClient, warmStripeScript } from './stripe-loader.js'
import SubscriptionManager from './SubscriptionManager.vue'
import BatchUnlockModal from './BatchUnlockModal.vue'
import CloseIcon from './CloseIcon.vue'
import MobileEpisodePicker from './MobileEpisodePicker.vue'
import ExitRecommendations from './ExitRecommendations.vue'
import { createPlayerExitHistory } from './player-exit-history.js'
import { playbackShare } from './playback-share.js'
import { createEpisodeSwipe } from './player-gestures.js'
import { createEpisodeUnlocker } from './episode-unlock.js'
import { createWatchTracker, createWatchTransport } from './watch-tracker.js'
import { qualityWindow } from './playback-quality.js'
import { qualityDrama, qualityLanding, flushQuality, shareAttribution, initializeTraffic, notePlaybackPrompt, notePlaybackStartup, reportPlaybackPageHidden, reportPlaybackStartup, trackLoginPopup, trackView } from './traffic.js'
import { billingText } from './billing-text.js'
import { publicDescription, publicError } from './public-text.js'
import './auth.css'
import './viewer-ui.css'

// Leave nonessential sheets and their CSS out of the first-episode request.
// A viewer can still dismiss a sheet while its module is in flight or offline.
function playerSheet(loader, close) {
  const feedback = ({ error }) => h('div', {
    class: 'modal-backdrop sheet-loading', role: 'dialog', 'aria-modal': 'true',
    'aria-label': t(error ? 'panelFailed' : 'panelLoading')
  }, [
    h('span', { role: error ? 'alert' : 'status' }, t(error ? 'panelFailed' : 'panelLoading')),
    h('button', { type: 'button', class: 'ghost-button', onClick: close }, t('close'))
  ])
  return defineAsyncComponent({ loader, loadingComponent: feedback, errorComponent: feedback, delay: 0 })
}
const PlaybackShareSheet = playerSheet(() => import('./PlaybackShareSheet.vue'), closePlaybackShare)
const PlaybackComments = playerSheet(() => import('./PlaybackComments.vue'), closeComments)
const LegalDocument = defineAsyncComponent(() => import('./LegalDocument.vue'))
const CatalogShowcase = defineAsyncComponent(() => import('./CatalogShowcase.vue'))

const API_BASE = (import.meta.env.VITE_API_BASE || '').replace(/\/$/, '')
const novaCheckout = /^(www\.)?novadramasshort\.com$/i.test(location.hostname)
const guestCheckoutEnabled = /^(www\.)?glowsshort\.com$/i.test(location.hostname)
const routeNav = () => location.pathname === '/discover' ? '短剧库' : location.pathname === '/ranking' ? '排行榜' : location.pathname === '/favorites' ? '我的收藏' : '首页'
const activeNav = ref(routeNav())
const catalogRoute = ref(location.href)
const homeData = ref(null), catalogGenres = ref([])
const selectedDrama = ref(null)
const fullSynopsis = ref(false)
const synopsis = computed(() => publicDescription(selectedDrama.value?.description || ''))
const longSynopsis = computed(() => synopsis.value.length > 180)
watch(() => selectedDrama.value?.id, () => { fullSynopsis.value = false })
const exitRecommendationsOpen = ref(false)
const playerExitHistory = createPlayerExitHistory()
let homeAfterPlayerExit = false
const exitRecommendations = computed(() => {
  const config = homeData.value?.exitRecommendations
  if (config?.enabled === false) return []
  return (config?.items || homeData.value?.hero?.items || []).filter(d => d.id !== selectedDrama.value?.id).slice(0,6)
})
const showLogin = ref(false)
const memberAction = ref('')
const signInContext = {
  comment: 'Sign in to join the conversation and post a comment.',
  billing: 'Sign in to view your balance and recharge options.',
  batch: 'Sign in to choose the episodes you want to unlock.',
  episode: 'Sign in to view your episode access and unlock options.',
}
const loginRequired = ref(false)
const showProfile = ref(false)
const profileTrigger = ref(null), profileMenu = ref(null)
function closeOutsideProfile(event) {
  if (!profileMenu.value?.contains(event.target) && !profileTrigger.value?.contains(event.target)) showProfile.value = false
}
watch(showProfile, (open, _old, cleanup) => {
  if (!open) return
  document.addEventListener('pointerdown', closeOutsideProfile)
  document.addEventListener('focusin', closeOutsideProfile)
  cleanup(() => {
    document.removeEventListener('pointerdown', closeOutsideProfile)
    document.removeEventListener('focusin', closeOutsideProfile)
  })
})
const isScrolled = ref(false)
const isLoading = ref(true)
const toast = ref('')
const favorites = ref([])
const currentUser = ref(null)
const checkoutGuest = ref(null)
const checkoutUser = computed(() => currentUser.value || checkoutGuest.value)
const googleEnabled = ref(false)
const loginChecking = ref(false)
const loginRedirecting = ref(false)
const loginError = ref('')
const loginCallbackError = ref('')
const authEmail = ref(''), authBusy = ref(false), authError = ref('')
const accountReady = ref(false)
const apiOffline = ref(false)
const dramas = ref([])
const progress = ref([])
const episodes = ref([])
const selectedEpisode = ref(1)
const videoUrl = ref('')
const videoError = ref('')
const videoLoading = ref(false)
const autoplayBlocked = ref(false)
const startPrompt = ref(null)
const preparedFirst = shallowRef(null)
// A committed swipe can keep the mounted player while changing its source.
const swipeOrigin = ref('')
const swipeEpisode = ref(false)
const video = ref(null)
const openingDirect = ref(false)
const directLanding = ref(isFirstEpisodeLanding(new URLSearchParams(location.search)))
const directOpener = computed(() => directLanding.value && selectedEpisode.value === 1)
const promotionPlayback = computed(() => qualityLanding && directLanding.value && selectedDrama.value?.id === qualityDrama)
const inlineStart = qualityLanding && directLanding.value &&
  (/iPhone|iPad|iPod/i.test(navigator.userAgent) || (navigator.platform === 'MacIntel' && navigator.maxTouchPoints > 1))
const facebookInline = inlineStart && isFacebookBrowser(navigator.userAgent)
watch(startPrompt, prompt => {
  // Offer Enter on the primary play action without moving focus off a chosen control.
  if (facebookInline && prompt && document.activeElement?.classList.contains('player-modal')) {
    prompt.focus()
  }
}, { flush: 'post' })
const frameVisible = ref(false)
const buffering = ref(false)
let bufferingTimer
function clearBuffering() {
  clearTimeout(bufferingTimer)
  bufferingTimer = null
  buffering.value = false
}
watch(videoUrl, url => {
  if (!url) { preparedFirst.value = null; swipeOrigin.value = '' }
  frameVisible.value = false
  clearBuffering()
}, { flush: 'sync' })
onUnmounted(clearBuffering)
const startingPlayback = computed(() => !!selectedDrama.value && !videoError.value && !autoplayBlocked.value &&
  (videoLoading.value || (videoUrl.value ? !frameVisible.value : !episodes.value.length)))
// 等首帧再加载非必要内容。取消、锁集、自动播放被拦或出错时立即放行。
let pendingHome = false, pendingComments = null
function loadPlayerExtras() {
  if (pendingHome) {
    pendingHome = false
    void loadDramas()
  }
  if (pendingComments) {
    const { id, sequence, engagementDeferred } = pendingComments
    pendingComments = null
    if (engagementDeferred && selectedDrama.value?.id === id) void refreshEngagement(id)
    if (selectedDrama.value?.id === id && sequence === commentCountSequence) void refreshCommentCount()
  }
}
watch(() => openingDirect.value || startingPlayback.value, busy => {
  if (!busy) loadPlayerExtras()
})
watch(() => openingDirect.value || !!selectedDrama.value, open => {
  if (!open) directLanding.value = false
})
const watchTransport = createWatchTransport(API_BASE)
const watchTracker = createWatchTracker({ read: () => video.value, send: async (snapshot, leaving) => {
  const result = await watchTransport.send(snapshot, leaving)
  if (!Number.isSafeInteger(result?.views) || result.views < 0) return
  for (const item of [...dramas.value, ...(homeData.value?.hero?.items || []), ...(homeData.value?.sections || []).flatMap(s => s.items)]) {
    if (item.id === snapshot.dramaId) item.views = Math.max(Number(item.views) || 0, result.views)
  }
  if (selectedDrama.value?.id === snapshot.dramaId) selectedDrama.value.views = Math.max(Number(selectedDrama.value.views) || 0, result.views)
} })
let watchTimer
const mobilePicker = ref(null), playbackMuted = ref(inlineStart)
const engagement = ref({ liked: false, likeCount: 0, favoriteCount: 0 })
const likeBusy = ref(false), favoriteBusy = ref(false)
let enteredFullscreen = false
let fullscreenWanted = false, dramaOpenSequence = 0
const playerDetailsOpen = ref(true)
const episodeGroup = ref(0)
const shareData = ref(null), swipeOffset = ref(0)
const swipePhase = ref('idle'), commentCount = ref(0)
// Avoid fetching an offscreen full-size poster alongside the play prompt.
const deferNextPreview = computed(() => directOpener.value && (startingPlayback.value ||
  (promotionPlayback.value && autoplayBlocked.value && swipePhase.value === 'idle')))
let commentCountSequence = 0
let sharedPlayer = null
const commentsOpen = ref(false)
let commentedPlayer = null
const legal = ref(null)
const wallet = ref({ coins: 0, subscribed: false, unlocks: [] })
const showSubscriptions = ref(false)
const pricing = ref({ freeEpisodes: 3, coinPrice: 350 })
const showBilling = ref(false), billingDialog = ref(null), unlockBusy = ref(false)
const sequentialRecharge = ref(null)
const paymentEpisodeKey = 'nova-payment-return-sequential-episode'
let returnedPaymentEpisode = null
const showBatch = ref(false), batchDialog = ref(null), batchSelected = ref([]), resumeBatch = ref(false)
const entitlementNow = ref(Date.now())
let entitlementTimer
const { locale, t, label } = useSiteLanguage()
const bt = computed(() => billingText(locale.value))
const paymentReturn = ref({ orderId: '', busy: false, phase: '', exhausted: false })
const paymentOwner = () => checkoutUser.value?.email || checkoutUser.value?.subject || String(checkoutUser.value?.id || '')
let paymentRecoveryReady = false
const paymentRecovery = createPaymentReturnRecovery({
  api, storage: { getItem: key => sessionStorage.getItem(key), setItem: (key, value) => sessionStorage.setItem(key, value), removeItem: key => sessionStorage.removeItem(key) },
  onChange: state => { paymentReturn.value = state },
  applyAccount: account => { wallet.value = account },
  onComplete: order => {
    clearPaymentReturnUrl()
    showToast('Payment successful. Your account has been updated.')
    const target = takePaymentEpisode(order.id)
    if (target && !initialViewReady.value) returnedPaymentEpisode = target
    else if (target) void resumePaymentEpisode(target)
    else if (selectedDrama.value) void selectEpisode(selectedEpisode.value)
  },
  onTerminal: order => {
    takePaymentEpisode(order.id)
    clearPaymentReturnUrl()
    showToast('This order is closed. You can choose an offer if you still wish to purchase.')
  }
})
function clearPaymentReturnUrl() {
  const url = new URL(location.href)
  for (const key of ['payment_order', 'payment_action', 'token', 'PayerID']) url.searchParams.delete(key)
  history.replaceState(history.state, '', url)
}
function onPaymentVisibility() {
  if (document.visibilityState === 'hidden') paymentRecovery.pause()
  else if (paymentRecoveryReady && checkoutUser.value) void paymentRecovery.resume()
}
watch(checkoutUser, (user, previous) => {
  nextLoader.reset()
  if (!paymentRecoveryReady || user === previous || (user && previous && (user.email || user.subject || user.id) === (previous.email || previous.subject || previous.id))) return
  if (previous) paymentRecovery.suspend()
  if (user) {
    const url = new URL(location.href), id = url.searchParams.get('payment_order')
    const restored = url.searchParams.get('payment_action') === 'return' && /^[a-f0-9]{32}$/.test(id || '')
      ? paymentRecovery.start(id, paymentOwner()) : paymentRecovery.restore(paymentOwner())
    if (restored) void paymentRecovery.check()
  }
})
const ensureEpisodeUnlocked = createEpisodeUnlocker({
  currentUser: () => checkoutUser.value,
  isActive: (id, number) => selectedDrama.value?.id === id && selectedEpisode.value === number,
  request: (id, number) => api(`/api/billing/dramas/${id}/episodes/${number}/unlock`, { method: 'POST' }),
  refreshAccount: () => api('/api/billing/account'),
  applyAccount: account => { wallet.value = account },
  onBusy: busy => { unlockBusy.value = busy }
})
// Avoid re-scanning the viewer's entire library for every tile on each render.
const ownedEpisodes = computed(() => {
  const id = selectedDrama.value?.id
  return new Set((wallet.value.unlocks || []).filter(item => item.dramaId === id).map(item => item.episode))
})
const timePassActive = computed(() => !!checkoutUser.value && wallet.value.subscribed &&
  Date.parse(wallet.value.subscriptionUntil) > entitlementNow.value)
function canWatchEpisode(number) {
  return number <= pricing.value.freeEpisodes || pricing.value.coinPrice === 0 || (!!checkoutUser.value && (
    timePassActive.value ||
    ownedEpisodes.value.has(number)))
}
function requireMember(action = 'episode') {
  if (currentUser.value) return true
  memberAction.value = action; loginRequired.value = true
  showBilling.value = false; showBatch.value = false; showLogin.value = true
  return false
}
const episodeLocked = computed(() => !!selectedDrama.value && !canWatchEpisode(selectedEpisode.value))
const lockedEpisodes = computed(() => episodes.value.filter(e => !canWatchEpisode(e.number)))
function rechargeForSkippedEpisode(number) {
  const firstLocked = lockedEpisodes.value[0]?.number
  if (!firstLocked || firstLocked >= number || canWatchEpisode(number) || Number(wallet.value.coins) >= Number(pricing.value.coinPrice)) return false
  sequentialRecharge.value = { dramaId: selectedDrama.value.id, requestedEpisode: number, episode: firstLocked }
  openBilling()
  return true
}
function rememberPaymentEpisode(orderId) {
  if (!sequentialRecharge.value) return
  try { sessionStorage.setItem(paymentEpisodeKey, JSON.stringify({ orderId, ...sequentialRecharge.value })) }
  catch { /* Inline payment still has the current player's target. */ }
}
function takePaymentEpisode(orderId) {
  try {
    const target = JSON.parse(sessionStorage.getItem(paymentEpisodeKey) || 'null')
    if (!target || target.orderId !== orderId) return null
    sessionStorage.removeItem(paymentEpisodeKey)
    return target
  } catch { return null }
}
function resumePaymentEpisode(target) {
  if (!selectedDrama.value) return playDrama(dramas.value.find(d => d.id === target.dramaId) || { id: target.dramaId }, target.episode)
  if (selectedDrama.value.id === target.dramaId && selectedEpisode.value === target.requestedEpisode) return selectEpisode(target.episode)
}
function openBatch() {
  if (!selectedDrama.value || !lockedEpisodes.value.length) return
  if (!requireMember('batch')) return
  batchSelected.value = lockedEpisodes.value.map(e => e.number); showBatch.value = true
}
function rechargeForBatch() { resumeBatch.value = true; showBatch.value = false; openBilling() }
function closeBilling() { showBilling.value = false; resumeBatch.value = false }
async function batchComplete(account) {
  const id = selectedDrama.value?.id
  wallet.value = account; showBatch.value = false; resumeBatch.value = false
  showToast(account.batch.payableEpisodes.length ? `Unlocked ${account.batch.payableEpisodes.length} episodes · ${account.batch.totalCoins} coins` : 'These episodes are already available. No coins were spent.')
  if (selectedDrama.value?.id === id && canWatchEpisode(selectedEpisode.value)) await selectEpisode(selectedEpisode.value)
}
watch(() => selectedDrama.value?.id, () => { showBatch.value = false; batchSelected.value = []; resumeBatch.value = false })
watch(currentUser, user => { if (!user) { showBatch.value = false; showBilling.value = false; resumeBatch.value = false; wallet.value = { coins: 0, subscribed: false, unlocks: [] } } })
watch(episodeLocked, locked => { if (locked) videoUrl.value = '' })
function openBilling() {
  if (paymentReturn.value.orderId) { void paymentRecovery.check({ manual: true }); return }
  if (!guestCheckoutEnabled && !requireMember('billing')) return
  void warmStripeScript().catch(() => {})
  showBilling.value = true
}
let initialSession, guestCheckoutRequest
function activateGuestCheckout() {
  if (checkoutUser.value) return Promise.resolve()
  if (guestCheckoutRequest) return guestCheckoutRequest
  guestCheckoutRequest = (async () => {
    await initialSession
    if (checkoutUser.value) return
    await initializeTraffic()
    const guest = await api('/api/billing/guest-checkout', { method: 'POST' })
    if (guest?.subject) checkoutGuest.value = guest
    else if (!await loadSession()) throw new Error('Could not open checkout. Please try again.')
  })().finally(() => { guestCheckoutRequest = undefined })
  return guestCheckoutRequest
}
async function paymentComplete(payment) {
  prefetchedBillingProducts = null
  const target = takePaymentEpisode(payment?.id) || sequentialRecharge.value
  showBilling.value = false
  try {
    wallet.value = await api('/api/billing/account'); showToast(payment?.mode === 'mock' ? bt.value('success') : 'Payment successful. Your account has been updated.')
    if (selectedDrama.value && !resumeBatch.value) {
      if (target) await resumePaymentEpisode(target)
      else await selectEpisode(selectedEpisode.value)
    }
    if (resumeBatch.value && selectedDrama.value) {
      batchSelected.value = batchSelected.value.filter(n => lockedEpisodes.value.some(e => e.number === n))
      showBatch.value = batchSelected.value.length > 0
    }
    resumeBatch.value = false
  } catch(e) { showToast(e.message) }
}
async function unlockEpisode() {
  if (unlockBusy.value || !selectedDrama.value) return
  if (guestCheckoutEnabled && !checkoutUser.value) { openBilling(); return }
  if (!checkoutUser.value && !requireMember()) return
  await selectEpisode(selectedEpisode.value)
}
const displayTitle = drama => locale.value === 'en' && drama?.en ? drama.en : drama?.title
const episodeLabel = episode => /^第\s*\d+\s*集$/.test(episode.title) ? t('episodeCount', { count: episode.number }) : episode.title
const selectedEpisodeIsSample = computed(() => !!episodes.value.find(episode => episode.number === selectedEpisode.value)?.sample)
const episodeIndex = computed(() => episodes.value.findIndex(episode => episode.number === selectedEpisode.value))
const previousEpisode = computed(() => episodes.value[episodeIndex.value - 1])
const nextEpisode = computed(() => episodes.value[episodeIndex.value + 1])
const episodeGroups = computed(() => Array.from({ length: Math.ceil(episodes.value.length / 30) }, (_, index) => {
  const items = episodes.value.slice(index * 30, (index + 1) * 30)
  return { index, label: `${items[0].number}–${items[items.length - 1].number}`, items }
}))
const currentGroup = computed(() => Math.max(0, Math.floor(episodeIndex.value / 30)))
function revealCurrentEpisode() {
  episodeGroup.value = currentGroup.value
  nextTick(() => {
    const current = document.querySelector('.watch-details .episode-picker [aria-current="true"]')
    current?.focus({ preventScroll: true })
    current?.scrollIntoView({ block: 'nearest', inline: 'nearest' })
  })
}
const visibleEpisodes = computed(() => episodeGroups.value[episodeGroup.value]?.items || [])
watch([episodes, selectedEpisode], () => { episodeGroup.value = currentGroup.value })
const navItems = computed(() => [
  { key: '首页', label: t('home') }, { key: '短剧库', label: t('library') },
  { key: '排行榜', label: t('ranking') }, { key: '我的收藏', label: t('favorites') }
])
const legalItems = computed(() => legalKeys.map(key => ({ key, label: t(key), href: legalHref(key, locale.value) })))
let requestSequence = 0
let resumeSeconds = 0
let activePlayback = null
let originalStreamFallback = ''
let sourceHasPlayed = false
const nextLoader = createEpisodePreloader(API_BASE)
function canSwipeFromPrompt() {
  return facebookInline && promotionPlayback.value && directOpener.value && autoplayBlocked.value &&
    !sourceHasPlayed && !videoLoading.value && !!videoUrl.value && video.value?.paused &&
    !document.hidden && !document.prerendering && !playerCovered() && nextEpisode.value?.number === 2 &&
    (pricing.value.freeEpisodes >= 2 || pricing.value.coinPrice === 0) && canWatchEpisode(2)
}
function prepareSwipe() {
  if (canSwipeFromPrompt()) nextLoader.prepareSwipe(qualityDrama, 2)
}
if (facebookInline) {
  // Wait for the actual episode list and price policy. No episode-two
  // media is downloaded unless the viewer completes an upward swipe.
  watch([autoplayBlocked, nextEpisode, pricing, checkoutUser, () => playerCovered()], prepareSwipe, { flush: 'post' })
}
function selectFromSwipe() {
  if (!canSwipeFromPrompt()) return false
  const ticket = nextLoader.takeSwipe(qualityDrama, 2)
  void selectEpisode(2, false, null, ticket || {})
  return true
}
function nextStep(step) {
  if (swipeEpisode.value && promotionPlayback.value && selectedEpisode.value === 2) {
    notePlaybackPrompt(qualityDrama, 1, step)
  }
}
let lastSaved = -1
let toastTimer
let csrfToken
let previousFocus
let prefetchedBillingProducts
watch(currentUser, () => { prefetchedBillingProducts = null })
let billingProductsRequested = false
let billingPreloadScheduled = false
let billingPreloadDisposed = false
const catalogView = ref(null)
const initialViewReady = ref(false)
const billingCatalog = ref(null)
const billingOpen = computed(() => showBilling.value && (guestCheckoutEnabled || !!currentUser.value) && !paymentReturn.value.orderId)
const billingMount = ref(0)
// The checkout code is fetched once, on the existing warm-up path or an explicit
// open. A failed import must leave a dismissible panel and a retry path.
const billingView = shallowRef(null), billingChunkFailed = ref(false)
let billingChunk
function loadBillingView() {
  if (billingView.value || billingChunk) return
  billingChunkFailed.value = false
  billingChunk = import('./BillingModal.vue')
    .then(module => { billingView.value = module.default })
    .catch(() => { billingChunkFailed.value = true })
    .finally(() => { billingChunk = null })
}
watch([billingOpen, billingCatalog], ([open, catalog]) => {
  if (open || (catalog && (!novaCheckout || currentUser.value))) loadBillingView()
})
function dismissBillingView() {
  if (billingDialog.value) billingDialog.value.dismiss()
  else closeBilling()
}
watch(billingOpen, open => { if (!open) billingMount.value++ })
const favoriteIds = computed(() => new Set(favorites.value))
const isFavorite = id => favoriteIds.value.has(id)
function showToast(message) { toast.value = message; clearTimeout(toastTimer); toastTimer = setTimeout(() => toast.value = '', 3600) }
async function api(path, options = {}) {
  const method = options.method || 'GET'
  if (method !== 'GET' && !csrfToken) csrfToken = (await api('/api/auth/csrf')).token
  const response = await fetch(`${API_BASE}${path}`, {
    ...options, credentials: 'include', signal: options.signal || viewerSignal(12000),
    headers: { ...(options.body ? {'Content-Type':'application/json'} : {}),
      ...(method !== 'GET' ? {'X-XSRF-TOKEN': csrfToken} : {}), ...options.headers }
  })
  return readResponse(response, path)
}
async function readResponse(response, path, pendingBody) {
  if (!response.ok) {
    const body = await response.json().catch(() => ({}))
    if (response.status === 401 && (novaCheckout || guestCheckoutEnabled) && !currentUser.value && path.startsWith('/api/billing/')) checkoutGuest.value = null
    else if (response.status === 401 && !path.startsWith('/api/auth/') && path !== '/api/billing/products') { currentUser.value = null; favorites.value = []; showLogin.value = true }
    if (response.status === 403) csrfToken = null
    const failure = new Error(publicError(body.msg || body.message, response.status))
    failure.status = response.status
    if (response.status === 409 && body.purchase_limit) failure.purchaseLimit = body.purchase_limit
    throw failure
  }
  if (response.status === 204) return null
  const payload = await (pendingBody || response.json())
  if (payload.code !== 0) throw new Error(publicError(payload.msg, payload.code))
  return payload.data ?? null
}
function preloadBillingProducts() {
  loadBillingView()
  billingProductsRequested = true
  const expires = Date.now() + 30_000
  const request = api('/api/billing/products', { priority: 'low', signal: viewerSignal(3_000) })
    .then(data => {
      if (data?.publishableKey) {
        billingCatalog.value = data
        void warmStripeClient(data.publishableKey).catch(() => {})
      }
      return data?.mode && data.mode !== 'unavailable' ? data : null
    })
    .catch(() => null)
  prefetchedBillingProducts = { request, expires }
}
async function loadBillingProducts() {
  billingProductsRequested = true
  const prefetched = prefetchedBillingProducts
  prefetchedBillingProducts = null
  if (prefetched && Date.now() < prefetched.expires) {
    const data = await prefetched.request
    if (data) return data
  }
  const data = await api('/api/billing/products')
  billingCatalog.value = data?.publishableKey ? data : null
  return data
}
// 支付表单预热（拉套餐 + 加载 Stripe JS）放到播放加载之后：播放正在加载或还没出画面时先让出带宽和主线程。
function billingPreloadBlocked() {
  return (novaCheckout && !currentUser.value) || videoLoading.value || (!!selectedDrama.value && !sourceHasPlayed)
}
function scheduleBillingPreload() {
  if (billingPreloadDisposed || billingProductsRequested || billingPreloadScheduled) return
  if (billingPreloadBlocked()) return
  billingPreloadScheduled = true
  void preloadBillingAfterPaint()
}
async function preloadBillingAfterPaint() {
  if (document.readyState !== 'complete') {
    await new Promise(resolve => window.addEventListener('load', resolve, { once: true }))
  }
  await nextTick()
  if (billingPreloadBlocked()) { billingPreloadScheduled = false; return }
  const covers = [...document.querySelectorAll('.spotlight-background, .poster-wrap > img, .player-screen > img')]
    .filter(cover => {
      const { top, bottom, left, right, width, height } = cover.getBoundingClientRect()
      return width > 0 && height > 0 && bottom > 0 && right > 0 && top < window.innerHeight && left < window.innerWidth
    })
  await Promise.allSettled(covers.map(cover => cover.decode()))
  await new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)))
  if (billingPreloadBlocked()) { billingPreloadScheduled = false; return }
  if (!billingPreloadDisposed && !billingProductsRequested) preloadBillingProducts()
}
watch(() => [initialViewReady.value, catalogView.value?.contentLoading], ([ready, loading]) => {
  if (!ready || loading !== false) return
  scheduleBillingPreload()
}, { flush: 'post' })
// A slow or failed genre list must not hold up the first posters or playback.
let genresRequest
function ensureGenres() {
  if (genresRequest || activeNav.value === '首页' || directLanding.value) return
  genresRequest = api('/api/dramas/genres').then(genres => {
    catalogGenres.value = genres
  }).catch(() => { genresRequest = null })
}
watch([activeNav, directLanding], ensureGenres)
async function loadDramas() {
  isLoading.value = true
  ensureGenres()
  try {
    const early = await takeHomeRequest()
    const home = early ? await readResponse(early.response, '/api/home', early.payload)
      : await api('/api/home', directLanding.value ? { priority: 'low' } : {})
    homeData.value = home
    catalogLoaded([...(home.hero?.items || []), ...home.sections.flatMap(s => s.items)])
    apiOffline.value = false
  }
  catch { apiOffline.value = true }
  finally { isLoading.value = false }
}
async function loadSession(earlyRequest) {
  let session
  try {
    session = (earlyRequest && await earlyRequest) || await api('/api/auth/me')
  } catch {
    showToast(t('sessionReadFailed'))
    return false
  }
  googleEnabled.value = session.googleEnabled
  currentUser.value = session.authenticated ? session.user : null
  // Historical guest purchases remain accessible, but cannot authorize a new NOVA checkout.
  checkoutGuest.value = (novaCheckout || guestCheckoutEnabled) && !session.authenticated ? (session.checkoutGuest || null) : null
  csrfToken = null
  accountReady.value = true
  if (!currentUser.value) {
    favorites.value = []; progress.value = []; wallet.value = { coins: 0, subscribed: false, unlocks: [] }
    if (checkoutGuest.value) {
      try { wallet.value = await api('/api/billing/account') }
      catch (error) { showToast(error.message) }
    }
    engagement.value = { ...engagement.value, liked: false }
    return false
  }
  // 收藏或进度加载失败不能把已经验证成功的用户误标为退出登录。
  const values = await Promise.allSettled([api('/api/me/favorites'), api('/api/me/progress'), api('/api/billing/account')])
  if (values[0].status === 'fulfilled') favorites.value = values[0].value
  if (values[1].status === 'fulfilled') progress.value = values[1].value
  if (values[2].status === 'fulfilled') wallet.value = values[2].value
  if (values.some(result => result.status === 'rejected')) showToast(t('personalDataFailed'))
  if (selectedDrama.value) void refreshEngagement(selectedDrama.value.id)
  return !!currentUser.value
}
async function toggleFavorite(drama) {
  if (!drama || favoriteBusy.value) return
  if (!requireMember('account')) return
  favoriteBusy.value = true
  const added = !isFavorite(drama.id)
  try {
    await api(`/api/me/favorites/${drama.id}`, {method: added ? 'PUT' : 'DELETE'})
    favorites.value = added ? [...new Set([...favorites.value, drama.id])] : favorites.value.filter(id => id !== drama.id)
    await refreshEngagement(drama.id)
    showToast(t(added ? 'favoriteAdded' : 'favoriteRemoved'))
  } catch (e) { showToast(e.message) } finally { favoriteBusy.value = false }
}
function applyEngagement(id, value) {
  if (selectedDrama.value?.id === id) {
    engagement.value = value
    Object.assign(selectedDrama.value, { likeCount: value.likeCount, favoriteCount: value.favoriteCount })
  }
  const item = dramas.value.find(d => d.id === id)
  if (item) Object.assign(item, { likeCount: value.likeCount, favoriteCount: value.favoriteCount })
}
async function refreshEngagement(id) {
  try { applyEngagement(id, await api(`/api/dramas/${id}/engagement`)) } catch { /* Counts must not interrupt playback. */ }
}
async function toggleLike() {
  if (!selectedDrama.value || likeBusy.value || !requireMember('account')) return
  const id = selectedDrama.value.id, enabled = !engagement.value.liked
  likeBusy.value = true
  try { applyEngagement(id, await api(`/api/me/likes/${id}`, { method: 'PUT', body: JSON.stringify({ enabled }) })) }
  catch (e) { showToast(e.message) } finally { likeBusy.value = false }
}
function enterPlayerFullscreen() {
  fullscreenWanted = true
  if (matchMedia('(max-width:980px)').matches && navigator.userActivation?.isActive && !document.fullscreenElement && document.documentElement.requestFullscreen) {
    document.documentElement.requestFullscreen().then(() => { enteredFullscreen = true; if (!fullscreenWanted) leavePlayerFullscreen() }).catch(() => {})
  }
}
function leavePlayerFullscreen() {
  fullscreenWanted = false
  if (enteredFullscreen && document.fullscreenElement === document.documentElement) document.exitFullscreen()?.catch(() => {})
  enteredFullscreen = false
}
async function refreshLoginState() {
  loginChecking.value = true
  loginError.value = ''
  try {
    const session = await api('/api/auth/me')
    googleEnabled.value = !!session.googleEnabled
    if (!googleEnabled.value) loginError.value = 'googleDisabled'
    return googleEnabled.value
  } catch {
    googleEnabled.value = false
    loginError.value = 'loginUnavailable'
    return false
  } finally {
    loginChecking.value = false
  }
}
async function loginWithGoogle() {
  if (loginChecking.value || loginRedirecting.value) return
  loginRedirecting.value = true
  loginCallbackError.value = ''
  try {
    if (!await refreshLoginState()) { loginRedirecting.value = false; return }
    await initializeTraffic()
    if (selectedDrama.value) { sessionStorage.setItem('nova-return-drama', selectedDrama.value.id); sessionStorage.setItem('nova-return-episode', selectedEpisode.value) }
    if (novaCheckout && memberAction.value === 'billing') sessionStorage.setItem('nova-login-billing', '1')
    else sessionStorage.removeItem('nova-login-billing')
    window.location.assign(await googleLoginUrl(API_BASE))
  } catch {
    loginRedirecting.value = false
    loginError.value = 'loginOpenFailed'
  }
}
async function submitEmailAuth() {
  if (authBusy.value) return
  authBusy.value = true; authError.value = ''
  try {
    await saveProgress()
    watchTracker.end('IDENTITY_CHANGE')
    await initializeTraffic()
    const result = await api('/api/auth/login', { method: 'POST', body: JSON.stringify({ email: authEmail.value.trim() }) })
    csrfToken = null; watchTransport.reset(); watchTracker.reset()
    const signedIn = await loadSession()
    if (novaCheckout && !signedIn) { authError.value = t('sessionReadFailed'); return }
    showLogin.value = false
    showToast(result.newAccount ? 'Account created. You are now signed in.' : 'Welcome back. Your purchases are ready.')
    const action = memberAction.value; memberAction.value = ''; loginRequired.value = false
    if (selectedDrama.value) await selectEpisode(selectedEpisode.value, true)
    if (action === 'batch') { showBilling.value = false; openBatch() }
    else if (action === 'billing') openBilling()
  } catch (e) { authError.value = e.message } finally { authBusy.value = false }
}
watch(showLogin, opened => {
  authError.value = ''
  if (!opened && !authBusy.value) { memberAction.value = ''; loginRequired.value = false }
})
async function logout() {
  try {
    watchTracker.end('LOGOUT')
    await api('/api/logout', {method:'POST'})
    watchTracker.reset(); watchTransport.reset()
    currentUser.value = null; favorites.value = []; progress.value = []; csrfToken = null
    playerExitHistory.finish(); exitRecommendationsOpen.value = false
    showProfile.value = false; selectedDrama.value = null; videoUrl.value = ''; showBilling.value = false
    leavePlayerFullscreen(); dramaOpenSequence++
    wallet.value = { coins: 0, subscribed: false, unlocks: [] }; accountReady.value = false; await loadSession(); showToast(t('loggedOut'))
  } catch (e) { showToast(e.message) }
}
// 首集只提前发起只读鉴权。详情与身份核对后才使用结果，失败交回正常选集流程。
async function prepareFirstStream(id) {
  notePlaybackStartup(id, 1, 'STREAM_REQUESTED')
  try {
    const response = await fetch(`${API_BASE}/api/dramas/${id}/episodes/1/stream`, {
      credentials: 'include', priority: 'high', signal: viewerSignal(12000)
    })
    if (!response.ok) return null
    const result = await response.json()
    if (result.code !== 0 || !result.data?.url) return null
    notePlaybackStartup(id, 1, 'STREAM_READY')
    return result.data
  } catch { return null }
}
function attachStream(id, number, stream) {
  const original = stream.url.startsWith('/api/') ? API_BASE + stream.url : stream.url
  const variant = androidRendition(siteName, navigator.userAgent, id, number, original)
  activePlayback = { dramaId: id, episode: number }
  originalStreamFallback = variant ? original : ''
  sourceHasPlayed = false
  videoUrl.value = variant || original
}
async function playDrama(drama, initialEpisode = null, early = null) {
  if (!drama) { showToast(t('catalogLoading')); return }
  notePlaybackStartup(drama.id, initialEpisode ?? 1, 'PLAYER_OPEN')
  // 打开短剧时就开始并行拉取 HLS 解码库（原生 HLS 浏览器会自动跳过），与详情/片源接口同时进行。
  warmHls()
  exitRecommendationsOpen.value = false
  playerExitHistory.enter()
  episodeSwipe.cancel()
  const opening = ++dramaOpenSequence
  swipeEpisode.value = false
  // 在点击手势内请求整个页面全屏，登录和购买弹窗仍处于同一全屏根节点内。
  // Preserve any transient activation for the Facebook web view's first play.
  // The mobile stage already covers the viewport without the Fullscreen API.
  if (!(facebookInline && directLanding.value && drama.id === qualityDrama && (initialEpisode ?? 1) === 1)) enterPlayerFullscreen()
  await saveProgress()
  if (opening !== dramaOpenSequence) return
  quality?.finish()
  watchTracker.end('DRAMA_CHANGE')
  requestSequence++
  nextLoader.reset()
  sourceHasPlayed = false
  videoLoading.value = false
  autoplayBlocked.value = false
  selectedEpisode.value = initialEpisode || progress.value.find(p => p.dramaId === drama.id)?.episode || 1
  openingDirect.value = false
  commentsOpen.value = false; commentedPlayer = null; commentCount.value = 0
  selectedDrama.value = drama; episodes.value = []; videoUrl.value = ''; videoError.value = ''; shareData.value = null; sharedPlayer = null; playerDetailsOpen.value = true
  engagement.value = { liked: false, likeCount: drama.likeCount || 0, favoriteCount: drama.favoriteCount || 0 }
  try {
    const openingUser = checkoutUser.value
    const directFirst = directLanding.value && accountReady.value && initialEpisode === 1
    const priorityStart = directFirst && !openingUser
    let started = false
    let firstStream = null
    if (accountReady.value && selectedEpisode.value === 1) {
      if (directFirst && early?.id === drama.id && early.member === !!currentUser.value && !checkoutGuest.value) {
        notePlaybackStartup(drama.id, 1, 'STREAM_REQUESTED', early.requested)
        firstStream = early.request
      } else firstStream = prepareFirstStream(drama.id)
    }
    if (priorityStart) {
      // 仅使用本次直达、当前游客经服务端鉴权后的首集地址，绝不从剧目 ID 拼媒体地址。
      const stream = await firstStream
      if (opening !== dramaOpenSequence || selectedDrama.value?.id !== drama.id) return
      if (stream?.url && !checkoutUser.value && selectedEpisode.value === 1) {
        notePlaybackStartup(drama.id, 1, 'STREAM_READY', early?.ready)
        resumeSeconds = 0
        lastSaved = -1
        sequentialRecharge.value = null
        if (facebookInline && playbackMuted.value && early?.request === firstStream) {
          const prepared = early.prepared?.take(stream.url)
          if (prepared?.metadataAt != null) notePlaybackStartup(drama.id, 1, 'METADATA', prepared.metadataAt)
          preparedFirst.value = prepared?.video || null
        }
        attachStream(drama.id, 1, stream)
        started = true
        await nextTick()
      }
    }
    const detail = await api(`/api/dramas/${drama.id}`, { priority: started ? 'low' : 'high' }).catch(error => {
      if (!started || opening !== dramaOpenSequence || (error.status && error.status < 500)) throw error
      return api(`/api/dramas/${drama.id}`, { priority: 'low' })
    })
    if (opening !== dramaOpenSequence || selectedDrama.value?.id !== drama.id) return
    selectedDrama.value = { ...drama, ...detail }
    engagement.value = { liked: false, likeCount: detail.likeCount || 0, favoriteCount: detail.favoriteCount || 0 }
    episodes.value = detail.episodeList
    pricing.value = detail.pricing
    const saved = progress.value.find(p => p.dramaId === drama.id)
    const requested = initialEpisode ?? saved?.episode
    selectedEpisode.value = episodes.value.some(episode => episode.number === requested) ? requested : (episodes.value[0]?.number || 1)
    resumeSeconds = initialEpisode == null && selectedEpisode.value === saved?.episode ? saved.seconds : 0
    const useFirstStream = selectedEpisode.value === 1 && checkoutUser.value === openingUser && canWatchEpisode(1)
    const deferEngagement = priorityStart && useFirstStream && startingPlayback.value
    if (!deferEngagement) void refreshEngagement(drama.id)
    if (useFirstStream && startingPlayback.value) {
      pendingComments = { id: drama.id, sequence: commentCountSequence, engagementDeferred: deferEngagement }
    } else void refreshCommentCount()
    if (started && useFirstStream) {
      if (video.value?.ended) onEpisodeEnded()
      return
    }
    await selectEpisode(selectedEpisode.value, true, useFirstStream ? firstStream : null)
  } catch (e) {
    if (opening !== dramaOpenSequence || selectedDrama.value?.id !== drama.id) return
    if (videoUrl.value) { showToast(e.message); return }
    reportPlaybackStartup(drama.id, initialEpisode ?? 1, 'CATALOG_ERROR')
    videoError.value = e.message
  } finally {
    // Discard only an unused preload. A successful take transfers ownership.
    early?.prepared?.cancel()
  }
}
async function selectEpisode(number, resume = false, firstStream = null, swipe = null) {
  episodeSwipe.cancel()
  const previousUrl = videoUrl.value
  if (swipeEpisode.value && !sourceHasPlayed) nextStep('NEXT_LEFT')
  swipeEpisode.value = !!swipe
  nextLoader.reset()
  sourceHasPlayed = false
  const sequence = ++requestSequence
  const id = selectedDrama.value?.id
  if (!id) return
  // 保存函数会立即捕获旧集数和进度，切集无需等待保存请求完成。
  void saveProgress()
  quality?.finish()
  watchTracker.end(activePlayback?.episode === number ? 'RELOAD' : 'EPISODE_CHANGE')
  sequentialRecharge.value = null
  selectedEpisode.value = number; videoLoading.value = true; videoUrl.value = ''; videoError.value = ''; autoplayBlocked.value = false; lastSaved = -1
  if (!resume) resumeSeconds = 0
  if (novaCheckout && !currentUser.value && !canWatchEpisode(number) && (!checkoutGuest.value || Number(wallet.value.coins) < Number(pricing.value.coinPrice))) {
    videoLoading.value = false
    requireMember()
    return
  }
  if (!checkoutUser.value && number > pricing.value.freeEpisodes && pricing.value.coinPrice > 0) {
    videoLoading.value = false
    if (rechargeForSkippedEpisode(number)) return
    if (!guestCheckoutEnabled) requireMember()
    return
  }
  const user = checkoutUser.value
  const isCurrent = () => requestSequence === sequence && selectedDrama.value?.id === id && checkoutUser.value === user
  if (swipe) nextStep('NEXT_SELECTED')
  // 与片源接口并行拉取 HLS 解码库，减少“接口返回后再等 chunk”的串行延迟。
  warmHls()
  try {
    notePlaybackStartup(id, number, 'STREAM_REQUESTED')
    // No await or animation before the authorized native play. Changing
    // the Vue key here would replace the exact element WebKit just allowed.
    if (swipe?.stream && video.value?.playSwipe(swipe.stream.url)) {
      swipeOrigin.value = previousUrl
      attachStream(id, number, swipe.stream)
      nextStep('NEXT_READY')
      nextStep('NEXT_DIRECT')
      return
    }
    if (swipe) nextStep('NEXT_WAIT')
    let stream = swipe?.stream || (swipe?.pending ? await swipe.pending : firstStream ? await firstStream : null)
    if (!isCurrent()) return
    try {
      if (!stream) stream = await api(`/api/dramas/${id}/episodes/${number}/stream`, { priority: 'high' })
    } catch (e) {
      if (e.status !== 402 || !isCurrent()) throw e
      if (paymentReturn.value.orderId) return
      if (rechargeForSkippedEpisode(number)) return
      if (!await ensureEpisodeUnlocked(user, id, number) || !isCurrent()) return
      stream = await api(`/api/dramas/${id}/episodes/${number}/stream`)
    }
    if (isCurrent()) notePlaybackStartup(id, number, 'STREAM_READY')
    // A new pass or permanent unlock may have been granted since this tab loaded.
    if (user && isCurrent() && !canWatchEpisode(number)) {
      try {
        const account = await api('/api/billing/account')
        if (isCurrent()) wallet.value = account
      } catch { /* The stream request already authorized playback. */ }
    }
    if (isCurrent()) {
      attachStream(id, number, stream)
      nextStep('NEXT_READY')
    }
  } catch (e) {
    if (isCurrent() && e.status === 409) {
      try {
        const account = await api('/api/billing/account')
        if (isCurrent()) wallet.value = account
      } catch { /* Keep the original sequential-unlock error if the wallet is unavailable. */ }
      if (isCurrent() && rechargeForSkippedEpisode(number)) return
    }
    if (isCurrent()) {
      nextStep('NEXT_ERROR')
      if (e.status === 402) openBilling()
      else {
        reportPlaybackStartup(id, number, 'STREAM_ERROR')
        videoError.value = e.message
      }
    }
  }
  finally { if (requestSequence === sequence) videoLoading.value = false }
}
function onMetadata() {
  nextStep('NEXT_METADATA')
  onPlaybackStartupStage('METADATA')
  if (video.value && resumeSeconds > 0 && resumeSeconds < video.value.duration - 2) video.value.currentTime = resumeSeconds
  resumeSeconds = 0
}
const quality = qualityLanding ? qualityWindow(onPlaybackStartupStage, flushQuality) : null
function onPlaybackStartupStage(stage) {
  if (!videoUrl.value || !activePlayback || activePlayback.dramaId !== selectedDrama.value?.id || activePlayback.episode !== selectedEpisode.value) return
  if (stage === 'BLOCKED') {
    showStartPrompt()
  }
  notePlaybackStartup(activePlayback.dramaId, activePlayback.episode, stage)
  // 画面已经出来，播放加载完成；这时再在后台预热支付表单。
  if (stage === 'PLAYING') scheduleBillingPreload()
}
function showStartPrompt() {
  clearBuffering()
  autoplayBlocked.value = true
  nextStep('NEXT_BLOCKED')
}
function playerCovered() {
  return exitRecommendationsOpen.value || showLogin.value || showBilling.value || showBatch.value ||
    !!legal.value || !!shareData.value || commentsOpen.value || mobilePicker.value?.isOpen
}
function onPromptStep(step) {
  if (step === 'TAP' || step === 'SOUND') nextStep('NEXT_TAP')
  if (facebookInline && promotionPlayback.value && directOpener.value) {
    notePlaybackPrompt(selectedDrama.value.id, selectedEpisode.value, step)
  }
}
function playAfterAutoplayBlocked() {
  if (!autoplayBlocked.value || !video.value || document.hidden || episodeSwipe.isBusy || playerCovered()) return
  onPlaybackStartupStage('MANUAL_PLAY')
  return video.value.play()
}
function onPlaybackPlaying(nativeEvent = false) {
  clearBuffering()
  if (nativeEvent) autoplayBlocked.value = false
  if (exitRecommendationsOpen.value) { video.value?.pause(); return }
  // 片源可能在打开评论之后才加载完成，仍须暂停，避免面板后方突然出声。
  if (commentsOpen.value) { commentedPlayer = video.value; video.value?.pause(); return }
  if (!activePlayback || !videoUrl.value || activePlayback.dramaId !== selectedDrama.value?.id || activePlayback.episode !== selectedEpisode.value) return
  // A seek or tab restore may resume watch time, but cannot establish first playback.
  if (nativeEvent) {
    sourceHasPlayed = true
    nextStep('NEXT_PLAYING')
    onPlaybackStartupStage('PLAYING')
    if (!document.hidden && activePlayback.dramaId === qualityDrama && activePlayback.episode === 1) quality?.playing()
    void trackView(activePlayback.dramaId, activePlayback.episode, swipeEpisode.value)
  }
  if (sourceHasPlayed) watchTracker.playing(activePlayback)
}
async function saveProgress() {
  const element = video.value
  const playback = activePlayback
  if (!currentUser.value || !accountReady.value || !playback || !element || !Number.isFinite(element.currentTime) || element.currentTime <= 0) return
  // 使用当前片源的集数，避免旧视频的 pause 事件把旧进度写到刚选的新集。
  const item = { ...playback, seconds: element.currentTime }
  try {
    await api(`/api/me/progress/${item.dramaId}`, {method:'PUT', body:JSON.stringify(item)})
    progress.value = [item, ...progress.value.filter(p => p.dramaId !== item.dramaId)]
  } catch { /* Playback remains available if saving temporarily fails. */ }
}
function onTimeUpdate() {
  watchTracker.sample()
  const next = nextEpisode.value?.number
  if (sourceHasPlayed && videoUrl.value && next && document.visibilityState === 'visible' &&
      activePlayback?.dramaId === selectedDrama.value?.id && activePlayback?.episode === selectedEpisode.value && canWatchEpisode(next)) {
    nextLoader.sample(activePlayback.dramaId, next, video.value, navigator.connection)
  }
  const bucket = Math.floor((video.value?.currentTime || 0) / 10)
  if (bucket > 0 && bucket !== lastSaved) { lastSaved = bucket; void saveProgress() }
}
function closePlayer() {
  if (!sourceHasPlayed) nextStep('NEXT_LEFT')
  swipeEpisode.value = false
  quality?.finish(); nextLoader.reset(); exitRecommendationsOpen.value = false
  const movingBack = playerExitHistory.finish()
  watchTracker.end('CLOSE'); episodeSwipe.cancel(); commentsOpen.value = false; commentedPlayer = null
  shareData.value = null; sharedPlayer = null; void saveProgress(); requestSequence++; dramaOpenSequence++
  selectedDrama.value = null; videoUrl.value = ''; videoLoading.value = false; showBilling.value = false
  leavePlayerFullscreen(); scheduleBillingPreload(); return movingBack
}
function leavePlayerToHome() { homeAfterPlayerExit = true; if (!closePlayer()) { homeAfterPlayerExit = false; navigate('首页') } }
function requestPlayerExit() {
  if (!selectedDrama.value) return
  if (exitRecommendationsOpen.value || !exitRecommendations.value.length) { closePlayer(); return }
  episodeSwipe.cancel(); video.value?.pause(); void saveProgress()
  exitRecommendationsOpen.value = true
}
function onEpisodeEnded() { if (exitRecommendationsOpen.value || videoLoading.value || shareData.value || commentsOpen.value || episodeSwipe.isBusy) return; quality?.finish(); watchTracker.end('ENDED'); if (nextEpisode.value) void selectEpisode(nextEpisode.value.number); else void saveProgress() }
function onPlaybackWaiting() {
  nextLoader.cancel()
  if (!document.hidden && video.value && !video.value.paused && !video.value.seeking) quality?.waiting()
  watchTracker.waiting()
  if (!frameVisible.value || buffering.value || bufferingTimer != null) return
  bufferingTimer = setTimeout(() => {
    bufferingTimer = null
    if (video.value && !video.value.paused && video.value.readyState < 3) buffering.value = true
  }, 400)
}
function onPlaybackPause() {
  if (!sourceHasPlayed) nextStep('NEXT_PAUSED')
  if (facebookInline && video.value?.paused) startPrompt.value?.interrupt()
  quality?.finish(); clearBuffering(); watchTracker.pause(); void saveProgress()
}
function onPlaybackSeeked() { if (video.value && !video.value.paused && video.value.readyState >= 3) onPlaybackPlaying() }
function retryPlayback() {
  if (videoLoading.value || !selectedDrama.value) return
  if (!episodes.value.length) return playDrama(selectedDrama.value, selectedEpisode.value)
  resumeSeconds = video.value?.currentTime || resumeSeconds
  return selectEpisode(selectedEpisode.value, true)
}
function onPlaybackError() {
  nextStep('NEXT_ERROR')
  quality?.finish()
  clearBuffering()
  nextLoader.cancel()
  autoplayBlocked.value = false
  if (videoUrl.value && activePlayback?.dramaId === selectedDrama.value?.id && activePlayback?.episode === selectedEpisode.value) {
    if (originalStreamFallback) {
      watchTracker.waiting()
      resumeSeconds = video.value?.currentTime || resumeSeconds
      sourceHasPlayed = false
      videoUrl.value = originalStreamFallback
      originalStreamFallback = ''
      return
    }
    reportPlaybackStartup(activePlayback.dramaId, activePlayback.episode, 'MEDIA_ERROR')
  }
  watchTracker.end('ERROR')
  videoError.value = t('videoFailed')
}
function onWatchVisibility() {
  if (document.visibilityState === 'hidden') {
    if (!sourceHasPlayed) nextStep('NEXT_LEFT')
    quality?.finish(); nextLoader.reset(); reportPlaybackPageHidden(); watchTracker.end('BACKGROUND')
  } else if (video.value && !video.value.paused) onPlaybackPlaying()
  else prepareSwipe()
}
function onWatchPageHide() {
  if (!sourceHasPlayed) nextStep('NEXT_LEFT')
  quality?.finish(); nextLoader.reset(); reportPlaybackPageHidden(); watchTracker.end('PAGE_LEAVE')
}
const episodeSwipe = createEpisodeSwipe({
  enabled: () => matchMedia('(max-width: 980px)').matches && !!selectedDrama.value,
  blocked: () => videoLoading.value || playerCovered(),
  inlineTap: facebookInline,
  onInlineSwipe: selectFromSwipe,
  onPlayStep: onPromptStep,
  onPlayTap: (target, event) => startPrompt.value?.startFromTouch(target, event),
  onOffset: value => { swipeOffset.value = value },
  onPhase: value => { swipePhase.value = value },
  canSwipe: direction => !!(direction === 'next' ? nextEpisode.value : previousEpisode.value),
  settleDuration: () => matchMedia('(prefers-reduced-motion: reduce)').matches ? 0 : 260,
  onSwipe: direction => {
    const episode = direction === 'next' ? nextEpisode.value : previousEpisode.value
    if (episode) void selectEpisode(episode.number)
    else showToast(direction === 'next' ? 'You have reached the last episode.' : 'You are on the first episode.')
  },
})
async function refreshCommentCount() {
  const id = selectedDrama.value?.id, sequence = ++commentCountSequence
  if (!id) return
  try {
    const data = await api(`/api/dramas/${id}/comments?page=1&size=1`)
    if (selectedDrama.value?.id === id && sequence === commentCountSequence) commentCount.value = Number(data.commentTotal ?? data.total) || 0
  } catch { /* Reading a count must not interrupt video playback. */ }
}
function updateCommentCount(total) { commentCountSequence++; commentCount.value = Math.max(0, Number(total) || 0) }
watch(currentUser, () => { if (selectedDrama.value) void refreshCommentCount() })
function sharePlayback() {
  if (!selectedDrama.value) return
  episodeSwipe.cancel()
  sharedPlayer = video.value && !video.value.paused ? video.value : null
  video.value?.pause()
  shareData.value = playbackShare({ origin: location.origin, attribution: shareAttribution, dramaId: selectedDrama.value.id,
    episode: selectedEpisode.value, title: displayTitle(selectedDrama.value) })
}
function closePlaybackShare() {
  shareData.value = null
  if (sharedPlayer && sharedPlayer === video.value) sharedPlayer.play()
  sharedPlayer = null
}
function openComments() {
  if (!selectedDrama.value) return
  episodeSwipe.cancel()
  commentedPlayer = video.value && !video.value.paused ? video.value : null
  video.value?.pause()
  commentsOpen.value = true
}
function closeComments() {
  commentsOpen.value = false
  if (commentedPlayer && commentedPlayer === video.value && !showLogin.value && !showBilling.value) commentedPlayer.play()
  commentedPlayer = null
}
function loginToComment() {
  commentsOpen.value = false; commentedPlayer = null
  requireMember('comment')
}
function followNavigation(event, item) {
  if (event.metaKey || event.ctrlKey || event.altKey || event.shiftKey || event.button !== 0) return
  event.preventDefault()
  navigate(item)
}
function navigate(item, filters = {}) {
  showProfile.value = false
  activeNav.value = item
  const url = new URL(location.href)
  url.pathname = ({ '首页': '/', '短剧库': '/discover', '排行榜': '/ranking', '我的收藏': '/favorites' })[item] || '/'
  for (const key of ['genre', 'sort', 'page', 'q', 'drama', 'episode']) url.searchParams.delete(key)
  if (item !== '首页') for (const [key, value] of Object.entries(filters)) if (value !== '' && value != null) url.searchParams.set(key, value)
  history.pushState({}, '', url); catalogRoute.value = url.href
  window.scrollTo({ top: 0, behavior: matchMedia('(prefers-reduced-motion: reduce)').matches ? 'instant' : 'smooth' })
}
function onCatalogPop(event) {
  if (homeAfterPlayerExit) { homeAfterPlayerExit = false; navigate('首页'); return }
  if (selectedDrama.value && playerExitHistory.popped(event)) {
    if (exitRecommendationsOpen.value) closePlayer()
    else if (commentsOpen.value) { closeComments(); playerExitHistory.enter() }
    else if (shareData.value) { closePlaybackShare(); playerExitHistory.enter() }
    else if (showBilling.value) { dismissBillingView(); playerExitHistory.enter() }
    else if (showBatch.value) { batchDialog.value?.dismiss(); playerExitHistory.enter() }
    else if (legal.value) { legal.value = null; playerExitHistory.enter() }
    else if (showLogin.value) { showLogin.value = false; playerExitHistory.enter() }
    else if (mobilePicker.value?.dismiss()) playerExitHistory.enter()
    else { requestPlayerExit(); if (exitRecommendationsOpen.value) playerExitHistory.enter() }
    return
  }
  activeNav.value = routeNav(); catalogRoute.value = location.href
}
function catalogLoaded(items) { dramas.value = [...new Map([...dramas.value, ...items].map(d => [d.id, d])).values()] }
function onScroll() { isScrolled.value = window.scrollY > 24 }
function jumpPlayerSection(selector) {
  document.querySelector(selector)?.scrollIntoView({ behavior: matchMedia('(prefers-reduced-motion: reduce)').matches ? 'auto' : 'smooth', block: 'start' })
}
function playPickedEpisode(number) {
  episodeSwipe.cancel()
  void selectEpisode(number)
}
function togglePlayerSound() {
  // The sound button can be the viewer's first gesture. Share the same
  // in-flight attempt and fallback as the play button instead of playing twice.
  const prompt = startPrompt.value
  video.value?.setMuted(!playbackMuted.value, !prompt)
  prompt?.start('SOUND')
}
function cancelDirectPlayback() {
  openingDirect.value = false
  document.getElementById('first-episode-start')?.firstStream?.prepared?.cancel()
  const url = new URL(location.href)
  url.searchParams.delete('drama')
  url.searchParams.delete('episode')
  history.replaceState(history.state, '', url)
  catalogRoute.value = url.href
}
function onKey(event) {
  if (event.defaultPrevented || event.isComposing) return
  if (event.key === 'Escape' && showProfile.value) {
    showProfile.value = false
    profileTrigger.value?.focus({ preventScroll: true })
    return
  }
  if (event.key === 'Escape' && showSubscriptions.value) {
    document.querySelector('.subscription-manager .billing-close')?.click()
    return
  }
  if (event.key === 'Escape' && openingDirect.value && !showLogin.value) { cancelDirectPlayback(); return }
  if (event.key === 'Escape') { if (exitRecommendationsOpen.value) closePlayer(); else if (commentsOpen.value) closeComments(); else if (shareData.value) closePlaybackShare(); else if (showBilling.value) dismissBillingView(); else if (showBatch.value) batchDialog.value?.dismiss(); else if (legal.value) legal.value = null; else if (showLogin.value) showLogin.value = false; else if (!mobilePicker.value?.dismiss()) requestPlayerExit(); return }
  if (event.key !== 'Tab') return
  const dialogs = [...document.querySelectorAll('[role="dialog"]')]
  const dialog = dialogs[dialogs.length - 1]
  if (!dialog) return
  const focusable = [...dialog.querySelectorAll('button:not([disabled]),a[href],video,input,textarea:not([disabled]),[tabindex="0"]')].filter(el => el.getClientRects().length)
  if (!focusable.length) { event.preventDefault(); dialog.focus(); return }
  const first = focusable[0], last = focusable[focusable.length - 1]
  if (!dialog.contains(document.activeElement)) { event.preventDefault(); (event.shiftKey ? last : first).focus() }
  else if (event.shiftKey && document.activeElement === first) { event.preventDefault(); last.focus() }
  else if (!event.shiftKey && document.activeElement === last) { event.preventDefault(); first.focus() }
}
watch(() => showSubscriptions.value ? 'subscriptions' : exitRecommendationsOpen.value ? 'exit-recommendations' : showBilling.value ? 'billing' : showBatch.value ? 'batch' : legal.value ? 'legal' : showLogin.value ? 'login' : selectedDrama.value ? 'player' : openingDirect.value ? 'opening-player' : '', async (opened, previous, onCleanup) => {
  document.body.style.overflow = opened ? 'hidden' : ''
  if (opened) {
    if (!previous) previousFocus = document.activeElement
    function focusDialog() {
      const dialogs = document.querySelectorAll('[role="dialog"]')
      const dialog = dialogs[dialogs.length - 1]
      const direct = opened === 'player' && directLanding.value && dialog?.classList.contains('player-modal')
      const target = direct ? dialog.querySelector('.facebook-start') || dialog : dialog?.querySelector('button')
      target?.focus({ preventScroll: true })
    }
    // A ready guest session can replace the loading dialog in the same turn.
    // Avoid laying out a disappearing dialog, without stealing the viewer's focus.
    if (directLanding.value && (opened === 'opening-player' || opened === 'player')) {
      const current = document.activeElement
      const frame = requestAnimationFrame(() => {
        if (document.activeElement === current || document.activeElement === document.body) focusDialog()
      })
      onCleanup(() => cancelAnimationFrame(frame))
      return
    }
    await nextTick()
    focusDialog()
  }
  else previousFocus?.focus({ preventScroll: true })
})
watch(showLogin, async opened => {
  if (opened) {
    loginRedirecting.value = false
    void refreshLoginState()
    await nextTick()
    if (!showLogin.value) return
    void trackLoginPopup()
    if (!legal.value) document.querySelector('.login-modal button')?.focus()
  }
})
onMounted(async () => {
  try { if (await completeFrontendLogin(api)) csrfToken = null }
  catch { loginCallbackError.value = 'session_missing'; showLogin.value = true }
  watchTimer = setInterval(() => watchTracker.tick(), 1000)
  document.addEventListener('visibilitychange', onWatchVisibility); window.addEventListener('pagehide', onWatchPageHide); window.addEventListener('pageshow', onWatchVisibility)
  document.addEventListener('visibilitychange', onPaymentVisibility); window.addEventListener('pageshow', onPaymentVisibility); window.addEventListener('focus', onPaymentVisibility)
  entitlementTimer = setInterval(() => { entitlementNow.value = Date.now() }, 1000)
  window.addEventListener('popstate', onCatalogPop); window.addEventListener('scroll', onScroll); window.addEventListener('keydown', onKey)
  const params = new URLSearchParams(location.search)
  const directFirst = isFirstEpisodeLanding(params) && !showLogin.value
  directLanding.value = directFirst
  const startup = document.getElementById('first-episode-start')
  initialSession = loadSession(directFirst && !API_BASE && startup?.sessionRequest)
  if (startup) delete startup.sessionRequest
  const trafficReady = initialSession.then(initializeTraffic)
  const pageReady = directFirst ? trafficReady : Promise.all([loadDramas(), trafficReady])
  if (directFirst) {
    openingDirect.value = true
    pendingHome = true
    isLoading.value = true
    warmHls()
    await initialSession
  }
  if (!directFirst || !accountReady.value) await pageReady
  if (!directFirst) void pageReady.then(() => watchTransport.prepare()).catch(() => {})
  const url = new URL(location.href)
  if (!url.searchParams.has('drama')) openingDirect.value = false
  // 支付回跳只触发服务端核验，不信任 URL 中的成功状态、金额或付款人信息。
  const paymentOrder = url.searchParams.get('payment_order'), paymentAction = url.searchParams.get('payment_action')
  paymentRecoveryReady = true
  const returningPayment = paymentOrder && /^[a-f0-9]{32}$/.test(paymentOrder) && paymentAction === 'return'
  if (checkoutUser.value && (returningPayment ? paymentRecovery.start(paymentOrder, paymentOwner()) : paymentRecovery.restore(paymentOwner()))) {
    await paymentRecovery.check()
  }
  if (returningPayment && checkoutUser.value && !paymentReturn.value.orderId) {
    for (const key of ['payment_order', 'payment_action', 'token', 'PayerID']) url.searchParams.delete(key)
  }
  if (paymentOrder && /^[a-f0-9]{32}$/.test(paymentOrder) && ['return', 'cancel'].includes(paymentAction)) {
    try {
      if (paymentAction === 'cancel') {
        await api(`/api/billing/orders/${paymentOrder}/cancel`, { method: 'POST' })
        showToast('Payment cancelled. Your order has not been paid.')
      }
    } catch (e) { showToast(e.message) }
  }
  if (url.searchParams.has('payment_order') && !paymentReturn.value.orderId && !returningPayment) {
    for (const key of ['payment_order', 'payment_action', 'token', 'PayerID']) url.searchParams.delete(key)
    history.replaceState({}, '', url)
  }
  const result = url.searchParams.get('login')
  if (result === 'error' || (result === 'success' && !currentUser.value)) {
    const reason = url.searchParams.get('reason')
    loginCallbackError.value = result === 'success' ? 'session_missing' :
      ['google_connection', 'session_missing', 'client_config', 'access_denied', 'user_save_failed'].includes(reason) ? reason : 'loginFailed'
    showLogin.value = true
  } else if (result === 'success') {
    showToast(t('loginSuccess'))
  }
  if (url.searchParams.has('login')) {
    url.searchParams.delete('login'); url.searchParams.delete('reason'); history.replaceState({}, '', url)
  }
  const billingHandoff = takeViewerReturn('nova-login-billing')
  const returnToBilling = novaCheckout && result === 'success' && currentUser.value && billingHandoff === '1'
  const returnId = Number(takeViewerReturn('nova-return-drama'))
  const returnEpisode = Number(takeViewerReturn('nova-return-episode')) || null
  const linkedId = Number(url.searchParams.get('drama'))
  const linkedDrama = linkedId > 0 ? dramas.value.find(d => d.id === linkedId) || { id: linkedId } : null
  const confirmedTarget = returnedPaymentEpisode
  returnedPaymentEpisode = null
  const early = directFirst && !API_BASE && startup?.firstStream
  if (startup) {
    if (!early || confirmedTarget || !linkedDrama || early.id !== linkedDrama.id) startup.firstStream?.prepared?.cancel()
    delete startup.firstStream
  }
  if (confirmedTarget) await resumePaymentEpisode(confirmedTarget)
  else if (linkedDrama) await playDrama(linkedDrama, Number(url.searchParams.get('episode')) || null, early)
  else if (returnId && (checkoutUser.value || paymentOrder)) await playDrama(dramas.value.find(d => d.id === returnId) || { id: returnId }, returnEpisode)
  if (returnToBilling && !paymentOrder && !showBilling.value) openBilling()
  initialViewReady.value = true
  if (returnedPaymentEpisode) await resumePaymentEpisode(returnedPaymentEpisode)
  returnedPaymentEpisode = null
})
onUnmounted(() => { quality?.finish(); nextLoader.reset(); watchTracker.end('PAGE_LEAVE'); clearInterval(watchTimer); document.removeEventListener('visibilitychange', onWatchVisibility); window.removeEventListener('pagehide', onWatchPageHide); window.removeEventListener('pageshow', onWatchVisibility); episodeSwipe.cancel(); clearTimeout(toastTimer); clearInterval(entitlementTimer); window.removeEventListener('popstate', onCatalogPop); window.removeEventListener('scroll', onScroll); window.removeEventListener('keydown', onKey); document.body.style.overflow = '' })
onUnmounted(() => { billingPreloadDisposed = true; paymentRecovery.dispose(); document.removeEventListener('visibilitychange', onPaymentVisibility); window.removeEventListener('pageshow', onPaymentVisibility); window.removeEventListener('focus', onPaymentVisibility) })

</script>

<template>
  <div class="app-shell home-page">
    <template v-if="!directLanding">
      <div class="ambient ambient-one"></div>
      <div class="ambient ambient-two"></div>
      <header class="topbar" :class="{ scrolled: isScrolled }">
        <a class="brand" href="/" @click="followNavigation($event, '首页')">
          <span class="brand-mark"><i></i><i></i><i></i></span>
          <span>{{ siteName }}<span class="brand-dot">.</span></span>
        </a>
        <nav class="main-nav">
          <a v-for="item in navItems" :key="item.key" :href="({ 首页: '/', 短剧库: '/discover', 排行榜: '/ranking', 我的收藏: '/favorites' })[item.key]" :class="{ active: activeNav === item.key }" :aria-current="activeNav === item.key ? 'page' : undefined" @click="followNavigation($event, item.key)">{{ item.label }}</a>
        </nav>
        <div class="top-actions">
          <button v-if="checkoutUser || guestCheckoutEnabled || novaCheckout" class="billing-wallet-button" @click="openBilling()">✦ {{ checkoutUser ? wallet.coins : bt('recharge') }}</button>
          <button v-if="checkoutGuest" class="login-link" @click="showSubscriptions = true">My subscriptions</button>
          <button v-if="!currentUser" class="login-link" @click="showLogin = true">{{ t('login') }}</button>
          <button v-else ref="profileTrigger" class="avatar-button" aria-controls="viewer-profile" :aria-expanded="showProfile" :aria-label="currentUser.name || currentUser.email" @click="showProfile = !showProfile"><img v-if="currentUser.avatar && !directLanding" :src="currentUser.avatar" alt="Profile picture" referrerpolicy="no-referrer" /><span v-else>◎</span><span>{{ currentUser.name }}</span></button>
          <div v-if="showProfile" ref="profileMenu" id="viewer-profile" class="profile-popover">
            <strong>{{ currentUser.name }}</strong><span>{{ currentUser.email }}</span>
            <button @click="showSubscriptions = true; showProfile = false">My subscriptions</button>
            <button @click="logout">{{ t('logout') }}</button>
          </div>
        </div>
      </header>

      <main id="top" :aria-busy="activeNav === '首页' && isLoading">
        <CatalogShowcase ref="catalogView" :account-ready="accountReady" :authenticated="!!currentUser" @login="showLogin = true" :paused="!!selectedDrama || showLogin || showBilling || !!legal" :home="homeData" :genres="catalogGenres" :loading="isLoading" :offline="apiOffline" :active-nav="activeNav" :route-url="catalogRoute" :favorites="favorites" :api="api" @play="playDrama" @favorite="toggleFavorite" @navigate="navigate" @retry="loadDramas" @loaded="catalogLoaded" />
      </main>

      <footer>
        <div class="footer-brand"><span class="brand-mark"><i></i><i></i><i></i></span><strong>{{ siteName }}<span class="brand-dot">.</span></strong><p>{{ t('footerTagline') }}</p></div>
        <div class="footer-links" :aria-label="t('notice')"><a v-for="item in legalItems" :key="item.key" :href="item.href" @click.prevent="legal = item.key">{{ item.label }}</a></div>
        <address class="footer-company" lang="en" translate="no">
          <strong>SAGORA PTE. LTD</strong>
          <span>3 PHILIP STREET, # 17-01, ROYAL GROUP BUILDING, SINGAPORE 048693</span>
          <a v-if="siteName === 'NOVA'" class="footer-email" href="mailto:tianba66888@163.com">tianba66888@163.com</a>
        </address>
        <span class="copyright">{{ t('copyright') }}</span>
      </footer>
    </template>


    <div v-if="openingDirect && !selectedDrama && !showLogin" class="modal-backdrop player-backdrop" role="dialog" aria-modal="true" :aria-label="t('videoLoading')">
      <PlaybackLoading />
      <nav class="watch-navigation">
        <button type="button" class="watch-icon-button" :aria-label="t('close')" @click="cancelDirectPlayback"><CloseIcon /><svg class="watch-mobile-back" viewBox="0 0 24 24" aria-hidden="true"><path d="m15 6-6 6 6 6" /></svg></button>
      </nav>
    </div>
    <div v-if="selectedDrama" class="modal-backdrop player-backdrop" @click.self="requestPlayerExit">
      <div class="player-modal" :class="{ 'details-collapsed': !playerDetailsOpen }" role="dialog" aria-modal="true" aria-labelledby="player-title" tabindex="-1">
        <section class="player-stage" :aria-label="displayTitle(selectedDrama)">
          <nav class="watch-navigation">
            <button class="watch-icon-button" :aria-label="t('close')" :title="t('close')" @click="requestPlayerExit"><CloseIcon /><svg class="watch-mobile-back" viewBox="0 0 24 24" aria-hidden="true"><path d="m15 6-6 6 6 6" /></svg></button>
            <button class="watch-icon-button" :aria-label="t('backHome')" :title="t('backHome')" @click="leavePlayerToHome"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="m3 10 9-7 9 7M5 9v11h5v-6h4v6h5V9" /></svg></button>
            <span class="watch-brand">{{ siteName }}<span>.</span></span>
            <span class="watch-mobile-title"><span>{{ displayTitle(selectedDrama) }}</span> <small>EP.{{ selectedEpisode }}</small></span>
            <button type="button" class="watch-sound-button" :disabled="!videoUrl" :aria-label="playbackMuted ? 'Enable sound' : 'Mute sound'" :title="playbackMuted ? 'Enable sound' : 'Mute sound'" @click="togglePlayerSound"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M11 4 6 8H3v8h3l5 4Z"/><path v-if="playbackMuted" d="m16 9 5 6M21 9l-5 6"/><path v-else d="M15 8a6 6 0 0 1 0 8m3-11a10 10 0 0 1 0 14"/></svg></button>
            <button type="button" class="watch-jump-episodes" @click="jumpPlayerSection('.watch-episodes')">{{ t('episodes') }} ↓</button>
          </nav>
          <div class="episode-viewport" @touchstart="episodeSwipe.start" @touchmove="episodeSwipe.move" @touchend="episodeSwipe.end" @touchcancel="episodeSwipe.cancel">
          <div class="episode-track" :class="'episode-' + swipePhase" :style="{ '--episode-drag': swipeOffset + 'px' }">
          <div v-if="previousEpisode" class="episode-preview episode-preview-previous" aria-hidden="true"><img :src="imageUrl(selectedDrama.image)" alt="" /><div><strong>{{ displayTitle(selectedDrama) }}</strong><span>EP.{{ previousEpisode.number }}</span></div></div>
          <div class="player-screen">
          <HlsPlayer v-if="videoUrl" ref="video" :key="swipeOrigin || videoUrl" :src="videoUrl" :poster="directOpener || swipeEpisode ? undefined : imageUrl(selectedDrama.image)" :muted="playbackMuted" autoplay
            :prepared-video="preparedFirst" :promotion-playback="promotionPlayback" :facebook-inline="facebookInline" :inline-start="inlineStart && promotionPlayback && (directOpener || swipeEpisode)" @needs-gesture="showStartPrompt"
            @first-frame="frameVisible = true" @mutedchange="playbackMuted = $event" @loadedmetadata="onMetadata" @startup="onPlaybackStartupStage"
            @timeupdate="onTimeUpdate" @playing="onPlaybackPlaying(true)" @pause="onPlaybackPause" @waiting="onPlaybackWaiting" @seeking="quality?.finish(); watchTracker.waiting()" @seeked="onPlaybackSeeked" @error="onPlaybackError" @ended="onEpisodeEnded" />
          <template v-else-if="!startingPlayback"><img v-if="selectedDrama.image" :src="imageUrl(selectedDrama.image)" :alt="displayTitle(selectedDrama)" /><div class="player-gradient"></div></template>
          <Transition name="playback-reveal" :css="!directOpener">
            <PlaybackLoading v-if="startingPlayback || buffering" :key="selectedDrama.id + '/' + selectedEpisode"
              :episode="selectedEpisode" :poster="directOpener ? undefined : imageUrl(selectedDrama.image)" :buffering="buffering"
              :can-retry="!!videoUrl && !videoLoading" @retry="retryPlayback" />
          </Transition>
          <div v-if="!startingPlayback && (videoError || (episodeLocked && !videoUrl))" class="player-prompt">
            <div v-if="episodeLocked && episodes.length" class="billing-locked-prompt"><template v-if="currentUser || guestCheckoutEnabled"><p v-if="videoError" role="alert">{{ videoError }}</p><button v-if="videoError" class="primary-button" :disabled="unlockBusy || videoLoading" @click="unlockEpisode">{{ unlockBusy || videoLoading ? bt('processing') : 'Try again' }}</button><button v-else class="primary-button" :disabled="paymentReturn.busy" @click="openBilling()">{{ paymentReturn.orderId ? 'Check payment status' : bt('recharge') }}</button></template><template v-else><span aria-hidden="true">✦</span><h3>Sign in to continue</h3><p>Create an account or sign in to unlock this episode and keep your purchases across devices.</p><button class="primary-button" @click="requireMember()">Sign in / Create account</button></template></div>
            <template v-else><p role="alert">{{ videoError }}</p><button class="ghost-button" @click="retryPlayback">{{ t('retryPlayback') }}</button></template>
          </div>
          <PlaybackStartPrompt v-else-if="autoplayBlocked && videoUrl && promotionPlayback && (directOpener || swipeEpisode)" ref="startPrompt"
            :episode="selectedEpisode"
            :facebook="facebookInline" :covered="!!playerCovered()" @step="onPromptStep"
            :key="videoUrl" :drama="selectedDrama" :play="playAfterAutoplayBlocked" />
          <div v-else-if="autoplayBlocked && videoUrl" class="player-prompt autoplay-prompt">
            <button type="button" class="primary-button" @click="playAfterAutoplayBlocked">{{ t('clickToPlay') }}</button>
          </div>
          </div>
          <div v-if="nextEpisode && !deferNextPreview" class="episode-preview episode-preview-next" aria-hidden="true"><img :src="imageUrl(selectedDrama.image)" alt="" /><div><strong>{{ displayTitle(selectedDrama) }}</strong><span>EP.{{ nextEpisode.number }}</span></div></div>
          </div>
          </div>
          <div class="watch-episode-navigation" :aria-label="t('episodes')">
            <button :disabled="!previousEpisode" :aria-label="t('previousEpisode')" :title="t('previousEpisode')" @click="selectEpisode(previousEpisode.number)"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="m6 14 6-6 6 6" /></svg></button>
            <button :disabled="!nextEpisode" :aria-label="t('nextEpisode')" :title="t('nextEpisode')" @click="selectEpisode(nextEpisode.number)"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="m6 10 6 6 6-6" /></svg></button>
          </div>
        </section>
        <button class="player-details-toggle" :aria-label="t(playerDetailsOpen ? 'hideDetails' : 'showDetails')" :title="t(playerDetailsOpen ? 'hideDetails' : 'showDetails')" :aria-expanded="playerDetailsOpen" aria-controls="watch-details" @click="playerDetailsOpen = !playerDetailsOpen"><svg viewBox="0 0 24 24" aria-hidden="true"><path :d="playerDetailsOpen ? 'm9 6 6 6-6 6' : 'm15 6-6 6 6 6'" /></svg></button>
        <aside id="watch-details" v-show="playerDetailsOpen" class="watch-details">
          <div class="watch-details-content">
            <p class="section-eyebrow">{{ siteName }} COLLECTION</p>
            <h2 id="player-title">{{ displayTitle(selectedDrama) }}</h2>
            <p class="watch-series-meta"><span v-if="selectedDrama.genre">{{ label(selectedDrama.genre) }}<b>·</b></span>{{ t('episodeCount', { count: episodes.length }) }}</p>
            <div class="watch-summary-actions">
              <button :class="{ 'is-liked': engagement.liked }" :disabled="likeBusy" :aria-pressed="engagement.liked" @click="toggleLike"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M20.8 4.6a5.5 5.5 0 0 0-7.8 0L12 5.7l-1.1-1.1a5.5 5.5 0 0 0-7.8 7.8L12 21l8.8-8.6a5.5 5.5 0 0 0 0-7.8Z"/></svg>Like · {{ Number(engagement.likeCount || 0).toLocaleString('en-US') }}</button>
              <button :class="{ 'is-saved': isFavorite(selectedDrama.id) }" :disabled="favoriteBusy" :aria-pressed="isFavorite(selectedDrama.id)" @click="toggleFavorite(selectedDrama)"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M19 21l-7-4-7 4V4a1 1 0 0 1 1-1h12a1 1 0 0 1 1 1z" /></svg>{{ t(isFavorite(selectedDrama.id) ? 'saved' : 'save') }} · {{ Number(engagement.favoriteCount || 0).toLocaleString('en-US') }}</button>
              <button @click="sharePlayback"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M14 3h7v7M21 3l-11 11M10 4H5a2 2 0 0 0-2 2v13a2 2 0 0 0 2 2h13a2 2 0 0 0 2-2v-5" /></svg>{{ t('share') }}</button>
              <button type="button" aria-haspopup="dialog" @click="openComments"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M21 11a9 9 0 0 1-9 9H4l-2 2V11a9 9 0 1 1 19 0ZM7 10h10M7 14h6" /></svg>{{ locale === 'zh-CN' ? '评论' : 'Comments' }} · {{ commentCount.toLocaleString() }}</button>
            </div>
            <section v-if="selectedDrama.description || selectedEpisodeIsSample" class="watch-synopsis"><h3>{{ t('synopsis') }}</h3><p :class="{ 'synopsis-folded': longSynopsis && !fullSynopsis }">{{ synopsis }}</p>
              <button v-if="longSynopsis" type="button" class="synopsis-more" :aria-expanded="fullSynopsis" @click="fullSynopsis = !fullSynopsis">{{ fullSynopsis ? 'Show less' : 'Read more' }}</button><p v-if="selectedEpisodeIsSample" class="sample-notice">{{ t('sampleNotice') }}</p></section>
            <div class="watch-payment-card"><div v-if="checkoutUser"><span>{{ bt('balance') }} <strong>✦ {{ wallet.coins }}</strong></span><span>{{ timePassActive ? bt('pass') + ' ✓' : pricing.coinPrice + ' ✦ / ' + bt('unlock') }}</span></div><div v-else><span>More episodes. More stories.</span><span>{{ guestCheckoutEnabled ? 'Choose a plan to unlock' : 'Sign in to unlock' }}</span></div><button @click="openBilling()">{{ currentUser || guestCheckoutEnabled ? bt('next') : 'Sign in / Create account' }} ↗</button></div>
            <section class="watch-episodes" :aria-label="t('episodes')">
              <div class="watch-episode-heading"><h3>{{ t('episodes') }}</h3><span>{{ t('episodeCount', { count: episodes.length }) }}</span><button type="button" class="watch-back-video" @click="jumpPlayerSection('.player-stage')">Back to video ↑</button></div>
              <p class="watch-current-episode" aria-live="polite"><i aria-hidden="true"></i>{{ t('nowWatching', { number: selectedEpisode }) }}
                <button v-if="episodeGroup !== currentGroup" type="button" class="jump-current" @click="revealCurrentEpisode">Locate</button>
              </p>
              <button v-if="lockedEpisodes.length" type="button" class="batch-open-button" @click="openBatch"><svg viewBox="0 0 24 24" aria-hidden="true"><rect x="3" y="3" width="7" height="7" rx="2"/><rect x="14" y="3" width="7" height="7" rx="2"/><rect x="3" y="14" width="7" height="7" rx="2"/><path d="M14 17h7m-3.5-3.5v7"/></svg>Unlock multiple episodes<span>{{ lockedEpisodes.length }} available</span></button>
              <div v-if="episodeGroups.length > 1" class="watch-episode-groups"><button v-for="group in episodeGroups" :key="group.index" :class="{ active: episodeGroup === group.index }" :aria-pressed="episodeGroup === group.index" @click="episodeGroup = group.index">{{ group.label }}</button></div>
              <div class="episode-picker"><button v-for="episode in visibleEpisodes" :key="episode.number" :class="{ active: selectedEpisode === episode.number, 'episode-locked': !canWatchEpisode(episode.number) }" :aria-current="selectedEpisode === episode.number ? 'true' : undefined" :aria-label="episodeLabel(episode) + (!canWatchEpisode(episode.number) ? ' · ' + bt('locked') : '')" :title="episodeLabel(episode)" @click="playPickedEpisode(episode.number)"><span>{{ episode.number }}</span><svg v-if="!canWatchEpisode(episode.number)" class="episode-lock-icon" viewBox="0 0 16 16" aria-hidden="true"><rect x="3" y="7" width="10" height="7" rx="2"/><path d="M5 7V5a3 3 0 0 1 6 0v2"/></svg><svg v-else-if="selectedEpisode === episode.number" class="watch-playing-icon" viewBox="0 0 18 18" aria-hidden="true"><path d="M3 11v4M7 5v10M11 8v7M15 3v12" /></svg></button></div>
            </section>
          </div>
        </aside>
        <MobileEpisodePicker ref="mobilePicker" :title="displayTitle(selectedDrama)" :description="publicDescription(selectedDrama.description)" :episodes="episodes" :current-episode="selectedEpisode" :available="canWatchEpisode" :saved="isFavorite(selectedDrama.id)" :liked="engagement.liked" :like-count="engagement.likeCount" :favorite-count="engagement.favoriteCount" :like-base="Number(selectedDrama.likeBase) || 0" :favorite-base="Number(selectedDrama.favoriteBase) || 0" :comment-count="commentCount" :like-busy="likeBusy" :favorite-busy="favoriteBusy" :locale="locale" @like="toggleLike" @select="playPickedEpisode" @save="toggleFavorite(selectedDrama)" @batch="openBatch" @share="sharePlayback" @comments="openComments" />
      </div>
    </div>
    <ExitRecommendations v-if="exitRecommendationsOpen && selectedDrama" :items="exitRecommendations" :locale="locale" :title-for="displayTitle" @play="playDrama($event, 1)" @exit="closePlayer" />
    <BatchUnlockModal v-if="showBatch && selectedDrama" ref="batchDialog" v-model:selected="batchSelected" :api="api" :drama-id="selectedDrama.id" :title="displayTitle(selectedDrama)" :episodes="lockedEpisodes" :current-episode="selectedEpisode" @close="showBatch = false" @recharge="rechargeForBatch" @completed="batchComplete" />
    <PlaybackShareSheet v-if="shareData && selectedDrama" :data="shareData" @close="closePlaybackShare" />
    <PlaybackComments v-if="commentsOpen && selectedDrama" :key="selectedDrama.id + ':' + (currentUser ? currentUser.email || currentUser.name || 'member' : 'guest')" :api="api" :drama-id="selectedDrama.id" :title="displayTitle(selectedDrama)" :episode="selectedEpisode" :authenticated="!!currentUser" :locale="locale" @close="closeComments" @login="loginToComment" @count="updateCommentCount" />
    <PaymentReturnStatus v-if="paymentReturn.orderId && checkoutUser" :state="paymentReturn" @check="paymentRecovery.check({ manual: true })" />
    <div v-if="billingOpen && !billingView" class="modal-backdrop billing-backdrop" @click.self="closeBilling">
      <section class="billing-modal viewer-panel-wait" role="dialog" aria-modal="true" aria-label="Checkout">
        <button type="button" class="billing-close" :aria-label="t('close')" @click="closeBilling"><CloseIcon /></button>
        <template v-if="billingChunkFailed">
          <p role="alert">Checkout could not load. Check your connection and try again.</p>
          <button type="button" class="ghost-button" @click="loadBillingView">{{ t('retry') }}</button>
        </template>
        <p v-else role="status">Loading checkout…</p>
      </section>
    </div>
    <component :is="billingView" v-if="billingView && (billingCatalog || billingOpen) && (!novaCheckout || currentUser)" :key="billingMount" ref="billingDialog" :open="billingOpen" :preloaded-catalog="billingCatalog" :api="api" :load-billing-products="loadBillingProducts" :prepare-guest-checkout="guestCheckoutEnabled && !currentUser ? activateGuestCheckout : undefined" :account="wallet" :locale="locale" :authenticated="!!currentUser" :drama-id="selectedDrama?.id || 0" :episode="selectedDrama ? selectedEpisode : 0" @close="closeBilling" @checkout-ready="rememberPaymentEpisode" @paid="paymentComplete" @login="closeBilling(); requireMember('billing')" />
    <SubscriptionManager v-if="showSubscriptions && checkoutUser" :api="api" @close="showSubscriptions = false" />
    <div v-if="showLogin" class="modal-backdrop login-backdrop" @click.self="!authBusy && (showLogin = false)">
      <section class="login-modal email-login-modal" role="dialog" aria-modal="true" aria-labelledby="login-title" tabindex="-1">
        <button type="button" class="modal-close" :disabled="authBusy" aria-label="Close" @click="showLogin = false"><CloseIcon /></button>
        <div class="modal-logo"><span class="brand-mark"><i></i><i></i><i></i></span></div>
        <p class="section-eyebrow">YOUR STORIES, ANYWHERE</p>
        <h2 id="login-title">{{ loginRequired ? 'Sign in to continue' : 'Sign in' }}</h2>
        <p v-if="signInContext[memberAction]" class="login-intro">{{ signInContext[memberAction] }}</p>
        <p id="email-auth-notice" class="email-auth-notice">Enter your email to sign in. No password or verification code is required. New emails automatically create an account.</p>
        <form class="email-auth-form" @submit.prevent="submitEmailAuth">
          <label for="auth-email">Email address</label><input id="auth-email" v-model="authEmail" type="email" autocomplete="email" inputmode="email" autocapitalize="none" :spellcheck="false" aria-describedby="email-auth-notice" maxlength="254" required :disabled="authBusy" placeholder="you@example.com" />
          <p v-if="authError" class="login-error" role="alert">{{ authError }}</p>
          <button class="primary-button email-auth-submit" :disabled="authBusy">{{ authBusy ? 'Please wait…' : 'Continue with email' }}</button>
        </form>
        <template v-if="googleEnabled"><div class="email-auth-divider">or</div><button class="google-button" :disabled="authBusy || loginChecking || loginRedirecting" @click="loginWithGoogle"><span class="google-g">G</span>{{ loginRedirecting ? 'Opening Google…' : 'Continue with Google' }}</button></template>
        <p v-if="loginCallbackError" class="login-error" role="alert">{{ t(loginCallbackError) }}</p>
        <p v-if="loginError" class="login-error" role="alert">{{ t(loginError) }}</p>
        <p class="login-legal-links">By continuing, you agree to our <a :href="legalHref('terms', locale)" @click.prevent="legal = 'terms'">Terms</a> and <a :href="legalHref('privacy', locale)" @click.prevent="legal = 'privacy'">Privacy policy</a>.</p>
      </section>
    </div>
    <div v-if="legal" class="modal-backdrop legal-backdrop" @click.self="legal = null">
      <div class="legal-modal" role="dialog" aria-modal="true" aria-labelledby="legal-title" tabindex="-1">
        <button type="button" class="modal-close" :aria-label="t('close')" @click="legal = null"><CloseIcon /></button>
        <LegalDocument :document-key="legal" />
        <a class="legal-read-page" :href="legalHref(legal, locale)">{{ t('readPage') }} ↗</a>
      </div>
    </div>
    <transition name="toast"><div v-if="toast" class="toast-message">{{ toast }}</div></transition>
  </div>
</template>

<style scoped>
:global(.sheet-loading) {
  z-index: 90;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 18px;
  padding: 20px;
  color: white;
  text-align: center;
  background: #090710db;
}
.autoplay-prompt {
  background: transparent;
  pointer-events: none;
}
.autoplay-prompt button {
  pointer-events: auto;
}
</style>
