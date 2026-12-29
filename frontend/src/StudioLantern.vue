<script setup>
import { createSeededRandom } from 'animejs/utils'

defineProps({ paused: Boolean })
const random = createSeededRandom(923)
const stars = Array.from({ length: 190 }, () => 'M' + random(0,1600) + ' ' + random(20,615) + 'h.5').join('')
const tiles = Array.from({ length: 25 }, (_, n) => {
  const a = n / 25
  return 'M' + a * 38 + ' -53Q' + a * 72 + ' -20 ' + a * 151 + ' ' + (-5 - 12 * a ** 4)
}).join('')
const ripples = Array.from({ length: 130 }, () => {
  const y = random(720,920), x = random(0,1600)
  return 'M' + x + ' ' + y + 'l' + random(10,125) + ' -1'
}).join('')
const glitter = Array.from({ length: 90 }, () => {
  const y = random(715,920), x = random(0,1) ? random(375,585) : random(655,758)
  return 'M' + x + ' ' + y + 'h' + random(2,39)
}).join('')

function lantern(x,y,scale) {
  const seconds = Math.round(32 / Math.sqrt(scale))
  const start = scale > .55 ? 1010 : 735
  return {
    x,
    scale,
    style: {
      '--lift': start + 'px',
      '--speed': seconds + 's',
      '--delay': -(start - y) / (start + 120) * seconds + 's',
      '--sway': random(-12,12) + 'deg'
    }
  }
}
const distant = Array.from({ length: 52 }, () => lantern(random(24,1590),random(20,671),random(.065,.23,3)))
const floating = [[45,268,.37],[225,524,.46],[310,182,.38],[320,390,.28],[635,422,.31],[783,163,.51],
  [783,360,.34],[954,412,.44],[1144,445,.3],[1391,170,.48],[1535,591,.5],[154,417,1.49],
  [305,665,.76],[820,541,1.5],[980,231,.78],[1525,379,1.16]].map(args => lantern(...args))

function ridge(peaks) {
  const points = Array.from({ length: 501 }, (_, i) => {
    const x = i * 3.2
    const edge = peaks.findIndex(p => p[0] > x)
    if (edge < 0) return peaks.at(-1)
    const [left, y] = peaks[edge - 1], [right, z] = peaks[edge]
    const height = y + (z - y) * (x - left) / (right - left)
    return [Math.round(x), Math.round(height + 9 * Math.sin(i * .35) + 6 * Math.cos(i * .71) + random(-4, 4))]
  })
  return 'M'+points.join(' ')+'V716H0Z'
}
const ranges = [
  ridge([[0,390],[77,335],[95,370],[123,362],[182,453],[204,436],[249,532],[310,455],[408,510],[540,533],[614,482],[662,511],[693,464],[722,478],[777,375],[793,391],[820,360],[893,460],[914,439],[964,381],[1011,425],[1063,365],[1177,501],[1234,448],[1315,501],[1460,386],[1512,412],[1600,315]]),
  ridge([[0,400],[95,475],[117,453],[148,510],[192,490],[227,548],[278,520],[347,582],[540,590],[701,497],[738,551],[796,454],[852,563],[927,447],[970,507],[1050,492],[1122,536],[1220,492],[1288,538],[1450,451],[1538,392],[1600,414]]),
  ridge([[0,490],[77,562],[101,542],[187,605],[240,576],[354,636],[616,611],[703,556],[741,593],[841,498],[934,565],[978,501],[1065,551],[1198,585],[1201,512],[1364,556],[1600,400]])
]
const blossoms = ['#561829','#95243b','#dd3f49','#ff8767'].map((color,i) => ({
  color, petals: Array.from({length: 15-i*2},() => {
    const x=random(-43,43), y=random(-24,18), r=random(3,8)
    return 'M'+x+' '+y+'q'+(-r*2)+' '+(-r)+' 0 '+(-r)+'q0 '+(-2*r)+' '+r+' 0q'+(2*r)+' '+(-r)+' '+r+' '+r+'q'+r+' '+(2*r)+' '+(-r)+' '+r+'q'+(-2*r)+' '+r+' '+(-r)+' '+(-r)
  }).join('')
}))
const branchTips = [[30,36,1.45],[102,65,1.08],[139,23,1],[224,82,.9],[273,48,.75],[215,138,.7],[338,90,.55],[66,157,1],[83,215,.7]]
const petals = Array.from({length: 19},(_,i)=>({
  x: random(-80,834), size: random(.28,1.1,2), delay: -i + 's', speed:random(10,20)+'s'
}))
const waterCuts = Array.from({length: 52},(_,i)=> 'M'+ random(-300,1230)+' '+(710+4*i)+'h'+random(240,960)).join('')
</script>

