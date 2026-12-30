// hls.js 是约 520KB 的独立 chunk。原生支持 HLS 的浏览器（Safari / iOS）不需要它；
// 需要时在请求片源接口的同时并行拉取，避免“先等接口、再等解码库”的串行等待。
let loader
let androidLoader
let nativeHls
export function isFirstEpisodeLanding(params) {
  return /^[1-9]\d*$/.test(params.get('drama')) && (params.get('episode') || '1') === '1'
    && !params.has('login') && !params.has('login_code') && !params.has('payment_order')
}

// Also inlined in the landing HTML. Accept only versioned first-episode CDN files.
export function isPublicFirstManifest(url, usage) {
  // Local batches use a dated folder and a slug or content ID. Restrict
  // this additional shape to the already authorized native opening.
  if (usage === 'native-inline' && /^https:\/\/cdn\.novadramasshort\.com\/nova\/imports\/local\/\d{8}-[a-z0-9][a-z0-9-]{0,79}\/[a-z0-9][a-z0-9-]{0,95}\/hls\/1\/startup-1p5-v1\/[a-f0-9]{24}\/index\.m3u8$/.test(url)) return true
  return /^https:\/\/cdn\.novadramasshort\.com\/nova\/(?:imports\/[\w-]+\/\d+\/hls\/1\/(?:startup-1p5-v1\/)?|maintenance\/traffic-first-episode\/\d{8}\/\d+\/hls\/1\/startup-1p5-v1\/)[a-f0-9]{24}\/index\.m3u8$/.test(url)
}

// Inlined in the landing HTML as well. Only use the light build for our
// single-rendition TS startup playlists. Leave other native sources alone.
export function preferAndroidMse(url, device, mediaSource, isPublic, verifiedNext = false) {
  return /Android/i.test(device.userAgent) && !device.connection?.saveData &&
    !/^(slow-)?2g$/.test(device.connection?.effectiveType) &&
    (verifiedNext || (isPublic(url) && url.includes('/hls/1/startup-1p5-v1/'))) &&
    !!mediaSource?.isTypeSupported?.('video/mp4; codecs="avc1.42E01E,mp4a.40.2"')
}

export function firstFragmentBytes(connection, shortOpening = false) {
  // Let the short opener fill on slower connections, but keep hls.js's
  // incremental FetchLoader for the much longer second and later fragments.
  if (shortOpening && !connection?.saveData) {
    const early = connection?.effectiveType === '4g' && connection.downlink >= 2 && connection.rtt < 180
    if (!early) return 256 * 1024
    // On mid-speed links 128 KiB may expose only a few frames before
    // the next read. Leave more headroom without waiting for the full TS.
    return (connection.downlink >= 6 ? 128 : 192) * 1024
  }
  if (connection?.effectiveType !== '4g' || connection.saveData || !(connection.downlink >= 3)) return 0
  if (connection.rtt >= 250) return 512 * 1024
  return (connection.downlink >= 6 ? 128 : 256) * 1024
}

export function loadHls(light = false) {
  if (light) {
    if (!androidLoader) androidLoader = import('hls.js/light').then(module => module.default).catch(error => {
      androidLoader = undefined
      throw error
    })
    return androidLoader
  }
  if (!loader) {
    loader = import('hls.js').then(module => module.default).catch(error => {
      loader = undefined
      throw error
    })
  }
  return loader
}
export function warmHls() {
  if (typeof document === 'undefined') return
  if (nativeHls === undefined) {
    nativeHls = !!document.createElement('video').canPlayType('application/vnd.apple.mpegurl')
    // 仅在准备播放时建连。匹配原生 video 和 hls.js 各自使用的连接池。
    if (!document.querySelector('link[rel="preconnect"][href="https://cdn.novadramasshort.com"]')) {
      const link = document.createElement('link')
      link.rel = 'preconnect'
      link.href = 'https://cdn.novadramasshort.com'
      if (!nativeHls) link.crossOrigin = 'anonymous'
      document.head.appendChild(link)
    }
  }
  if (!nativeHls) void loadHls().catch(() => {})
}
