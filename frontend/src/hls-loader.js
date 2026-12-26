// hls.js 是约 520KB 的独立 chunk。原生支持 HLS 的浏览器（Safari / iOS）不需要它；
// 需要时在请求片源接口的同时并行拉取，避免“先等接口、再等解码库”的串行等待。
let loader
let nativeHls
export function isFirstEpisodeLanding(params) {
  return /^[1-9]\d*$/.test(params.get('drama')) && (params.get('episode') || '1') === '1'
    && !params.has('login') && !params.has('login_code') && !params.has('payment_order')
}

// Also inlined in the landing HTML. Accept only versioned first-episode CDN files.
export function isPublicFirstManifest(url) {
  return /^https:\/\/cdn\.novadramasshort\.com\/nova\/(?:imports\/[\w-]+\/\d+\/hls\/1\/(?:startup-1p5-v1\/)?|maintenance\/traffic-first-episode\/\d{8}\/\d+\/hls\/1\/startup-1p5-v1\/)[a-f0-9]{24}\/index\.m3u8$/.test(url)
}

export function firstFragmentBytes(connection) {
  // 弱网仍整片加载。只在低延迟、带宽充足的网络上减少首次解码等待。
  if (connection?.effectiveType !== '4g' || connection.saveData || !(connection.downlink >= 3)) return 0
  if (connection.rtt >= 250) return 512 * 1024
  return (connection.downlink >= 6 ? 128 : 256) * 1024
}

export function loadHls() {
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
