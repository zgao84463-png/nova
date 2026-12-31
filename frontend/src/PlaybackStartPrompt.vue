<script setup>
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { useEventListener, useIntersectionObserver, useMutationObserver, useTimeoutFn } from '@vueuse/core'
import PosterImage from './PosterImage.vue'
import { useSiteLanguage } from './site-i18n.js'

const props = defineProps({ drama: Object, episode: Number, play: Function, facebook: Boolean, covered: Boolean })
const emit = defineEmits(['step'])
const { t } = useSiteLanguage()
const surface = ref(null), noPoster = ref(false), waiting = ref(false), retry = ref(false)
const icon = ref(null), action = ref(null)
let active, lastRelease
function step(name) {
  if (props.facebook) emit('step', name)
}
if (props.facebook) {
  // Mount is not proof that the action is on screen. Check the actual play
  // icon after layout, including the WebView viewport and topmost hit target.
  let visible = false, frame, suspended = false, paused = false, retryIndex = 0
  // Keep the first 450ms diagnostic comparable with older builds. A transient
  // overlay need not cause an intersection change when it disappears.
  const delays = [450, 200, 250, 400, 700, 1000, 1500, 2000]
  const recheck = useTimeoutFn(() => { retryIndex++; check() }, () => delays[retryIndex], { immediate: false })
  const obstruction = ref(null)
  useMutationObserver(() => obstruction.value?.parentElement, scheduleCheck, { childList: true })
  useMutationObserver(obstruction, scheduleCheck, { attributeFilter: ['hidden', 'style', 'class'] })
  function positionAction(viewport) {
    if (!viewport || !action.value) return
    const bounds = surface.value.getBoundingClientRect()
    const top = Math.max(viewport.offsetTop, bounds.top)
    const bottom = Math.min(viewport.offsetTop + viewport.height, bounds.bottom)
    const clipped = viewport.scale === 1 && bottom > top && bottom - top < bounds.height - 40
    let position = '', compact = false
    if (clipped) {
      const nav = surface.value.closest('.player-stage')?.querySelector('.watch-navigation')
      const availableTop = Math.max(top, nav?.getBoundingClientRect().bottom ?? top)
      // A partial-height WebView can still match tall portrait media queries.
      // Keep the icon and label below the actual navigation bar.
      if (bottom > availableTop) {
        position = Math.round((availableTop + bottom) / 2 - bounds.top) + 'px'
        compact = bottom - availableTop < 250
        step('REPOSITIONED')
      }
    }
    action.value.style.top = position
    action.value.classList.toggle('compact', compact)
  }
  function pause(reason) {
    if (!visible) step(reason)
    paused = true
    recheck.stop()
    obstruction.value = null
    retryIndex = 0
    cancelAnimationFrame(frame)
    frame = null
  }
  function check() {
    if (!surface.value) return
    if (suspended || document.hidden || document.prerendering) return pause('BACKGROUND')
    if (props.covered) return pause('COVERED')
    if (paused && !visible) step('RESUMED')
    paused = false
    const viewport = window.visualViewport
    positionAction(viewport)
    if (visible || !icon.value) return
    const rect = icon.value.getBoundingClientRect()
    const x = rect.left + rect.width / 2, y = rect.top + rect.height / 2
    const inside = !viewport || (x >= viewport.offsetLeft && y >= viewport.offsetTop &&
      x < viewport.offsetLeft + viewport.width && y < viewport.offsetTop + viewport.height)
    const shown = icon.value.checkVisibility?.({ opacityProperty: true, visibilityProperty: true }) ??
      (getComputedStyle(icon.value).visibility === 'visible' && getComputedStyle(surface.value).opacity !== '0')
    const painted = shown && rect.width > 0 && rect.height > 0
    const hit = inside && painted ? document.elementFromPoint(x, y) : null
    if (surface.value.contains(hit)) {
      visible = true
      recheck.stop()
      obstruction.value = null
      step('VISIBLE')
      return
    }
    obstruction.value = hit
    step(!painted ? 'UNPAINTED' : !inside ? 'OUTSIDE' : 'OCCLUDED')
    if (retryIndex > 0) step('OBSCURED')
    if (retryIndex < delays.length && !recheck.isPending.value) recheck.start()
  }
  function scheduleCheck() {
    if (frame != null) return
    frame = requestAnimationFrame(() => { frame = null; check() })
  }
  onMounted(() => {
    step('MOUNT')
    // WebKit can defer the first animation frame. Place the button before
    // the first paint, but still verify the actual hit target after layout.
    if (!props.covered && !document.hidden && !document.prerendering) positionAction(window.visualViewport)
    scheduleCheck()
  })
  useIntersectionObserver(icon, scheduleCheck, { threshold: [0, 0.5, 1] })
  useEventListener([window, window.visualViewport], ['focus', 'resize', 'scroll'], scheduleCheck, { passive: true })
  useEventListener(window, 'pagehide', () => { suspended = true; pause('BACKGROUND') }, { capture: true })
  useEventListener(window, 'pageshow', () => { suspended = false; scheduleCheck() })
  useEventListener(document, ['visibilitychange', 'prerenderingchange'], () => {
    if (document.hidden || document.prerendering) pause('BACKGROUND')
    else scheduleCheck()
  }, { capture: true })
  watch([() => props.covered, retry], scheduleCheck, { flush: 'post' })
  onBeforeUnmount(() => cancelAnimationFrame(frame))
}
// Keep the original video and its buffer. The timeout exposes the native
// controls and a retry button, but never calls play() on behalf of the viewer.
const recovery = useTimeoutFn(() => restore('TIMEOUT'), 3500, { immediate: false })
function restore(reason) {
  if (!waiting.value) return
  step(reason)
  recovery.stop()
  active = null
  waiting.value = false
  retry.value = true
}
function start(input = 'TAP') {
  if (waiting.value) return true
  step(input)
  if (retry.value) step('RETRY')
  const attempt = props.play()
  if (!attempt) return false
  active = attempt
  waiting.value = true
  recovery.start()
  attempt.then(ok => { if (!ok && active === attempt) restore('REJECTED') })
  return true
}
function click(event) {
  // An immediate rejection can re-enable the button before the same finger's
  // compatibility click. Never consume a keyboard/assistive click (detail 0).
  if (event.detail && lastRelease != null && event.timeStamp - lastRelease < 500) return
  start()
}
defineExpose({
  start,
  interrupt: () => restore('INTERRUPTED'),
  focus: () => surface.value?.focus({ preventScroll: true }),
  startFromTouch(target, event) {
    if (surface.value !== target || !start()) return false
    if (!event.cancelable) lastRelease = event.timeStamp
    return true
  }
})
onBeforeUnmount(() => { active = null })
</script>

