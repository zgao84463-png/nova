// Speculative reads never enter the player, unlock flow, or analytics.
// On selection the normal stream request rechecks access and picks the current version.
const manifestPattern = /^https:\/\/cdn\.novadramasshort\.com\/nova\/imports\/[\w-]+\/\d+\/hls\/(\d+)\/[a-f0-9]{24}\/index\.m3u8$/
const firstPart = /^[\w-]+\.ts$/

// Vary: Origin separates native HLS without CORS from the prefetch cache entry.
let warmedSource = ''
export const isPreloadedStream = url => !!url && url === warmedSource

async function readLimited(response, limit, text = false) {
  const reader = response.body?.getReader()
  if (!reader) return
  if (!response.ok || Number(response.headers.get('content-length')) > limit) {
    await reader.cancel()
    return
  }
  const decoder = text && new TextDecoder()
  let result = ''
  for (;;) {
    const { value, done } = await reader.read()
    if (done) return text ? result + decoder.decode() : true
    limit -= value.byteLength
    if (limit < 0) { await reader.cancel(); return }
    if (text) result += decoder.decode(value, { stream: true })
  }
}

export function createEpisodePreloader(base, request = fetch) {
  let pending, attempted = ''
  function cancel() {
    pending?.abort()
    pending = null
  }
  function reset() { cancel(); attempted = '' }
  async function warm(drama, episode, signal) {
    const options = { signal, priority: 'low', redirect: 'error' }
    const response = await request(base + '/api/dramas/' + drama + '/episodes/' + episode + '/stream', { ...options, credentials: 'include' })
    if (!response.ok || signal.aborted) return
    const payload = await response.json()
    const url = payload?.data?.url
    if (signal.aborted || payload?.code !== 0 || Number(manifestPattern.exec(url)?.[1]) !== episode) return
    const manifest = await readLimited(await request(url, options), 65536, true)
    if (!manifest?.startsWith('#EXTM3U') || !manifest.includes('#EXT-X-ENDLIST') ||
        /#EXT-X-(KEY|MAP|BYTERANGE|STREAM-INF|MEDIA:)/.test(manifest) || signal.aborted) return
    const part = manifest.split(/\r?\n/).find(line => line && !line.startsWith('#'))
    if (!part || !firstPart.test(part)) return
    const complete = await readLimited(await request(new URL(part, url).href, options), 3 * 1024 * 1024)
    if (complete && !signal.aborted) warmedSource = url
  }
  function sample(drama, episode, video, connection) {
    if (!Number.isSafeInteger(drama) || !Number.isSafeInteger(episode) || !video || video.paused || !Number.isFinite(video.duration) || video.duration <= 0 ||
        video.readyState < 3 || connection?.saveData || /^(slow-)?2g$/.test(connection?.effectiveType)) return
    const key = drama + '/' + episode
    const left = video.duration - video.currentTime
    if (attempted === key || left <= 0 || video.currentTime < Math.min(6, video.duration / 3) ||
        video.bufferedAhead < Math.min(4, Math.max(0, left - 0.25))) return
    cancel()
    attempted = key
    const controller = pending = new AbortController()
    const timer = setTimeout(() => controller.abort(), 12000)
    void warm(drama, episode, controller.signal).catch(() => {}).finally(() => {
      clearTimeout(timer)
      if (pending === controller) pending = null
    })
  }
  return { sample, cancel, reset }
}
