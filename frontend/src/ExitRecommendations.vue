<script setup>
import { computed, nextTick, onMounted, ref } from 'vue'
import CloseIcon from './CloseIcon.vue'
import { imageUrl } from './image-url.js'
const props = defineProps({ items: Array, locale: String, titleFor: Function })
const emit = defineEmits(['play', 'exit'])
const active = ref(0), sheet = ref(null)
const zh = computed(() => props.locale === 'zh-CN')
const current = computed(() => props.items[active.value])
const cards = computed(() => {
  const n = props.items.length
  return n === 1 ? [{ item: current.value, offset: 0, index: 0 }] : n === 2 ? [{ item: current.value, offset: 0, index: active.value }, { item: props.items[1-active.value], offset: 1, index: 1-active.value }] : [-1,0,1].map(offset => { const index = (active.value + offset + n) % n; return { item: props.items[index], offset, index } })
})
function step(n) { active.value = (active.value + n + props.items.length) % props.items.length }
let pointerX = null
function end(event) { if (pointerX != null && Math.abs(event.clientX-pointerX)>35) step(event.clientX<pointerX ? 1 : -1); pointerX=null }
onMounted(async () => { await nextTick(); sheet.value?.focus({ preventScroll: true }) })
</script>
<template>
  <div class="exit-recommendations-backdrop" @click.self="emit('exit')">
    <section ref="sheet" class="exit-recommendations" role="dialog" aria-modal="true" aria-labelledby="exit-recommendations-title" tabindex="-1" @keydown.left.prevent="step(-1)" @keydown.right.prevent="step(1)">
      <h2 id="exit-recommendations-title">♥ {{ zh ? '猜你喜欢' : 'You May Like' }} ♥</h2>
      <div class="exit-recommendation-cards" @pointerdown="pointerX=$event.clientX" @pointerup="end" @pointercancel="pointerX=null" @pointerleave="pointerX=null">
        <button v-for="card in cards" :key="card.item.id" type="button" class="exit-recommendation-card" :class="{ active: card.offset === 0, previous: card.offset === -1, next: card.offset === 1 }" :aria-label="titleFor(card.item)" :aria-pressed="card.offset === 0" @click="active=card.index"><img :src="imageUrl(card.item.poster || card.item.image)" :alt="titleFor(card.item)" draggable="false" /><span>{{ titleFor(card.item) }}</span></button>
      </div>
      <nav v-if="items.length>1" class="exit-recommendation-dots" :aria-label="zh ? '选择推荐短剧' : 'Choose a recommendation'"><button v-for="(item,index) in items" :key="item.id" type="button" :class="{ active: index===active }" :aria-label="titleFor(item)" :aria-pressed="index===active" @click="active=index"></button></nav>
      <button class="exit-recommendation-play" type="button" @click="emit('play', current)">▶ {{ zh ? '播放' : 'Play' }}</button>
      <button type="button" class="exit-recommendation-close" :aria-label="zh ? '关闭推荐并退出播放' : 'Close recommendations and leave player'" @click="emit('exit')"><CloseIcon /></button>
    </section>
  </div>
</template>
<style scoped>
.exit-recommendations-backdrop{position:fixed;inset:0;z-index:190;display:grid;place-items:center;background:#000b;padding:24px;backdrop-filter:blur(2px)}
.exit-recommendations{width:min(100%,400px);outline:none;display:flex;flex-direction:column;align-items:center;color:#fff}
.exit-recommendations h2{margin:0 0 18px;color:#e9bcff;font-size:17px;line-height:1.4;text-shadow:0 2px 12px #c65fff99}
.exit-recommendation-cards{position:relative;width:100%;height:268px;touch-action:pan-y;user-select:none}
.exit-recommendation-card{position:absolute;left:50%;top:50%;width:158px;height:222px;padding:4px;border:2px solid #e3c3ff99;border-radius:12px;background:#17121d;transform:translate(-50%,-50%);overflow:hidden;transition:transform .22s,opacity .22s;box-shadow:0 8px 24px #0007;opacity:.75}
.exit-recommendation-card.previous{transform:translate(-115%,-50%) scale(.83)}.exit-recommendation-card.next{transform:translate(15%,-50%) scale(.83)}
.exit-recommendation-card.active{z-index:2;opacity:1;transform:translate(-50%,-50%) scale(1.1);border:3px solid #f6ddff;background:linear-gradient(145deg,#cdefff,#f6c3ea);box-shadow:0 0 24px #d985ed55}
.exit-recommendation-card img{display:block;width:100%;height:100%;object-fit:cover;border-radius:6px;pointer-events:none}.exit-recommendation-card span{position:absolute;left:4px;right:4px;bottom:4px;padding:30px 7px 8px;background:linear-gradient(transparent,#000e);font-size:12px;line-height:1.3;text-align:left;display:-webkit-box;-webkit-line-clamp:2;-webkit-box-orient:vertical;overflow:hidden;pointer-events:none}
.exit-recommendation-dots{display:flex;gap:7px;justify-content:center;margin:12px 0 20px}.exit-recommendation-dots button{width:7px;height:7px;padding:0;border-radius:99px;background:#ffffff70}.exit-recommendation-dots button.active{width:20px;background:#ffd6f5}
.exit-recommendation-play{width:180px;min-height:46px;margin-top:12px;border:1px solid #ffd9ff;border-radius:30px;background:linear-gradient(100deg,#ff80d8,#ffd1ee);color:#891546;font-size:16px;font-weight:800;box-shadow:0 0 24px #ff67cb66}
.exit-recommendation-close{display:grid;place-items:center;width:40px;height:40px;padding:10px;margin-top:24px;border-radius:50%;background:#ffffff24;color:#fff;border:1px solid #ffffff25}
.exit-recommendations button:focus-visible{outline:2px solid #fff;outline-offset:4px}
@media(max-width:400px){.exit-recommendations-backdrop{padding:14px}.exit-recommendation-card{width:140px;height:200px}.exit-recommendation-cards{height:240px}}
@media(max-height:540px){.exit-recommendations{transform:scale(.8)}.exit-recommendations-backdrop{padding:0}.exit-recommendations h2{margin-bottom:0}.exit-recommendation-close{margin-top:14px}.exit-recommendation-cards{height:220px}}
@media(prefers-reduced-motion:reduce){.exit-recommendation-card{transition:none}}
</style>
