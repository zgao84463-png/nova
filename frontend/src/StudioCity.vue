<script setup>
import { createSeededRandom } from 'animejs/utils'

defineProps({ paused: Boolean })

const rand = createSeededRandom(6073)
const stars = Array.from({ length: 180 }, () => 'M' + rand(0, 1600) + ' ' + rand(5, 435) + 'h' + rand(.2, 1.5, 1)).join('')
const skyline = (base, step, height) => {
  const windows = ['', '', '']
  let profile = '', shadows = '', edges = ''
  for (let x = -10; x < 1600;) {
    const w = rand(step, step * 2), h = rand(height / 5, height) * (.35 + .65 * Math.min(1, Math.abs(535 - x) / 235))
    const y = Math.round(base - h), bevel = rand(0, w * .45)
    const right = x + w
    profile += 'M' + x + ' ' + base + 'V' + (y + bevel) + 'l' + bevel + ' -' + bevel + 'H' + right + 'V' + base + 'Z'
    if (rand(0, 1)) profile += 'M' + (x + w / 2) + ' ' + (y + bevel) + 'v-' + rand(12, 40) + 'h1V' + (y + bevel) + 'Z'
    shadows += 'M' + (x + .65 * w) + ' ' + y + 'H' + right + 'V' + base + 'h-' + (.35 * w) + 'Z'
    edges += 'M' + (x + 1) + ' ' + (y + bevel) + 'l' + bevel + ' -' + bevel + 'H' + right
    if (rand(0, 1)) edges += 'v' + rand(9, Math.min(85, h))
    for (let i = y + bevel + 6; i < base; i += 6) {
      if (rand(0, 5) < 3) windows[rand(0, 2)] += 'M' + (x + rand(2, w * .4)) + ' ' + i + 'h' + rand(1, w * .36)
    }
    x = right + rand(1, 6)
  }
  return { profile, shadows, edges, windows }
}
const skylineLayers = [skyline(502, 10, 127), skyline(537, 16, 176), skyline(615, 27, 236)]
const towers = [
  [116, 267, .88], [208, 333, .62], [420, 387, .43],
  [677, 346, .58], [797, 299, .71], [883, 165, 1.16], [1164, 240, .94], [1430, 190, 1.11]
]
const lane = x => 'M524 506 C 421 529 ' + (656+x*24) + ' 523 ' + (694+x*52) + ' 566 C ' +
  (780+x*146) + ' 636 ' + (256+x*330) + ' 675 ' + (402+x*1060) + ' 998'
const road = (a,b) => lane(a) + 'L' + (402+b*1060) + ' 998 C ' + (256+b*330) + ' 675 ' +
  (780+b*146) + ' 636 ' + (694+b*52) + ' 566 C ' + (656+b*24) + ' 523 421 529 524 506Z'
const lanes = [-1, -.8, -.62, -.55, -.38, -.09, 0, .23, .4, .48, .65, .84, 1].map((x,i) => ({
  path: lane(x), stripe: road(x-.011,x+.011), color: x<0 ? (i%2?'#ff1479':'#ffa155') : (i%2?'#04fffd':'#976eff'),
  speed: rand(.82, 1.7, 2) + 's', phase: -rand(.1, 2.3, 2) + 's', reverse:x < 0
}))
</script>

