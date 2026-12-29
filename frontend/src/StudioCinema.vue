<script setup>
import { computed, onMounted, ref, shallowRef, watch } from 'vue'
import { useDocumentVisibility, useEventListener } from '@vueuse/core'
import {
  ArrowUpRight, Building2, ChevronRight, Fish, Flower2, Gem,
  Orbit, Pause, Play, Repeat, RotateCw, SkipForward, Telescope, X
} from '@lucide/vue'
import StudioThemePicker from './StudioThemePicker.vue'

const props = defineProps({ brand: String, homepage: String, preview: Boolean, busy: Boolean })
const theme = defineModel('theme', { type: String, required: true })
defineEmits(['close'])

const scenes = [
  { id:'city', name:'霓虹飞驰', icon:Building2 },
  { id:'whale', name:'深海巨鲸', icon:Fish },
  { id:'lantern', name:'千灯夜景', icon:Flower2 },
  { id:'gate', name:'星际穿越', icon:Telescope },
  { id:'orbit', name:'星环胶片', icon:Orbit },
  { id:'prism', name:'晶体光影', icon:Gem }
]
const preference = 'studio.login.scene.' + props.brand
const scene = ref(props.brand === 'GLOWS' ? 'lantern' : 'city')
const paused = ref(false)
try {
  paused.value = !props.preview && localStorage.getItem('studio.login.paused') === '1'
  const saved = localStorage.getItem(preference)
  if (scenes.some(item => item.id === saved)) scene.value = saved
} catch {}
const current = computed(() => scenes.findIndex(item => item.id === scene.value))
const cycling = ref(props.preview)
const classic = computed(() => scene.value === 'orbit' || scene.value === 'prism')
const motion = window.matchMedia('(prefers-reduced-motion: reduce)')
const reduced = ref(motion.matches)
useEventListener(motion, 'change', event => { reduced.value = event.matches })
const visibility = useDocumentVisibility()
const Opening = shallowRef()
const playing = ref(!paused.value && !reduced.value)
const still = computed(() => !Opening.value || paused.value || reduced.value || visibility.value !== 'visible')

function setPaused(value) {
  paused.value = value
  if (props.preview) return
  try { localStorage.setItem('studio.login.paused', value ? '1' : '0') } catch {}
}
function select(id) {
  cycling.value = false
  scene.value = id
  try { localStorage.setItem(preference, id) } catch {}
}
const next = () => scenes[(current.value + 1) % scenes.length].id
watch([cycling, still, playing, scene], ([auto, idle, intro], _, cleanup) => {
  if (!auto || idle || intro) return
  const timer = setTimeout(() => { scene.value = next() }, 8500)
  cleanup(() => clearTimeout(timer))
})
function replay() {
  if (paused.value) setPaused(false)
  playing.value = true
}
function skip() { playing.value = false }

useEventListener(window, 'keydown', event => {
  if (!playing.value) return
  if (event.key === 'Tab') return skip()
  if (['Escape', 'Enter', ' '].includes(event.key)) {
    event.preventDefault()
    skip()
  }
}, { capture: true })
watch([playing, Opening, reduced, visibility], ([show, art, reduce, state], previous, cleanup) => {
  if (!show) return
  if (reduce || art === null || (state === 'hidden' && previous?.[3] === 'visible')) return skip()
  if (state !== 'visible') return
  const deadline = setTimeout(skip, art ? 5900 : 1800)
  cleanup(() => clearTimeout(deadline))
}, { immediate: true })
onMounted(async () => {
  try { Opening.value = (await import('./StudioOpening.vue')).default }
  catch { Opening.value = null }
})
</script>

