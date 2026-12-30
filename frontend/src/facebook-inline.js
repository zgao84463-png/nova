import { useEventListener, useIntersectionObserver, useTimeoutFn } from '@vueuse/core'

// The caller also requires iOS and a promoted first-episode landing.
// Instagram and Messenger can share FBAV but use different browser settings.
export function isFacebookBrowser(ua) {
  return !/Instagram|Messenger/i.test(ua) && /\b(?:FBAN\/FBIOS|FB_IAB\/FBIOS|FBAV\/\d+)/i.test(ua)
}

// Let WebKit start the muted video natively before issuing one explicit play().
// Some web views withhold all metadata until play(), so readiness alone cannot
// gate startup. Never retry a policy rejection in a loop or consume a user's tap.
export function startFacebookInline(video, src, announce, request) {
  let done = false, suspended = false, announced = false, visibleSince
  // Let the native player complete its first ready-to-play turn before
  // falling back, while bounding the wait for a stalled network.
  const fallback = useTimeoutFn(attempt, 650, { immediate: false })
  const ready = useTimeoutFn(attempt, 64, { immediate: false })
  const idle = useTimeoutFn(() => {
    if (video.readyState < 2 && video.networkState !== video.NETWORK_LOADING) attempt()
  }, 160, { immediate: false })
  // Some in-app views restore focus before viewport geometry is final.
  // Recheck once, only if playback is still waiting for a visible surface.
  const settled = useTimeoutFn(() => update(), 220, { immediate: false })
  const observer = useIntersectionObserver(video, () => update())
  const listeners = [
    useEventListener(document, ['visibilitychange', 'prerenderingchange'], update),
    useEventListener(window, ['focus', 'pageshow'], onReturn),
    useEventListener(window, 'pagehide', update),
    useEventListener([window, window.visualViewport], ['resize', 'scroll'], update, { passive: true }),
    useEventListener(video, ['loadeddata', 'canplay'], update),
    useEventListener(video, ['play', 'playing', 'pause', 'error'], finish)
  ]

  function visible() {
    if (suspended || document.hidden || document.visibilityState !== 'visible' ||
        document.prerendering || !video.isConnected) return false
    const bounds = video.getBoundingClientRect()
    return bounds.width > 0 && bounds.height > 0 && bounds.right > 0 && bounds.bottom > 0 &&
      bounds.left < window.innerWidth && bounds.top < window.innerHeight &&
      getComputedStyle(video).visibility === 'visible'
  }
  function clearWait() {
    fallback.stop()
    idle.stop()
    ready.stop()
  }
  function finish() {
    if (done) return
    done = true
    settled.stop()
    clearWait()
    observer.stop()
    listeners.forEach(stop => stop())
  }
  function attempt() {
    if (done) return
    if (!visible()) return update()
    finish()
    if (video.paused && video.muted && !video.error) request(performance.now() - visibleSince)
  }
  function onReturn(event) {
    if (done || (event.type === 'focus' && (suspended || visibleSince != null))) return
    update(event)
    if (!done && !suspended && visibleSince == null) settled.start()
  }
  function update(event) {
    if (done) return
    if (event?.type === 'pagehide') { suspended = true; settled.stop() }
    if (event?.type === 'pageshow') suspended = false
    if (!video.paused || !video.muted || video.error) return finish()
    if (!visible()) {
      video.autoplay = false
      visibleSince = undefined
      clearWait()
      return
    }
    visibleSince ??= performance.now()
    if (!announced) { announced = true; announce() }
    if (!video.autoplay) video.autoplay = true
    // Transient activation must be used in the current task, never by a timer.
    if (navigator.userActivation?.isActive) return attempt()
    if (!fallback.isPending.value) {
      fallback.start()
      idle.start()
    }
    if (video.readyState >= 2 && !ready.isPending.value) ready.start()
  }

  video.playsInline = true
  video.setAttribute('webkit-playsinline', '')
  video.autoplay = visible()
  if (video.autoplay) {
    visibleSince = performance.now()
    announced = true
    announce()
  }
  // Reassigning even an identical src discards WebKit's prepared media.
  if (video.getAttribute('src') !== src) video.src = src
  update()
  return () => {
    if (done) return false
    video.autoplay = false
    finish()
    return video.paused && !video.error
  }
}
