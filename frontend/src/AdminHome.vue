<script setup>
import { useOperatorPermission } from './operator-permissions.js'
const can = useOperatorPermission()
import StudioDialog from './StudioDialog.vue'
import { GalleryHorizontal, LayoutGrid, LogOut, ArrowUpRight, Save } from '@lucide/vue'
import { computed, onMounted, ref } from 'vue'
import SearchableSelect from './SearchableSelect.vue'
import ImagePicker from './ImagePicker.vue'
const props = defineProps({ api: Function, dramas: Array, tags: Object, homepage: { type: String, default: '/' } })
const config = ref(null), busy = ref(false), imageBusy = ref(false), error = ref(''), message = ref('')
const picks = ref({})
const options = computed(() => props.dramas.map(d => ({ value: d.id, label: `${d.title} · #${d.id}`, keywords: d.en })))
const genres = computed(() => [{ value: '', label: '全部类型' }, ...(props.tags?.genres || []).map(g => ({ value: g, label: g }))])
const drama = id => props.dramas.find(d => d.id === id)
async function load() {
  busy.value = true; error.value = ''
  try { config.value = await props.api('/api/admin/home'); config.value.exitRecommendations ||= { enabled: true, dramaIds: [] } } catch (e) { error.value = e.message } finally { busy.value = false }
}
async function save() {
  if (busy.value || imageBusy.value) return
  busy.value = true; error.value = ''; message.value = ''
  try {
    config.value = await props.api('/api/admin/home', { method: 'PUT', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(config.value) })
    message.value = '首页及退出推荐配置已保存，刷新前台即可查看。'
  } catch (e) { error.value = e.message } finally { busy.value = false }
}
function addPick(key, target, max) {
  const id = picks.value[key]
  if (id && !target.includes(id) && target.length < max) target.push(id)
  picks.value[key] = ''
}
function move(items, index, step) { const to = index + step; if (to >= 0 && to < items.length) [items[index], items[to]] = [items[to], items[index]] }
const section=ref(null), editingIndex=ref(-1)
const sources={manual:'手动选择与排序',popular:'按热度自动推荐',latest:'按最新自动推荐',rating:'按评分自动推荐'}
function editSection(index=-1){
  editingIndex.value=index
  const current=config.value.sections[index]
  section.value=current ? {...current,dramaIds:[...current.dramaIds]} :
    {id:'section-'+Date.now(),title:'Recommended for you',layout:'posters',mode:'manual',limit:12,genre:'',enabled:true,dramaIds:[]}
}
function applySection(){
  if(!section.value || busy.value)return
  if(editingIndex.value<0)config.value.sections.push(section.value)
  else config.value.sections.splice(editingIndex.value,1,section.value)
  section.value=null
  message.value=''
}
onMounted(load)
</script>
<template>
  <div class="home-config">
    <div class="home-config-toolbar"><div><h2 class="studio-panel-title"><LayoutGrid :size="18" aria-hidden="true" />首页展示配置</h2><p>前台标题请填写英文。More 会打开按该版块类型和排序展示的完整片单。</p></div><a class="admin-soft-button" :href="homepage" target="_blank" rel="noopener">预览首页<ArrowUpRight :size="15" aria-hidden="true" /></a></div>
    <div v-if="error" class="admin-alert error" role="alert">{{ error }}</div><div v-if="message" class="admin-alert success" role="status">{{ message }}</div>
    <p v-if="busy && !config">正在加载配置…</p><button v-if="!config && !busy" class="admin-soft-button" @click="load">重新加载</button>
    <p v-if="!can('home.edit')" class="admin-hint">当前仅可查看首页配置。</p>
    <form v-if="config" @submit.prevent="can('home.edit') && save()">
      <fieldset :disabled="busy || !can('home.edit')" :inert="!can('home.edit')" class="home-config-fieldset">
        <section class="home-config-card"><div class="home-config-heading"><div><h3 class="studio-panel-title"><GalleryHorizontal :size="18" aria-hidden="true" />首页大图推荐</h3><p>最多选择 6 部，可调整顺序。未选剧时自动展示热度最高的作品。</p></div><label class="home-config-toggle"><input v-model="config.hero.enabled" type="checkbox" />启用</label></div>
          <div class="home-config-columns"><div><label>添加推荐短剧<SearchableSelect drama v-model="picks.hero" :options="options.filter(d => !config.hero.dramaIds.includes(d.value))" aria-label="大图推荐短剧" :disabled="config.hero.dramaIds.length >= 6" @change="addPick('hero', config.hero.dramaIds, 6)" /></label>
            <ol class="home-picked-list"><li v-for="(id, index) in config.hero.dramaIds" :key="id"><span><b>{{ index + 1 }}</b>{{ drama(id)?.title || `已删除作品 #${id}` }}</span><div><button type="button" :disabled="index === 0" aria-label="推荐上移" @click="move(config.hero.dramaIds, index, -1)">↑</button><button type="button" :disabled="index === config.hero.dramaIds.length - 1" aria-label="推荐下移" @click="move(config.hero.dramaIds, index, 1)">↓</button><button type="button" aria-label="移除推荐" @click="config.hero.dramaIds.splice(index, 1)">移除</button></div></li></ol>
          </div><div><ImagePicker v-model="config.hero.image" :api="api" :disabled="busy" label="备用封面（仅短剧未设置封面时使用）" @busy="imageBusy = $event" /><p>推荐展示直接使用当前短剧的完整封面，保持原图比例。</p><button v-if="config.hero.image" type="button" class="admin-soft-button" :disabled="imageBusy" @click="config.hero.image = ''">清除备用封面</button></div></div>
        </section>
        <section class="home-config-card"><div class="home-config-heading"><div><h3 class="studio-panel-title"><LogOut :size="18" aria-hidden="true" />退出播放推荐</h3><p>点击播放页 × 或手机返回时显示。默认跟随首页大图推荐，自动排除当前剧；也可单独选择最多 6 部并排序。</p></div><label class="home-config-toggle"><input v-model="config.exitRecommendations.enabled" type="checkbox" />启用退出推荐</label></div>
          <p v-if="!config.exitRecommendations.dramaIds.length" class="home-config-hint">当前使用：首页推荐短剧。</p>
          <label>添加退出推荐短剧<SearchableSelect drama v-model="picks.exit" :options="options.filter(d => !config.exitRecommendations.dramaIds.includes(d.value))" aria-label="退出推荐短剧" :disabled="config.exitRecommendations.dramaIds.length >= 6" @change="addPick('exit', config.exitRecommendations.dramaIds, 6)" /></label>
          <ol class="home-picked-list"><li v-for="(id, index) in config.exitRecommendations.dramaIds" :key="id"><span><b>{{ index + 1 }}</b>{{ drama(id)?.title || `已删除作品 #${id}` }}</span><div><button type="button" :disabled="index === 0" aria-label="退出推荐上移" @click="move(config.exitRecommendations.dramaIds, index, -1)">↑</button><button type="button" :disabled="index === config.exitRecommendations.dramaIds.length - 1" aria-label="退出推荐下移" @click="move(config.exitRecommendations.dramaIds, index, 1)">↓</button><button type="button" @click="config.exitRecommendations.dramaIds.splice(index, 1)">移除</button></div></li></ol>
          <button v-if="config.exitRecommendations.dramaIds.length" type="button" class="admin-soft-button" @click="config.exitRecommendations.dramaIds.splice(0)">恢复使用首页推荐</button>
        </section>
        <section v-for="(section, index) in config.sections" :key="section.id" class="home-config-card"><div class="home-config-heading"><div><span class="home-config-number">版块 {{ index + 1 }}</span><h3>{{ section.title || '新推荐版块' }}</h3></div><div class="home-section-actions"><label class="home-config-toggle"><input v-model="section.enabled" type="checkbox" />启用</label><button type="button" aria-haspopup="dialog" @click="editSection(index)">编辑版块</button><button type="button" :disabled="index === 0" aria-label="版块上移" @click="move(config.sections, index, -1)">↑</button><button type="button" :disabled="index === config.sections.length - 1" aria-label="版块下移" @click="move(config.sections, index, 1)">↓</button><button type="button" @click="config.sections.splice(index, 1)">删除版块</button></div></div>
          <p class="section-overview">{{ section.layout==='details' ? '海报与剧情简介' : '竖版海报网格' }} · {{ sources[section.mode] }} · 最多 {{ section.limit }} 部 · {{ section.genre || '全部类型' }}</p>
          <p v-if="section.mode==='manual' && section.dramaIds.length" class="home-config-hint">{{ section.dramaIds.map(id=>drama(id)?.title || '#'+id).join('、') }}</p>
        </section>
        <button type="button" class="admin-soft-button" :disabled="config.sections.length >= 6" aria-haspopup="dialog" @click="editSection()">＋ 添加推荐版块（{{ config.sections.length }}/6）</button>
      </fieldset><div v-if="can('home.edit')" class="home-save-bar"><span>点击保存后生效，已关闭的版块不会在首页显示。</span><button type="submit" class="admin-primary-button" :disabled="busy || imageBusy"><Save :size="16" aria-hidden="true" />{{ busy ? '保存中…' : '保存首页配置' }}</button></div>
    </form>
    <StudioDialog v-if="section" :title="editingIndex<0?'添加推荐版块':'编辑推荐版块'" :locked="busy"
      subtitle="应用到草稿后，点击「保存首页配置」才会生效。" size="wide" stable @close="section=null">
      <form class="studio-form" @submit.prevent="applySection">
          <div class="home-config-fields"><label>英文标题<input v-model="section.title" maxlength="80" required placeholder="Trending now" /></label><label>展示样式<select v-model="section.layout"><option value="posters">竖版海报网格</option><option value="details">海报与剧情简介</option></select></label><label>内容来源<select v-model="section.mode"><option value="popular">按热度自动推荐</option><option value="latest">按最新自动推荐</option><option value="rating">按评分自动推荐</option><option value="manual">手动选择与排序</option></select></label><label>展示数量<input v-model.number="section.limit" type="number" min="1" max="24" required /></label><label>{{ section.mode === 'manual' ? 'More 跳转类型' : '筛选类型 / More 跳转类型' }}<SearchableSelect v-model="section.genre" :options="genres" aria-label="推荐版块类型" /></label></div>
          <template v-if="section.mode === 'manual'"><label>添加推荐短剧<SearchableSelect drama v-model="picks[section.id]" :options="options.filter(d => !section.dramaIds.includes(d.value))" aria-label="版块推荐短剧" :disabled="section.dramaIds.length >= 24" @change="addPick(section.id, section.dramaIds, 24)" /></label><ol class="home-picked-list"><li v-for="(id, n) in section.dramaIds" :key="id"><span><b>{{ n + 1 }}</b>{{ drama(id)?.title || `已删除作品 #${id}` }}</span><div><button type="button" :disabled="n === 0" aria-label="推荐上移" @click="move(section.dramaIds, n, -1)">↑</button><button type="button" :disabled="n === section.dramaIds.length - 1" aria-label="推荐下移" @click="move(section.dramaIds, n, 1)">↓</button><button type="button" @click="section.dramaIds.splice(n, 1)">移除</button></div></li></ol><p class="home-config-hint">只展示前 {{ section.limit }} 部推荐；为空时前台显示空状态。More 可继续浏览全部片库。</p></template>
          <div class="studio-form-actions">
            <button class="admin-secondary" type="button" @click="section=null">取消</button>
            <button class="admin-primary" :disabled="busy">应用到草稿</button>
          </div>
      </form>
    </StudioDialog>
  </div>
