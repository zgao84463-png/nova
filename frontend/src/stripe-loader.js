const scriptUrl = 'https://js.stripe.com/basil/stripe.js'
let scriptPromise
const stripeClients = new Map(), checkouts = new Map()
export const stripeAppearance = { theme: 'night', variables: { colorPrimary: '#d7b46d', colorBackground: '#101010', borderRadius: '8px' } }

export function warmStripeScript() {
  if (typeof window.Stripe === 'function') return Promise.resolve()
  if (scriptPromise) return scriptPromise
  for (const origin of ['https://js.stripe.com', 'https://api.stripe.com', 'https://m.stripe.network']) {
    if (document.querySelector(`link[rel="preconnect"][href="${origin}"]`)) continue
    const link = document.createElement('link'); link.rel = 'preconnect'; link.href = origin; link.crossOrigin = 'anonymous'; document.head.appendChild(link)
  }
  scriptPromise = new Promise((resolve, reject) => {
    // Preload and checkout share one retry and the original 20s deadline.
    let active, retryTimer
    const timeout = setTimeout(() => finish('Payment form took too long to load. Please try again.'), 20000)
    function finish(message) {
      clearTimeout(timeout)
      clearTimeout(retryTimer)
      if (active) {
        active.onload = active.onerror = null
        if (message) active.remove()
      }
      if (message) reject(new Error(message))
      else resolve()
    }
    function load(retry) {
      if (typeof window.Stripe === 'function') return finish()
      const script = document.createElement('script')
      active = script
      script.src = scriptUrl
      script.async = true
      script.onload = script.onerror = () => {
        if (typeof window.Stripe === 'function') return finish()
        if (retry) return finish('Unable to load the secure payment form.')
        script.onload = script.onerror = null
        script.remove()
        active = null
        retryTimer = setTimeout(() => load(true), 400)
      }
      document.head.appendChild(script)
    }
    load(false)
  }).catch(error => {
    scriptPromise = undefined
    throw error
  })
  return scriptPromise
}

export async function warmStripeClient(publishableKey) {
  await warmStripeScript()
  let stripe = stripeClients.get(publishableKey)
  if (!stripe) {
    stripe = window.Stripe(publishableKey, { locale: 'en' })
    stripeClients.set(publishableKey, stripe)
  }
  return stripe
}

// In-memory preparation only. It never confirms a payment or persists a client secret.
export function prepareStripeCheckout(checkout) {
  const key = checkout.clientSecret
  if (checkouts.has(key)) return checkouts.get(key).promise
  const record = { disposed: false, session: null, promise: null }
  record.promise = warmStripeClient(checkout.publishableKey).then(async stripe => {
    if (record.disposed) throw new Error('Checkout closed.')
    const session = await stripe.initCheckout({ fetchClientSecret: async () => key,
      elementsOptions: { appearance: stripeAppearance } })
    if (record.disposed) { session.destroy?.(); throw new Error('Checkout closed.') }
    record.session = session
    return session
  }).catch(error => { if (checkouts.get(key) === record) checkouts.delete(key); throw error })
  checkouts.set(key, record)
  return record.promise
}

export function discardStripeCheckout(checkout) {
  const key = checkout?.clientSecret, record = checkouts.get(key)
  if (!record) return
  checkouts.delete(key); record.disposed = true; record.session?.destroy?.()
}
