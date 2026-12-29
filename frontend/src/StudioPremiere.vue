<script setup>
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { createTimeline } from 'animejs/timeline'
import { createDrawable } from 'animejs/svg'
import { stagger, createSeededRandom } from 'animejs/utils'
import StudioTunnel from './StudioTunnel.vue'

const props = defineProps({ brand: String, scene: String })
const motif = ['lantern', 'prism'].includes(props.scene) ? 'bloom'
  : ['whale', 'gate'].includes(props.scene) ? 'tide' : 'lens'
const emit = defineEmits(['finish'])
const stage = ref(null)
const glyphs = {
  N: 'M6 112V8H24L94 83V8H115V112H97L27 37V112Z',
  O: 'M60 4A56 56 0 1 1 60 116A56 56 0 1 1 60 4 M60 24A36 36 0 1 0 60 96A36 36 0 1 0 60 24Z',
  V: 'M1 8H25L60 87L95 8H119L71 112H49Z',
  A: 'M0 112L49 8H71L120 112H96L60 33L24 112Z',
  G: 'M111 28L94 41C74 14 26 19 26 60S73 106 94 87V69H63V51H115V96C100 111 83 116 61 116C28 116 4 92 4 60C4 5 75 -17 111 28Z',
  L: 'M17 8H39V92H111V112H17Z',
  W: 'M-7 8H15L32 82L51 8H69L88 82L105 8H127L99 112H78L60 45L42 112H21Z',
  S: 'M103 21L90 37C68 17 32 22 32 37C32 46 45 47 66 50C97 55 108 64 108 82C108 117 51 131 10 96L24 80C42 98 85 102 85 84C85 74 74 72 54 69C29 65 10 59 10 39C10 4 66 -8 103 21Z'
}
const word = [...props.brand]
const pitch = 152
const width = word.length * pitch
const rand = createSeededRandom(55)
const stars = Array.from({ length: 3 }, (_, band) =>
  Array.from({ length: 165 }, () => 'M' + rand(-860,860) + ' ' + rand(-520,520) + 'h' + (.4 + band * .4)).join('')
)
let film
onMounted(() => {
  const el = name => stage.value.querySelector('.' + name)
  const all = name => stage.value.querySelectorAll('.' + name)
  const blossom = motif === 'bloom'
  const vortex = motif === 'tide'
  film = createTimeline({ defaults: { ease: 'out(3)' }, onComplete: () => emit('finish') })
    .add(el('iris'), { scale:[.02,1], opacity:[0,1], rotate:[blossom ? -28 : -86,0], duration:980 }, 0)
    .add(el('focus'), { scaleX:[.01,1.4], opacity:[0,1], duration:480 }, 0)
    .add(el('focus'), { scaleX:2.4, opacity:0, duration:560 }, 490)
    .add(el('rim'), { rotate:[0,blossom ? 52 : 175], duration:1600, ease:'inOut(3)' }, 0)
    .add(el('blades'), { rotate:[0,vortex ? -270 : blossom ? -57 : -132], scale:[blossom ? .09 : .76,1], duration:1450, ease:'inOut(2)' }, 0)
    .add(el('iris'), { scale:4.2, opacity:0, ease:'in(3)', duration:810 }, 740)
    .add(el('speed'), { opacity:[.1,1], scale:[.64,1.1], duration:740 }, 50)
    .add(el('speed'), { opacity:0, duration:800 }, 1170)
    .add(createDrawable(all('orbit-line')), {
      draw: ['0 0','0 .62','.4 1','1 1'], duration:2050, ease:'inOut(2)', delay:stagger(85)
    }, 1040)
    .add(el('halo'), { scale:[.1,1], opacity:[0,.84], duration:1100 }, 670)
    .add(el('impact'), { scale:[.02,1.3], opacity:[0,.96], duration:310, ease:'in(2)' }, 970)
    .add(el('impact'), { scale:1.8, opacity:0, duration:720 }, 1280)
    .add(createDrawable(all('contour')), { draw:['0 0','0 1'], duration:950, delay:stagger(65) }, 1100)
    .add(all('letter'), { opacity:[0,1], scale:[blossom ? .75 : 1.48,1], translateY:[blossom ? 48 : -8,0], duration:1180, delay:stagger(68,{from:'center'}) }, 1080)
    .add(all('metal-face'), { opacity:[0,1], duration:610 }, 1610)
    .add(el('glare'), { translateX:['-58%','58%'], opacity:[0,1,0], ease:'inOut(2)', duration:1340 }, 1710)
    .add(el('studio'), { opacity:[0,1], scaleX:[.54,1], duration:940 }, 1740)
    .add(el('mark'), { scale:[1,.95], duration:1930, ease:'out(2)' }, 1470)
    .add(el('mark'), { scale:1.8, opacity:0, duration:560, ease:'in(3)' }, 3350)
    .add(el('flare'), { opacity:[0,1], scaleX:[.2,1], duration:350, ease:'in(2)' }, 3420)
    .add(el('theatre'), { opacity:0, duration:600, ease:'inOut(2)' }, 3630)
    .add(all('curtain'), { scaleY:[1,0], duration:480, ease:'inOut(2)' }, 3760)
    .add(el('meter'), { scaleX:[0,1], duration:3940, ease:'linear' }, 0)
})
onBeforeUnmount(() => film?.revert())
</script>

