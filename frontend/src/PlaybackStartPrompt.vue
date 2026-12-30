<script setup>
import { onBeforeUnmount, ref } from 'vue'
import { useTimeoutFn } from '@vueuse/core'
import PosterImage from './PosterImage.vue'
import { useSiteLanguage } from './site-i18n.js'

const props = defineProps({ drama: Object, play: Function })
const { t } = useSiteLanguage()
const surface = ref(null), noPoster = ref(false), waiting = ref(false), retry = ref(false)
let active
// Keep the original video and its buffer. The timeout exposes the native
// controls and a retry button, but never calls play() on behalf of the viewer.
const recovery = useTimeoutFn(restore, 3500, { immediate: false })
function restore() {
  recovery.stop()
  active = null
  waiting.value = false
  retry.value = true
}
function start() {
  if (waiting.value) return true
  const attempt = props.play()
  if (!attempt) return false
  active = attempt
  waiting.value = true
  recovery.start()
  attempt.then(ok => { if (!ok && active === attempt) restore() })
  return true
}
defineExpose({ start, startFromTouch: target => surface.value === target && start() })
onBeforeUnmount(() => { active = null })
</script>

<template>
  <button ref="surface" type="button" class="start-surface" data-episode-swipe :class="{ retry }"
    :aria-busy="waiting" :aria-disabled="waiting" @click="start">
    <PosterImage v-if="!retry && drama.image && !noPoster" class="start-poster" alt=""
      :src="drama.image" :variants="drama.posterSizes" sizes="(max-width: 980px) 100vw, 540px"
      decoding="async" fetchpriority="high" draggable="false" @error="noPoster = true" />
    <span class="start-action">
      <span class="start-main" :class="{ waiting }">
        <span v-if="waiting" class="start-spinner" aria-hidden="true"></span>
        <svg v-else-if="retry" viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="2.3" stroke-linecap="round" stroke-linejoin="round"><path d="M3 4v6h6M3.5 10a8.6 8.6 0 1 1 1.2 7" /></svg>
        <svg v-else viewBox="0 0 24 24" aria-hidden="true" fill="currentColor"><path d="M4 4.3c0-1.7 1.9-2.7 3.4-1.9l13 7.7a2.2 2.2 0 0 1 0 3.8l-13 7.7A2.25 2.25 0 0 1 4 19.7Z" /></svg>
        <span aria-live="polite">{{ t(waiting ? 'videoLoading' : retry ? 'retryPlayback' : 'playFirstEpisode') }}</span>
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
  .start-surface:not(.retry) .start-main:not(.waiting)::after {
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
@media (prefers-reduced-motion: reduce) { .start-spinner { animation: none } }
</style>