<template>
  <svg class="night-drive" :class="{ paused }" viewBox="0 0 1600 900" preserveAspectRatio="xMinYMid slice" aria-hidden="true">
    <defs>
      <linearGradient id="cc-sky" x2="0" y2="1">
        <stop stop-color="#050423"/><stop offset=".25" stop-color="#211060"/>
        <stop offset=".46" stop-color="#8832ca"/><stop offset=".58" stop-color="#fa6ba1"/>
        <stop offset=".7" stop-color="#210a58"/><stop offset="1" stop-color="#040419"/>
      </linearGradient>
      <radialGradient id="cc-dawn">
        <stop stop-color="#fff7a2"/><stop offset=".18" stop-color="#ff762b"/><stop offset=".46" stop-color="#fc2673" stop-opacity=".91"/>
        <stop offset=".72" stop-color="#cf1abf" stop-opacity=".4"/><stop offset="1" stop-color="#4315b0" stop-opacity="0"/>
      </radialGradient>
      <linearGradient id="cc-star" x2="0" y2="1">
        <stop stop-color="#fffde2"/><stop offset=".27" stop-color="#ffd44f"/><stop offset=".51" stop-color="#ff8341"/>
        <stop offset=".76" stop-color="#ff3365"/><stop offset="1" stop-color="#f116ad"/>
      </linearGradient>
      <radialGradient id="cc-glow">
        <stop stop-color="#fff"/><stop offset=".07" stop-color="#fff6ca"/><stop offset=".25" stop-color="#ff48a8" stop-opacity=".68"/>
        <stop offset="1" stop-color="#ff3352" stop-opacity="0"/>
      </radialGradient>
      <linearGradient id="cc-night">
        <stop stop-color="#130b33" stop-opacity=".22"/><stop offset=".32" stop-color="#130b33" stop-opacity="0"/>
        <stop offset=".68" stop-color="#12092d" stop-opacity=".63"/><stop offset=".97" stop-color="#02061f" stop-opacity=".9"/>
      </linearGradient>
      <linearGradient id="cc-highway" x2="0" y2="1">
        <stop stop-color="#ffbb73"/><stop offset=".055" stop-color="#e12974"/><stop offset=".22" stop-color="#4c1f8d"/>
        <stop offset=".55" stop-color="#1c1152"/><stop offset="1" stop-color="#08071a"/>
      </linearGradient>
      <linearGradient id="cc-facade">
        <stop stop-color="#1c2a81"/><stop offset=".7" stop-color="#130b42"/><stop offset="1" stop-color="#302478"/>
      </linearGradient>
      <linearGradient id="cc-window">
        <stop stop-color="#3880ff"/><stop offset=".32" stop-color="#ff6396"/><stop offset=".63" stop-color="#55ebff"/>
      </linearGradient>
      <linearGradient id="cc-cloud">
        <stop stop-color="#8c2dca" stop-opacity="0"/><stop offset=".44" stop-color="#ff71e9"/><stop offset=".62" stop-color="#fff7b2"/><stop offset="1" stop-color="#ff1289" stop-opacity="0"/>
      </linearGradient>
      <linearGradient id="cc-jet">
        <stop stop-color="#6a38ff" stop-opacity="0"/><stop offset=".7" stop-color="#22c3ff"/><stop offset="1" stop-color="white"/>
      </linearGradient>
      <linearGradient id="cc-shade" x2="0" y2="1">
        <stop stop-color="#03071e" stop-opacity="0"/><stop offset="1" stop-color="#06081f"/>
      </linearGradient>
      <clipPath id="cc-disc"><circle cx="525" cy="340" r="198"/></clipPath>
      <pattern id="cc-glass" width="27" height="45" patternUnits="userSpaceOnUse">
        <path d="M0 1h22M0 10h6m9 0h5M4 19h17M0 28h11m5 0h6M6 37h5" fill="none" stroke="#40caff" stroke-width="1.6" opacity=".55"/>
        <path d="M2 10h3M0 37h3M16 28h6" stroke="#f572ff" stroke-width="1.5"/>
      </pattern>
      <filter id="cc-bloom" x="-.25" y="-.25" width="1.5" height="1.5"><feGaussianBlur stdDeviation="4"/></filter>
      <g id="cc-arcology">
        <path d="M0 485V48L29 23V3L75 -17V485Z" fill="#0a0732"/>
        <path d="M0 485V51L30 24V485Z" fill="url(#cc-facade)"/>
        <path d="M10 485V65L22 54V485ZM33 20L70 2V473H33Z" fill="url(#cc-glass)"/>
        <path d="M-5 222V59L29 23V3L75 -17M31 23V311" fill="none" stroke="#fe3bb0" stroke-width="3"/>
        <path d="M73 -16V246M26 97V240M8 44L24 28" fill="none" stroke="#66d4ff" stroke-width="2"/>
        <path d="M37 66V39L68 28V55ZM37 85V69L68 59V77Z" fill="#b736a5"/>
        <path d="M38 54L69 43M40 59L70 49M38 80L70 71" stroke="#ffafa6" stroke-width="2.5"/>
        <path d="M45 -4v-52M54 -2v-25M63 -8v-34" stroke="#090b34" stroke-width="2"/>
        <circle cx="45" cy="-55" r="3" fill="#ff4597"/>
        <path d="M72 24V218" stroke="#00a6ff" filter="url(#cc-bloom)" stroke-width="12"/>
      </g>
      <g id="cc-pylon">
        <path d="M0 540V39L10 28H40L70 74V533Z" fill="#120f45"/>
        <path d="M0 540V39L10 28H40V521Z" fill="#07062c"/>
        <rect x="5" y="44" width="62" height="471" fill="url(#cc-glass)"/>
        <path d="M14 41V18H26V0H32V42Z" fill="#14153d"/>
        <path d="M2 220V37L11 28H40L70 74V258M26 38V0M35 44V133" stroke="#03fcff" stroke-width="2" fill="none"/>
        <path d="M0 171H72M0 180H72M0 189H72M7 250H60M7 257H60" stroke="#040627" stroke-width="8"/>
        <path d="M3 171H40L70 181M3 180H40L70 190M3 189H40L70 199" stroke="#4575ff" fill="none" stroke-width="3"/>
        <ellipse cx="22" cy="30" rx="52" ry="28" fill="url(#cc-cyan)"/>
      </g>
      <radialGradient id="cc-cyan">
        <stop stop-color="#bcfeff"/><stop offset=".1" stop-color="#18ebff"/><stop offset=".3" stop-color="#11aeff" stop-opacity=".52"/>
        <stop offset="1" stop-color="#1359ff" stop-opacity="0"/>
      </radialGradient>
      <pattern id="cc-water" patternUnits="userSpaceOnUse" height="39" width="144">
        <path d="M4 5h93M99 25h32M20 9h27M40 11h16M67 14h22M90 33h9M0 28h32M51 34h47" stroke="#7c33fe" opacity=".64" stroke-width=".9"/>
        <path d="M61 19h56M82 16h47M8 31h34" stroke="#ff2289" opacity=".62" stroke-width="1.2"/>
        <path d="M20 2h21M103 8h12M59 30H33" stroke="#05b8ff" opacity=".81" stroke-width="1.2"/>
      </pattern>
      <g id="cc-spire">
        <path d="M0 460V32L22 9H61V27H78V460Z" fill="url(#cc-facade)"/>
        <path d="M-7 460V92L13 70V460ZM22 18V0H54V460H22ZM55 7H65V455H55Z" fill="#08082d"/>
        <path d="M25 15H52V455H25ZM-4 95H10V460H-4Z" fill="url(#cc-glass)"/>
        <path d="M33 0V-52M44 0V-17M-7 103V67M71 25V-3" stroke="#130632" stroke-width="2"/>
        <path d="M-6 157V93L13 70M1 67V32L22 9H60M73 34V336" fill="none" stroke="#17cfff" stroke-width="1.5"/>
        <path d="M61 10V202M14 75V261M26 6H50M28 14H47M27 85H53M28 94H53" stroke="#fb4ebf" stroke-width="2"/>
        <path d="M5 66L16 54M5 74L16 62M5 58L16 46" stroke="#ffe4ef" stroke-width="1.7"/>
        <circle cy="-53" cx="33" r="2.3" fill="#ffa8c1"/>
      </g>
      <g id="cc-ship">
        <path d="M-164 10L2 -2L8 1Z" fill="url(#cc-jet)" opacity=".92"/>
        <path d="M-10 0L-3 -4L6 -4L20 -1L9 2L-4 2Z" fill="#06042c" stroke="#cb66ff" stroke-width=".6"/>
        <ellipse cx="-6" rx="18" ry="5" fill="url(#cc-glow)"/>
      </g>
    </defs>
    <rect width="1600" height="900" fill="url(#cc-sky)"/>
    <ellipse cx="532" cy="422" rx="530" ry="440" fill="url(#cc-dawn)"/>
    <path :d="stars" stroke="white" stroke-width="1.2" opacity=".54"/>
    <path d="M-50 390Q95 197 521 126T1380 242M128 370Q429 -10 1134 144" fill="none" stroke="#7ac8fa" stroke-width=".7" opacity=".38"/>
    <g class="dawn">
      <circle cx="525" cy="340" r="202" fill="#ff844a" opacity=".41" filter="url(#cc-bloom)"/>
      <g clip-path="url(#cc-disc)">
        <rect x="327" y="142" width="396" height="396" fill="url(#cc-star)"/>
        <path v-for="n in 12" :key="n" :d="'M320 '+(296+n*18)+'h410'" stroke="#9b1c91" :stroke-width="n*.93" :opacity=".23+n*.05"/>
      </g>
    </g>
    <g class="vapour" fill="url(#cc-cloud)" opacity=".51">
      <path d="M29 263L266 245L301 248L346 243L475 248L533 252L692 253L518 258L366 256L275 262Z"/>
      <path d="M404 335L697 327L736 324L849 318L982 326L1231 324L852 340Z"/>
      <path d="M89 308L281 300L343 305L475 304L330 309Z"/>
    </g>
    <use class="courier" href="#cc-ship" x="472" y="196"/>
    <use class="courier patrol" href="#cc-ship" x="699" y="270"/>
    <path d="M0 390L66 346L149 376L180 367L301 399L329 387L438 435L467 433L501 451L570 417L597 424L686 370L758 358L799 343L903 347L980 298L1020 300L1055 269L1120 310L1290 326L1350 382L1452 306L1600 340V590H0Z" fill="#7422a0" opacity=".65"/>
    <g v-for="(layer,i) in skylineLayers" :key="i">
      <path :d="layer.profile" :fill="['#8a2b99','#40188a','#181042'][i]"/>
      <path :d="layer.shadows" fill="#08042e" opacity=".41"/>
      <path :d="layer.edges" fill="none" stroke="url(#cc-window)" :opacity=".45+.2*i"/>
      <path v-for="(d,j) in layer.windows" :key="j" :d="d" :stroke="['#ffd286','#11f6ff','#ff5cbd'][j]" stroke-width="1.7" opacity=".64"/>
    </g>
    <g transform="translate(374 195)">
      <path d="M-28 370L-21 146L-7 127L-2 -30L5 110L20 145L28 370Z" fill="#0c144e"/>
      <path d="M-11 358L-9 124L3 112L14 155L22 358Z" fill="#5827a9"/>
      <path d="M-20 181V145L-8 128M-12 363L-7 157M-3 66L-1 127L8 146L14 365" stroke="#2edbff" stroke-width="2" fill="none"/>
      <ellipse cy="97" rx="37" ry="7" fill="#21104d" stroke="#fc7db8" stroke-width="3"/>
      <ellipse cy="97" rx="49" ry="9" fill="none" stroke="#fff" opacity=".82"/>
      <path d="M-4 -31V31" stroke="#ffe2ac" stroke-width="1.5"/>
      <circle cx="-3" cy="-31" r="20" fill="url(#cc-glow)" class="aerial"/>
    </g>
    <use href="#cc-arcology" transform="translate(242 234) scale(.95)"/>
    <use href="#cc-arcology" transform="translate(1030 222) scale(-1.3 1.3)"/>
    <use href="#cc-arcology" transform="translate(674 318) scale(-.66 .66)"/>
    <use href="#cc-pylon" transform="translate(724 183) scale(.89)"/>
    <use href="#cc-pylon" transform="translate(81 113) scale(-1.26 1.26)"/>
    <use href="#cc-pylon" transform="translate(323 309) scale(.64)"/>
    <use v-for="([x,y,s],i) in towers" :key="i" href="#cc-spire" :transform="'translate('+x+' '+y+') scale('+s+')'"/>
    <ellipse cx="220" cy="429" rx="206" ry="108" fill="url(#cc-cyan)" opacity=".11"/>
    <ellipse cx="571" cy="489" rx="226" ry="87" fill="url(#cc-glow)" opacity=".43"/>
    <path d="M0 490H98L135 515H240L261 533H346L375 576H394V603H0Z M768 550L815 532H931L1033 531V600H768Z" fill="#070723"/>
    <path d="M0 490H98L135 515H240L261 533H346L375 576H394V603H0Z M768 550L815 532H931L1033 531V600H768Z" fill="url(#cc-glass)"/>
    <path d="M0 490H98L135 515H240L261 533H346L375 576H394 M768 550L815 532H931L1033 531" fill="none" stroke="#ff4da8" stroke-width="2"/>
    <rect y="475" width="1600" height="160" fill="url(#cc-shade)"/>
    <path d="M-10 458Q432 545 858 494L1600 522" fill="none" stroke="#040729" stroke-width="10"/>
    <path class="rail" d="M-10 458Q432 545 858 494L1600 522" fill="none" stroke="#22ebff" stroke-width="2"/>
    <rect y="612" width="1600" height="292" fill="#050824"/>
    <ellipse cx="142" cy="610" rx="490" ry="106" fill="url(#cc-cyan)" opacity=".25"/>
    <rect y="582" width="1600" height="318" fill="url(#cc-water)" opacity=".79"/>
    <rect y="595" width="1600" height="114" fill="url(#cc-shade)"/>
    <path d="M0 588H428M875 587H1210" stroke="#20c9ff" opacity=".57" stroke-width="2"/>
    <path :d="road(-1.3,1.3)" fill="url(#cc-highway)"/>
    <path :d="road(-1.29,-1.24)" fill="#ea1d84"/>
    <path :d="road(1.29,1.24)" fill="#2e57e6"/>
    <path :d="lane(-1.3)" stroke="#ffe0f2" stroke-width="2" fill="none"/>
    <path :d="lane(1.3)" stroke="#33f7ff" stroke-width="2" fill="none"/>
    <g filter="url(#cc-bloom)" opacity=".87">
      <path v-for="item in lanes" :key="item.path" :d="item.stripe" :fill="item.color"/>
    </g>
    <g v-for="item in lanes" :key="item.path" :class="{ outbound:item.reverse }" :style="{ '--speed':item.speed, '--phase':item.phase }">
      <path :d="item.stripe" :fill="item.color" opacity=".74"/>
      <path :d="item.path" fill="none" :stroke="item.color" stroke-width="2"/>
      <path :d="item.path" class="trail" fill="none" :stroke="item.color" opacity=".4" stroke-width="8"/>
      <path :d="item.path" class="trail" fill="none" stroke="#fff" stroke-width="2.7"/>
    </g>
    <path :d="road(-.31,-.28)" fill="#ffd0bb" opacity=".71"/>
    <path :d="lane(.74)" stroke="#f8ffab" stroke-width="2" fill="none" opacity=".78"/>
    <ellipse cx="535" cy="517" rx="179" ry="95" fill="url(#cc-glow)"/>
    <ellipse cx="535" cy="517" rx="409" ry="7" fill="url(#cc-glow)"/>
    <rect width="1600" height="900" fill="url(#cc-night)"/>
    <rect y="710" width="1600" height="190" fill="url(#cc-shade)" opacity=".58"/>
  </svg>
</template>

<style scoped>
.night-drive { display:block; width:100%; height:100%; overflow:hidden; pointer-events:none }
.dawn { animation:solar 8s ease-in-out infinite alternate }
.vapour { animation:flow 16s ease-in-out alternate infinite }
.courier { animation:fly 9s linear infinite; animation-delay:-3s }
.patrol { animation-delay:-6s; animation-duration:13s }
.aerial { animation:glow 2.3s ease-in-out infinite alternate }
.rail { stroke-dasharray:110 380; animation:run 1.4s linear infinite }
.trail { stroke-dasharray:96 67 17 101 59 150; animation:run var(--speed) var(--phase) linear infinite }
.outbound .trail { animation-direction:reverse }
.paused * { animation-play-state:paused }
@keyframes solar { to { transform: translateY(-16px) } }
@keyframes flow { to { transform: translateX(67px) } }
@keyframes fly { from { transform:translate(-770px,70px) } to { transform:translate(1440px,-142px) } }
@keyframes glow { to { opacity:.25 } }
@keyframes run { to { stroke-dashoffset:-490 } }
</style>