<template>
  <button ref="surface" type="button" class="start-surface" data-episode-swipe :class="{ retry, 'facebook-start': facebook }"
    :aria-busy="waiting" :aria-disabled="waiting" @click="click">
    <PosterImage v-if="!retry && drama.image && !noPoster" class="start-poster" alt=""
      :src="drama.image" :variants="drama.posterSizes" sizes="(max-width: 980px) 100vw, 540px"
      decoding="async" fetchpriority="high" draggable="false" @error="noPoster = true" />
    <span ref="action" class="start-action">
      <span class="start-main" :class="{ waiting }" :data-inline-play="facebook && !waiting ? '' : undefined">
        <span v-if="waiting" class="start-spinner" aria-hidden="true"></span>
        <svg v-else-if="retry" viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="2.3" stroke-linecap="round" stroke-linejoin="round"><path d="M3 4v6h6M3.5 10a8.6 8.6 0 1 1 1.2 7" /></svg>
        <svg v-else ref="icon" viewBox="0 0 24 24" aria-hidden="true" fill="currentColor"><path d="M4 4.3c0-1.7 1.9-2.7 3.4-1.9l13 7.7a2.2 2.2 0 0 1 0 3.8l-13 7.7A2.25 2.25 0 0 1 4 19.7Z" /></svg>
        <span aria-live="polite">{{ waiting ? t('videoLoading') : retry ? t('retryPlayback') :
          episode > 1 ? t('playEpisode', { count: episode }) : t('playFirstEpisode') }}</span>
      </span>
      <span class="start-hint" v-if="!waiting && !retry" aria-hidden="true">{{ t('playAnywhere') }}</span>
    </span>
  </button>
</template>

