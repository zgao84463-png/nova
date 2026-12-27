<script setup>
import StudioInspector from './StudioInspector.vue'
const inspector=ref(null)
import { Film, ListVideo, Clapperboard } from '@lucide/vue'
import { computed, inject, nextTick, onMounted, ref, watch } from 'vue'
import AdminIcon from './AdminIcon.vue'
import AdminPagination from './AdminPagination.vue'
import SearchableSelect from './SearchableSelect.vue'
import { usePagination } from './use-pagination.js'
import { imageUrl } from './image-url.js'
import AdminLibraryPreview from './AdminLibraryPreview.vue'
import { useDramaTitle } from './catalog-titles.js'
const displayDramaTitle = useDramaTitle()
import { useOperatorPermission } from './operator-permissions.js'
import { useTrafficDraft } from './traffic-draft.js'
import { episodeUrl } from './traffic-link.js'
const can=useOperatorPermission()
const draft = useTrafficDraft()
const site = inject('adminSite', ref(''))
const selectedEpisode = ref(null)
const previewUrl = computed(() => episodeUrl(site.value, current.value?.id, selectedEpisode.value))
const canCreate = computed(() => draft && can('traffic.view') && can('traffic.links.manage'))
async function selectDrama(drama) {
  selectedId.value = drama.id
  await nextTick()
  inspector.value?.reveal()
}

const props = defineProps({ api: { type: Function, required: true } })
const catalog = ref([]), selectedId = ref(null), loading = ref(false), error = ref('')
const query = ref(''), genre = ref(''), tag = ref(''), status = ref(''), sort = ref('default')
function labels(value) {
  if (Array.isArray(value)) return value
  try { const list = JSON.parse(value || '[]'); return Array.isArray(list) ? list : [] } catch { return [] }
}
const genres = computed(() => [...new Set(catalog.value.map(d => d.genre).filter(Boolean))].sort())
const tags = computed(() => [...new Set(catalog.value.flatMap(d => labels(d.tags)))].sort())
const statuses = computed(() => [...new Set(catalog.value.map(d => d.status).filter(Boolean))].sort())
const filtered = computed(() => {
  const term = query.value.trim().toLowerCase()
  const rows = catalog.value.filter(d => (!term || [d.id, d.title, d.chineseTitle, d.en, d.genre, d.description, ...labels(d.tags)].join(' ').toLowerCase().includes(term))
    && (!genre.value || d.genre === genre.value) && (!tag.value || labels(d.tags).includes(tag.value)) && (!status.value || d.status === status.value))
  if (sort.value === 'new') rows.sort((a, b) => b.id - a.id)
  if (sort.value === 'title') rows.sort((a, b) => displayDramaTitle(a).localeCompare(displayDramaTitle(b), 'zh-CN'))
  return rows
})
const pager = usePagination(filtered), current = computed(() => filtered.value.find(d => d.id === selectedId.value))
const episodeQuery = ref('')
const preview = ref(null)
function play(ep) { if(!can('library.preview'))return; preview.value?.open(current.value,ep.number) }
const filteredEpisodes = computed(() => (current.value?.episodes || []).filter(ep => !episodeQuery.value.trim()
  || [ep.number, ep.title].join(' ').toLowerCase().includes(episodeQuery.value.trim().toLowerCase())))
const episodePager = usePagination(filteredEpisodes)
watch([query, genre, tag, status, sort], () => { pager.page.value = 1 })
watch(filtered, rows => {
  if (!rows.some(d => d.id === selectedId.value)) selectedId.value = rows.length === 1 ? rows[0].id : null
})
watch(current, drama => {
  episodeQuery.value = ''
  episodePager.page.value = 1
  selectedEpisode.value = drama?.episodes?.[0]?.number ?? null
})
watch(episodeQuery, () => { episodePager.page.value = 1 })
function reset() { query.value = ''; genre.value = ''; tag.value = ''; status.value = ''; sort.value = 'default' }
async function load() {
  if (loading.value) return
  loading.value = true; error.value = ''
  try {
    const [rows, translations] = await Promise.all([props.api('/api/admin/operator/library'), props.api('/api/admin/catalog-titles')])
    catalog.value = rows.map(d => ({ ...d, chineseTitle: translations[d.id] || '' }))
    if (!catalog.value.some(d => d.id === selectedId.value)) selectedId.value = catalog.value[0]?.id ?? null
  } catch (failure) { error.value = failure.message } finally { loading.value = false }
}
onMounted(load)
</script>

