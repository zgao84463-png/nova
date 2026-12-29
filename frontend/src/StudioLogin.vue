<script setup>
import { ref } from 'vue'
import { ArrowRight, CircleAlert, Eye, EyeOff, LoaderCircle, LockKeyhole, ShieldCheck, UserRound } from '@lucide/vue'
import StudioCinema from './StudioCinema.vue'

defineProps({ brand: String, homepage: String, error: String, busy: Boolean })
defineEmits(['login'])
const username = defineModel('username', { type: String, required: true })
const password = defineModel('password', { type: String, required: true })
const theme = defineModel('theme', { type: String, required: true })
const visible = ref(false)
const caps = ref(false)
</script>

<template>
  <StudioCinema v-model:theme="theme" :brand="brand" :homepage="homepage" :busy="busy">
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
  </StudioCinema>
</template>

<style scoped>
.access button { display:inline-flex;justify-content:center;align-items:center;background:transparent;border:0;color:inherit;font:inherit;outline-offset:4px }
.access button:focus-visible {outline:2px solid var(--accent)}
.access {
  position:relative;isolation:isolate;pointer-events:auto;grid-column:2;width:100%;
  padding:clamp(34px,3.25vw,50px) clamp(30px,3vw,46px) 32px;
  border-radius:26px;border:1px solid transparent;
  background:linear-gradient(135deg,var(--highlight),transparent 41%) padding-box,linear-gradient(var(--plate),var(--plate)) padding-box,
    linear-gradient(135deg,#c5bbff75,var(--edge) 37%,var(--edge) 74%,#aa8cee55) border-box;
  box-shadow:0 25px 90px -25px #05041475,inset 0 1px 0 #ffffff08;
}
[data-tone=day] .access {box-shadow:0 28px 80px -36px #5451955e}
.access::before{content:"";position:absolute;top:-1px;left:8%;height:1px;width:50%;background:linear-gradient(90deg,transparent,var(--shimmer),transparent);box-shadow:0 1px 18px 1px #9a70ff35;transition:width .52s ease}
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
.field:focus-within{border-color:var(--accent);box-shadow:0 0 0 4px color-mix(in srgb,var(--accent) 13%,transparent);color:var(--accent)}
.field input{color:var(--text);background:transparent;border:0;min-width:0;flex:1;outline:none;padding:0;font-size:16px;height:100%}
.field input::placeholder{color:var(--soft);font-size:15px}
.field input::-ms-reveal{display:none}
.field button{height:42px;width:42px;border-radius:9px}
.field button:hover,.transport button:hover{color:var(--text);background:var(--highlight)}
.access .enter{width:100%;margin-top:30px;height:54px;border-radius:13px;color:white;gap:10px;
  background:linear-gradient(110deg,var(--button-a,#5d52e9),var(--button-b,#8c42dd));
  box-shadow:0 8px 28px -9px color-mix(in srgb,var(--button-a,#773efe) 55%,transparent),inset 0 1px 1px #ffffff5c;
  font-size:17px;font-weight:600;letter-spacing:.08em;position:relative;overflow:hidden;isolation:isolate
}
.enter::before{content:"";position:absolute;inset:0;background:linear-gradient(110deg,transparent 30%,#ffffff30 50%,transparent 70%);z-index:-1;transform:translateX(-105%);animation:sheen 7s 1.5s infinite}
@keyframes sheen{22%,100%{transform:translateX(105%)}}
.enter svg{transition:transform .22s}
.access .enter:hover:not(:disabled){box-shadow:0 10px 30px -7px color-mix(in srgb,var(--button-b,#8958ff) 68%,transparent),inset 0 1px 1px #fff7}
.enter:hover:not(:disabled) svg{transform:translateX(4px)}
.enter:disabled{opacity:.76;cursor:wait}
.spinner{animation:entry-spin .8s linear infinite}
@keyframes entry-spin{to{transform:rotate(360deg)}}
.access .restriction{display:flex;align-items:center;justify-content:center;gap:6px;font-size:13px;color:var(--muted);margin:25px 0 0}
.access :is(.caps,[role=alert]){display:flex;align-items:center;gap:7px;font-size:14px;margin:13px 0 -8px;color:var(--hint);overflow-wrap:anywhere}
.access [role=alert]{color:var(--error)}
.access [role=alert] svg{flex:none}


.still .enter::before{ animation-play-state:paused }
@media (max-width:800px) {
  .access{width:100%;padding:26px 27px 22px;border-radius:22px}
  .access h1{font-size:25px}
  .access .intro{margin:6px 0 22px;font-size:14px}
  .field{height:48px;gap:10px;padding-left:14px}
  .field + label{margin-top:16px}
  .access label{margin-bottom:6px}
  .access .enter{height:48px;margin-top:23px}
  .access .restriction{margin-top:19px;font-size:12px}
}
@media (max-width:540px){.access{padding-inline:22px}}
@media (max-width:360px){.access{padding-inline:17px}}
@media (prefers-reduced-motion:reduce){.access *,.access::before,.enter::before{animation:none!important;transition:none!important}}
</style>