<template>
  <svg class="lantern-night" :class="{ paused }" viewBox="0 0 1600 900" preserveAspectRatio="xMinYMid slice" aria-hidden="true">
    <defs>
      <linearGradient id="lt-sky" x2="0" y2="1">
        <stop stop-color="#160d28"/><stop offset=".26" stop-color="#491634"/>
        <stop offset=".52" stop-color="#ad2e3e"/><stop offset=".82" stop-color="#f06d4d"/><stop offset="1" stop-color="#feb577"/>
      </linearGradient>
      <radialGradient id="lt-dusk">
        <stop stop-color="#ffd47a"/><stop offset=".34" stop-color="#ff9347" stop-opacity=".87"/>
        <stop offset=".62" stop-color="#ff442b" stop-opacity=".4"/><stop offset="1" stop-color="#ff2157" stop-opacity="0"/>
      </radialGradient>
      <radialGradient id="lt-moon" cx=".39" cy=".28" r=".78">
        <stop stop-color="#fffde9"/><stop offset=".68" stop-color="#ffdf8e"/><stop offset=".97" stop-color="#ff9c56"/>
        <stop offset="1" stop-color="#ffdf7f"/>
      </radialGradient>
      <linearGradient id="lt-edge">
        <stop stop-color="#160d29" stop-opacity=".18"/><stop offset=".32" stop-color="#21122b" stop-opacity="0"/>
        <stop offset=".56" stop-color="#24102c" stop-opacity=".12"/><stop offset="1" stop-color="#120a22" stop-opacity=".89"/>
      </linearGradient>
      <linearGradient id="lt-water" x2="0" y2="1">
        <stop stop-color="#bf4458"/><stop offset=".18" stop-color="#79203f"/><stop offset=".75" stop-color="#28132f"/><stop offset="1" stop-color="#100e25"/>
      </linearGradient>
      <linearGradient id="lt-haze">
        <stop stop-color="#ffb760" stop-opacity="0"/><stop offset=".43" stop-color="#ffb760" stop-opacity=".5"/><stop offset="1" stop-color="#ffc98e" stop-opacity="0"/>
      </linearGradient>
      <linearGradient id="lt-roof" x2="0" y2="1">
        <stop stop-color="#a2463f"/><stop offset=".09" stop-color="#5d2637"/><stop offset=".45" stop-color="#2a122a"/>
        <stop offset=".9" stop-color="#180e26"/><stop offset="1" stop-color="#5c1726"/>
      </linearGradient>
      <linearGradient id="lt-window" x2="0" y2="1">
        <stop stop-color="#9c1a1d"/><stop offset=".18" stop-color="#ed5424"/><stop offset=".54" stop-color="#ffc350"/>
        <stop offset=".88" stop-color="#ff862f"/><stop offset="1" stop-color="#ce301d"/>
      </linearGradient>
      <pattern id="lt-panels" width="31" height="64" patternUnits="userSpaceOnUse" x="-15.5">
        <rect width="31" height="64" fill="url(#lt-window)"/>
        <path d="M3 0V64M28 0V64M0 9H31M0 54H31" stroke="#78142a" stroke-width="1.25"/>
        <path d="M9 8V54M15 8V54M21 8V54M0 17H31M0 40H31M0 46H31" stroke="#8d2b26" fill="none" opacity=".72"/>
        <path d="M0 0V64M31 0V64" stroke="#451329" stroke-width="6"/>
      </pattern>
      <pattern id="lt-rail" width="16" height="12" patternUnits="userSpaceOnUse">
        <path d="M1 12V0H15V12M4 12V4H12V12" stroke="#f68136" fill="none" stroke-width="1.5"/>
      </pattern>
      <radialGradient id="lt-lamp">
        <stop stop-color="#ffffad"/><stop offset=".27" stop-color="#ffb523"/><stop offset=".55" stop-color="#ff6717" stop-opacity=".47"/>
        <stop offset="1" stop-color="#ff3715" stop-opacity="0"/>
      </radialGradient>
      <radialGradient id="lt-paper" cx=".43" cy=".88" r=".88">
        <stop stop-color="#fffeaa"/><stop offset=".27" stop-color="#ffd141"/><stop offset=".55" stop-color="#ff7b17"/>
        <stop offset=".88" stop-color="#ed3810"/><stop offset="1" stop-color="#ad1221"/>
      </radialGradient>
      <g id="lt-ball">
        <circle r="24" fill="url(#lt-lamp)" opacity=".66"/>
        <path d="M0 -19V19" stroke="#a33a22" stroke-width="2"/>
        <ellipse rx="6" ry="8" fill="url(#lt-window)" stroke="#ffbd59"/>
        <path d="M-3 -7H3M-3 7H3" stroke="#9b3222" stroke-width="2"/>
      </g>
      <g id="lt-lantern">
        <circle r="94" fill="url(#lt-lamp)" opacity=".56"/>
        <path d="M-31 -27Q-31 -36 -24 -37Q2 -41 25 -37Q31 -36 31 -27L22 29Q9 40 -22 29Z" fill="url(#lt-paper)" stroke="#fe7831"/>
        <path d="M-31 -27L-21 -34L-14 31L-22 29Z" fill="#8d050e" opacity=".2"/>
        <path d="M31 -27L18 -33L12 33L22 29Z" fill="#7c001a" opacity=".32"/>
        <path d="M-29 -30Q0 -37 29 -30Q27 -45 -25 -37Z" fill="#ffac2e" opacity=".42"/>
        <path d="M-19 -33L-13 31M18 -33L12 31M-4 -34L-4 32M-27 -8Q0 -14 27 -8M-25 14Q0 9 25 14" fill="none" stroke="#a61b18" stroke-opacity=".28"/>
        <path d="M-26 -34Q-10 -37 15 -36L-11 -34L-17 -32L-13 10L-21 -31Z" fill="#ffbc34" opacity=".58"/>
        <ellipse cy="29" rx="22" ry="5" fill="#7c1420" stroke="#ffce44" stroke-width="1.6"/>
        <ellipse cy="28" rx="18" ry="3" fill="#ffc537"/>
        <circle cy="25" r="19" fill="url(#lt-lamp)"/>
        <path d="M-3 29Q-6 26 1 14Q2 18 4 26Q3 31 -3 29" fill="#fffdd0"/>
      </g>
      <g id="lt-half">
        <path d="M0 -50H38Q66 -17 107 -14Q150 -12 163 -37Q160 -13 141 -6L128 -3L109 12H0" fill="#210d20"/>
        <path d="M0 -55H38Q69 -17 106 -17Q139 -15 164 -38Q156 -13 130 -9Q87 -1 0 -4" fill="url(#lt-roof)" stroke="#ffbd6c" stroke-width="1.4"/>
        <path :d="tiles" stroke="#a9482e" stroke-width=".9" fill="none"/>
        <path d="M0 -6Q130 -1 152 -22L143 -8Q111 5 0 2Z" fill="#270e1a"/>
        <path d="M0 -5Q119 -1 150 -21M0 1Q112 2 148 -14" stroke="#ffad4b" stroke-width="1.8" fill="none"/>
        <path d="M0 -2Q115 1 149 -17" stroke="#e06b29" stroke-dasharray="2 3" stroke-width="2.1" fill="none"/>
        <path d="M0 -56H36Q49 -54 49 -65Q56 -58 46 -53Q85 -14 126 -21L110 -25Q149 -17 160 -42L164 -33L161 -43L170 -57Q153 -25 117 -30L133 -25Q83 -21 56 -54L58 -72L38 -61H0" fill="#2e1320" stroke="#ffb962" stroke-width="1"/>
        <path d="M0 6H98L108 2L113 8L121 3M11 6L17 15L23 7L30 13L35 6L45 16L57 6L66 14L71 6L78 12L87 6" stroke="#c3522a" stroke-width="3" fill="none"/>
        <path d="M130 -3V15" stroke="#67311e" stroke-width="1.8"/>
        <use href="#lt-ball" x="130" y="19"/>
      </g>
      <g id="lt-floor">
        <path d="M-106 0H106L87 23V65H-87V23Z" fill="#301122"/>
        <rect x="-81" y="14" width="162" height="45" fill="url(#lt-panels)"/>
        <path d="M-81 15H81M-89 49H89M-97 64H97" stroke="#ff9b45" stroke-width="2"/>
        <rect x="-95" y="48" width="190" height="14" fill="#511225"/>
        <rect x="-95" y="48" width="190" height="12" fill="url(#lt-rail)"/>
        <path d="M-88 10V62M88 10V62M-43 8V62M43 8V62" stroke="#431322" stroke-width="7"/>
        <path d="M-87 11V59M87 11V59M-42 10V59M42 10V59" stroke="#d14b26" stroke-width="1.4"/>
        <use href="#lt-half"/>
        <use href="#lt-half" transform="scale(-1 1)"/>
        <use href="#lt-ball" x="-85" y="28"/><use href="#lt-ball" x="85" y="28"/>
      </g>
      <g id="lt-tower">
        <path d="M0 -142L7 -91L55 -29H-55L-7 -91Z" fill="#2d1023" stroke="#ffd566" stroke-width="1"/>
        <path d="M0 -100V-60M0 -95L-25 -59M0 -95L25 -59" stroke="#e2713a" stroke-width="2"/>
        <circle cy="-104" r="5" fill="#3c0d1f" stroke="#ffba45"/>
        <use href="#lt-floor" transform="scale(.58 1)"/>
        <use href="#lt-floor" transform="translate(0 84) scale(.72 .85)"/>
        <use href="#lt-floor" transform="translate(0 180) scale(.85 .95)"/>
        <use href="#lt-floor" transform="translate(0 286) scale(1.22 1.1)"/>
      </g>
      <g id="lt-town">
        <path d="M0 692V650L70 645L132 656L208 629L322 624L355 620H583L691 671L777 654L841 663L927 627L1073 648Q1267 646 1600 595V712H0Z" fill="#280f28"/>
        <use href="#lt-tower" transform="translate(949 543) scale(.37)"/>
        <use href="#lt-tower" transform="translate(1400 475) scale(.56)"/>
        <use href="#lt-floor" transform="translate(65 634) scale(.75)"/>
        <use href="#lt-floor" transform="translate(150 632) scale(.64)"/>
        <use href="#lt-floor" transform="translate(807 660) scale(.67)"/>
        <use href="#lt-floor" transform="translate(1055 635) scale(.95)"/>
        <use href="#lt-floor" transform="translate(1232 633) scale(.9)"/>
        <use href="#lt-floor" transform="translate(1520 611) scale(1.2)"/>
        <use href="#lt-tower" transform="translate(453 312)"/>
        <use href="#lt-floor" transform="translate(228 637) scale(.8)"/>
        <use href="#lt-floor" transform="translate(648 640) scale(.72)"/>
        <path d="M0 679H635V712H0Z" fill="#1f0b22"/>
        <path d="M0 679H635M0 688H635M0 701H635" fill="none" stroke="#a52e22" stroke-width="2"/>
        <path d="M331 707L360 663H540L570 707Z" fill="#702332" stroke="#ff902e" stroke-width="3"/>
        <path d="M345 703H554M352 694H548M356 684H544M362 676H538" fill="none" stroke="#ff8e3c" stroke-width="2"/>
        <path d="M630 708Q727 568 860 708H814Q732 621 671 708Z" fill="#411027" stroke="#e06433" stroke-width="2"/>
        <path d="M630 696Q727 556 860 696" fill="none" stroke="#ffc955" stroke-width="10" stroke-dasharray="2 10"/>
        <path d="M630 690Q727 550 860 690" fill="none" stroke="#f49744" stroke-width="3"/>
      </g>
      <linearGradient id="lt-fade" x2="0" y2="1">
        <stop stop-color="#ffb541" stop-opacity=".4"/>
        <stop offset=".22" stop-color="#ff5634" stop-opacity=".09"/>
        <stop offset=".63" stop-color="#270c30" stop-opacity=".5"/>
        <stop offset="1" stop-color="#170b24" stop-opacity=".94"/>
      </linearGradient>
      <filter id="lt-wave" filterUnits="userSpaceOnUse" x="0" y="707" width="1600" height="193">
        <feTurbulence type="fractalNoise" baseFrequency=".013 .48" numOctaves="1" result="noise"/>
        <feDisplacementMap in="SourceGraphic" in2="noise" scale="19" xChannelSelector="R" yChannelSelector="G"/>
      </filter>
      <radialGradient id="lt-gold">
        <stop stop-color="#ffca62" stop-opacity=".46"/><stop offset=".42" stop-color="#fa4f17" stop-opacity=".34"/><stop offset="1" stop-color="#ff151a" stop-opacity="0"/>
      </radialGradient>
      <g id="lt-flowers">
        <path v-for="cluster in blossoms" :key="cluster.color" :fill="cluster.color" :d="cluster.petals"/>
      </g>
      <g id="lt-branch">
        <path d="M-28 1Q46 93 96 94Q159 99 198 120L245 121L205 127L181 120L204 157L153 113L92 107L52 93L81 174L102 215L76 195L66 158L35 114L29 92L-12 75Z" fill="#170e22"/>
        <path d="M84 103L110 83L146 32M100 95L189 83L227 85L283 51M189 83L278 96L306 79L339 97M54 105L92 125L71 155" stroke="#1a0c20" fill="none" stroke-width="5"/>
        <use v-for="[x,y,k] in branchTips" :key="x" href="#lt-flowers" :transform="'translate('+x+' '+y+') scale('+k+')'"/>
      </g>
      <path id="lt-bird" d="M-15 -8Q-3 -7 1 1Q6 -2 16 -4Q7 -4 0 5Q-6 -5 -15 -8Z" fill="#842028"/>
    </defs>

    <rect width="1600" height="720" fill="url(#lt-sky)"/>
    <ellipse cx="515" cy="416" rx="600" ry="510" fill="url(#lt-dusk)"/>
    <path :d="stars" stroke="#ffc97d" stroke-linecap="round" stroke-width="1.6"/>
    <circle cx="547" cy="352" r="225" fill="url(#lt-moon)" stroke="#ffd799" stroke-width="1.6"/>
    <circle cx="547" cy="352" r="232" stroke="#ffdb83" fill="none" stroke-opacity=".38"/>
    <g class="birds">
      <use href="#lt-bird" transform="translate(611 238) scale(.64)"/>
      <use href="#lt-bird" transform="translate(660 245) rotate(-11) scale(.91)"/>
      <use href="#lt-bird" transform="translate(638 265) rotate(15) scale(.55)"/>
      <use href="#lt-bird" transform="translate(681 274) rotate(-8) scale(.35)"/>
    </g>
    <path class="cloud" d="M10 320Q380 330 474 292Q390 322 412 332Q308 344 10 320M460 392Q566 380 623 356Q650 324 711 343Q831 291 1034 322Q795 300 696 355Q580 388 812 380Q610 410 460 392" fill="url(#lt-haze)"/>
    <path :d="ranges[0]" fill="#aa4053" opacity=".65"/>
    <ellipse cx="588" cy="530" rx="505" ry="128" fill="url(#lt-gold)"/>
    <path :d="ranges[1]" fill="#791d42" opacity=".83"/>
    <path d="M0 547Q253 517 333 552L233 566Q629 524 736 505Q862 481 1058 490Q787 508 707 552Q343 626 0 547" fill="url(#lt-haze)"/>
    <path :d="ranges[2]" fill="#461530"/>
    <ellipse cx="463" cy="618" rx="490" ry="133" fill="url(#lt-dusk)" opacity=".72"/>
    <g v-for="(lamp,i) in distant" :key="i" :transform="'translate('+lamp.x+' 0)'">
      <g class="rise" :style="lamp.style"><use href="#lt-lantern" :transform="'scale('+lamp.scale+')'"/></g>
    </g>
    <use href="#lt-town"/>
    <ellipse cx="453" cy="638" rx="188" ry="41" fill="url(#lt-gold)"/>
    <ellipse cx="174" cy="652" rx="150" ry="50" fill="url(#lt-gold)"/>
    <ellipse cx="984" cy="649" rx="360" ry="58" fill="url(#lt-gold)"/>
    <ellipse cx="453" cy="540" rx="112" ry="41" fill="url(#lt-gold)"/>
    <ellipse cx="453" cy="450" rx="95" ry="32" fill="url(#lt-gold)"/>
    <ellipse cx="453" cy="341" rx="77" ry="22" fill="url(#lt-gold)"/>
    <rect y="706" width="1600" height="194" fill="url(#lt-water)"/>
    <g filter="url(#lt-wave)"><use href="#lt-town" transform="translate(0 1294) scale(1 -.83)" opacity=".68"/></g>
    <path :d="waterCuts" stroke="#791c32" stroke-width="2" opacity=".53"/>
    <ellipse cx="457" cy="768" rx="154" ry="82" fill="url(#lt-gold)"/>
    <rect y="706" width="1600" height="194" fill="url(#lt-fade)"/>
    <path :d="ripples" stroke="#160d27" stroke-width="3" opacity=".52"/>
    <path :d="glitter" stroke="#ffb23c" stroke-width="2" class="glitter"/>
    <path :d="glitter" stroke="#ff9334" stroke-width="1.3" class="glitter trail"/>
    <use href="#lt-branch" transform="translate(-22 -13) rotate(7)" opacity=".77"/>
    <use href="#lt-branch" transform="translate(-75 1060) rotate(-63) scale(1.47)" opacity=".58"/>
    <use href="#lt-branch" transform="translate(1615 -16) scale(-1.48 1.64)" opacity=".65"/>
    <rect width="1600" height="900" fill="url(#lt-edge)"/>
    <g v-for="lamp in floating" :key="lamp.x" :transform="'translate('+lamp.x+' 0)'">
      <g class="rise" :style="lamp.style"><use href="#lt-lantern" :transform="'scale('+lamp.scale+')'"/></g>
    </g>
    <g v-for="(petal,i) in petals" :key="'petal'+i" :transform="'translate('+petal.x+' 0)'">
      <path class="petal" d="M-8 1Q1 -6 10 -2Q3 3 -8 1Z" fill="#ff9b88" :style="{ animationDelay:petal.delay,animationDuration:petal.speed,scale:petal.size }"/>
    </g>
  </svg>
