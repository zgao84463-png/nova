<script setup>
import { isPreloadedStream } from './episode-preload.js'
import { firstFragmentBytes, isPublicFirstManifest, loadHls } from './hls-loader.js'
import { onBeforeUnmount, ref, watch } from 'vue'

const props = defineProps({ src: { type: String, required: true }, poster: String, autoplay: { type: Boolean, default: false }, muted: { type: Boolean, default: false } })
const emit = defineEmits(['loadedmetadata', 'timeupdate', 'playing', 'pause', 'waiting', 'seeking', 'seeked', 'ended', 'error', 'mutedchange', 'startup', 'first-frame'])
const element = ref(null)
let hls = null
let recoveryAttempts = 0
function destroy() { if (hls) hls.destroy(); hls = null }
function canStreamProgressively(url) {
  // 仅限直连 CDN 的普通首集。Android 专用版本、带签名的地址和后端代理保留原加载器。
  return typeof ReadableStream === 'function' && typeof AbortController === 'function'
    && isPublicFirstManifest(url.href)
}
function onMetadata(event) {
  // 先由父组件恢复观看进度，再播放；原生 HLS、hls.js 和 MP4 共用此流程。
  emit('loadedmetadata', event)
  if (!props.autoplay) return
  const video = element.value
  const source = props.src
  emit('startup', 'AUTOPLAY')
  video?.play()?.catch(async error => {
    if (element.value !== video || props.src !== source || !video.paused || error.name === 'AbortError') return
    // 手机拦截有声自动播放时先静音播放，用户点声音按钮后在点击手势内取消静音。
    if (error.name === 'NotAllowedError') {
      emit('startup', 'MUTED_RETRY')
      video.muted = true; emit('mutedchange', true)
      try { await video.play() } catch (retry) {
        if (element.value !== video || props.src !== source || !video.paused || retry.name === 'AbortError') return
        if (retry.name === 'NotAllowedError') emit('startup', 'BLOCKED')
        else emit('error', retry)
      }
    } else emit('error', error)
  })
}
watch(() => props.muted, muted => { if (element.value) element.value.muted = muted })
watch(() => [props.src, element.value], async ([src, video], _previous, onCleanup) => {
  let cancelled = false
  onCleanup(() => { cancelled = true; destroy() })
  destroy(); recoveryAttempts = 0
  if (!video || !src) return
  video.muted = props.muted
  // 封面等到视频帧提交显示才淡出。部分内置浏览器有帧回调接口却不触发，用真实 playing 兜底。
  let frameId, frameTimer, revealed = false
  function stopFrameWatch() {
    video.removeEventListener('playing', onPlaying)
    clearTimeout(frameTimer)
    if (cancelled && frameId != null) video.cancelVideoFrameCallback?.(frameId)
  }
  function reveal() {
    if (revealed) return
    revealed = true
    // The 300ms cover fallback must not cancel a late measurement.
    stopFrameWatch()
    if (!cancelled && element.value === video && props.src === src) emit('first-frame')
  }
  function onPlaying() {
    frameTimer = setTimeout(reveal, frameId == null ? 0 : 300)
  }
  video.addEventListener('playing', onPlaying, { once: true })
  frameId = video.requestVideoFrameCallback?.(() => {
    if (!cancelled && element.value === video && props.src === src && !document.hidden) emit('startup', 'FRAME')
    reveal()
  })
  onCleanup(() => {
    cancelled = true
    stopFrameWatch()
  })
  const sourceUrl = new URL(src, location.href)
  const backendOrigin = new URL(import.meta.env.VITE_API_BASE || location.origin, location.href).origin
  const protectedSource = sourceUrl.origin === backendOrigin && sourceUrl.pathname.startsWith('/api/')
  if (protectedSource) video.crossOrigin = 'use-credentials'
  else if (isPreloadedStream(src) && video.canPlayType('application/vnd.apple.mpegurl')) video.crossOrigin = 'anonymous'
  else video.removeAttribute('crossorigin')
  if (!/\.m3u8(?:\?|$)/i.test(src) || video.canPlayType('application/vnd.apple.mpegurl')) {
    video.src = src
  } else {
    // 只有实际打开 HLS 且浏览器不原生支持时，才下载解码库（selectEpisode 已提前并行预热）。
    let Hls
    try { Hls = await loadHls() }
    catch (error) { if (!cancelled) emit('error', error); return }
    // 下载期间切集或关闭播放器时，不能把旧片源挂回新播放器。
    if (cancelled || element.value !== video) return
    if (!Hls.isSupported()) { emit('error', new Error('当前浏览器不支持 HLS 播放')); return }
    const chunkBytes = canStreamProgressively(sourceUrl) ? firstFragmentBytes(navigator.connection) : 0
    const progressive = chunkBytes > 0
    hls = new Hls({
      maxBufferLength: 30, backBufferLength: 30, capLevelToPlayerSize: true,
      // 清单与 MediaSource 并行初始化。提前拉首段时，hls.js 1.6 可能在绑定媒体后取消并重拉。
      startFragPrefetch: false,
      progressive,
      xhrSetup(xhr, url) {
        const request = new URL(url, location.href)
        if (request.origin === backendOrigin && request.pathname.startsWith('/api/')) xhr.withCredentials = true
      }
    })
    if (progressive) {
      // 只改变首段的解析粒度，更小的分片下载完即交给解码器。
      hls.config.fLoader = class extends hls.config.loader {
        load(context, config, callbacks) {
          if (context.frag.sn === 0) config.highWaterMark = chunkBytes
          super.load(context, config, callbacks)
        }
      }
    }
    const instance = hls
    if (isPublicFirstManifest(src)) {
      instance.on(Hls.Events.FRAG_LOADED, (_event, data) => {
        if (instance !== hls || data.frag?.sn !== 0 || data.frag.type !== 'main') return
        // CORS may hide this header. Unknown responses must not be treated as misses.
        const network = data.networkDetails
        const status = network?.headers?.get?.('CF-Cache-Status') || network?.getResponseHeader?.('CF-Cache-Status')
        if (status === 'HIT') emit('startup', 'CACHE_HIT')
        else if (/^(MISS|EXPIRED|DYNAMIC|BYPASS|REVALIDATED|STALE|UPDATING)$/.test(status)) emit('startup', 'CACHE_MISS')
      })
    }
    instance.on(Hls.Events.ERROR, (_event, data) => {
      if (!data.fatal || instance !== hls) return
      if (recoveryAttempts++ < 2 && data.type === Hls.ErrorTypes.MEDIA_ERROR) instance.recoverMediaError()
      else { emit('error', new Error('HLS 加载失败，请检查视频地址和 CDN 跨域设置')); destroy() }
    })
    instance.loadSource(src); instance.attachMedia(video)
  }
}, { flush: 'post', immediate: true })
onBeforeUnmount(destroy)
// 保持现有续播与观看进度代码使用的原生播放器属性。
defineExpose({
  get seeking() { return element.value?.seeking ?? false },
  get paused() { return element.value?.paused ?? true },
  get ended() { return element.value?.ended ?? false },
  pause() { element.value?.pause() },
  play() { element.value?.play()?.catch(error => { if (!['NotAllowedError', 'AbortError'].includes(error.name)) emit('error', error) }) },
  setMuted(value) {
    if (!element.value) return
    element.value.muted = value; emit('mutedchange', value)
    if (props.autoplay) element.value.play()?.catch(error => { if (!['NotAllowedError', 'AbortError'].includes(error.name)) emit('error', error) })
  },
  get currentTime() { return element.value?.currentTime || 0 },
  set currentTime(value) { if (element.value) element.value.currentTime = value },
  get bufferedAhead() {
    const media = element.value
    if (!media) return 0
    const ranges = media.buffered, time = media.currentTime
    for (let i = 0; i < ranges.length; i++) {
      if (ranges.start(i) <= time && ranges.end(i) >= time) return ranges.end(i) - time
    }
    return 0
  },
  get duration() { return element.value?.duration || 0 },
  get readyState() { return element.value?.readyState || 0 },
})
</script>

<template>
  <video ref="element" :poster="poster" :autoplay="autoplay" :muted="muted" controls playsinline preload="metadata"
    @volumechange="emit('mutedchange', element.muted)"
    @loadedmetadata="onMetadata" @timeupdate="emit('timeupdate', $event)" @playing="emit('playing', $event)"
    @waiting="emit('waiting', $event)" @seeking="emit('seeking', $event)" @seeked="emit('seeked', $event)"
    @pause="emit('pause', $event)" @ended="emit('ended', $event)" @error="emit('error', $event)"></video>
</template>
