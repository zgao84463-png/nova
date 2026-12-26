export function playbackShare({ origin, dramaId, episode, title, attribution }) {
  // Share the public promotion code only. Never forward click IDs, payments, login or cookies.
  const url = new URL('/', origin)
  const promotion = /^t[a-f0-9]{32}$/i.test(attribution?.trafficId || '')
  if (promotion) url.searchParams.set('traffic_id', attribution.trafficId)
  url.searchParams.set('drama', dramaId)
  url.searchParams.set('episode', episode)
  if (promotion && /^(facebook|tiktok|google)$/i.test(attribution.source || '')) {
    url.searchParams.set('utm_source', attribution.source)
  }
  return { title, text: `${title} · EP.${episode}`, url: url.href }
}

export function channelShareUrl(channel, data) {
  const text = `${data.text}\n${data.url}`
  if (channel === 'whatsapp') return `https://wa.me/?text=${encodeURIComponent(text)}`
  if (channel === 'telegram') return `https://t.me/share/url?url=${encodeURIComponent(data.url)}&text=${encodeURIComponent(data.text)}`
  // Messages chooses SMS or iMessage according to the recipient's device.
  if (channel === 'imessage') return `sms:&body=${encodeURIComponent(text)}`
  return null
}

export function isAppleDevice(navigator) {
  return /iPhone|iPad|iPod|Macintosh/i.test(navigator.userAgent || '') ||
    (navigator.platform === 'MacIntel' && navigator.maxTouchPoints > 1)
}

export async function shareWithDevice(data, navigator) {
  try {
    if (typeof navigator.share !== 'function' || (navigator.canShare && !navigator.canShare(data))) return 'unavailable'
    await navigator.share(data)
    return 'shared'
  } catch (error) { return error.name === 'AbortError' ? 'cancelled' : 'unavailable' }
}
