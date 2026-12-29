<script setup>
import { onBeforeUnmount, ref } from 'vue'
import PosterImage from './PosterImage.vue'
import { useSiteLanguage } from './site-i18n.js'

const props = defineProps({ drama: Object, play: Function })
const { t } = useSiteLanguage()
const noPoster = ref(false), waiting = ref(false), retry = ref(false)
let timeout, active
function reset() {
  clearTimeout(timeout)
  active = null
  waiting.value = false
}
function start() {
  if (waiting.value) return
  const attempt = props.play()
  if (!attempt) return
  active = attempt
  waiting.value = true
  // Never generate another play request from a timer. If the browser also
  // refuses a tap or stalls, leave its native controls available for recovery.
  function restore() {
    if (active !== attempt) return
    reset()
    retry.value = true
  }
  timeout = setTimeout(restore, 6000)
  attempt.then(ok => { if (!ok) restore() })
}
onBeforeUnmount(reset)
</script>

<template>
  <button type="button" class="start-surface" data-episode-swipe :class="{ retry }"
    :aria-busy="waiting" :aria-disabled="waiting" @click="start">
    <PosterImage v-if="!retry && drama.image && !noPoster" class="start-poster" alt=""
      :src="drama.image" :variants="drama.posterSizes" sizes="(max-width: 980px) 100vw, 540px"
      decoding="async" fetchpriority="high" draggable="false" @error="noPoster = true" />
    <span class="start-action">
      <span class="start-disc" aria-hidden="true">
        <span v-if="waiting" class="start-spinner"></span>
        <svg v-else viewBox="0 0 32 32"><path d="M8 5.5c0-1.9 2-3 3.6-2.1l17.2 10.5a2.45 2.45 0 0 1 0 4.2L11.6 28.6C10 29.5 8 28.4 8 26.5Z" /></svg>
      </span>
      <span aria-live="polite">{{ t(waiting ? 'videoLoading' : retry ? 'retryPlayback' : 'clickToPlay') }}</span>
    </span>
  </button>
</template>

<style scoped>
.start-surface {
  position: absolute;
  inset: 0;
  z-index: 2;
  display: grid;
  place-items: center;
  overflow: hidden;
  padding: 0;
  width: 100%;
  border: 0;
  border-radius: inherit;
  appearance: none;
  cursor: pointer;
  background: radial-gradient(ellipse at 50% 38%, #45213a, #170f21 52%, #08070d);
  color: white;
  -webkit-tap-highlight-color: transparent;
  user-select: none;
  touch-action: manipulation;
}
.start-poster {
  position: absolute;
  top: 44%;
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
  background: linear-gradient(#09071085, #09071005 27%, #09071012 45%, #09071096 74%, #090710cf);
}
.start-action {
  position: relative;
  z-index: 2;
  display: grid;
  justify-items: center;
  gap: 15px;
  color: white;
  font-size: clamp(18px, 5vw, 22px);
  line-height: 1.25;
  font-weight: 700;
  text-shadow: 0 1px 4px #000, 0 2px 20px #000;
  pointer-events: none;
}
.start-disc {
  display: grid;
  place-items: center;
  width: clamp(76px, 21vw, 90px);
  aspect-ratio: 1;
  border-radius: 50%;
  border: 1px solid #ffffffad;
  background: linear-gradient(145deg, #ff627e, #f02150 78%);
  box-shadow: 0 0 0 7px #ffffff21, 0 6px 28px #0a010a80;
}
.start-disc svg { width: 46%; height: 46%; fill: currentColor }
.start-poster ~ .start-action { top: 15% }
.start-surface:focus-visible .start-disc { outline: 3px solid white; outline-offset: 6px }
.start-surface:active .start-disc { transform: scale(.95) }
.start-surface.retry { bottom: calc(80px + env(safe-area-inset-bottom, 0px)); background: #09071055 }
.start-surface.retry::before { display: none }
.start-spinner {
  width: 36%;
  aspect-ratio: 1;
  border: 3px solid #ffffff66;
  border-top-color: white;
  border-radius: 50%;
  animation: start-spin .8s linear infinite;
}
@keyframes start-spin { to { transform: rotate(360deg) } }
@media (prefers-reduced-motion: reduce) { .start-spinner { animation: none } }
@media (max-height: 480px) {
  .start-action { font-size: 17px; gap: 10px }
  .start-poster ~ .start-action { top: 0 }
  .start-disc { width: 62px }
  .start-surface.retry { bottom: 64px }
}
</style>
