// Speculative reads never enter the player, unlock flow, or analytics.
// On selection the normal stream request rechecks access and picks the current version.
const manifestPattern = /^https:\/\/cdn\.novadramasshort\.com\/nova\/imports\/[\w-]+\/\d+\/hls\/(\d+)\/[a-f0-9]{24}\/index\.m3u8$/

// Vary: Origin separates native HLS without CORS from the prefetch cache entry.
let warmedSource = ''
export const isPreloadedStream = url => !!url && url === warmedSource

export async function readLimited(response, limit, text = false) {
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

// Shared with the inline landing hints. Accept only finite, self-contained
// TS playlists, never a master, key, remote URL, range or signed segment.
export function firstVodSegment(manifest) {
  if (!manifest?.startsWith('#EXTM3U') || !/^#EXT-X-ENDLIST\s*$/m.test(manifest) ||
      /#EXT-X-(KEY|MAP|BYTERANGE|STREAM-INF|MEDIA:|DEFINE|PART|I-FRAME|SESSION-KEY)/.test(manifest)) return
  const parts = manifest.split(/\r?\n/).filter(line => line && !line.startsWith('#'))
  if (parts.length && parts.every(part => /^[\w-]+\.ts$/.test(part))) return parts[0]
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
    const first = firstVodSegment(manifest)
    if (!first || signal.aborted) return
    const complete = await readLimited(await request(new URL(first, url).href, options), 3 * 1024 * 1024)
    if (complete && !signal.aborted) warmedSource = url
  }
  function sample(drama, episode, video, connection) {
    if (!Number.isSafeInteger(drama) || !Number.isSafeInteger(episode) || !video || video.paused || !Number.isFinite(video.duration) || video.duration <= 0 ||
        video.readyState < 3 || connection?.saveData || /^(slow-)?2g$/.test(connection?.effectiveType)) return
    const key = drama + '/' + episode
    const left = video.duration - video.currentTime
    // Protect the opening and avoid sharing bandwidth with the current stream.
    // A very short episode can warm the next only when it is buffered to the end.
    const buffered = video.bufferedAhead
    const complete = buffered >= left - 0.25
    if (attempted === key || left <= 0 || !Number.isFinite(buffered) ||
        video.currentTime < Math.min(6, video.duration / 3) ||
        (!complete && (video.currentTime < 10 || buffered < 8 || connection?.effectiveType === '3g'))) return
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
