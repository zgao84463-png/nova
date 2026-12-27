<script setup>
import { matchesEpisode } from './catalog-search.js'
import { useDramaTitle } from './catalog-titles.js'
const displayDramaTitle = useDramaTitle(true)
import { computed, inject, nextTick, onBeforeUnmount, ref } from 'vue'
import HlsPlayer from './HlsPlayer.vue'
import { imageUrl } from './image-url.js'
import { useOperatorPermission } from './operator-permissions.js'
import { useTrafficDraft } from './traffic-draft.js'
import { episodeUrl } from './traffic-link.js'
const can = useOperatorPermission()
const draft = useTrafficDraft()
const site = inject('adminSite', ref(''))
const emit = defineEmits(['episode'])
const props = defineProps({ api: Function })
const dialog = ref(null), drama = ref(null), episode = ref(null), playback = ref(null), busy = ref(false), error = ref(''), collapsed = ref(false), query = ref('')
let version = 0
const episodes = computed(() => (drama.value?.episodes||[]).filter(e => matchesEpisode(e,query.value)))
const index = computed(() => drama.value?.episodes.findIndex(e => e.number === episode.value) ?? -1)
async function play(number) {
  const v = ++version; episode.value = number; emit('episode', number); busy.value = true; error.value = ''; playback.value = null; collapsed.value = false
  try { const r = await props.api(`/api/admin/operator/library/${drama.value.id}/episodes/${number}/playback`); if(v===version) playback.value = r } catch(e){if(v===version)error.value=e.message} finally{if(v===version)busy.value=false}
}
async function open(value, number) { version++;drama.value=value;query.value='';await nextTick();if(!dialog.value.open)dialog.value.showModal();void play(number||value.episodes[0]?.number) }
function close(){version++;playback.value=null;drama.value=null;busy.value=false;dialog.value?.close()}
function createFromPreview() {
  const id = drama.value.id, number = episode.value
  close()
  draft.start(id, number)
}
function adjacent(delta){const next=drama.value?.episodes[index.value+delta];if(next)play(next.number)}
onBeforeUnmount(()=>{version++})
defineExpose({open,close})
</script>
<template>
  <Teleport to="body"><dialog ref="dialog" class="catalog-preview" lang="zh-CN" translate="no" @cancel.prevent="close"><template v-if="drama"><header><div><small>后台预览 · 不扣金币，不计观众播放</small><h3>{{ displayDramaTitle(drama) }}</h3></div><button aria-label="关闭预览" @click="close">×</button></header><div class="catalog-preview-layout"><main><div class="preview-control"><strong>第 {{ episode }} 集</strong><button @click="collapsed=!collapsed">{{ collapsed?'展开播放器':'收起播放器' }}</button></div><div v-if="!collapsed" class="preview-video"><p v-if="busy" role="status">正在加载分集…</p><HlsPlayer v-else-if="playback" :key="drama.id+'-'+episode" :src="playback.videoUrl" :poster="imageUrl(drama.image)" autoplay @error="error='视频暂时无法播放，请重试或切换分集'" /><p v-if="error" role="alert">{{ error }} <button @click="play(episode)">重试</button></p></div><footer><button :disabled="index<=0||busy" @click="adjacent(-1)">上一集</button><button :disabled="index>=drama.episodes.length-1||busy" @click="adjacent(1)">下一集</button>
          <a v-if="drama.published!==false && episodeUrl(site, drama.id, episode)" :href="episodeUrl(site, drama.id, episode)" target="_blank" rel="noopener noreferrer">前台查看</a>
          <button v-if="drama.published!==false && draft && can('traffic.view') && can('traffic.links.manage')" @click="createFromPreview">用本集建链</button>
        </footer><details><summary>剧情简介与资料</summary><p class="preview-description">{{ drama.description||'暂无简介' }}</p><p>编号 {{ drama.id }} · {{ drama.genre||'未分类' }} · 已录入 {{ drama.episodes.length }} 集</p><p v-if="drama.en">{{ drama.en }}</p></details></main><aside><h4>选集 · {{ drama.episodes.length }} 集</h4><input v-model="query" placeholder="集数 / 标题" aria-label="搜索分集" /><div class="preview-episodes"><button v-for="ep in episodes" :key="ep.number" :class="{active:ep.number===episode}" :aria-pressed="ep.number===episode" :title="ep.title" @click="play(ep.number)">{{ ep.number }}</button></div><p v-if="!episodes.length">没有匹配的分集</p></aside></div></template></dialog></Teleport>