</template>
<style scoped>
.home-config{display:grid;gap:18px}.home-config-toolbar,.home-config-heading{display:flex;justify-content:space-between;align-items:center;gap:20px}.home-config-toolbar h2{margin:0;color:var(--night-text,#493357);font-size:22px}.home-config p{color:var(--night-muted,#9d8aaa);font-size:15px;line-height:1.8;margin:6px 0}.home-config-fieldset{border:0;margin:0;padding:0;min-width:0}.home-config-card{background:var(--night-surface,white);border:1px solid var(--night-line,#eee6f4);border-radius:18px;padding:24px;margin-bottom:20px}.home-config-heading{padding-bottom:18px;margin-bottom:18px;border-bottom:1px solid var(--night-line,#f2ebf7)}.home-config-heading h3{font-size:19px;color:var(--night-text,#614575);margin:3px 0}.home-config-number{font-size:14px;color:var(--night-muted,#b29abd)}.home-config-toggle{display:flex!important;align-items:center;gap:7px;white-space:nowrap}.home-config input[type=checkbox]{width:15px;height:15px;margin:0}.home-config-columns{display:grid;grid-template-columns:1fr 1fr;gap:30px}.home-config-fields{display:grid;grid-template-columns:2fr 1.3fr 1.3fr .7fr 1.5fr;gap:15px;margin-bottom:18px}.home-config label{display:block;font-size:15px;color:var(--night-muted,#796288)}.home-config label>input:not([type=checkbox]),.home-config label>select{box-sizing:border-box;width:100%;margin-top:7px;padding:11px 12px;border:1px solid var(--night-line,#e4dcea);border-radius:8px;background:var(--night-raised,#fbfafd);color:var(--night-text,#55465f);font:inherit}.home-picked-list{list-style:none;padding:0;display:grid;gap:8px}.home-picked-list li{display:flex;justify-content:space-between;align-items:center;gap:10px;background:var(--night-raised,#faf7fd);border-radius:9px;padding:10px 12px;color:var(--night-text,#6b517a);font-size:15px}.home-picked-list li>span{display:flex;align-items:center;gap:10px;min-width:0;overflow-wrap:anywhere}.home-picked-list b{font-size:14px;color:var(--night-muted,#b29abd)}.home-picked-list li>div,.home-section-actions{display:flex;align-items:center;gap:6px;flex-shrink:0}.home-picked-list button,.home-section-actions button{border:1px solid var(--night-line,#e9dff1);background:var(--night-surface,white);border-radius:6px;padding:6px 9px;font:inherit;color:var(--night-accent,#956eb0);cursor:pointer}.home-config button:disabled{opacity:.45;cursor:not-allowed}.home-save-bar{position:sticky;bottom:10px;z-index:3;background:#fffc;padding:15px 20px;border:1px solid var(--night-line,#e9dff1);border-radius:14px;display:flex;align-items:center;justify-content:space-between;gap:20px;margin-top:20px;backdrop-filter:blur(12px)}.home-save-bar>span{font-size:15px;color:var(--night-muted,#9c86aa)}.home-save-bar button{padding:12px 24px;background:#9c7db4;color:#fff;border:0;border-radius:9px;cursor:pointer}.home-config .admin-soft-button{border:1px solid var(--night-line,#e4dcea);background:var(--night-surface,white);color:var(--night-accent,#9a77b3);padding:10px 14px;text-decoration:none;border-radius:9px;font-size:15px;white-space:nowrap;cursor:pointer}@media(max-width:1100px){.home-config-fields{grid-template-columns:repeat(2,minmax(0,1fr))}}@media(max-width:720px){.home-config-columns{grid-template-columns:1fr}.home-config-card{padding:16px}.home-config-heading,.home-config-toolbar{align-items:flex-start;flex-direction:column}.home-section-actions{flex-wrap:wrap}.home-save-bar>span{display:none}.home-save-bar{justify-content:flex-end}}
</style>
