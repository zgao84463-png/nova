<script setup>
import { computed, ref, shallowRef, onMounted } from 'vue'
import { useDocumentVisibility, useEventListener } from '@vueuse/core'
import {
  ArrowRight, ArrowUpRight, CircleAlert, Eye, EyeOff, LoaderCircle,
  LockKeyhole, Pause, Play, RotateCw, ShieldCheck, SkipForward, UserRound
} from '@lucide/vue'
import StudioThemePicker from './StudioThemePicker.vue'

const props = defineProps({ brand: String, homepage: String, error: String, busy: Boolean })
defineEmits(['login'])
const username = defineModel('username', { type: String, required: true })
const password = defineModel('password', { type: String, required: true })
const theme = defineModel('theme', { type: String, required: true })
const visible = ref(false)
const caps = ref(false)
const Opening = shallowRef()
const prism = ref(props.brand === 'GLOWS')
const motion = window.matchMedia('(prefers-reduced-motion: reduce)')
const reduced = ref(motion.matches)
useEventListener(motion, 'change', event => { reduced.value = event.matches })
const visibility = useDocumentVisibility()
const paused = ref(false)
try { paused.value = localStorage.getItem('studio.login.paused') === '1' } catch {}
function setPaused(value) {
  paused.value = value
  try { localStorage.setItem('studio.login.paused', value ? '1' : '0') } catch {}
}
const still = computed(() => !Opening.value || paused.value || reduced.value || visibility.value !== 'visible')
const take = ref(0)
function replay() {
  if (paused.value) setPaused(false)
  take.value++
}
onMounted(async () => {
  try { Opening.value = (await import('./StudioOpening.vue')).default }
  catch { Opening.value = null }
})
</script>

