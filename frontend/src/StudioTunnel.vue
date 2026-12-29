<script setup>
import { createSeededRandom } from 'animejs/utils'

const random = createSeededRandom(117)
const rays = Array.from({ length: 5 }, (_, depth) =>
  Array.from({ length: 104 }, () => {
    const angle = random(0, Math.PI * 2, 4)
    const radius = random(94, 1160)
    const length = random(12, 86 + depth * 22) * radius / 430
    const point = d => [Math.round(Math.cos(angle) * d), Math.round(Math.sin(angle) * d)]
    return 'M' + point(radius) + 'L' + point(radius + length)
  }).join('')
)
</script>

<template>
  <div class="flight">
    <svg v-for="(path, i) in rays" :key="i" viewBox="-800 -450 1600 900" preserveAspectRatio="xMidYMid slice"
      :style="{animationDelay: -i * .27 + 's'}" fill="none" stroke="currentColor">
      <path :d="path" :stroke-width="i === 0 ? 2.3 : 1.1" stroke-linecap="round" />
    </svg>
  </div>
</template>

<style scoped>
.flight { position:absolute;inset:0;overflow:hidden;perspective:750px;color:var(--beam) }
svg { position:absolute;inset:0;width:100%;height:100%;animation:dive 1.35s linear infinite }
svg:nth-child(even) { color:var(--flare) }
svg:nth-child(3) { color:#fff }
@keyframes dive {
  0% {transform:translateZ(-1380px);opacity:0}
  62% {opacity:.82}
  100% {transform:translateZ(670px);opacity:0}
}
</style>
