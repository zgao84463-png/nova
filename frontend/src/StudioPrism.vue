<script setup>
defineProps({ brand: String, theme: String })

const point = (t, v) => {
  const x = 360 + 318 * Math.sin(t)
  const y = 285 + 104 * Math.cos(t) - (x - 360) * .26 + v * (28 + 12 * Math.cos(t))
  return [x.toFixed(1), y.toFixed(1)]
}
const pitch = Math.PI / 13
function ribbon(start) {
  const p = (u, v) => point(start + u * pitch, v)
  const line = (u1, u2, v, steps) => Array.from({length: steps + 1}, (_, i) => p(u1 + (u2-u1) * i / steps, v))
  const band = (from, to, top, bottom, steps) => 'M' + [...line(from, to, top, steps), ...line(to, from, bottom, steps)].join(' ') + 'Z'
  const slots = Array.from({length: 13 * 6}, (_, i) => [-.87,.76].map(v => band((i+.2)/6, (i+.8)/6, v, v+.11, 1)).join('')).join('')
  const frames = start > 0 ? [] : Array.from({length: 13}, (_, i) => {
    const at = (u,v) => p(i + .03 + .94 * u, v)
    const hills = depths => 'M' + depths.map((d, n) => at(n/(depths.length-1),d)).join(' ') + 'L' + at(1,.67) + ' ' + at(0,.67) + 'Z'
    const terrain = (depth,roughness,slope) => Array.from({length: 24}, (_, n) =>
      depth + Math.sin(i+n*.53)*roughness + Math.cos(i*13+n*19)*roughness*.5 + slope*(n/23-.5))
    const rooftops = [.13,.15,.14,.4,.36,-.07,.21,-.18,-.09,.25,.19,.37,.18,.07]
    const city = rooftops.flatMap((v,n) => [at(n/14,v),at((n+1)/14,v)])
    return {
      path: band(i+.03,i+.97,-.67,.67,7),
      skyline: i===6 || i===9 ? 'M'+city.join(' ')+'L'+at(1,.67)+' '+at(0,.67)+'Z' : hills(terrain(.12,.12,.3*Math.sin(i))),
      ridge: hills(terrain(.4,.06,.25*Math.cos(i*2))),
      moon: at(.62,-.22), radius: Math.abs(at(.72,0)[0]-at(.62,0)[0]),
    }
  })
  const divider = start < 0 ? null : Array.from({length: 13}, (_, i) => band(i+.03,i+.97,-.67,.67,6)).join('')
  return { stock: band(0,13,-1,1,78)+slots, frames, divider, top: 'M' + line(0,13,-1,78).join(' '), bottom: 'M' + line(0,13,1,78).join(' ') }
}
const front = ribbon(-Math.PI/2)
const back = ribbon(Math.PI/2)
const emblem = 'M257 118 Q260 76 303 96 L509 204 Q554 229 511 258 L278 400 Q231 424 234 372 Z M318 176 L305 302 L421 229 Z'
</script>