</template>
<style>
.catalog-preview{width:min(1240px,90vw);padding:26px;background:var(--night-raised,#fcfaff);color:var(--night-text,#665070);border:1px solid var(--night-edge,#d7c8e3);border-radius:18px;max-height:90vh;overflow:auto;box-sizing:border-box}.catalog-preview::backdrop{background:#191020bf;backdrop-filter:blur(4px)}.catalog-preview header{display:flex;justify-content:space-between;gap:20px;border-bottom:1px solid var(--night-line,#e8dfef);padding-bottom:18px;margin-bottom:20px}.catalog-preview header small{color:var(--night-muted,#9d87ac)}.catalog-preview h3{font-size:23px;line-height:1.5;margin:8px 0 0;color:var(--night-text,#4b345d)}.catalog-preview button{font:inherit;cursor:pointer;color:var(--night-accent,#805b99);border:1px solid var(--night-edge,#dacbe5);border-radius:8px;background:var(--night-surface,#fff);padding:9px 15px}.catalog-preview button:disabled{opacity:.4;cursor:default}.catalog-preview-layout{display:grid;grid-template-columns:minmax(0,1fr) 300px;gap:24px}.catalog-preview main{min-width:0}.preview-control{display:flex;justify-content:space-between;align-items:center;margin-bottom:12px}.preview-video{background:#100d16;border-radius:12px;overflow:hidden;min-height:220px;display:grid;place-items:center}.preview-video video{display:block;width:100%;max-height:57vh}.preview-video p{color:#e4d3ef;padding:24px}.catalog-preview footer a{color:inherit;text-decoration:underline}.catalog-preview footer{display:flex;justify-content:center;align-items:center;flex-wrap:wrap;gap:12px;margin:15px 0}.catalog-preview details{padding:16px;background:var(--night-subtle,#f4eef9);border-radius:10px;font-size:15px;color:var(--night-muted,#8d769b)}.catalog-preview summary{cursor:pointer;color:var(--night-accent,#76528f)}.preview-description{white-space:pre-wrap;line-height:1.8}.catalog-preview aside{background:var(--night-subtle,#f4eef9);padding:18px;border-radius:12px}.catalog-preview aside h4{margin:0 0 14px;font-size:18px}.catalog-preview input{width:100%;box-sizing:border-box;border:1px solid var(--night-edge,#ddcfe8);background:var(--night-surface,#fff);border-radius:8px;padding:10px 12px;font:inherit;color:var(--night-accent,#76528f)}.preview-episodes{display:grid;grid-template-columns:repeat(4,1fr);gap:9px;margin-top:16px;max-height:54vh;overflow:auto;padding:2px}.preview-episodes button{padding:10px 3px}.preview-episodes button.active{background:#8b62a8;color:#fff;border-color:var(--night-accent-border,#8b62a8)}
@media(max-width:760px){
  dialog.catalog-preview{padding:14px;width:96vw;max-height:94dvh}
  .catalog-preview .catalog-preview-layout{grid-template-columns:minmax(0,1fr);gap:12px}
  .catalog-preview header{margin-bottom:12px;padding:0 0 10px}
  .catalog-preview header h3{font-size:17px;line-height:1.3;margin:4px 0;overflow-wrap:anywhere}
  .catalog-preview .preview-video{min-height:95px;max-height:40dvh}
  .catalog-preview .preview-video video,.catalog-preview .preview-video>div{max-height:40dvh}
  .catalog-preview main footer{gap:6px;margin:10px 0}
  .catalog-preview main footer :is(button,a){font-size:14px;padding:9px 7px}
  .catalog-preview main footer a{order:1}
  .catalog-preview main details{padding:9px}
}
</style>