<template>
  <div ref="stage" class="prologue" aria-hidden="true">
    <div class="theatre" :class="motif">
      <svg class="cosmos" viewBox="-800 -450 1600 900" preserveAspectRatio="xMidYMid slice" stroke="white" stroke-linecap="round">
        <path v-for="(d,i) in stars" :key="i" :d="d" :stroke-width="i*.4+.65" :opacity=".25+.18*i"/>
      </svg>
      <div class="halo"></div>
      <div class="speed"><StudioTunnel /></div>
      <svg viewBox="-400 -400 800 800" class="iris">
        <defs>
          <linearGradient id="shutter-foil" x2=".78" y2="1">
            <stop stop-color="#010517"/><stop offset=".37" stop-color="var(--flare)" stop-opacity=".4"/>
            <stop offset=".5" stop-color="#0b102d"/><stop offset=".82" stop-color="#020418"/>
            <stop offset="1" stop-color="var(--beam)"/>
          </linearGradient>
          <linearGradient id="shutter-edge" x2=".89" y2=".5">
            <stop stop-color="var(--beam)"/><stop offset=".31" stop-color="#fff"/>
            <stop offset=".62" stop-color="var(--flare)"/><stop offset="1" stop-color="var(--beam)"/>
          </linearGradient>
          <radialGradient id="shutter-glass">
            <stop stop-color="white"/><stop offset=".06" stop-color="var(--beam)" />
            <stop offset=".22" stop-color="var(--flare)" stop-opacity=".65"/>
            <stop offset=".55" stop-color="#05071a" /><stop offset=".92" stop-color="#090c27"/>
            <stop offset="1" stop-color="var(--beam)" stop-opacity=".45"/>
          </radialGradient>
          <path id="shutter-blade" d="M0 -82L251 -58A258 258 0 0 0 151 -208Z"/>
        </defs>
        <template v-if="motif === 'bloom'">
          <defs>
            <linearGradient id="satin" x1=".1" x2=".84" y1="1" y2="0">
              <stop stop-color="#030517"/><stop offset=".43" stop-color="var(--flare)" stop-opacity=".45"/>
              <stop offset=".73" stop-color="var(--flare)"/><stop offset="1" stop-color="var(--beam)"/>
            </linearGradient>
            <g id="petal" stroke="var(--beam)">
              <path d="M0-42C-107-170 -62-260 0-348C62-260 107-170 0-42Z" fill="url(#satin)" stroke-width="2.6"/>
              <path d="M0-343Q20-235 0-45Q-116-175 0-343Z" fill="#0a0722" fill-opacity=".43" stroke-width=".8"/>
              <path v-for="i in 5" :key="i" :d="'M0-60 Q'+(-86+i*8)+' -190 0-312 Q'+(86-i*8)+' -190 0-60'" fill="none" stroke-width="1.1" opacity=".68"/>
              <path d="M0-380L7-364 0-350 -7-364Z" fill="white"/>
            </g>
          </defs>
          <g class="rim">
            <circle r="368" stroke="var(--beam)" stroke-width="2.8" stroke-dasharray="2 14" fill="none"/>
            <circle r="327" stroke="var(--beam)" opacity=".65" stroke-width="1.4" fill="none"/>
            <use v-for="i in 12" :key="i" href="#petal" :transform="'rotate('+30*i+')'"/>
          </g>
          <g class="blades">
            <use v-for="i in 12" :key="i" href="#petal" :transform="'rotate('+(15+30*i)+') scale(.64)'"/>
          </g>
          <circle r="66" fill="url(#shutter-glass)" stroke="var(--beam)" stroke-width="2"/>
        </template>
        <template v-else-if="motif === 'tide'">
          <g class="rim" fill="none" stroke="url(#shutter-edge)">
            <ellipse v-for="i in 42" :key="i" :transform="'rotate('+i*360/42+')'" cx="168" rx="186" ry="89" stroke-width="2" opacity=".62"/>
          </g>
          <g class="blades" stroke="url(#shutter-edge)" fill="none">
            <g v-for="i in 8" :key="i" :transform="'rotate('+i*45+')'">
              <path v-for="j in 7" :key="j" stroke-width="2.3" :opacity="1-j*.09"
                :d="'M-15 -61Q'+(114+j*18)+' -168 72 -287Q41 -342 -67 -376'"/>
              <circle cx="-43" cy="-365" r="7" fill="white" stroke-width="3"/>
            </g>
          </g>
          <circle r="59" fill="url(#shutter-glass)" stroke="var(--beam)" stroke-width="2"/>
        </template>
        <template v-else>
          <g fill="none" stroke="url(#shutter-edge)" class="rim">
            <circle r="354" stroke-width="1.3" stroke-opacity=".45" />
            <circle r="343" stroke-width="11" stroke-dasharray="2 6.982" opacity=".8" />
            <circle r="340" stroke-width="25" stroke-dasharray="2.2 86.81" />
            <circle r="316" stroke-width="4" stroke-dasharray="83 11 18 11 165 43" />
            <circle r="301" stroke-width="2" stroke-opacity=".7" />
            <circle r="282" stroke-width="13" stroke-dasharray="7 7.76" />
            <circle r="261" stroke-width="6"/>
          </g>
          <circle r="252" fill="url(#shutter-glass)"/>
          <g class="blades" fill="url(#shutter-foil)" stroke="url(#shutter-edge)" stroke-width="1.2">
            <use v-for="i in 10" :key="i" href="#shutter-blade" :transform="'rotate('+i*36+')'"/>
          </g>
          <circle r="75" fill="url(#shutter-glass)" stroke="url(#shutter-edge)" stroke-width="2" />
          <circle r="38" fill="white" opacity=".25"/>
        </template>
      </svg>
      <div class="focus ray"></div>
      <div class="impact"></div>
      <svg class="ribbons" viewBox="0 0 1600 900" preserveAspectRatio="none" fill="none">
        <path v-for="i in 5" :key="i" class="orbit-line" :stroke="i % 2 ? 'var(--beam)' : 'var(--flare)'"
          :stroke-width="i===2 ? 3 : 1.3" :opacity=".52 - .064*i"
          :d="'M-40 '+(592+23*i)+' C 384 '+(536-32*i)+' 1350 45 1477 263 S 354 843 153 627 S 668 '+(85-16*i)+' 1666 '+(302-12*i)" />
      </svg>
      <div class="mark">
        <svg :viewBox="'0 -36 '+width+' 264'" class="word">
          <defs>
            <linearGradient id="title-metal" x1="0" y1="0" x2=".1" y2="1">
              <stop stop-color="#fff"/><stop offset=".33" stop-color="#fefcff"/>
              <stop offset=".55" stop-color="#b1badc"/><stop offset=".74" stop-color="#e2f1fc"/>
              <stop offset="1" stop-color="var(--beam)"/>
            </linearGradient>
          </defs>
          <g v-for="(letter,i) in word" :key="i" :transform="'translate('+(16+i*pitch)+' 0)'">
            <g class="letter">
              <path fill="none" :d="glyphs[letter]" class="contour" stroke="var(--beam)" stroke-width="2.1" />
              <path :d="glyphs[letter]" class="metal-face" fill="url(#title-metal)" fill-rule="evenodd" stroke="white" stroke-width="1.2"/>
            </g>
          </g>
          <g class="studio" fill="#fff">
            <path :d="'M'+(width/2-213)+' 177h63 M'+(width/2+150)+' 177h63'" stroke="var(--beam)" />
            <text :x="width/2 + 12" y="185" text-anchor="middle" font-family="Arial,sans-serif" font-size="24" font-weight="500" letter-spacing="25">STUDIO</text>
          </g>
        </svg>
        <div class="glare ray"></div>
      </div>
      <div class="flare ray"></div>
      <span class="meter"></span>
    </div>
    <i class="curtain top"></i><i class="curtain tail"></i>
  </div>
