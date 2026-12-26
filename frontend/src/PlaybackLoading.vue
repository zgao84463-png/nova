<script setup>
import { onBeforeUnmount, ref } from 'vue'
import { useSiteLanguage } from './site-i18n.js'

defineProps({ poster: String, episode: Number, buffering: Boolean, canRetry: Boolean })
const emit = defineEmits(['retry'])
const { t } = useSiteLanguage()
const slow = ref(false)
let timer
function startWait() {
  slow.value = false
  timer = setTimeout(() => { slow.value = true }, 8000)
}
function retry() {
  startWait()
  emit('retry')
}
startWait()
onBeforeUnmount(() => clearTimeout(timer))
</script>

<template>
  <div class="playback-loading" :class="{ buffering, 'has-art': poster && !buffering }">
    <img v-if="poster && !buffering" :key="poster" :src="poster" alt="" decoding="async"
      fetchpriority="low" @error="$event.target.hidden = true" />
    <div class="loading-feedback">
      <span class="brand-mark" aria-hidden="true"><i></i><i></i><i></i></span>
      <span role="status">
        <template v-if="slow">{{ t('slowPlayback') }}</template>
        <template v-else-if="buffering">{{ t('buffering') }}</template>
        <template v-else-if="episode">{{ t('loadingEpisode', { number: episode }) }}</template>
        <template v-else>{{ t('videoLoading') }}</template>
      </span>
      <button v-if="slow && canRetry" type="button" @click="retry">{{ t('retryPlayback') }}</button>
    </div>
  </div>
</template>

<style scoped>
.playback-loading {
  position: absolute;
  inset: 0;
  display: grid;
  place-items: center;
  overflow: hidden;
  pointer-events: none;
  color: #fff;
  background: radial-gradient(ellipse at 50% 42%, #281c38, #100d18 57%, #08070d);
}
.playback-loading img {
  position: absolute;
  top: 44%;
  transform: translateY(-50%);
  width: 100%;
  max-height: 100%;
  object-fit: contain;
  mask-image: linear-gradient(transparent, #000 7%, #000 62%, transparent 98%);
  opacity: .84;
}
.has-art::after {
  content: '';
  position: absolute;
  inset: 0;
  background: linear-gradient(transparent 32%, #09061040 52%, #090610ee 84%);
}
.loading-feedback {
  position: absolute;
  z-index: 1;
  display: grid;
  justify-items: center;
  gap: 12px;
  max-width: calc(100% - 32px);
  font-size: 14px;
  font-weight: 600;
  line-height: 1.45;
  text-align: center;
  text-shadow: 0 1px 5px #0009;
  animation: feedback-in .18s ease-out .25s backwards;
}
.has-art .loading-feedback { top: 72%; transform: translateY(-50%) }
.brand-mark { width: 34px; height: 29px; gap: 4px; align-items: center }
.brand-mark i {
  width: 8px;
  height: 100%;
  border-radius: 5px;
  transform: skew(-16deg) scaleY(.55);
  background: linear-gradient(#f0d9ff, #bc82ff 55%, #9851ff);
  box-shadow: 0 0 16px #a865ff54;
  animation: playback-pulse 1.05s ease-in-out infinite;
}
.brand-mark i:nth-child(2) { animation-delay: .13s }
.brand-mark i:nth-child(3) { animation-delay: .26s }
.loading-feedback button {
  pointer-events: auto;
  padding: 10px 20px;
  min-height: 44px;
  background: #fff;
  color: #22152f;
  border-radius: 24px;
  font-weight: 700;
}
.buffering { background: transparent }
.buffering .loading-feedback {
  top: 70%;
  transform: translateY(-50%);
  padding: 12px 18px;
  border-radius: 18px;
  background: #0d091acc;
  animation-delay: 0s;
}
.buffering .loading-feedback:not(:has(button)) { display: flex; align-items: center }
.buffering .brand-mark { height: 22px }
@keyframes feedback-in { from { opacity: 0 } }
@keyframes playback-pulse { 45% { transform: skew(-16deg) scaleY(1); opacity: 1 } }
@media (max-width: 980px) and (orientation: portrait) {
  .loading-feedback { max-width: calc(100% - 136px) }
}
@media (max-width: 980px) and (orientation: landscape) {
  .playback-loading img { top: 55%; left: 6%; width: 42%; max-height: calc(100% - 62px) }
  .has-art::after { background: linear-gradient(transparent 56%, #090610b0 100%) }
  .loading-feedback { top: 40%; transform: translateY(-50%); gap: 6px }
  .has-art .loading-feedback, .buffering .loading-feedback {
    top: 40%;
    left: 69%;
    width: 39%;
    transform: translate(-50%, -50%);
  }
  .buffering .loading-feedback { width: auto; min-width: 180px; padding: 8px 12px }
  .loading-feedback button { padding: 8px 16px }
  .brand-mark { height: 22px }
}
@media (max-width: 980px) and (orientation: landscape) and (max-height: 350px) {
  .loading-feedback:has(button) .brand-mark { display: none }
}
@media (prefers-reduced-motion: reduce) {
  .loading-feedback, .brand-mark i { animation: none }
  .brand-mark i:nth-child(2) { transform: skew(-16deg) }
}
</style>