<style scoped>
.start-surface {
  position: absolute;
  inset: 0;
  z-index: 2;
  overflow: hidden;
  width: 100%;
  padding: 0;
  border: 0;
  border-radius: inherit;
  appearance: none;
  cursor: pointer;
  background: radial-gradient(ellipse at 50% 38%, #45213a, #170f21 52%, #08070d);
  color: white;
  user-select: none;
  touch-action: manipulation;
  -webkit-tap-highlight-color: transparent;
}
.start-poster {
  position: absolute;
  top: 40%;
  left: 0;
  transform: translateY(-44%);
  width: 100%;
  height: auto;
  max-height: 100%;
  object-fit: contain;
  pointer-events: none;
  -webkit-mask-image: linear-gradient(transparent, #000 6%, #000 67%, transparent);
  mask-image: linear-gradient(transparent, #000 6%, #000 67%, transparent);
}
.start-surface::before {
  content: '';
  position: absolute;
  inset: 0;
  pointer-events: none;
  z-index: 1;
  background: linear-gradient(#09071068, transparent 28%, #0907101a 48%, #090710ae 72%, #090710);
}
.start-action {
  /* Keep the hit target still when the catalogue or its cover arrives late. */
  position: absolute;
  z-index: 2;
  top: 67%;
  left: 50%;
  transform: translate(-50%, -50%);
  width: min(240px, 68%);
  pointer-events: none;
}
.start-main {
  position: relative;
  display: flex;
  align-items: center;
  justify-content: center;
  min-height: 62px;
  gap: 10px;
  padding: 10px 12px;
  border-radius: 999px;
  border: 1px solid #ffffff8f;
  background: linear-gradient(105deg, #ee204d, #c21156);
  box-shadow: 0 10px 28px #18000e85, inset 0 1px 1px #ffffff40;
  color: white;
  font-size: clamp(16px, min(4.8vw, 3.05vh), 21px);
  line-height: 1.25;
  font-weight: 750;
  text-shadow: 0 1px 3px #5c002360;
}
.start-main svg, .start-spinner { width: 24px; height: 24px; flex: none }
.start-hint {
  position: absolute;
  inset: calc(100% + 14px) 0 auto;
  font-size: 14px;
  font-weight: 550;
  text-shadow: 0 1px 5px #000, 0 1px 12px #000;
}
.start-surface:focus-visible .start-main { outline: 3px solid white; outline-offset: 5px }
.start-surface:active .start-main { transform: scale(.97) }
.start-surface.retry { bottom: calc(80px + env(safe-area-inset-bottom, 0px)); background: #09071055 }
.start-surface.retry::before { display: none }
.retry .start-action { top: 53% }
.start-spinner {
  box-sizing: border-box;
  border: 3px solid #ffffff66;
  border-top-color: white;
  border-radius: 50%;
  animation: start-spin .8s linear infinite;
}
@keyframes start-spin { to { transform: rotate(360deg) } }
@media (prefers-reduced-motion: no-preference) {
  .start-surface:not(.retry):not(.facebook-start) .start-main:not(.waiting)::after {
    content: '';
    position: absolute;
    inset: -1px;
    border-radius: inherit;
    border: 2px solid #fff9;
    animation: play-ring 1.45s ease-out 2 forwards;
  }
  @keyframes play-ring { 0% { opacity: .85 } 85%,100% { opacity: 0; transform: scale(1.15,1.5) } }
}
@media (max-width: 480px) {
  .start-action { left: 46%; width: min(228px, 64%) }
}
@media (max-height: 500px) {
  .start-action { top: 58% }
  .start-main { min-height: 50px; font-size: 17px }
  .start-hint { display: none }
}
@media (max-width: 980px) and (orientation: landscape) {
  .start-poster { left: 3%; top: 54%; width: 43%; max-height: 86%; transform: translateY(-48%) }
  .start-action { left: 69%; top: 46%; width: min(238px, 42%) }
  .retry .start-action { left: 50%; top: 50% }
}
/* The whole surface stays tappable. Keep the centre icon clear of the action rail. */
.facebook-start:not(.retry) { height: 100% }
/* Only the icon and label get extra tap tolerance. Keep the surrounding
   poster available for swipes and preserve pinch zoom. */
[data-inline-play] svg, [data-inline-play] [aria-live] {
  pointer-events: auto;
  touch-action: pinch-zoom;
}
.facebook-start:not(.retry)::before {
  background: linear-gradient(#08061155, transparent 25%, #08061125 42%, #080611c9 68%, #080611);
}
.facebook-start:not(.retry) .start-action {
  --disc: clamp(86px, min(26vw, 13vh), 112px);
  top: 59%;
  width: min(272px, 72%);
}
.facebook-start:not(.retry) .start-main {
  flex-direction: column;
  gap: 18px;
  padding: 0;
  border: 0;
  background: none;
  box-shadow: none;
  font-size: clamp(21px, 6vw, 26px);
  text-shadow: 0 2px 10px #08030a, 0 1px 4px #08030a;
}
.facebook-start:not(.retry) .start-main svg {
  box-sizing: border-box;
  width: var(--disc);
  height: var(--disc);
  padding: calc(var(--disc) * .235);
  border-radius: 50%;
  border: 4px solid white;
  background: linear-gradient(135deg, #ff3a5f, #cd074c);
  box-shadow: 0 0 0 7px #fff3, 0 4px 26px #3e001eaa;
}
.facebook-start:not(.retry) .start-spinner {
  width: var(--disc);
  height: var(--disc);
  border-width: 5px;
  background: #10081780;
}
.facebook-start:not(.retry) .start-main.waiting { min-height: var(--disc) }
@media (orientation: portrait) and (min-height: 480px) {
  .facebook-start:not(.retry) .start-main [aria-live] {
    padding: 10px 20px;
    border-radius: 999px;
    background: #fff;
    color: #250f21;
    font-size: clamp(17px, 5vw, 22px);
    text-shadow: none;
    box-shadow: 0 4px 18px #08030a66;
  }
}
.facebook-start .start-hint { top: calc(100% + 8px); font-size: 15px; color: #fff }
.facebook-start:not(.retry):focus-visible .start-main { outline: none }
.facebook-start:not(.retry):focus-visible .start-main svg { outline: 2px solid white; outline-offset: 6px }
@media (prefers-reduced-motion: no-preference) {
  .facebook-start:not(.retry) .start-main:not(.waiting)::after {
    content: '';
    position: absolute;
    top: 0;
    width: var(--disc);
    height: var(--disc);
    border: 2px solid #fff;
    border-radius: 50%;
    box-sizing: border-box;
    animation: start-pulse 1.4s ease-out 2 forwards;
  }
  @keyframes start-pulse {
    from { opacity: .9; transform: scale(1.04) }
    to { opacity: 0; transform: scale(1.45) }
  }
}
@media (max-width: 980px) and (orientation: landscape) {
  .facebook-start:not(.retry) .start-action {
    --disc: clamp(60px, 22vh, 90px);
    top: calc(44% - env(safe-area-inset-bottom, 0px) / 2);
    width: min(278px, 45%);
  }
  .facebook-start:not(.retry) .start-main { gap: 12px; font-size: 20px }
}
/* In shorter web views the social controls move into a horizontal row. */
@media (max-width: 480px) and (min-height: 551px) {
  .facebook-start:not(.retry) .start-action { left: calc(50% - 20px); width: min(272px, 100% - 100px) }
}
@media (max-width: 980px) and (max-height: 550px) {
  .facebook-start .start-hint { display: none }
  .facebook-start:not(.retry) .start-action {
    top: calc(50% - 38px - env(safe-area-inset-bottom, 0px) / 2);
  }
}
@media (max-width: 980px) and (max-height: 370px) {
  .facebook-start:not(.retry) .start-action { --disc: clamp(54px, 20vh, 72px); width: min(300px, 50%) }
  .facebook-start:not(.retry) .start-main { flex-direction: row; gap: 14px; font-size: 18px }
  .facebook-start:not(.retry) .start-main:not(.waiting)::after { display: none }
}
.facebook-start:not(.retry) .start-action.compact { --disc: 56px; width: min(270px, 100% - 100px) }
.facebook-start:not(.retry) .compact .start-main { flex-direction: row; gap: 12px; font-size: 17px }
.facebook-start:not(.retry) .compact .start-main [aria-live] { padding: 8px 12px; font-size: 16px }
.facebook-start:not(.retry) .compact .start-hint,
.facebook-start:not(.retry) .compact .start-main:not(.waiting)::after { display: none }
@media (prefers-reduced-motion: reduce) { .start-spinner { animation: none } }
</style>