<template>
  <main class="studio-entry" lang="zh-CN" translate="no" :data-tone="theme" :class="{ still }">
    <div class="space" aria-hidden="true"><i></i><i></i><b></b><b></b></div>
    <header class="entry-bar">
      <div class="identity"><img src="/favicon.svg" alt="" width="38" height="38"><strong>{{ brand }}</strong> Studio</div>
      <nav aria-label="登录页工具">
        <StudioThemePicker v-model="theme" />
        <a :href="homepage" aria-label="返回前台" title="返回前台"><span>返回前台</span><ArrowUpRight :size="17" aria-hidden="true" /></a>
      </nav>
    </header>

    <div class="stage">
      <div class="screen" :class="{ prism }" aria-hidden="true">
        <component v-if="Opening" :is="Opening" :key="take" :brand="brand" :prism="prism" :theme="theme" :paused="still" />
        <strong v-else-if="Opening === null">{{ brand }} Studio</strong>
      </div>
      <form class="access" method="post" novalidate aria-labelledby="access-title" :aria-busy="busy" @submit.prevent="visible = false; $emit('login')">
        <h1 id="access-title">后台登录</h1>
        <p class="intro">短剧内容与投放管理</p>
        <label for="studio-user">后台账号</label>
        <div class="field">
          <UserRound :size="19" aria-hidden="true" />
          <input id="studio-user" v-model="username" name="username" required autocomplete="username" autocapitalize="none"
            spellcheck="false" placeholder="管理员或投手账号" :readonly="busy">
        </div>
        <label for="studio-password">登录密码</label>
        <div class="field">
          <LockKeyhole :size="18" aria-hidden="true" />
          <input id="studio-password" name="password" required :value="password" @input="password = $event.target.value"
            :type="visible ? 'text' : 'password'"
            autocomplete="current-password" autocapitalize="none" spellcheck="false"
            placeholder="请输入登录密码" :readonly="busy" @blur="caps = false" @keyup="caps = $event.getModifierState('CapsLock')">
          <button type="button" :aria-label="visible ? '隐藏密码' : '显示密码'" @click="visible = !visible">
            <component :is="visible ? EyeOff : Eye" :size="19" aria-hidden="true" />
          </button>
        </div>
        <p v-if="caps" class="caps" role="status">大写锁定已开启</p>
        <p v-if="error" role="alert"><CircleAlert :size="16" aria-hidden="true" />{{ error }}</p>
        <button class="enter" :disabled="busy" type="submit">
          <template v-if="busy"><LoaderCircle class="spinner" :size="18" aria-hidden="true" />正在登录…</template>
          <template v-else>登录<ArrowRight :size="19" aria-hidden="true" /></template>
        </button>
        <p class="restriction"><ShieldCheck :size="15" aria-hidden="true" />仅限授权管理员及投手访问</p>
      </form>
    </div>

    <div class="entry-foot">
      <div v-if="Opening" class="transport" role="group" aria-label="片头控制">
        <template v-if="!reduced">
          <button type="button" :aria-label="paused ? '继续动画' : '暂停动画'" :title="paused ? '继续动画' : '暂停动画'" @click="setPaused(!paused)">
            <component :is="paused ? Play : Pause" :size="15" fill="currentColor" aria-hidden="true" />
          </button>
          <button type="button" aria-label="重播片头" title="重播片头" @click="replay">
            <RotateCw :size="16" aria-hidden="true" />
          </button>
        </template>
        <button type="button" :title="prism ? '切换至星球片头' : '切换至晶体片头'" @click="prism = !prism; take++"><SkipForward :size="15" aria-hidden="true" />切换片头</button>
      </div>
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
.identity,.entry-bar nav,.transport{display:flex;align-items:center}
.identity{font-size:21px;font-weight:400;letter-spacing:-.03em;gap:6px}
.identity strong{font-size:1.07em;font-weight:750;letter-spacing:.045em}
.identity img{margin-right:4px;border-radius:11px}
.entry-bar nav{gap:24px;font-size:14px}
.entry-bar a{padding:6px 0;color:var(--label)}
.entry-bar a:hover{color:var(--accent)}
.entry-bar :deep(.studio-themes) {border-radius:13px;border:1px solid var(--edge);padding:3px;display:flex;gap:2px;background:var(--surface)}
.entry-bar :deep(.studio-theme-toggle){background:transparent;color:var(--muted);padding:0;min-width:37px;min-height:32px;border-radius:9px;display:grid;place-items:center}
.entry-bar :deep(.studio-theme-toggle span){display:none}
.entry-bar :deep(.studio-theme-toggle[data-state=on]){color:var(--accent);background:var(--active)}
.entry-bar :deep(.studio-theme-toggle:hover){color:var(--text)}
.stage {
  width:min(86%,1320px);align-self:center;justify-self:center;
  display:grid;grid-template-columns:minmax(0,1fr) clamp(390px,32vw,456px);
  align-items:center;column-gap:clamp(30px,5vw,90px);padding:16px 0;
}
.screen{position:relative;width:100%;display:grid;place-items:center;pointer-events:none}
.screen :deep(.projection){position:absolute;width:112%;aspect-ratio:1;max-width:90vh;max-width:90svh}
.screen.prism :deep(.projection){width:101%;max-width:80vh;max-width:80svh}
.screen strong{font-size:clamp(26px,4vw,42px);letter-spacing:.06em}
.access {
  position:relative;isolation:isolate;
  padding:clamp(34px,3.25vw,50px) clamp(30px,3vw,46px) 32px;
  border-radius:26px;border:1px solid transparent;
  background:linear-gradient(135deg,var(--highlight),transparent 41%) padding-box,linear-gradient(var(--plate),var(--plate)) padding-box,
    linear-gradient(135deg,#c5bbff75,var(--edge) 37%,var(--edge) 74%,#aa8cee55) border-box;
  box-shadow:0 25px 90px -25px #05041475,inset 0 1px 0 #ffffff08;
}
[data-tone=day] .access {box-shadow:0 28px 80px -36px #5451955e}
.access:before{content:"";position:absolute;top:-1px;left:8%;height:1px;width:50%;background:linear-gradient(90deg,transparent,var(--shimmer),transparent);box-shadow:0 1px 18px 1px #9a70ff35;transition:width .52s ease}
.access:focus-within::before {width:84%}
.access h1{font-size:clamp(28px,2.2vw,33px);font-weight:650;line-height:1.3;margin:0;letter-spacing:.04em}
.access .intro{font-size:15px;color:var(--muted);margin:9px 0 32px}
.access label{display:block;margin-bottom:9px;font-size:14px;color:var(--label);font-weight:500}
.field,.field button {display:flex;align-items:center;color:var(--soft)}
.field {
  background:var(--field);border:1px solid var(--edge);height:54px;border-radius:13px;
  padding:0 5px 0 17px;gap:12px;transition:border-color .2s,box-shadow .2s,color .2s
}
.field + label{margin-top:21px}
.field:focus-within{border-color:#9f84ff;box-shadow:0 0 0 4px #8261ff1c;color:var(--accent)}
.field input{color:var(--text);background:transparent;border:0;min-width:0;flex:1;outline:none;padding:0;font-size:16px;height:100%}
.field input::placeholder{color:var(--soft);font-size:15px}
.field input::-ms-reveal{display:none}
.field button{height:42px;width:42px;border-radius:9px}
.field button:hover,.transport button:hover{color:var(--text);background:var(--highlight)}
.access .enter{width:100%;margin-top:30px;height:54px;border-radius:13px;color:white;gap:10px;
  background:linear-gradient(108deg,#5d52e9,#7242e8 58%,#8c42dd);
  box-shadow:0 8px 28px -9px #773efe99,inset 0 1px 1px #ffffff5c;
  font-size:17px;font-weight:600;letter-spacing:.08em;position:relative;overflow:hidden;isolation:isolate
}
.enter::before{content:"";position:absolute;inset:0;background:linear-gradient(110deg,transparent 30%,#ffffff30 50%,transparent 70%);z-index:-1;transform:translateX(-105%);animation:sheen 7s 1.5s infinite}
@keyframes sheen{22%,100%{transform:translateX(105%)}}
.enter svg{transition:transform .22s}
.access .enter:hover:not(:disabled){box-shadow:0 10px 30px -7px #8958ffbb,inset 0 1px 1px #fff7}
.enter:hover:not(:disabled) svg{transform:translateX(4px)}
.enter:disabled{opacity:.76;cursor:wait}
.spinner{animation:entry-spin .8s linear infinite}
@keyframes entry-spin{to{transform:rotate(360deg)}}
.access .restriction{display:flex;align-items:center;justify-content:center;gap:6px;font-size:13px;color:var(--muted);margin:25px 0 0}
.access :is(.caps,[role=alert]){display:flex;align-items:center;gap:7px;font-size:14px;margin:13px 0 -8px;color:var(--hint);overflow-wrap:anywhere}
.access [role=alert]{color:var(--error)}
.access [role=alert] svg{flex:none}
.transport{color:var(--muted);gap:8px}
.transport button{border:1px solid var(--edge);border-radius:32px;height:36px;min-width:36px;font-size:13px}
.transport button:last-child{padding-inline:15px}
@media(pointer:coarse) {
  .transport button{min-width:42px;height:42px}
  .entry-bar :deep(.studio-theme-toggle){min-height:36px}
}
.still .space :is(i,b),.still .space::before,.still .space::after,.still .enter::before{animation-play-state:paused}
@media(max-width:1100px) {
  .stage{width:90%;column-gap:22px;grid-template-columns:minmax(0,1fr) min(43%,412px)}
  .screen :deep(.projection){width:108%}
  .screen.prism :deep(.projection){width:98%}
}
@media(max-width:800px) {
  .entry-bar,.entry-foot{min-height:62px}
  .identity{font-size:17px;gap:4px}
  .identity img{width:32px;height:32px}
  .entry-bar nav{gap:14px}
  .entry-bar :deep(.studio-theme-toggle){min-width:32px;min-height:32px}
  .stage{display:flex;flex-direction:column;margin:auto;width:min(90%,438px);padding:6px 0}
  .screen{height:clamp(148px,100vh - 565px,325px);height:clamp(148px,100svh - 565px,325px)}
  .screen :deep(.projection){width:auto;height:132%;max-width:115%}
  .screen.prism :deep(.projection){width:auto;height:108%;max-width:102%}
  .access{width:100%;padding:26px 27px 22px;border-radius:22px}
  .access h1{font-size:25px}
  .access .intro{margin:6px 0 22px;font-size:14px}
  .field{height:48px;gap:10px;padding-left:14px}
  .field + label{margin-top:16px}
  .access label{margin-bottom:6px}
  .access .enter{height:48px;margin-top:23px}
  .access .restriction{margin-top:19px;font-size:12px}
  .entry-foot{justify-content:center}
  .space::before{rotate:0deg;inset:-8%}
  .space{background:radial-gradient(ellipse 90% 36% at 50% 20%,#593ac777,transparent)}
}
@media(max-width:540px) {
  .studio-entry{--side:5%}
  .entry-bar a{width:34px;height:36px;border:1px solid var(--edge);border-radius:10px}
  .entry-bar a span{display:none}
  .entry-bar nav{gap:8px}
  .access{padding-inline:22px}
}
@media(max-width:360px){.identity{font-size:15px}.identity img{margin:0;width:26px;height:26px}.entry-bar nav{gap:5px}.entry-bar :deep(.studio-theme-toggle){min-width:29px}.access{padding-inline:17px}}
@media(max-height:650px) and (max-width:800px){.screen{height:132px}}
@media(prefers-reduced-motion:reduce){.studio-entry *,.studio-entry ::before,.studio-entry ::after{animation:none!important;transition:none!important}}
</style>
