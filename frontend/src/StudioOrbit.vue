<script setup>
defineProps({ brand: String })

const rx = 410, ry = 135
function strip(count, y, height, space) {
  const point = (a, d) => [Math.round(rx * Math.cos(a) * 10) / 10, Math.round((ry * Math.sin(a) + d) * 10) / 10]
  return Array.from({ length: count }, (_, i) => {
    const start = (i + space / 2) * Math.PI / count
    const end = (i + 1 - space / 2) * Math.PI / count
    return 'M' + point(start, y) + 'A410 135 0 0 1 ' + point(end, y) + 'v' + height +
      'A410 135 0 0 0 ' + point(start, y + height) + 'Z'
  }).join('')
}
const frames = strip(12, -29, 58, .045)
const holes = strip(96, -39, 6, .44)
const stars = Array.from({ length: 80 }, (_, i) => ({
  cx: 450 + Math.cos(i * 19.31) * (240 + i % 4 * 44),
  cy: 440 + Math.sin(i * 19.31) * (240 + i % 4 * 44),
  r: .65 + (i * 13 % 17) / 15, opacity: .23 + (i * 5 % 7) / 11
}))
</script>

<template>
  <svg class="cinema-orbit" viewBox="0 0 900 900" aria-hidden="true">
    <defs>
      <radialGradient id="os-atmosphere">
        <stop offset=".46" stop-color="#7240fa" stop-opacity=".42" />
        <stop offset=".63" stop-color="#7432fa" stop-opacity=".58" />
        <stop offset=".75" stop-color="#5142d9" stop-opacity=".22" />
        <stop offset="1" stop-color="#5a1bc5" stop-opacity="0" />
      </radialGradient>
      <radialGradient id="os-world" cx=".56" cy=".64" r=".64">
        <stop stop-color="#070719" />
        <stop offset=".53" stop-color="#0e102c" />
        <stop offset=".73" stop-color="#1d1654" />
        <stop offset=".85" stop-color="#402994" />
        <stop offset=".95" stop-color="#7651e8" />
        <stop offset="1" stop-color="#d1afff" />
      </radialGradient>
      <radialGradient id="os-tint" cx=".88" cy=".28" r=".66">
        <stop stop-color="#172e60" stop-opacity=".65" />
        <stop offset="1" stop-color="#091530" stop-opacity="0" />
      </radialGradient>
      <linearGradient id="os-limb" x1="0" y1=".2" x2=".84" y2="1">
        <stop stop-color="#b787ff" /><stop offset=".17" stop-color="#fff8ff" />
        <stop offset=".37" stop-color="#9e85ff" /><stop offset=".7" stop-color="#402e97" />
        <stop offset="1" stop-color="#88cfff" />
      </linearGradient>
      <linearGradient id="os-band">
        <stop stop-color="#ffb8f0" /><stop offset=".11" stop-color="#9e54e2" />
        <stop offset=".32" stop-color="#472998" /><stop offset=".58" stop-color="#311788" />
        <stop offset=".81" stop-color="#4247d4" /><stop offset=".93" stop-color="#466df0" />
        <stop offset="1" stop-color="#a0ffff" />
      </linearGradient>
      <linearGradient id="os-rim">
        <stop stop-color="#f59be9" /><stop offset=".15" stop-color="#fff0fb" />
        <stop offset=".38" stop-color="#a581ff" /><stop offset=".54" stop-color="#7042ed" />
        <stop offset=".73" stop-color="#bdb9ff" /><stop offset=".84" stop-color="#edffff" />
        <stop offset="1" stop-color="#4096f5" />
      </linearGradient>
      <linearGradient id="os-reflect" x1="0" x2="1" y1=".5" y2=".3">
        <stop stop-color="#ec9fff" /><stop offset=".16" stop-color="#551480" />
        <stop offset=".32" stop-color="#261452" /><stop offset=".5" stop-color="#0b0a2d" />
        <stop offset=".74" stop-color="#160b51" /><stop offset=".92" stop-color="#11339f" />
        <stop offset="1" stop-color="#84feff" />
      </linearGradient>
      <radialGradient id="os-glow">
        <stop stop-color="#fff" /><stop offset=".06" stop-color="#ffecff" />
        <stop offset=".17" stop-color="#d1acff" stop-opacity=".93" />
        <stop offset=".47" stop-color="#a660ff" stop-opacity=".4" />
        <stop offset="1" stop-color="#8d48ff" stop-opacity="0" />
      </radialGradient>
      <radialGradient id="os-dawn" cx=".385" cy=".97" r=".66">
        <stop stop-color="#ffba8a" />
        <stop offset=".17" stop-color="#e65fa6" />
        <stop offset=".48" stop-color="#7041ce" />
        <stop offset="1" stop-color="#273799" />
      </radialGradient>
      <clipPath id="os-gate"><use href="#os-frame" /></clipPath>
      <linearGradient id="os-silver" x1="0" y1="0" x2=".12" y2="1">
        <stop stop-color="white" /><stop offset=".61" stop-color="#f2edff" /><stop offset="1" stop-color="#bfb3fd" />
      </linearGradient>
      <filter id="os-aura" x="-.3" y="-.45" width="1.6" height="1.9"><feGaussianBlur stdDeviation="14" /></filter>
      <filter id="os-blur" x="-.2" y="-.25" width="1.4" height="1.5"><feGaussianBlur stdDeviation="3" /></filter>
      <path id="os-arc" d="M-410 0a410 135 0 0 0 820 0" fill="none" />
      <path id="os-frame" :d="frames" />
      <path id="os-holes" :d="holes" />
      <g id="os-strip">
        <path d="M-410 -43a410 135 0 0 0 820 0v86a410 135 0 0 1 -820 0Z" fill="url(#os-band)" />
        <use href="#os-frame" fill="url(#os-reflect)" stroke="#c097fd" stroke-opacity=".64" />
        <use href="#os-holes" fill="url(#os-rim)" />
        <use href="#os-holes" y="72" fill="url(#os-rim)" />
        <g stroke="url(#os-rim)" stroke-width="2">
          <use href="#os-arc" y="-43" /><use href="#os-arc" y="43" />
        </g>
      </g>
      <g id="os-star" fill="#f5f4ff">
        <circle r="56" fill="url(#os-glow)" />
        <path d="M0-26C1-3 2-2 25 0 2 1 1 3 0 26-1 3-2 1-25 0-2-2-1-3 0-26Z" />
      </g>
    </defs>
    <circle cx="450" cy="438" r="402" fill="url(#os-atmosphere)" />
    <g fill="#eae6ff">
      <circle v-for="(star, i) in stars" :key="i" v-bind="star" />
    </g>
    <g class="reel" data-part="strip">
      <g transform="translate(450 465) rotate(-18)">
        <g class="tilt">
          <g fill="none" stroke="url(#os-rim)" stroke-opacity=".45">
            <ellipse rx="451" ry="201" /><ellipse rx="412" ry="79" />
          </g>
          <use href="#os-strip" transform="scale(1 -1)" opacity=".64" />
        </g>
      </g>
    </g>
    <g class="eclipse" data-part="core">
      <circle cx="450" cy="438" r="249" fill="url(#os-world)" stroke="url(#os-limb)" stroke-width="25" filter="url(#os-aura)" />
      <circle cx="450" cy="438" r="252" fill="url(#os-world)" stroke="url(#os-limb)" stroke-width="4" />
      <circle cx="450" cy="438" r="250" fill="url(#os-tint)" />
      <circle cx="450" cy="438" r="254" fill="none" stroke="url(#os-limb)" stroke-width="6" filter="url(#os-blur)" />
    </g>
    <g class="reel" data-part="strip">
      <g transform="translate(450 465) rotate(-18)">
        <g class="tilt">
          <use href="#os-arc" stroke="#090323" stroke-width="87" filter="url(#os-aura)" transform="translate(0 14) scale(.92 1)" />
          <use href="#os-strip" />
          <g clip-path="url(#os-gate)" opacity=".68">
            <rect x="-408" y="41" width="816" height="103" fill="url(#os-dawn)" />
            <circle cx="-78" cy="128" r="13" fill="#fff7d6" />
            <path d="M-410 44L-333 64 -307 57 -285 82 -267 72 -239 104 -209 99 -195 114 -161 110 -136 129 -99 124 -91 130 -55 136 -29 121 -6 131 34 116 38 121 76 118 97 129 134 101 169 120 211 90 246 108 264 84 283 99 313 60 333 74 377 36 410 20V184H-410Z" fill="#422a9b" />
            <path d="M-410 32L-380 51 -330 83 -296 101 -251 99 -227 127 -202 110 -181 126 -147 120 -126 126 -112 131 -87 136 -33 141 12 133 46 145 72 128 110 143 155 124 173 98 211 122 266 105 321 96 371 54 410 22V184H-410Z" fill="#180c52" />
            <path d="M-410 23L-372 68 -326 85 -304 110 -279 93 -264 112 -228 136 -172 150 -146 132 -125 148 -90 140 -14 152 26 138 68 151 94 141 132 150 162 121 196 103 226 126 263 121 292 97 317 88 344 89 396 35 410 18V184H-410Z" fill="#090523" />
          </g>
          <g fill="none" stroke="url(#os-rim)">
            <use href="#os-arc" y="-43" stroke-width="6" filter="url(#os-blur)" />
            <use href="#os-arc" y="43" stroke-width="5" filter="url(#os-blur)" />
            <path d="M-451 0a451 201 0 0 0 902 0" opacity=".5" />
            <use href="#os-arc" y="50" opacity=".56" />
            <use href="#os-arc" class="traveller" y="-43" stroke="#fff" stroke-width="2.4" stroke-linecap="round" stroke-dasharray="30 1150" />
          </g>
          <use href="#os-star" transform="translate(293 51) scale(.68)" />
          <use href="#os-star" transform="translate(-309 132) scale(.52)" />
        </g>
      </g>
    </g>
    <g class="studio-mark" data-part="name">
      <g fill="url(#os-silver)">
        <path v-if="brand !== 'GLOWS'" fill-rule="evenodd" d="M266 436V364H277L324 416V364H338V436H327L280 383V436Z M401 362 A38 38 0 1 0 401 438A38 38 0 1 0 401 362 M401 375A25 25 0 1 0 401 425A25 25 0 1 0 401 375 M458 364H474L497 416L520 364H535L503 436H491Z M551 436L584 364H597L630 436H615L590 381L566 436Z" />
        <text v-else x="454" y="435" text-anchor="middle" font-family="Arial, sans-serif" font-size="87" font-weight="bold" letter-spacing="8">GLOWS</text>
      </g>
      <text x="459" y="480" text-anchor="middle" fill="#dbd7ff" font-family="Arial, sans-serif" font-weight="600" font-size="20" letter-spacing="16">STUDIO</text>
      <path stroke="#dfd6fa" stroke-opacity=".5" d="M303 473h39M559 473h39" />
    </g>
    <g transform="translate(341 210)" class="light">
      <g class="flare" data-part="shine"><g class="beacon">
        <circle r="146" fill="url(#os-glow)" opacity=".77" />
        <ellipse rx="215" ry="5" fill="url(#os-glow)" />
        <use href="#os-star" transform="scale(1.4)" /></g>
      </g>
    </g>
    <use href="#os-star" transform="translate(727 242) scale(.52)" />
    <use href="#os-star" transform="translate(202 704) scale(.55)" />
  </svg>
</template>

<style scoped>
.eclipse, .reel, .studio-mark, .flare { transform-origin: center; transform-box: fill-box }
.reel { transform-box: view-box }
.tilt { animation: film-drift 13s ease-in-out infinite alternate }
.beacon { animation: corona 4s ease-in-out infinite alternate }
.traveller { animation: scan 7s ease-in-out infinite; stroke-dashoffset: 32 }
@keyframes scan { 0%,42%{opacity:0} 12%,30%{opacity:.96} 44%,100%{stroke-dashoffset:-1148;opacity:0} }
@keyframes film-drift { from { transform: rotate(-1.5deg) } to { transform: rotate(3.5deg) } }
@keyframes corona { from { opacity: .7 } to { opacity: 1 } }
</style>