<template>
  <main class="studio-entry" lang="zh-CN" translate="no" :data-tone="theme" :data-scene="scene"
    :class="{ still, classic, playing, preview, landscape: !classic && !!Opening }">
    <div v-if="classic || !Opening" class="space" aria-hidden="true"><i></i><i></i><b></b><b></b></div>
    <div class="screen" aria-hidden="true">
      <component v-if="Opening" :is="Opening" :brand="brand" :scene="scene" :theme="theme"
        :paused="still" :playing="playing && !still" @finish="skip" />
      <strong v-else-if="Opening === null">{{ brand }} Studio</strong>
    </div>
    <button v-if="playing" class="skip" :class="{ waiting: !Opening }" type="button" aria-label="跳过开场" @click="skip">
      <span>跳过开场<SkipForward :size="15" aria-hidden="true" /></span>
    </button>
    <header class="entry-bar" :inert="playing">
      <div class="identity"><img src="/favicon.svg" alt="" width="38" height="38"><strong>{{ brand }}</strong> Studio</div>
      <nav aria-label="画面工具">
        <button v-if="preview" type="button" class="exit" aria-label="返回后台" @click="$emit('close')">
          <X :size="18" aria-hidden="true" />返回后台
        </button>
        <template v-else>
          <StudioThemePicker v-model="theme" />
          <a :href="homepage" aria-label="返回前台" title="返回前台"><span>返回前台</span><ArrowUpRight :size="17" aria-hidden="true" /></a>
        </template>
      </nav>
    </header>
    <div class="stage" :inert="playing">
      <slot />
      <div v-if="preview && !classic && Opening" :key="scene" class="credits">
        <span>SCENE 0{{ current + 1 }} / 0{{ scenes.length }}</span>
        <h2>{{ scenes[current].name }}</h2>
      </div>
    </div>
    <div class="entry-foot" :inert="playing">
      <template v-if="Opening">
        <div class="transport" role="group" aria-label="播放控制">
          <template v-if="!reduced">
            <button type="button" :aria-label="paused ? '继续动画' : '暂停动画'" :title="paused ? '继续动画' : '暂停动画'" @click="setPaused(!paused)">
              <component :is="paused ? Play : Pause" :size="15" fill="currentColor" aria-hidden="true" />
            </button>
            <button type="button" :disabled="busy" @click="replay"><RotateCw :size="16" aria-hidden="true" />重播开场</button>
            <button type="button" aria-label="自动轮播" :title="cycling ? '关闭自动轮播' : '开启自动轮播'"
              :aria-pressed="cycling" :disabled="paused" @click="cycling = !cycling">
              <Repeat :size="17" aria-hidden="true" />
            </button>
          </template>
          <button type="button" @click="select(next())">下一幕<ChevronRight :size="16" aria-hidden="true" /></button>
        </div>
        <div class="selectors" role="group" aria-label="登录场景">
          <button v-for="item in scenes" :key="item.id" :aria-pressed="scene === item.id" type="button"
            :aria-label="item.name" :title="item.name" @click="select(item.id)">
            <component :is="item.icon" :size="16" aria-hidden="true" /><span>{{ item.name }}</span>
          </button>
        </div>
      </template>
    </div>
  </main>
</template>

