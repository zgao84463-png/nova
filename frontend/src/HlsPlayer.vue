<script setup>
import { startFacebookInline } from './facebook-inline.js'
import { isPreloadedStream } from './episode-preload.js'
import { firstFragmentBytes, isPublicFirstManifest, loadHls, preferAndroidMse } from './hls-loader.js'
import { onBeforeUnmount, onMounted, onUnmounted, ref, watch } from 'vue'
import { useEventListener } from '@vueuse/core'

const props = defineProps({
  src: { type: String, required: true }, poster: String, preparedVideo: Object,
  autoplay: Boolean, muted: Boolean, promotionPlayback: Boolean, inlineStart: Boolean, facebookInline: Boolean
})
const emit = defineEmits(['loadedmetadata', 'timeupdate', 'playing', 'pause', 'waiting', 'seeking', 'seeked', 'ended', 'error', 'mutedchange', 'startup', 'first-frame', 'needs-gesture'])
const element = ref(null), host = ref(null)
const prepared = props.inlineStart && props.facebookInline && props.muted && props.autoplay &&
  isPublicFirstManifest(props.src, 'native-inline') && props.preparedVideo?.src === props.src && props.preparedVideo
let hls = null
let recoveryAttempts = 0
let startedInline = false
let nativeFallback, cancelInlineStart
let swipeSource = ''
// Keep WebKit's connected media element. A delayed source watcher or a
// loadedmetadata callback would no longer run in the user's touchend.
function playSwipe(src) {
  const video = element.value
  if (!props.facebookInline || !props.inlineStart || !video?.isConnected || !video.paused ||
      document.hidden || document.prerendering || !video.canPlayType('application/vnd.apple.mpegurl') ||
      !src || src === props.src || hls) return false
  cancelInlineStart?.()
  swipeSource = src
  startedInline = true
  video.autoplay = false
  video.playsInline = true
  video.setAttribute('webkit-playsinline', '')
  video.defaultMuted = video.muted = props.muted
  video.removeAttribute('crossorigin')
  video.preload = 'auto'
  const rejected = () => {
    if (swipeSource !== src || element.value !== video || !video.paused || video.error) return
    emit('needs-gesture')
  }
  try {
    video.src = src
    video.play()?.catch(rejected)
  } catch {
    if (video.getAttribute('src') !== src) { swipeSource = ''; return false }
    rejected()
  }
  return true
}
function mediaError(error) {
  if (nativeFallback) nativeFallback()
  else emit('error', error)
}
function destroy() { const instance = hls; hls = null; instance?.destroy() }
function canStreamProgressively(url, verifiedNext) {
  // 仅限公开首集或已验证整份清单的预热地址。签名和后端代理保留原加载器。
  return typeof ReadableStream === 'function' && typeof AbortController === 'function'
    && (verifiedNext || isPublicFirstManifest(url))
}
function onMetadata(event) {
  // 续播先恢复进度。直达首集已在挂载时启动，无需重复 play()。
  emit('loadedmetadata', event)
  if (props.autoplay && !startedInline && !prepared) startPlayback()
}
function startPlayback(announced = false) {
  const video = element.value
  const source = props.src
  if (!announced) emit('startup', 'AUTOPLAY')
  video?.play()?.catch(async error => {
    if (element.value !== video || props.src !== source || !video.paused || error.name === 'AbortError') return
    // 手机拦截有声自动播放时先静音播放，用户点声音按钮后在点击手势内取消静音。
    if (error.name === 'NotAllowedError') {
      if (video.muted) { emit('startup', 'BLOCKED'); return }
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
const mediaEvents = {
  volumechange: event => emit('mutedchange', event.target.muted),
  loadedmetadata: onMetadata, playing, error: mediaError,
  timeupdate: event => emit('timeupdate', event),
  waiting: event => emit('waiting', event),
  seeking: event => emit('seeking', event),
  seeked: event => emit('seeked', event),
  pause: event => emit('pause', event),
  ended: event => emit('ended', event)
}
if (prepared) {
  useEventListener(prepared, Object.keys(mediaEvents), event => mediaEvents[event.type](event))
  onMounted(() => {
    prepared.controls = true
    host.value.appendChild(prepared)
    element.value = prepared
  })
  onUnmounted(() => {
    // The element can outlive its container in a mobile web view.
    prepared.removeAttribute('src')
    prepared.load()
  })
}
watch(() => props.muted, muted => { if (element.value) element.value.muted = muted })
watch(() => [props.src, element.value], async ([src, video], _previous, onCleanup) => {
  let cancelled = false
  onCleanup(() => {
    cancelled = true
    cancelInlineStart?.()
    cancelInlineStart = nativeFallback = null
    destroy()
  })
  destroy(); recoveryAttempts = 0; startedInline = false
  if (!video || !src) return
  video.muted = props.muted
  // 封面等到视频帧提交显示才淡出。部分内置浏览器有帧回调接口却不触发，用真实 playing 兜底。
  let frameId, frameTimer, gestureTimer, revealed = false, hasPlayed = false
  function stopFrameWatch() {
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
    hasPlayed = true
    clearTimeout(gestureTimer)
    if (!revealed) frameTimer = setTimeout(reveal, frameId == null ? 0 : 300)
  }
  function pausedBeforeStart() {
    // WebKit can begin native playback and then pause without a rejected
    // play() promise. Offer a gesture, but never count this as BLOCKED.
    if (!cancelled && !hasPlayed && video.paused && !video.error) emit('needs-gesture')
  }
  if (props.facebookInline && props.inlineStart) video.addEventListener('pause', pausedBeforeStart)
  video.addEventListener('playing', onPlaying, { once: true })
  frameId = video.requestVideoFrameCallback?.(() => {
    if (!cancelled && element.value === video && props.src === src && !document.hidden) emit('startup', 'FRAME')
    reveal()
  })
  onCleanup(() => {
    cancelled = true
    video.removeEventListener('playing', onPlaying)
    video.removeEventListener('pause', pausedBeforeStart)
    clearTimeout(gestureTimer)
    stopFrameWatch()
  })
  if (swipeSource && src === swipeSource) {
    // playSwipe already assigned this source and started it. Reassigning
    // src, including the same URL, discards the active play request.
    startedInline = true
    gestureTimer = setTimeout(() => {
      // The viewer may return after WebKit suspended a pending play. Keep a
      // manual action available even when the timer expires in background.
      if (!cancelled && !hasPlayed && !video.error) emit('needs-gesture')
    }, 3500)
    return
  }
  swipeSource = ''
  const sourceUrl = new URL(src, location.href)
  const backendOrigin = new URL(import.meta.env.VITE_API_BASE || location.origin, location.href).origin
  const protectedSource = sourceUrl.origin === backendOrigin && sourceUrl.pathname.startsWith('/api/')
  if (protectedSource) video.crossOrigin = 'use-credentials'
  else if (isPreloadedStream(src) && video.canPlayType('application/vnd.apple.mpegurl')) video.crossOrigin = 'anonymous'
  else video.removeAttribute('crossorigin')
  const native = video.canPlayType('application/vnd.apple.mpegurl')
  const verifiedNext = props.promotionPlayback && isPreloadedStream(src)
  const android = props.promotionPlayback && !!native &&
    preferAndroidMse(src, navigator, globalThis.MediaSource, isPublicFirstManifest, verifiedNext)
  function playNative() {
    // iOS in-app browsers may withhold metadata until play() is requested.
    // Set both mute flags before src so native autoplay never races with audio.
    startedInline = props.inlineStart && props.muted && props.autoplay
    if (startedInline) {
      video.defaultMuted = true
      video.muted = true
      // Some in-app browsers prepare the destination in a hidden tab.
      // Keep loading the source, but wait for a visible page to request playback.
      if (document.hidden) video.autoplay = false
    }
    function requestInline(nativeWait = 0) {
      if (cancelled || hasPlayed || !video.paused || video.error || !props.autoplay) return
      startPlayback(props.facebookInline)
      // Give native and scripted starts one shared prompt deadline. A
      // pending download alone is not evidence of a browser policy denial.
      gestureTimer = setTimeout(() => {
        if (!cancelled && !hasPlayed && video.paused && !video.error) emit('needs-gesture')
      }, Math.max(0, 850 - nativeWait))
    }
    if (startedInline && props.facebookInline) {
      cancelInlineStart = startFacebookInline(video, src, () => emit('startup', 'AUTOPLAY'), requestInline)
      return
    }
    video.src = src
    if (!startedInline) return
    function startVisible() {
      if (document.hidden) return
      document.removeEventListener('visibilitychange', startVisible)
      if (cancelled || hasPlayed || !video.paused || video.error || !props.autoplay) return
      video.autoplay = true
      requestInline()
    }
    if (document.hidden) {
      document.addEventListener('visibilitychange', startVisible)
      onCleanup(() => document.removeEventListener('visibilitychange', startVisible))
    } else startVisible()
  }
  if (!/\.m3u8(?:\?|$)/i.test(src) || (native && !android)) {
    playNative()
  } else {
    // Chrome on Android can report native HLS support yet wait for a whole
    // segment. Roll back to its original native path once if MSE cannot start.
    if (android) nativeFallback = () => {
      nativeFallback = null
      destroy()
      playNative()
    }
    let Hls
    try { Hls = await loadHls(android) }
    catch (error) { if (!cancelled) mediaError(error); return }
    // 下载期间切集或关闭播放器时，不能把旧片源挂回新播放器。
    if (cancelled || element.value !== video) return
    if (!Hls.isSupported()) { mediaError(new Error('当前浏览器不支持 HLS 播放')); return }
    const shortOpening = props.promotionPlayback && src.includes('/hls/1/startup-1p5-v1/')
    const chunkBytes = canStreamProgressively(src, verifiedNext) ? firstFragmentBytes(navigator.connection, shortOpening || verifiedNext) : 0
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
      else { destroy(); mediaError(new Error('HLS 加载失败，请检查视频地址和 CDN 跨域设置')) }
    })
    instance.loadSource(src); instance.attachMedia(video)
  }
}, { flush: 'post', immediate: true })
function playing(event) {
  nativeFallback = null
  emit('playing', event)
}
onBeforeUnmount(destroy)
// 保持现有续播与观看进度代码使用的原生播放器属性。
defineExpose({
  playSwipe,
  get seeking() { return element.value?.seeking ?? false },
  get paused() { return element.value?.paused ?? true },
  get ended() { return element.value?.ended ?? false },
  pause() {
    const interrupted = cancelInlineStart?.()
    element.value?.pause()
    // If comments or sharing interrupted the native start, leave a real
    // play button when the viewer returns, not an indefinite loading screen.
    if (interrupted) emit('needs-gesture')
  },
  async play() {
    cancelInlineStart?.()
    const video = element.value
    if (!video) return false
    try {
      // Invoke play synchronously in the native click. Only the playing event counts a view.
      await video.play()
      return true
    } catch (error) {
      if (element.value === video && !['NotAllowedError', 'AbortError'].includes(error.name)) emit('error', error)
      return false
    }
  },
  setMuted(value, resume = true) {
    const video = element.value
    if (!video) return
    const firstGesture = cancelInlineStart?.()
    video.muted = value; emit('mutedchange', value)
    if (!resume || !props.autoplay) return
    if (firstGesture) emit('startup', 'MANUAL_PLAY')
    video.play()?.catch(error => {
      if (element.value !== video) return
      if (!['NotAllowedError', 'AbortError'].includes(error.name)) emit('error', error)
      else if (firstGesture && video.paused) emit('needs-gesture')
    })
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
  <div v-if="prepared" ref="host" style="display: contents"></div>
  <video v-else ref="element" :poster="poster" :autoplay="autoplay" :muted="muted" controls playsinline
    :preload="inlineStart ? 'auto' : 'metadata'" v-on="mediaEvents"></video>
</template>
