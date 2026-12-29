<script setup>
import { createSeededRandom } from 'animejs/utils'
import StudioTunnel from './StudioTunnel.vue'

defineProps({ paused: Boolean })
const random = createSeededRandom(339)
const dust = Array.from({length:4}, (_, i) => Array.from({length:320}, () =>
  'M' + random(0,1600) + ' ' + random(0,780) + 'h' + (.25+i*.22)
).join(''))
const currents = Array.from({length:30}, (_, i) => ({
  rx: 315 + i * 10, ry: 43 + i * 1.65,
  glow: i % 3 === 0 ? '#ffe4ab' : i % 3 === 1 ? '#ff9245' : '#8ec3ff',
  stroke: random(.7,2.8,1), length: random(120,380), shift: random(-810,0)
}))
const corona = Array.from({length:22}, (_, i) => ({
  r: 176 + i * 2.8, width: random(.6,2.5,1),
  offset: random(-1040,0), power: random(.1,.72,2)
}))
const ridges = [625,670,726].map((base, i) => {
  const peaks = Array.from({length:201},(_, n) => {
    const x=n*8
    const core = Math.min(1, Math.abs(x - 510) / 520)
    const crest = (104 + 51 * Math.sin(n/7+i*2) + 42 * Math.sin(n/12) + 25 * Math.sin(n/3+i) + random(-12,14)) * core
    return [x,Math.round(base - crest - random(-3,7))]
  })
  return 'M' + peaks.join(' ') + 'V900H0Z'
})
</script>

