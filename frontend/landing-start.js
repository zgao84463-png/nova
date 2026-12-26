// Inlined at build time. Keep this function independent of Vue and module scope.
export function startLanding(isFirstEpisode, files, isPublicFirstManifest) {
  if (location.pathname !== '/' || document.prerendering) return
  const script = document.currentScript
  if (!location.search) {
    // The viewer consumes this response once. Never start session or playback here.
    if (files.sameOriginApi && typeof AbortSignal !== 'undefined' && AbortSignal.timeout) {
      script.homeRequest = fetch('/api/home', {
        credentials: 'include', signal: AbortSignal.timeout(12000)
      }).catch(() => null)
    }
    for (const url of files.js) hint('modulepreload', url)
    for (const url of files.css) hint('preload', url, 'style')
    return
  }
  if (!isFirstEpisode(new URLSearchParams(location.search))) return
  const params = new URLSearchParams(location.search)
  const id = Number(params.get('drama'))
  // Only one request may establish the guest cookie. The app consumes it once.
  if (files.sameOriginApi && typeof AbortSignal !== 'undefined' && AbortSignal.timeout) {
    const explicitFirst = params.get('episode') === '1' && Number.isSafeInteger(id) && id <= 2147483647
    const combined = explicitFirst && !!params.get('traffic_id')
    const requested = Math.round(performance.now())
    script.sessionRequest = fetch(combined ? '/api/auth/me?firstDrama=' + id : '/api/auth/me', {
      credentials: 'include', priority: 'high', cache: 'no-store', signal: AbortSignal.timeout(8000)
    }).then(response => response.ok ? response.json() : null)
      .then(result => result?.code === 0 ? result.data : null).catch(() => null)
    // Start only after the guest cookie has been established. Do not race an
    // account restore, a payment return or a navigation out of this landing.
    if (explicitFirst) {
      const search = location.search
      script.sessionRequest.then(session => {
        if (typeof session?.authenticated !== 'boolean' || session.checkoutGuest ||
            location.pathname !== '/' || location.search !== search) return
        const stream = session.firstStream
        if (combined && !session.authenticated && stream?.dramaId === id && typeof stream.url === 'string' && stream.url) {
          script.firstStream = { id, member: false, requested, ready: Math.round(performance.now()), request: Promise.resolve(stream) }
          // Preload only the immutable manifest. Native HLS and Android overrides use different request paths.
          if (!native && !navigator.connection?.saveData && !/^(slow-)?2g$/.test(navigator.connection?.effectiveType)
              && !((id === 1032 || id === 1054) && /Android/i.test(navigator.userAgent))
              && isPublicFirstManifest(stream.url)) {
            hint('preload', stream.url, 'fetch')
          }
          return
        }
        const early = { id, member: session.authenticated, requested: Math.round(performance.now()) }
        script.firstStream = early
        early.request = fetch('/api/dramas/' + id + '/episodes/1/stream', {
          credentials: 'include', priority: 'high', cache: 'no-store', signal: AbortSignal.timeout(8000)
        }).then(response => response.ok ? response.json() : null).then(result => {
          if (result?.code !== 0 || !result.data?.url) return null
          early.ready = Math.round(performance.now())
          return result.data
        }).catch(() => null)
      })
    }
  }
  const native = document.createElement('video').canPlayType('application/vnd.apple.mpegurl')
  function hint(rel, href, as) {
    const link = document.createElement('link')
    link.rel = rel
    link.href = href
    if (as) link.as = as
    if (rel !== 'preconnect' || !native) link.crossOrigin = 'anonymous'
    document.head.appendChild(link)
  }
  hint('preconnect', 'https://cdn.novadramasshort.com')
  hint('modulepreload', files.js[0])
  if (!native && files.hls) hint('modulepreload', files.hls)
  for (const url of files.css) hint('preload', url, 'style')
  for (const url of files.js.slice(1)) hint('modulepreload', url)
  document.documentElement.setAttribute('data-opening-episode', '')
}
