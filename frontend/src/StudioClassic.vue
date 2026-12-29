<script setup>
import { onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { createTimeline } from 'animejs/timeline'
import StudioOrbit from './StudioOrbit.vue'
import StudioPrism from './StudioPrism.vue'

/** @license Anime.js 4.5.0
The MIT License

Copyright (c) 2025 Julian Garnier

Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated documentation files (the "Software"), to deal in the Software without restriction, including without limitation the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and to permit persons to whom the Software is furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
*/
const props = defineProps({ brand: String, theme: String, paused: Boolean, prism: Boolean })
const scene = ref(null)
const entering = ref(!props.paused)

function tilt(event) {
  const el = event.currentTarget
  if (event.pointerType !== 'mouse' || props.paused) return
  el.style.setProperty('--yaw', (event.offsetX / el.clientWidth - .5) * 13 + 'deg')
  el.style.setProperty('--pitch', (.5 - event.offsetY / el.clientHeight) * 10 + 'deg')
}

let entrance
onMounted(() => {
  if (props.paused) return
  const parts = part => scene.value.querySelectorAll('[data-part="' + part + '"]')
  entrance = createTimeline({
    defaults: { ease: 'out(4)' },
    onComplete: () => { entering.value = false }
  })
    .add(parts('core'), {
      opacity: [.08, 1], scale: [.32, 1], rotate: [props.prism ? -24 : 20, 0], duration: 1500
    }, 0)
    .add(parts('strip'), {
      opacity: [0, 1], rotate: [props.prism ? 52 : -58, 0], scale: [.48, 1], duration: 1850
    }, 140)
    .add(parts('name'), {
      opacity: [0, 1], scale: [props.prism ? .9 : 1.27, 1], translateY: [18, 0], duration: 1050
    }, 520)
    .add(parts('shine'), { opacity: [0, 1], scale: [.1, 1], duration: 1100 }, 810)
})
watch(() => props.paused, value => {
  if (value && entering.value) entrance?.complete()
})
onBeforeUnmount(() => entrance?.revert())
</script>

<template>
  <div ref="scene" class="projection" :class="{ paused, entering }" @pointermove="tilt">
    <StudioPrism v-if="prism" :brand="brand" :theme="theme" />
    <StudioOrbit v-else :brand="brand" />
  </div>
</template>

<style scoped>
.projection :deep(svg) { display:block; width:100%; height:100%; overflow:visible; pointer-events:none }
.projection.entering :deep([data-part]) { opacity:0 }
@media (hover:hover) and (pointer:fine) and (min-width:801px) and (prefers-reduced-motion:no-preference) {
  .projection { pointer-events:auto; transition:transform .6s cubic-bezier(.18,.67,.32,1) }
  .projection:not(.paused):hover { transform:perspective(1200px) rotateX(var(--pitch,0deg)) rotateY(var(--yaw,0deg)) }
}
.projection.paused :deep(*) { animation-play-state:paused }
@media(prefers-reduced-motion:reduce) { .projection :deep(*) { animation:none!important } }
</style>