</template>

<style scoped>
.lantern-night {width:100%;height:100%;display:block}
.rise {animation:ascend var(--speed) linear var(--delay) infinite}
.cloud {animation:mist 20s ease-in-out infinite alternate}
.glitter {animation:ripple 2.5s ease-in-out infinite alternate both}
.glitter.trail {animation-delay:-1.9s;animation-duration:2.9s}
@keyframes ascend {
  0% {opacity:0;transform:translate(10px,var(--lift)) rotate(-4deg)}
  10% {opacity:1}
  50% {transform:translate(-15px,calc(var(--lift) * .5 - 60px)) rotate(var(--sway))}
  85% {opacity:1}
  100% {opacity:0;transform:translate(29px,-120px) rotate(7deg)}
}
@keyframes ripple {from{transform:translate(-7px,0);opacity:.24}to{transform:translate(12px,2px);opacity:.82}}
@keyframes mist {to{transform:translateX(75px)}}
.birds {animation:glide 15s ease-in-out alternate infinite}
.petal {animation:flurry 14s linear infinite}
@keyframes glide {from{transform:translate(-38px,24px)}to{transform:translate(62px,-16px)}}
@keyframes flurry {
  0% {opacity:0;transform:translate(0,-60px) rotate(6deg)}
  28% {opacity:.71;transform:translate(55px,232px) rotate(194deg)}
  60% {opacity:.4;transform:translate(33px,538px) rotate(361deg)}
  100% {opacity:0;transform:translate(182px,918px) rotate(725deg)}
}
.paused * {animation-play-state:paused}
@media (prefers-reduced-motion:reduce) {.lantern-night * {animation-play-state:paused}}
</style>