</template>

<style scoped>
.prologue,.theatre,.cosmos,.speed {
  position:absolute;inset:0;width:100%;height:100%;overflow:hidden;pointer-events:none
}
.prologue{position:fixed;z-index:12}
.theatre{display:grid;place-items:center;background:radial-gradient(ellipse at center,#101330 0%,#050619 54%,#01020b 93%)}
.theatre>*{position:absolute}
.theatre.bloom{background:radial-gradient(ellipse at center,color-mix(in srgb,var(--flare) 29%,#170817),#07031a 68%,#02020b)}
.bloom .iris {filter:drop-shadow(0 0 14px color-mix(in srgb,var(--flare) 72%,transparent))}
.tide .iris {filter:drop-shadow(0 0 9px color-mix(in srgb,var(--beam) 66%,transparent))}
.ribbons{inset:0;width:100%;height:100%;opacity:.82}
.halo,.impact,.iris,.focus,.glare,.letter,.metal-face,.studio,.flare { opacity:0 }
.iris{width:min(86vw,88svh);overflow:visible;filter:drop-shadow(0 0 9px color-mix(in srgb,var(--flare) 58%,transparent))}
.iris{transform-origin:center}.blades,.rim{transform-origin:center;transform-box:fill-box}
.letter,.studio{transform-box:fill-box;transform-origin:center}
.halo {
  width:130%;height:100%;
  background:radial-gradient(ellipse 56% 20% at center,color-mix(in srgb,var(--beam) 42%,transparent), transparent 80%),
    radial-gradient(ellipse 36% 53% at center,color-mix(in srgb,var(--flare) 70%,transparent), transparent 82%);
}
.ray {
  width:100%;height:min(20vw,28vh);mix-blend-mode:screen;
  background:radial-gradient(ellipse 50% 1.25% at 50% 50%,white,var(--beam) 22%,transparent 99%),
    radial-gradient(ellipse 31% 10% at 50% 50%,var(--beam),transparent)
}
.impact{width:100%;height:100%;background:radial-gradient(ellipse at center,#fff 1%,var(--beam) 7%,transparent 48%)}
.mark{width:min(73vw,118vh);display:grid;place-items:center}
.word{width:100%;overflow:visible;filter:drop-shadow(0 4px 2px #0006) drop-shadow(0 0 18px #fff3)}
.glare{position:absolute;width:100%;height:58%;top:7%;background:
  radial-gradient(ellipse 28% 1.5%,white,transparent),radial-gradient(ellipse 1.7% 32%,#fff,transparent),
  radial-gradient(ellipse 9% 27%,var(--beam),transparent)}
.flare {height:100%;background:radial-gradient(ellipse 98% 2%,#fff, var(--beam) 20%,transparent),radial-gradient(ellipse 64% 20%,var(--flare),transparent)}
.curtain{position:absolute;left:0;right:0;height:min(8vh,80px);background:#01020a}
.top{top:0;transform-origin:top}.tail{bottom:0;transform-origin:bottom}
.meter{bottom:min(8vh,80px);height:2px;width:100%;background:linear-gradient(90deg,transparent,var(--beam));transform-origin:left;transform:scaleX(0)}
@media(max-width:800px){.mark{width:89vw}.iris{width:min(102vw,88svh)}}
</style>