<template>
  <svg viewBox="0 0 720 720" aria-hidden="true" class="signal" :class="{day: theme==='day'}">
    <defs>
      <radialGradient id="prism-nebula">
        <stop stop-color="#8953ff" stop-opacity=".74"/><stop offset=".38" stop-color="#6b36f7" stop-opacity=".47"/><stop offset=".68" stop-color="#4933df" stop-opacity=".18"/><stop offset="1" stop-color="#442fe9" stop-opacity="0"/>
      </radialGradient>
      <radialGradient id="prism-mist">
        <stop stop-color="#00c3ff" stop-opacity=".48"/><stop offset="1" stop-color="#257aff" stop-opacity="0"/>
      </radialGradient>
      <linearGradient id="prism-glass" x1="0" y1=".1" x2=".78" y2=".87">
        <stop stop-color="#efffff"/><stop offset=".12" stop-color="#79deff"/><stop offset=".32" stop-color="#3381ff"/><stop offset=".53" stop-color="#8144f5"/><stop offset=".76" stop-color="#ff83ff"/><stop offset="1" stop-color="#dc27eb"/>
      </linearGradient>
      <linearGradient id="prism-facet" x1=".22" y1="0" x2=".62" y2="1">
        <stop stop-color="#e1ffff"/><stop offset=".19" stop-color="#7395ff"/><stop offset=".38" stop-color="#2d35b6"/><stop offset=".55" stop-color="#150568"/><stop offset=".72" stop-color="#713dd9"/><stop offset="1" stop-color="#ffcef9"/>
      </linearGradient>
      <linearGradient id="prism-rim" x1=".1" y1="0" x2=".87" y2="1">
        <stop stop-color="white"/><stop offset=".21" stop-color="#87eeff"/><stop offset=".37" stop-color="#787aff"/><stop offset=".51" stop-color="#ffdfff"/><stop offset=".62" stop-color="#ffa5f9"/><stop offset=".8" stop-color="white"/><stop offset="1" stop-color="#ab47ff"/>
      </linearGradient>
      <linearGradient id="prism-film" x1="0" x2="1">
        <stop stop-color="#7398ff"/><stop offset=".08" stop-color="#0f1d69"/><stop offset=".24" stop-color="#34237f"/><stop offset=".4" stop-color="#a092ff"/><stop offset=".55" stop-color="#4523a4"/><stop offset=".75" stop-color="#220c63"/><stop offset=".93" stop-color="#623bbb"/><stop offset="1" stop-color="#d8adff"/>
      </linearGradient>
      <linearGradient id="prism-frame" x1="0" y1="0" x2=".2" y2="1">
        <stop stop-color="#090f4c"/><stop offset=".45" stop-color="#4063db"/><stop offset=".78" stop-color="#92cfff"/><stop offset="1" stop-color="#abe6ff"/>
      </linearGradient>
      <linearGradient id="prism-frame-pink" x1="0" y1="0" x2=".3" y2="1">
        <stop stop-color="#231566"/><stop offset=".43" stop-color="#7843d3"/><stop offset=".7" stop-color="#f988ce"/><stop offset="1" stop-color="#ffdcac"/>
      </linearGradient>
      <linearGradient id="prism-shine">
        <stop stop-color="#32cfff" stop-opacity="0"/><stop offset=".24" stop-color="#75dcff" stop-opacity=".26"/><stop offset=".33" stop-color="white" stop-opacity=".5"/><stop offset=".47" stop-color="#9976ff" stop-opacity="0"/>
        <stop offset=".79" stop-color="#ac67ff" stop-opacity=".08"/><stop offset=".89" stop-color="#f5cbff" stop-opacity=".39"/><stop offset="1" stop-color="#ff80ee" stop-opacity="0"/>
      </linearGradient>
      <linearGradient id="prism-caustic" x1=".55" y1="0" x2=".14" y2="1">
        <stop stop-color="#f8ecff" stop-opacity="0"/><stop offset=".23" stop-color="#dcb6ff" stop-opacity=".16"/>
        <stop offset=".27" stop-color="#f5f6ff" stop-opacity=".63"/><stop offset=".31" stop-color="#ffe9ff" stop-opacity=".16"/>
        <stop offset=".42" stop-color="#dde5ff" stop-opacity=".23"/><stop offset=".45" stop-color="#9be8ff" stop-opacity="0"/>
        <stop offset=".64" stop-color="#2b0045" stop-opacity=".38"/><stop offset=".74" stop-color="#cddfff" stop-opacity=".18"/>
        <stop offset=".78" stop-color="#fbb3ff" stop-opacity=".48"/><stop offset="1" stop-color="#fce1ff" stop-opacity="0"/>
      </linearGradient>
      <linearGradient id="prism-cobalt" x1="0" x2=".8" y1="0" y2=".28">
        <stop stop-color="#86f6ff"/><stop offset=".09" stop-color="#d1ffff"/><stop offset=".16" stop-color="#69b9ff"/>
        <stop offset=".25" stop-color="#4272e4"/><stop offset=".66" stop-color="#222597"/><stop offset=".78" stop-color="#994aff"/>
        <stop offset=".81" stop-color="#e5c3ff"/><stop offset="1" stop-color="#3917a7"/>
      </linearGradient>
      <linearGradient id="prism-violet" x1="0" x2=".08" y1=".9" y2=".35">
        <stop stop-color="#fc8fff"/><stop offset=".3" stop-color="#652bd3"/><stop offset=".86" stop-color="#151258"/><stop offset="1" stop-color="#7857e3"/>
      </linearGradient>
      <radialGradient id="prism-pink-star">
        <stop stop-color="#fff"/><stop offset=".07" stop-color="#ffe6ff"/><stop offset=".29" stop-color="#fe83e7" stop-opacity=".47"/><stop offset="1" stop-color="#b544ff" stop-opacity="0"/>
      </radialGradient>
      <filter id="prism-soft" color-interpolation-filters="sRGB" x="-40%" y="-40%" width="180%" height="180%">
        <feGaussianBlur stdDeviation="12"/>
      </filter>
      <radialGradient id="prism-starburst">
        <stop stop-color="white"/><stop offset=".08" stop-color="#d3faff"/><stop offset=".22" stop-color="#749fff" stop-opacity=".68"/><stop offset="1" stop-color="#3c60ff" stop-opacity="0"/>
      </radialGradient>
      <linearGradient id="prism-word" x1="0" y1="0" x2="0" y2="1">
        <stop stop-color="#fff"/><stop offset=".58" stop-color="#f0f5ff"/><stop offset="1" stop-color="#a497ff"/>
      </linearGradient>
      <g id="prism-flash">
        <circle r="45" fill="url(#prism-starburst)"/>
        <ellipse rx="110" ry="3" fill="url(#prism-starburst)"/>
        <path d="M-22 0Q0 1 0-20Q0-1 22 0Q0 1 0 20Q0-1-22 0" fill="#fff"/>
      </g>
    </defs>
    <ellipse cx="353" cy="287" rx="359" ry="299" fill="url(#prism-nebula)" class="haze"/>
    <ellipse cx="240" cy="223" rx="229" ry="209" fill="url(#prism-mist)"/>
    <g transform="rotate(-15 360 272)" fill="none">
      <ellipse cx="360" cy="272" rx="356" ry="165" stroke="#6491ff" opacity=".18"/>
      <ellipse cx="360" cy="272" rx="371" ry="125" stroke="url(#prism-rim)" opacity=".35"/>
      <ellipse cx="360" cy="272" rx="324" ry="164" stroke="#9584ff" stroke-dasharray="2 8" opacity=".36"/>
    </g>
    <g class="reel">
      <g class="celluloid" data-part="strip">
      <g opacity=".6">
        <path :d="back.stock" fill="url(#prism-film)" fill-rule="evenodd"/>
        <path :d="back.divider" fill="#111353"/>
        <path :d="back.top + back.bottom" fill="none" stroke="url(#prism-rim)" stroke-width="1.3"/>
      </g>
      </g>
      <g class="gem" data-part="core">
        <path :d="emblem" stroke="url(#prism-glass)" stroke-width="18" fill="none" filter="url(#prism-soft)" opacity=".74"/>
        <path :d="emblem" transform="translate(-22 18)" fill="url(#prism-facet)" fill-rule="evenodd" stroke="url(#prism-rim)" stroke-width="2"/>
        <path d="M257 105L235 123Q229 132 227 151L212 390Q212 440 257 418L278 400L294 301L305 302L421 229L399 247L298 163Z" fill="url(#prism-facet)"/>
        <path d="M257 118 L234 372Q231 404 253 405L229 423 Q208 422 212 390L230 136Q230 117 257 101Z" fill="url(#prism-glass)" opacity=".76"/>
        <path :d="emblem" fill="url(#prism-glass)" fill-rule="evenodd" stroke="url(#prism-rim)" stroke-width="3" stroke-linejoin="round"/>
        <path d="M266 109Q278 86 305 102L511 210Q521 217 523 225L420 228L318 175Z" fill="#c7e0ff" opacity=".37"/>
        <path d="M267 109L319 175L305 302L246 389Q237 382 241 361Z" fill="url(#prism-cobalt)" opacity=".88"/>
        <path d="M245 388L305 302L421 229L524 225Q528 239 504 253L279 391Q256 405 245 388Z" fill="url(#prism-violet)" opacity=".87"/>
        <path d="M256 124L237 366M269 98L318 176L421 229L522 224M305 302L246 391" stroke="#d7c9ff" stroke-width="1.4" opacity=".75" fill="none"/>
        <path d="M263 110Q274 92 304 106L492 203M322 182L404 228L307 289" stroke="white" stroke-width="1.2" opacity=".8" fill="none"/>
        <path :d="emblem" fill="url(#prism-caustic)" fill-rule="evenodd"/>
        <path d="M292 97L504 211Q531 228 500 251L449 280L501 242Q518 228 499 217Z" fill="#fff" opacity=".52"/>
        <path d="M289 122L318 176L267 327L305 303L405 238L326 297L253 384Z" fill="#bd99ff" opacity=".17"/>
        <path d="M273 102L251 369L301 318L441 246M253 111L233 362M241 127L218 386" fill="none" stroke="url(#prism-rim)" stroke-width="1.1"/>
        <path d="M256 157L248 301L263 133L251 317L276 103Z" fill="#fff" opacity=".47"/>
        <path d="M264 110L318 176L406 222L310 183L299 286L306 178Z" fill="white" opacity=".37"/>
        <circle cx="523" cy="229" r="94" fill="url(#prism-pink-star)"/>
        <ellipse cx="523" cy="229" rx="125" ry="4" fill="url(#prism-pink-star)" class="glint second"/>
        <use href="#prism-flash" x="277" y="93" class="glint"/>
      </g>
      <g class="celluloid" data-part="strip">
        <path :d="front.top+front.bottom" stroke="url(#prism-glass)" stroke-width="10" fill="none" filter="url(#prism-soft)" opacity=".83"/>
        <path :d="front.stock" fill="url(#prism-film)" fill-rule="evenodd"/>
        <g v-for="(frame,i) in front.frames" :key="i">
          <path :d="frame.path" :fill="i===3 || i===7 || i===8 || i===10?'url(#prism-frame-pink)':'url(#prism-frame)'"/>
          <circle v-if="i===3 || i===7 || i===9" :cx="frame.moon[0]" :cy="frame.moon[1]" :r="frame.radius" fill="#fff4df"/>
          <path :d="frame.skyline" fill="#211268" opacity=".57"/>
          <path :d="frame.ridge" fill="#0c103e"/>
        </g>
        <path :d="front.stock" fill="url(#prism-shine)" fill-rule="evenodd"/>
        <path :d="front.top+front.bottom" fill="none" stroke="url(#prism-rim)" stroke-width="2"/>
        <use href="#prism-flash" x="251" y="449" class="glint second"/>
      </g>
    </g>
    <g text-anchor="middle" class="logo">
      <text class="title" data-part="name" :class="{long:brand==='GLOWS'}" x="370" y="583">{{brand}}</text>
      <g class="folio" data-part="shine">
        <path d="M134 634H225 M495 634H586" stroke="currentColor" opacity=".45"/>
        <text x="367" y="642">STUDIO</text>
      </g>
    </g>
  </svg>
</template>

<style scoped>
.signal{color:#b4b8ef}
.celluloid{transform-box:view-box;transform-origin:50% 39.58%}
.gem,.title,.folio,.reel,.haze{transform-box:fill-box;transform-origin:center}
.logo{font-family:'Segoe UI',Arial,sans-serif}
.title{font-size:102px;font-weight:600;letter-spacing:20px;fill:url(#prism-word)}
.title.long{font-size:90px;letter-spacing:13px}
.folio{font-size:22px;letter-spacing:14px;fill:currentColor;font-weight:500}
.day{color:#6748a6}
.day .title{fill:#20114f}
.reel{animation:levitate 8s ease-in-out infinite alternate}
.glint{animation:flicker 3s ease-in-out infinite alternate}
.second{animation-delay:-2s}
.haze{animation:flicker 5s ease-in-out infinite alternate}
@keyframes levitate{to{transform:translateY(-10px) rotate(1.5deg)}}
@keyframes flicker{to{opacity:.48}}
</style>
