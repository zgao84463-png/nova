import { viewerSignal } from './viewer-request.js'

// First-party playback measurements only. No pixel events, payment changes or playback blocking.
function watchId() {
  if (crypto.randomUUID) return crypto.randomUUID().replaceAll('-', '')
  return Array.from(crypto.getRandomValues(new Uint8Array(16)), n => n.toString(16).padStart(2, '0')).join('')
}
export function createWatchTracker({ read, send, now = Date.now, visible = () => document.visibilityState !== 'hidden', uuid = watchId }) {
  let session = null, lastAt = 0, lastPosition = 0, playing = false, lastSent = 0
  const pending = new Map(), inFlight = new Map(), retryAt = new Map()
  function drain(id, force = false) {
    const payload = pending.get(id)
    if (!payload || !force && (inFlight.has(id) || (retryAt.get(id) || 0) > now())) return
    inFlight.set(id, payload.sequence)
    let request
    try { request = send(payload, !['START', 'HEARTBEAT', 'PAUSE'].includes(payload.event)) } catch (e) { request = Promise.reject(e) }
    Promise.resolve(request).then(() => {
      if (pending.get(id)?.sequence === payload.sequence) pending.delete(id)
      retryAt.delete(id)
    }).catch(() => { retryAt.set(id, now() + 15000) }).finally(() => {
      if (inFlight.get(id) === payload.sequence) inFlight.delete(id)
      if (pending.get(id)?.sequence > payload.sequence) drain(id)
    })
  }
  function sample() {
    if (!session) return
    const media = read(), time = now(), elapsed = Math.max(0, Math.min(5, (time - lastAt) / 1000))
    const position = Number(media?.currentTime)
    if (Number.isFinite(position)) {
      const movement = position - lastPosition
      // Seek jumps and stalled/paused/background time do not count as watched time.
      if (playing && visible() && movement > 0 && movement <= elapsed * 4 + 0.75) session.watchedSeconds += elapsed
      session.position = Math.max(0, Math.min(86400, position)); lastPosition = position
    }
    const duration = Number(media?.duration)
    if (Number.isFinite(duration) && duration > 0) session.duration = Math.min(86400, duration)
    lastAt = time
  }
  function emit(event) {
    if (!session) return
    sample(); session.sequence++; lastSent = now()
    const payload = { ...session, event, occurredAt: lastSent, watchedSeconds: Math.min(86400, Math.round(session.watchedSeconds * 1000) / 1000) }
    pending.set(session.sessionId, payload)
    while (pending.size > 50) pending.delete(pending.keys().next().value)
    drain(session.sessionId, !['START', 'HEARTBEAT', 'PAUSE'].includes(event))
  }
  function end(event) { if (!session) return; emit(event); session = null; playing = false }
  return {
    playing(context) {
      if (!context || !visible()) return
      if (session && (session.dramaId !== context.dramaId || session.episode !== context.episode)) end('EPISODE_CHANGE')
      if (!session) {
        lastAt = now(); lastPosition = Number(read()?.currentTime) || 0
        session = { sessionId: uuid(), dramaId: context.dramaId, episode: context.episode, startedAt: lastAt, sequence: 0, position: lastPosition, duration: 0, watchedSeconds: 0 }
        emit('START')
      } else sample()
      playing = true; lastAt = now(); lastPosition = Number(read()?.currentTime) || 0
    },
    pause() { if (session) { sample(); playing = false; emit('PAUSE') } },
    waiting() { sample(); playing = false },
    sample,
    tick() {
      sample()
      if (session && now() - lastSent >= 15000) emit(playing ? 'HEARTBEAT' : 'PAUSE')
      for (const id of pending.keys()) drain(id)
    },
    end,
    reset() { session = null; playing = false; pending.clear(); retryAt.clear() },
  }
}

export function createWatchTransport(apiBase = '') {
  let token, preparing
  async function prepare() {
    if (token) return token
    if (!preparing) preparing = fetch(apiBase + '/api/auth/csrf', { credentials: 'include', signal: viewerSignal(4000) })
      .then(async response => { if (!response.ok) throw new Error('Measurement unavailable'); token = (await response.json()).data?.token; if (!token) throw new Error('Measurement unavailable'); return token })
      .finally(() => { preparing = null })
    return preparing
  }
  return {
    prepare,
    reset() { token = null },
    async send(payload, leaving = false) {
      const csrf = token || await prepare()
      const response = await fetch(apiBase + '/api/me/playback', { method: 'POST', credentials: 'include', keepalive: leaving,
        headers: { 'Content-Type': 'application/json', 'X-XSRF-TOKEN': csrf }, body: JSON.stringify(payload), signal: viewerSignal(4000) })
      if (response.status === 403) token = null
      // Permanent validation/account failures are not retried as another account.
      if ([400,401,404,409,429].includes(response.status)) return
      if (!response.ok) throw new Error('Measurement unavailable')
      return (await response.json()).data
    },
  }
}