<template>
  <div class="operator-library">
    <div class="section-head"><span class="admin-hint">共 {{ catalog.length }} 部短剧 · 只读</span><button class="admin-secondary" :disabled="loading" @click="load">{{ loading ? '刷新中…' : '刷新片库' }}</button></div>
    <p v-if="error" class="admin-error" role="alert">{{ error }}</p>
    <section class="library-layout">
      <aside class="admin-card drama-list">
        <div class="section-head"><h2 class="studio-panel-title"><Film :size="18" aria-hidden="true" />短剧目录</h2></div>
        <div class="catalog-search"><AdminIcon name="search" :size="17" /><input v-model="query" aria-label="搜索短剧" placeholder="搜索名称、简介、类型、标签" /></div>
        <div class="admin-filter-grid compact-filters">
          <label>类型<SearchableSelect v-model="genre" :options="[{value:'',label:'全部类型'},...genres.map(v=>({value:v,label:v}))]" /></label>
          <label>标签<SearchableSelect v-model="tag" :options="[{value:'',label:'全部标签'},...tags.map(v=>({value:v,label:v}))]" /></label>
          <label>剧集状态<SearchableSelect v-model="status" :options="[{value:'',label:'全部状态'},...statuses.map(v=>({value:v,label:v}))]" /></label>
          <label>排序<select v-model="sort"><option value="default">默认顺序</option><option value="new">最新添加</option><option value="title">名称顺序</option></select></label>
          <button class="admin-secondary" @click="reset">重置</button>
        </div>
        <button v-for="drama in pager.items.value" :key="drama.id" class="drama-item" :class="{selected:drama.id===selectedId}" @click="selectDrama(drama)">
          <span class="drama-thumbnail"><AdminIcon name="film" :size="19" /><img v-if="drama.image" :src="imageUrl(drama.image)" alt="" loading="lazy" referrerpolicy="no-referrer" /></span>
          <span class="drama-list-copy"><span>{{ displayDramaTitle(drama) }}</span><small>#{{ drama.id }} · {{ drama.en || drama.title }}</small><small>{{ drama.genre || '未分类' }} · {{ drama.episodes.length }} 集</small></span><span class="selection-dot" aria-hidden="true"></span>
        </button>
        <p v-if="!filtered.length" class="admin-hint">{{ loading ? '正在加载片库…' : '没有匹配的短剧' }}</p>
        <AdminPagination v-model:page="pager.page.value" v-model:size="pager.size.value" :total="filtered.length" :busy="loading" />
      </aside>
      <StudioInspector ref="inspector" v-if="current" :title="displayDramaTitle(current)">
      <div class="library-main">
        <section class="admin-card">
          <div class="section-head"><div><h2 class="studio-panel-title"><Clapperboard :size="18" aria-hidden="true" />短剧详情</h2></div><div v-if="previewUrl" class="library-actions">
            <a class="admin-secondary" :href="previewUrl" target="_blank" rel="noopener noreferrer">前台查看 · 第 {{ selectedEpisode }} 集</a>
            <button v-if="canCreate" class="admin-secondary" @click="draft.start(current.id, selectedEpisode)">用本集建链</button>
          </div></div>
          <div class="drama-preview"><span class="preview-poster"><AdminIcon name="film" :size="28" /><img v-if="current.image" :src="imageUrl(current.image)" alt="短剧海报" referrerpolicy="no-referrer" /></span><div><h3>{{ displayDramaTitle(current) }}</h3><p>{{ current.en || current.title }}</p><span class="preview-badge">{{ current.genre || '未分类' }}</span><span class="preview-episodes">{{ current.episodes.length }} 集</span></div></div>
          <dl class="library-facts"><div><dt>短剧编号</dt><dd>{{ current.id }}</dd></div><div><dt>状态</dt><dd>{{ current.status || '—' }}</dd></div><div><dt>评分</dt><dd>{{ current.rating || '—' }}</dd></div><div><dt>标签</dt><dd>{{ labels(current.tags).join('、') || '—' }}</dd></div></dl>
          <h3>剧情简介</h3><p class="library-description">{{ current.description || '暂无简介' }}</p>
        </section>
        <section class="admin-card">
          <div class="section-head"><div><h2 class="studio-panel-title"><ListVideo :size="18" aria-hidden="true" />分集信息 <span class="count-pill">{{ current.episodes.length }}</span></h2></div></div>
          <label>集数 / 标题<input v-model="episodeQuery" placeholder="搜索分集" /></label>
          <div v-for="ep in episodePager.items.value" :key="ep.number" class="episode-row"><div class="episode-info"><span class="episode-index">{{ String(ep.number).padStart(2,'0') }}</span><div><b>第 {{ ep.number }} 集</b><span>{{ ep.title }}</span></div></div><button class="admin-secondary" :disabled="!can('library.preview')" @click="play(ep)">后台观看</button></div>
          <p v-if="!filteredEpisodes.length" class="admin-hint">{{ current.episodes.length ? '没有符合条件的分集' : '暂无分集' }}</p>
          <AdminPagination v-model:page="episodePager.page.value" v-model:size="episodePager.size.value" :total="filteredEpisodes.length" />
        </section>
      </div>
      </StudioInspector>
      <section v-else class="admin-card"><p class="admin-hint">{{ loading ? '正在加载片库…' : filtered.length ? '请在目录中选择短剧' : '暂无匹配的短剧' }}</p></section>
    </section>
  </div>
  <AdminLibraryPreview ref="preview" :api="api" @episode="selectedEpisode=$event" />
</template>

<style scoped>
.library-actions{display:flex;gap:8px;align-items:center;flex-wrap:wrap}
.library-actions a{text-decoration:none}
.library-facts{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:18px;margin:24px 0}.library-facts div:last-child{grid-column:1/-1}.library-facts dt{font-size:15px;color:var(--night-muted,#867393);margin-bottom:6px}.library-facts dd{margin:0;color:var(--night-ink,#37253e);overflow-wrap:anywhere}.library-description{white-space:pre-wrap;overflow-wrap:anywhere;line-height:1.8;color:var(--night-text,#665870)}.operator-library .episode-row a{color:var(--night-accent,#8154a0);font-size:16px}.operator-library .section-head>a{text-decoration:none}
</style>