<template>
  <div class="beyond" :class="{paused}">
    <StudioTunnel class="crossing" />
    <svg viewBox="0 0 1600 900" preserveAspectRatio="xMinYMid slice" aria-hidden="true">
      <defs>
        <radialGradient id="gate-horizon"><stop stop-color="#fffad3"/><stop offset=".2" stop-color="#ff9f5e" stop-opacity=".83"/><stop offset="1" stop-color="#ff6137" stop-opacity="0"/></radialGradient>
        <radialGradient id="gate-blue"><stop stop-color="#d1ffff"/><stop offset=".26" stop-color="#378eff" stop-opacity=".8"/><stop offset="1" stop-color="#0a54ff" stop-opacity="0"/></radialGradient>
        <radialGradient id="gate-field">
          <stop offset=".37" stop-color="#00030d"/>
          <stop offset=".45" stop-color="#ed600d"/><stop offset=".495" stop-color="#fff9bd"/>
          <stop offset=".54" stop-color="#ff8a27" stop-opacity=".8"/><stop offset=".68" stop-color="#df4017" stop-opacity=".29"/>
          <stop offset="1" stop-color="#ff7765" stop-opacity="0"/>
        </radialGradient>
        <radialGradient id="gate-night" cx=".55" cy=".58" r=".6">
          <stop stop-color="#01020a"/><stop offset=".64" stop-color="#01030b"/>
          <stop offset=".81" stop-color="#020516"/><stop offset=".93" stop-color="#4e211a"/><stop offset="1" stop-color="#ff9a38"/>
        </radialGradient>
        <linearGradient id="gate-fire">
          <stop stop-color="#1961ff" stop-opacity="0"/><stop offset=".16" stop-color="#6fcfff"/><stop offset=".31" stop-color="#fff9de"/>
          <stop offset=".55" stop-color="#fc7733"/><stop offset=".8" stop-color="#ffdd80"/><stop offset="1" stop-color="#fb5618" stop-opacity="0"/>
        </linearGradient>
        <linearGradient id="gate-ridge" x2="0" y2="1">
          <stop stop-color="#091123"/><stop offset="1" stop-color="#060611"/>
        </linearGradient>
        <linearGradient id="gate-rock" x2=".15" y2=".85">
          <stop stop-color="#483332"/><stop offset=".24" stop-color="#191420"/>
          <stop offset="1" stop-color="#03040b"/>
        </linearGradient>
        <filter id="gate-blur" x="-.25" width="1.5" y="-.6" height="2.2"><feGaussianBlur stdDeviation="11"/></filter>
        <filter id="gate-soft" x="-.15" width="1.3" y="-.4" height="1.8"><feGaussianBlur stdDeviation="3"/></filter>
        <clipPath id="gate-front"><rect x="-630" width="1260" height="170" /></clipPath>
        <path id="gate-trace" d="M-750 18Q-291 -13 -222 63C-145 148 122 173 212 69Q275 0 811 8"/>
      </defs>
      <path v-for="(d,i) in dust" :key="i" :d="d" stroke="#bdeaff" stroke-linecap="round" :stroke-width="i*.42+.6" :opacity=".27+i*.1"/>
      <ellipse cx="490" cy="677" rx="910" ry="173" fill="url(#gate-horizon)"/>
      <ellipse cx="1200" cy="327" rx="320" ry="280" fill="url(#gate-blue)" opacity=".2"/>
      <g transform="translate(516 382) rotate(-14)">
        <g class="orbit">
          <ellipse cy="3" rx="720" ry="89" fill="url(#gate-blue)" opacity=".45"/>
          <circle r="391" fill="url(#gate-field)"/>
          <g fill="none">
            <circle v-for="arc in corona" :key="arc.r" :r="arc.r" :stroke-width="arc.width" :stroke-opacity="arc.power"
              stroke="#ffc16e" stroke-dasharray="191 80 255 64" :style="{ animationDelay: arc.offset/74+'s' }" class="fire"/>
            <circle r="190" stroke="#ffdb74" stroke-width="31" filter="url(#gate-blur)"/>
            <circle r="186" stroke="#fffddb" stroke-width="8" />
            <circle r="176" stroke="#ffffd5" stroke-width="4" />
          </g>
          <circle r="170" fill="url(#gate-night)" />
          <g class="plasma">
            <ellipse cx="-209" rx="201" ry="79" fill="url(#gate-blue)" opacity=".74"/>
            <ellipse cx="226" rx="205" ry="88" fill="url(#gate-horizon)"/>
            <g fill="none">
              <ellipse rx="515" ry="66" stroke="url(#gate-fire)" stroke-width="30" filter="url(#gate-blur)" clip-path="url(#gate-front)"/>
              <g clip-path="url(#gate-front)" opacity=".84">
                <ellipse v-for="c in currents" :key="c.rx" :rx="c.rx" :ry="c.ry" :stroke="c.glow" :stroke-width="c.stroke"
                  :stroke-dasharray="c.length+' 62 38 11'" :style="{ animationDelay: c.shift/170+'s', '--drift': (c.length+111)*3 }" class="current"/>
              </g>
              <use href="#gate-trace" stroke="url(#gate-fire)" stroke-width="14" filter="url(#gate-blur)"/>
              <use href="#gate-trace" stroke="url(#gate-fire)" stroke-width="4" />
              <path d="M-793 12Q-64 -34 681 0" stroke="url(#gate-fire)" stroke-width="28" filter="url(#gate-blur)" />
              <path d="M-793 12Q-64 -34 681 0" stroke="url(#gate-fire)" stroke-width="5" />
              <path d="M-793 18Q-64 -25 681 4" stroke="url(#gate-fire)" stroke-width="1.5" />
            </g>
            <ellipse cy="4" rx="739" ry="54" fill="url(#gate-horizon)" opacity=".78"/>
            <ellipse cy="0" rx="819" ry="10" fill="url(#gate-horizon)" />
            <ellipse cx="-227" rx="288" ry="2.6" fill="url(#gate-blue)"/>
          </g>
          <g class="sun">
            <ellipse cx="162" cy="-92" rx="113" ry="103" fill="url(#gate-horizon)"/>
            <ellipse cx="162" cy="-92" rx="175" ry="2.7" fill="url(#gate-horizon)"/>
            <ellipse cx="162" cy="-92" rx="7" ry="7" fill="#fff"/>
          </g>
        </g>
      </g>
      <g fill="url(#gate-ridge)">
        <path :d="ridges[0]" opacity=".6"/><path :d="ridges[1]" opacity=".75"/><path :d="ridges[2]" />
      </g>
      <ellipse cx="497" cy="698" rx="730" ry="75" fill="url(#gate-blue)" opacity=".32"/>
      <path d="M0 670 91 718 211 709 278 741 354 736 429 711 474 705 522 686 601 688 615 701 591 714 583 758 512 812 495 891 475 900H0Z" fill="url(#gate-rock)"/>
      <path d="M0 670 91 718 211 709 278 741 354 736 429 711 474 705 522 686 601 688" fill="none" stroke="#ffbc78" stroke-width="2"/>
      <path d="M376 730L538 702 406 796 342 836ZM518 746L563 714 534 778 485 809Z" fill="#100e18"/>
      <g transform="translate(532 686) scale(1.32)" stroke-linejoin="round" fill="#080913" stroke="#efaf6e" stroke-width=".85">
        <path d="M-7-40Q-11-52 0-53Q11-52 7-40L4-37H-4Z"/>
        <path d="M-6-38L-12-34 -14-19 -12-16 -8-19 -6-26 -7-14 -10 0 -4 0 0-16 5 0 11 0 8-14 7-28 11-18 14-17 12-32 6-38Z"/>
        <path d="M-5-34H5V-20H-5Z" fill="#131721" stroke="#8d99ad"/>
        <path d="M-5-30H5" stroke="#87fbff"/>
      </g>
      <path d="M0 846 109 785 218 799 237 825 315 798 392 823 513 851 676 821 788 757 866 778 957 726 1050 767 1240 684 1351 712 1600 625V900H0Z" fill="#040612"/>
    </svg>
  </div>
</template>

<style scoped>
.beyond{position:relative;isolation:isolate;overflow:hidden;width:100%;height:100%;background:radial-gradient(ellipse at 30% 40%,#451c16,#0a102b 45%,#01020c 80%)}
.beyond>svg{width:100%;height:100%;position:absolute;inset:0}
.crossing{left:-40%;opacity:.56;--beam:#68cfff;--flare:#ffbe72}
.orbit,.sun{transform-box:fill-box;transform-origin:center}
.orbit{animation:roll 15s ease-in-out infinite alternate}
.fire{animation:fire 16s linear infinite}
.current{animation:current 4.6s linear infinite}
.sun{animation:pulse 4s ease-in-out infinite alternate}
@keyframes roll{from{transform:rotate(-2deg)}to{transform:rotate(5deg)}}
@keyframes pulse{to{transform:scale(.72);opacity:.65}}
@keyframes fire{to{stroke-dashoffset:-1180}}
@keyframes current{to{stroke-dashoffset:var(--drift)}}
.paused :deep(*){animation-play-state:paused}
@media(max-aspect-ratio:1/1){.crossing{left:0}}
</style>