<style scoped>
.studio-entry {
  --base:#090a18; --text:#f6f5ff; --label:#e4e4f6; --muted:#afb1cf; --soft:#959ab7;
  --edge:#cbcaff2e; --accent:#bcacff; --hint:#bbbdda; --error:#ffacbd;
  --plate:#171932e8; --surface:#1b1d3455; --field:#090b1a99; --highlight:#d6ccff12;
  --shimmer:#baa6ff; --active:#b4a3ff25; --glow:.88;
  --side:clamp(26px,4vw,80px);
  display:grid;grid-template-rows:auto 1fr auto;isolation:isolate;position:relative;overflow:hidden;
  min-height:100vh;min-height:100svh;background:var(--base);color:var(--text);color-scheme:dark;
  font:15px/1.5 'Segoe UI','PingFang SC','Microsoft YaHei UI','Microsoft YaHei',sans-serif;
}
.studio-entry[data-tone=night] {
  --base:#03040b;--plate:#0d0f1ef2;--field:#040510;--surface:#15172880;--glow:.6;--highlight:#a782f50c
}
.studio-entry[data-tone=day] {
  --base:#f5f6ff;--text:#161732;--label:#303153;--muted:#535575;--soft:#656688;--hint:#555779;
  --edge:#42398135;--accent:#5d43c7;--active:#7350e526;--shimmer:#977cff;--error:#a22142;
  --plate:#ffffffdf;--field:#f9faffd9;--surface:#ffffff7a;--highlight:#fff9;--glow:.42;color-scheme:light
}
.space,.space i,.space::before,.space::after{position:absolute;inset:0;pointer-events:none}
.space{z-index:-1;opacity:var(--glow);overflow:hidden;
  background:radial-gradient(ellipse 41% 61% at 28% 53%,#5031af56,transparent),
    radial-gradient(ellipse 45% 50% at 6% 100%,#152f8759,transparent),
    radial-gradient(ellipse 34% 55% at 97% 8%,#45245e3d,transparent)}
.space::before,.space::after {content:'';inset:-8%;animation:drift 22s ease-in-out infinite alternate}
.space::before{
  background:radial-gradient(ellipse 39% 21% at 36% 50%,#7845e068,transparent 80%),
    radial-gradient(ellipse 32% 19% at 4% 55%,#5d65e348,transparent),radial-gradient(ellipse 26% 16% at 61% 53%,#5036b53b,transparent);
  rotate:-15deg;inset:-32% -10%
}
.space::after{
  background:radial-gradient(ellipse 32% 55% at 73% 58%,#4859d22e,transparent),
    radial-gradient(ellipse 16% 29% at 89% 70%,#5a207834,transparent);
  animation-direction:alternate-reverse
}
.space i {
  inset:-5%;color:#d5dbff;
  background-image:radial-gradient(1.5px at 12% 31%,currentColor,transparent),
    radial-gradient(1px at 75% 16%,currentColor,transparent),radial-gradient(1.2px at 46% 92%,currentColor,transparent),
    radial-gradient(1px at 43% 53%,currentColor,transparent),radial-gradient(1px at 8% 76%,currentColor,transparent);
  background-size:323px 289px,277px 231px,194px 211px,176px 237px,216px 173px;
  opacity:.56;animation:starlight 17s ease-in-out alternate infinite
}
.space i + i{inset:-26px;scale:-1 1;background-position:77px 127px;animation-direction:alternate-reverse;animation-duration:24s;opacity:.44}
.space b{position:absolute;top:11%;left:46%;width:clamp(76px,10vw,145px);height:1px;opacity:0;rotate:-31deg;
  background:linear-gradient(90deg,#e9edff, #9286ff77 18%,transparent);filter:drop-shadow(0 0 3px #897dff);animation:meteor 10s .28s ease-in infinite}
.space b + b{left:88%;top:24%;animation-delay:6s;animation-duration:13s}
@keyframes meteor{0%{transform:translateX(70%);opacity:0} 3%{opacity:1} 12%,100%{transform:translateX(-290%);opacity:0}}
[data-tone=day] .space i {color:#5b40b0}
@keyframes starlight {to {transform:translate(18px,-20px);opacity:.17}}
@keyframes drift {to {transform:translate(2%,-4%) scale(1.08)}}
.studio-entry :is(button,a){display:inline-flex;justify-content:center;align-items:center;gap:7px;color:inherit;outline-offset:5px;transition:color .2s,background-color .2s,box-shadow .2s}
.studio-entry button{background:transparent;border:0;cursor:pointer;font:inherit}
.studio-entry :is(button,a):focus-visible{outline:2px solid var(--accent)}
.entry-bar,.entry-foot{display:flex;align-items:center;justify-content:space-between;padding-inline:var(--side);min-height:clamp(74px,10vh,108px);position:relative;z-index:2}
.entry-bar{padding-top:env(safe-area-inset-top)}
.entry-foot{padding-bottom:env(safe-area-inset-bottom)}
.identity,.entry-bar nav,.transport,.selectors{display:flex;align-items:center}
.identity{font-size:21px;font-weight:400;letter-spacing:-.03em;gap:6px}
.identity strong{font-size:1.07em;font-weight:750;letter-spacing:.045em}
.identity img{margin-right:4px;border-radius:11px}
.entry-bar nav{gap:24px;font-size:14px}
.entry-bar :is(a,.exit){padding:6px 0;color:var(--label)}
.entry-bar :is(a,.exit):hover{color:var(--accent)}
.entry-bar :deep(.studio-themes) {border-radius:13px;border:1px solid var(--edge);padding:3px;display:flex;gap:2px;background:var(--surface)}
.entry-bar :deep(.studio-theme-toggle){background:transparent;color:var(--muted);padding:0;min-width:37px;min-height:32px;border-radius:9px;display:grid;place-items:center}
.entry-bar :deep(.studio-theme-toggle span){display:none}
.entry-bar :deep(.studio-theme-toggle[data-state=on]){color:var(--accent);background:var(--active)}
.entry-bar :deep(.studio-theme-toggle:hover){color:var(--text)}
.stage {
  width:min(86%,1320px);position:relative;z-index:1;pointer-events:none;align-self:center;justify-self:center;
  display:grid;grid-template-columns:minmax(0,1fr) clamp(390px,32vw,456px);
  align-items:center;column-gap:clamp(30px,5vw,90px);padding:16px 0;
}

.studio-entry { --beam:#76e4ff;--flare:#8446ff; --sky:clamp(145px,100svh - 592px,370px); }
[data-scene=whale] {--beam:#90ffeb;--flare:#0085e7;--button-a:#006aa5;--button-b:#087f80;--plate:#082034eb;--field:#0014239c;--shimmer:#6cfaff}
[data-scene=lantern] {--beam:#ffde9c;--flare:#ed4741;--button-a:#a42c52;--button-b:#c94c21;--plate:#2a1424e8;--field:#120818a8;--shimmer:#ffbe74}
[data-scene=gate] {--beam:#ffeac6;--flare:#f47432;--button-a:#9e463d;--button-b:#b65020;--plate:#121626eb;--shimmer:#ffd4aa}
[data-scene=prism] {--beam:#f1aaff;--flare:#5060ff}
.landscape:not([data-tone=day]) {--muted:#c7cada;--soft:#a9afc7;--accent:var(--beam)}
.landscape[data-tone=night]{--plate:#080918fa;--field:#03040bc9}
.studio-entry[data-tone=day]{--plate:#ffffffef;--field:#f9faffed}
.screen {position:absolute;inset:0;pointer-events:none}
.screen strong{position:absolute;top:46%;left:16%;font-size:clamp(26px,4vw,44px);letter-spacing:.06em}
.screen :deep(.panorama) {position:absolute;inset:0;overflow:hidden}
.credits{grid-column:2;color:white;text-align:center;filter:drop-shadow(0 4px 12px #000a)}
.credits span {font-size:13px;letter-spacing:.32em;font-variant-numeric:tabular-nums;color:var(--beam);font-weight:650}
.credits h2 {font-size:clamp(34px,4.4vw,78px);letter-spacing:.12em;line-height:1.38;margin:12px 0 0 .12em}
.studio-entry.preview {background:var(--base)}
.studio-entry.preview.landscape{background:#07091a}
.studio-entry.preview.landscape .entry-bar .exit{color:#fff}
.landscape::before {content:'';position:absolute;inset:0;z-index:1;pointer-events:none;
  background:linear-gradient(180deg,#01041573,transparent 21%,transparent 73%,#010313ac),
    linear-gradient(90deg,transparent 37%,#05051c54 88%)}
.landscape .entry-bar,.landscape .entry-foot{--text:#fff;--label:#f4f4ff;--muted:#d1d4e7;--active:#ffffff21;--accent:var(--beam);
  --surface:#09091d80; color:#fff;text-shadow:0 2px 8px #03051466;--edge:#d2d5ff40}
.screen :deep(.classic) {
  position:absolute;inset:0;margin:auto;width:min(86%,1320px);display:grid;
  grid-template-columns:minmax(0,1fr) clamp(390px,32vw,456px);column-gap:clamp(30px,5vw,90px);place-items:center
}
.screen :deep(.projection) {width:112%;aspect-ratio:1;max-width:90svh}
[data-scene=prism] .screen :deep(.projection){width:101%;max-width:80svh}
.preview .screen :deep(.classic) {display:grid;grid-template-columns:1fr}
.preview .screen :deep(.projection){max-width:85svh}
.studio-entry .skip {position:fixed;inset:0;width:100%;height:100%;z-index:15;cursor:pointer}
.skip span {position:absolute;right:var(--side);top:calc(env(safe-area-inset-top) + clamp(14px,2.5vh,38px));font-size:14px;
  color:white;display:flex;align-items:center;gap:9px;border-radius:24px;padding:9px 16px;border:1px solid #ffffff45;background:#07091dad}
.skip:focus-visible span,.skip:hover span{border-color:var(--beam)}
.studio-entry .skip.waiting { background:radial-gradient(ellipse at 50% 50%,#2d2953,#050512 55%) }
.waiting::after{content:'';width:70px;height:2px;background:linear-gradient(90deg,transparent,var(--beam),transparent);box-shadow:0 0 20px var(--flare)}
.transport {gap:8px}
.entry-foot {gap:16px;min-height:clamp(80px,11vh,108px)}
.entry-foot button {font-size:14px;color:var(--label);padding:0 13px;min-height:40px;min-width:40px;border-radius:24px}
.transport button {border:1px solid var(--edge);background:var(--surface)}
.transport button[aria-label]{padding:0}
.transport button[aria-pressed=true]{background:var(--active);color:var(--accent);border-color:currentColor}
.selectors{background:var(--surface);border-radius:40px;padding:4px;border:1px solid var(--edge);gap:3px}
.landscape .transport button,.landscape .selectors,.landscape .entry-bar :deep(.studio-themes){background:#08091eb8;backdrop-filter:blur(12px)}
.selectors button[aria-pressed=true]{color:#fff;background:linear-gradient(110deg,var(--button-a,#5d52e9),var(--button-b,#9146cf));box-shadow:inset 0 1px 1px #ffffff62}
.entry-foot button:hover:not([aria-pressed=true]){background-color:var(--active);color:var(--text)}
.entry-foot button:disabled{opacity:.5;cursor:wait}
.still .space :is(i,b),.still .space::before,.still .space::after,.still :deep(.panorama *){
  animation-play-state:paused!important
}
@media(prefers-reduced-motion:no-preference){
  .studio-entry:not(.still) .credits {animation:arrive .7s ease-out}
  .studio-entry:not(.playing) .screen :deep(.panorama>svg) {animation:wide-camera 14s ease-in-out alternate infinite;transform-origin:34% center}
  @keyframes wide-camera{from{scale:1}to{scale:1.04}}
  @keyframes arrive{from{opacity:.4;transform:translateY(14px)}}
}
@media(max-width:1150px){
  .selectors button:not([aria-pressed=true]) span{display:none}
  .selectors button:not([aria-pressed=true]){padding:0}
  .stage,.screen :deep(.classic){width:90%;column-gap:22px;grid-template-columns:minmax(0,1fr) min(43%,412px)}
  .screen :deep(.projection){width:108%}
  [data-scene=prism] .screen :deep(.projection){width:98%}
}
@media(max-width:800px){
  .entry-bar{min-height:62px}
  .identity{font-size:17px;gap:4px}
  .identity img{width:32px;height:32px}
  .entry-bar nav{gap:14px}
  .entry-bar :deep(.studio-theme-toggle){min-width:32px;min-height:32px}
  .stage{display:flex;flex-direction:column;margin:auto;width:min(90%,438px);padding:var(--sky) 0 4px}
  .entry-foot{flex-direction:column-reverse;justify-content:center;gap:6px;padding-block:8px calc(10px + env(safe-area-inset-bottom));min-height:106px}
  .entry-foot button{font-size:13px;min-height:36px;min-width:37px}
  .selectors {padding:3px}
  .selectors button[aria-pressed=true]{padding:0 12px}
  .screen strong{left:50%;top:15%;transform:translateX(-50%);white-space:nowrap}
  .screen :deep(.classic) {width:100%;top:62px;margin:0;height:var(--sky);grid-template-columns:1fr;grid-template-rows:minmax(0,1fr)}
  .screen :deep(.projection){width:min(100vw,calc(var(--sky)*1.23));height:auto}
  [data-scene=prism] .screen :deep(.projection){width:min(96vw,var(--sky));height:auto}
  .screen :deep(.panorama){height:calc(var(--sky) + 149px);mask-image:linear-gradient(black 66%,transparent)}
  [data-scene=whale]:not(.preview) .screen :deep(.panorama){height:min(90vw,calc(var(--sky) + 138px));top:18px;mask-image:linear-gradient(transparent,black 12% 72%,transparent)}
  .landscape{background:linear-gradient(180deg,#09091c,var(--base) 70%)}
  .landscape::before{background:linear-gradient(180deg,#01041591,transparent 17%)}
  .landscape[data-tone=day]:not(.preview) .entry-foot{--label:#1e2044;--text:#171838;--active:#30186518;--edge:#42398138}
  .landscape[data-tone=day]:not(.preview) .entry-foot .transport button,.landscape[data-tone=day]:not(.preview) .selectors{background:#ffffffb0}
  .space::before{rotate:0;inset:-8%}
  .preview .screen :deep(.classic){top:46%;transform:translateY(-50%);height:70svh}
  .preview .screen :deep(.projection){width:min(96vw,74svh)}
  .preview .credits{position:absolute;grid-column:auto;width:100%;top:calc(46svh + min(43vw,23svh));left:0;right:0}
  .credits span{font-size:11px}
  .credits h2{font-size:28px;margin-top:4px}
  .preview .screen :deep(.panorama){top:45%;transform:translateY(-50%);height:min(96vw,65svh);mask-image:linear-gradient(transparent,black 15% 82%,transparent)}
  .preview .stage{padding:0;position:static}
}
@media(max-width:540px) {
  .studio-entry{--side:5%}
  .entry-bar a{width:34px;height:36px;border:1px solid var(--edge);border-radius:10px}
  .entry-bar a span{display:none}
  .entry-bar nav{gap:8px}
}
@media(max-width:360px){
  .identity{font-size:15px}.identity img{margin:0;width:26px;height:26px}
  .entry-bar nav{gap:5px}.entry-bar :deep(.studio-theme-toggle){min-width:29px}
  .selectors{gap:1px}.selectors button{min-width:35px}.selectors button[aria-pressed=true]{padding:0 8px}
}
@media(max-height:650px) and (max-width:800px){.studio-entry{--sky:115px}}
@media(prefers-reduced-motion:reduce){
  .studio-entry *,.studio-entry ::before,.studio-entry ::after{animation:none!important;transition:none!important}
}
</style>
