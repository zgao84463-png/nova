<script setup>
import './showcase.css'
import './mobile-catalog.css'
import './desktop-home.css'
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import DramaCard from './DramaCard.vue'
import PosterImage from './PosterImage.vue'
import { heroSizes } from './poster-sizes.js'
import CatalogPagination from './CatalogPagination.vue'
import { siteName } from './site-brand.js'
import { imageUrl } from './image-url.js'
import { publicDescription } from './public-text.js'
import { useSiteLanguage } from './site-i18n.js'
const props = defineProps({ home: Object, genres: Array, loading: Boolean, offline: Boolean, activeNav: String, routeUrl: String, favorites: Array, accountReady: Boolean, authenticated: Boolean, api: Function, paused: Boolean })
const emit = defineEmits(['play', 'favorite', 'navigate', 'retry', 'loaded', 'login'])
const { label } = useSiteLanguage()
const heroIndex = ref(0), heroFailed = ref(false), sectionFilter = ref('all')
const heroItems = computed(() => props.home?.hero?.items || [])
const hero = computed(() => heroItems.value[heroIndex.value] || heroItems.value[0])
const heroImage = computed(() => hero.value?.image || props.home?.hero?.image)
const previousHero = computed(() => heroItems.value[(heroIndex.value - 1 + heroItems.value.length) % heroItems.value.length])
const nextHero = computed(() => heroItems.value[(heroIndex.value + 1) % heroItems.value.length])
let heroTouch = null
const stage = ref(null), autoplayPaused = ref(false), visible = ref(true)
let heroTimer = null, mobileViewport = null, reducedMotion = null, observer
function syncMotion() {
  autoplayPaused.value = !!reducedMotion?.matches || !!navigator.connection?.saveData
  scheduleHeroAutoplay()
}
function stopHeroAutoplay() { clearTimeout(heroTimer); heroTimer = null }
function scheduleHeroAutoplay() {
  stopHeroAutoplay()
  if (!mobileViewport?.matches || autoplayPaused.value || !visible.value || document.hidden || props.paused || heroTouch || props.activeNav !== '首页' || !props.home?.hero?.enabled || heroItems.value.length < 2) return
  heroTimer = setTimeout(() => selectHero(heroIndex.value + 1), 3000)
}
function selectHero(index) {
  if (heroItems.value.length) heroIndex.value = (index + heroItems.value.length) % heroItems.value.length
  scheduleHeroAutoplay()
}
function startHeroSwipe(event) {
  stopHeroAutoplay()
  const touch = event.touches.length === 1 ? event.touches[0] : null
  heroTouch = touch ? { x: touch.clientX, y: touch.clientY } : null
}
function endHeroSwipe(event) {
  const start = heroTouch, touch = event.changedTouches[0]
  heroTouch = null
  scheduleHeroAutoplay()
  if (!start || !touch || heroItems.value.length < 2) return
  const dx = touch.clientX - start.x, dy = touch.clientY - start.y
  if (Math.abs(dx) > 45 && Math.abs(dx) > Math.abs(dy) * 1.3) selectHero(heroIndex.value + (dx < 0 ? 1 : -1))
}
function cancelHeroSwipe() { heroTouch = null; scheduleHeroAutoplay() }
watch([() => props.home, () => props.activeNav, () => props.paused, () => heroItems.value.length, visible, autoplayPaused], scheduleHeroAutoplay)
watch(stage, el => {
  observer?.disconnect()
  visible.value = true
  if (el && typeof IntersectionObserver === 'function') {
    observer = new IntersectionObserver(([entry]) => {
      if (entry.target === stage.value) visible.value = entry.isIntersecting
    })
    observer.observe(el)
  }
}, { flush: 'post' })
onMounted(() => {
  mobileViewport = window.matchMedia('(max-width: 720px)')
  reducedMotion = window.matchMedia('(prefers-reduced-motion: reduce)')
  reducedMotion.addEventListener('change', syncMotion)
  syncMotion()
  mobileViewport.addEventListener('change', scheduleHeroAutoplay)
  document.addEventListener('visibilitychange', scheduleHeroAutoplay)
  scheduleHeroAutoplay()
})
onUnmounted(() => {
  stopHeroAutoplay()
  observer?.disconnect()
  reducedMotion?.removeEventListener('change', syncMotion)
  mobileViewport?.removeEventListener('change', scheduleHeroAutoplay)
  document.removeEventListener('visibilitychange', scheduleHeroAutoplay)
})
watch(heroImage, () => { heroFailed.value = false })
const sections = computed(() => (props.home?.sections || []).filter(s => sectionFilter.value === 'all' || sectionFilter.value === s.id))
watch(() => props.home, () => { heroIndex.value = 0; sectionFilter.value = 'all' })
const params = computed(() => new URL(props.routeUrl).searchParams)
const genre = computed(() => params.value.get('genre') || '')
const sort = computed(() => props.activeNav === '排行榜' ? 'rating' : ['popular', 'latest', 'rating'].includes(params.value.get('sort')) ? params.value.get('sort') : 'popular')
const requestedPage = computed(() => Math.min(2147483647, Math.max(1, Math.floor(Number(params.value.get('page')) || 1))))
const saved = computed(() => new Set(props.favorites))
const myList = computed(() => props.activeNav === '我的收藏')
const query = computed(() => (params.value.get('q') || '').trim())
const searchDraft = ref(''), searchBox = ref(null)
watch([query, () => props.routeUrl], () => { searchDraft.value = query.value }, { immediate: true })
const emptyPage = () => ({ items: [], total: 0, page: 1, pages: 1 })
const result = ref(emptyPage()), busy = ref(false), error = ref('')
const contentLoading = computed(() => props.activeNav === '首页' ? props.loading : busy.value)
defineExpose({ contentLoading })
const title = computed(() => myList.value ? 'Your favorites' : props.activeNav === '排行榜' ? 'Top rated stories' : 'Discover all stories')
function browse(nextGenre = '', nextSort = 'popular') { emit('navigate', '短剧库', { genre: nextGenre, sort: nextSort, page: 1 }) }
function moreHref(section) { return '/discover?' + new URLSearchParams({ genre: section.genre || '', sort: section.sort || 'popular' }) }
function refine(filters) {
  emit('navigate', props.activeNav, { genre: genre.value, sort: sort.value, q: query.value, page: 1, ...filters })
}
function search() {
  const q = searchDraft.value.trim()
  searchDraft.value = q
  searchBox.value?.blur()
  if (q !== query.value || result.value.page !== 1) refine({ q })
}
function clearSearch() {
  searchDraft.value = ''
  if (query.value) refine({ q: '' })
  searchBox.value?.focus({ preventScroll: true })
}
function dismissSearch() {
  if (searchDraft.value || query.value) clearSearch()
  else searchBox.value?.blur()
}
let sequence = 0, request
function cancelPage() {
  sequence++
  request?.abort()
  request = null
}
onUnmounted(cancelPage)
async function loadPage() {
  cancelPage()
  const current = sequence
  busy.value = false
  error.value = ''
  if (props.activeNav === '首页') return
  if (myList.value && !saved.value.size) {
    result.value = emptyPage()
    return
  }
  busy.value = true
  const controller = request = new AbortController()
  const timer = setTimeout(() => controller.abort(), 12000)
  try {
    const params = new URLSearchParams({ genre: genre.value, page: requestedPage.value, size: 24 })
    if (!myList.value) params.set('sort', sort.value)
    if (query.value) params.set('q', query.value)
    const endpoint = myList.value ? '/api/me/favorites/page' : '/api/dramas/page'
    const data = await props.api(endpoint + '?' + params, { signal: controller.signal })
    if (current !== sequence) return
    result.value = data
    emit('loaded', data.items)
    if (data.page !== requestedPage.value) {
      const url = new URL(props.routeUrl)
      url.searchParams.set('page', data.page)
      history.replaceState(history.state, '', url)
    }
  } catch (e) {
    if (current === sequence) error.value = controller.signal.aborted ? 'The request timed out. Please try again.' : e.message
  } finally {
    clearTimeout(timer)
    if (current === sequence) { busy.value = false; request = null }
  }
}
// A heart toggle changes the visible IDs only on My list. Keep other catalog pages mounted.
watch([() => props.activeNav, genre, sort, requestedPage, query, () => myList.value ? props.favorites.join(',') : ''], loadPage, { immediate: true })
</script>
<template>
  <template v-if="activeNav === '首页'">
    <section v-if="hero && home.hero.enabled" class="spotlight hero-section" aria-label="Featured stories" aria-roledescription="carousel">
      <div v-if="heroImage && !heroFailed" class="spotlight-atmosphere" :style="{ backgroundImage: `url(${JSON.stringify(imageUrl(hero?.posterSizes?.[128] || heroImage))})` }" aria-hidden="true"></div>
      <div ref="stage" class="spotlight-stage" @touchstart.passive="startHeroSwipe" @touchend.passive="endHeroSwipe" @touchcancel="cancelHeroSwipe">
        <div class="spotlight-art">
          <PosterImage v-if="heroImage && !heroFailed" :key="heroImage" class="spotlight-background" :src="heroImage" :variants="hero?.posterSizes" :sizes="heroSizes" :alt="hero.en || hero.title" fetchpriority="high" decoding="async" draggable="false" @error="heroFailed = true" />
          <div v-else class="spotlight-cover-fallback"><span>{{ siteName }} ORIGINALS</span><strong>{{ hero.en || hero.title }}</strong></div>
          <button class="spotlight-play" :aria-label="`Play ${hero.en || hero.title}`" @click="emit('play', hero)"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M9 5 20 12 9 19Z" fill="currentColor" /></svg></button>
        </div>
        <div v-if="heroItems.length > 1" class="spotlight-peek spotlight-peek-previous" aria-hidden="true"><PosterImage v-if="previousHero?.image" :src="previousHero.image" :variants="previousHero.posterSizes" sizes="(max-width: 640px) 38vw, 235px" alt="" loading="lazy" decoding="async" fetchpriority="low" /></div>
        <div v-if="heroItems.length > 1" class="spotlight-peek spotlight-peek-next" aria-hidden="true"><PosterImage v-if="nextHero?.image" :src="nextHero.image" :variants="nextHero.posterSizes" sizes="(max-width: 640px) 38vw, 235px" alt="" loading="lazy" decoding="async" fetchpriority="low" /></div>
      </div>
      <div class="spotlight-shade"></div>
      <div class="spotlight-thumbnails" aria-label="Featured stories"><button v-for="(item, index) in heroItems" :key="item.id" :class="{ active: index === heroIndex }" :aria-label="`Feature ${item.en || item.title}`" :aria-pressed="index === heroIndex" @click="selectHero(index)"><PosterImage v-if="item.image" :src="item.image" :variants="item.posterSizes" thumbnail sizes="44px" alt="" loading="lazy" decoding="async" fetchpriority="low" /><span>{{ String(index + 1).padStart(2, '0') }}</span></button></div>
      <div class="hero-copy"><p class="section-eyebrow">IN THE SPOTLIGHT</p><h1 :title="hero.en || hero.title"><span>{{ hero.en || hero.title }}</span></h1><p class="spotlight-meta"><span v-if="hero.genre" class="spotlight-genre">{{ label(hero.genre) }}</span><span>{{ hero.episodes }} episodes</span></p><p class="spotlight-description">{{ publicDescription(hero.description) || 'One story. A thousand emotions. Your next favorite starts here.' }}</p><div class="hero-actions"><button class="primary-button" @click="emit('play', hero)"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M9 5 20 12 9 19Z" fill="currentColor" /></svg> Watch now</button><button class="ghost-button spotlight-save" :aria-pressed="saved.has(hero.id)" @click="emit('favorite', hero)"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M20.8 4.6a5.5 5.5 0 0 0-7.8 0l-1 1-1-1a5.5 5.5 0 0 0-7.8 7.8L12 21l8.8-8.6a5.5 5.5 0 0 0 0-7.8Z" :fill="saved.has(hero.id) ? 'currentColor' : 'none'" stroke="currentColor" stroke-width="1.7" stroke-linejoin="round" /></svg><span>{{ saved.has(hero.id) ? 'Saved' : 'My list' }}</span></button></div></div>
      <nav v-if="heroItems.length > 1" class="spotlight-pagination" aria-label="Choose a featured story" @keydown.left.prevent="selectHero(heroIndex - 1)" @keydown.right.prevent="selectHero(heroIndex + 1)">
        <button class="spotlight-arrow" aria-label="Previous featured story" @click="selectHero(heroIndex - 1)"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="m14 6-6 6 6 6" /></svg></button>
        <div class="spotlight-dots"><button v-for="(item, index) in heroItems" :key="item.id" :class="{ active: index === heroIndex }" :aria-label="`Feature ${item.en || item.title}`" :aria-pressed="index === heroIndex" @click="selectHero(index)"><span></span></button></div>
        <button class="spotlight-arrow" aria-label="Next featured story" @click="selectHero(heroIndex + 1)"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="m10 6 6 6-6 6" /></svg></button>
        <button type="button" class="spotlight-autoplay" :aria-label="autoplayPaused ? 'Resume carousel' : 'Pause carousel'" @click="autoplayPaused = !autoplayPaused">
          <svg viewBox="0 0 24 24" aria-hidden="true"><path :d="autoplayPaused ? 'M7 4 20 12 7 20Z' : 'M5 5H10V19H5ZM14 5H19V19H14Z'" fill="currentColor" /></svg>
        </button>
      </nav>
      <div class="spotlight-count">{{ String(heroIndex + 1).padStart(2, '0') }} <span>/ {{ String(heroItems.length).padStart(2, '0') }}</span></div>
    </section>
    <div v-if="loading" class="loading-line" role="status"><span></span>Loading stories…</div>
    <div v-else-if="offline" class="empty-state"><h2>Stories are temporarily unavailable</h2><button class="ghost-button" @click="emit('retry')">Try again</button></div>
    <template v-else>
      <nav v-if="home?.sections?.length" class="showcase-tabs" aria-label="Recommendation sections"><button :aria-pressed="sectionFilter === 'all'" :class="{ active: sectionFilter === 'all' }" @click="sectionFilter = 'all'">All</button><button v-for="section in home.sections" :key="section.id" :aria-pressed="sectionFilter === section.id" :class="{ active: sectionFilter === section.id }" @click="sectionFilter = section.id">{{ section.title }}</button></nav>
      <section v-for="section in sections" :id="section.id" :key="section.id" class="recommendation-section">
        <div class="section-heading"><div><h2><span class="heading-spark" aria-hidden="true"></span>{{ section.title }}</h2></div><a class="view-all more-link" :href="moreHref(section)" @click.prevent="browse(section.genre, section.sort)">View all <span aria-hidden="true">›</span></a></div>
        <div v-if="section.items.length" :class="section.layout === 'details' ? 'details-grid' : 'drama-grid recommendation-grid'"><DramaCard v-for="drama in section.items" :key="drama.id" :drama="drama" :detailed="section.layout === 'details'" :favorite="saved.has(drama.id)" @play="emit('play', $event)" @favorite="emit('favorite', $event)" /></div>
        <div v-else class="empty-state"><p>New stories are on the way.</p><a href="/discover" class="view-all" @click.prevent="browse('', 'popular')">Explore all stories ›</a></div>
      </section>
      <div v-if="!home?.sections?.length" class="empty-state"><h2>Discover your next favorite</h2><a href="/discover" class="view-all" @click.prevent="browse('', 'popular')">Explore all stories ›</a></div>
    </template>
  </template>
  <section v-else id="library" class="library-section discover-page">
    <div class="discover-heading">
      <div>
        <p class="section-eyebrow">{{ siteName }} COLLECTION</p>
        <h1>{{ title }}</h1>
      </div>
      <span class="catalog-total" role="status">{{ busy ? 'Loading…' : error ? '' : result.total + (result.total === 1 ? ' story' : ' stories') }}</span>
    </div>
    <div class="catalog-filters">
      <form class="catalog-search" role="search" @submit.prevent="search">
        <input ref="searchBox" v-model="searchDraft" type="search" :placeholder="myList ? 'Search favorites' : 'Search titles or tags'" aria-label="Search stories" autocomplete="off" maxlength="100" enterkeyhint="search" @keydown.esc.prevent="dismissSearch" />
        <button v-if="searchDraft || query" type="button" aria-label="Clear search" class="clear-search" @click="clearSearch">
          <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M6 6l12 12M18 6 6 18" /></svg>
        </button>
        <button type="submit" aria-label="Search" class="submit-search">
          <svg viewBox="0 0 24 24" aria-hidden="true"><circle cx="10.5" cy="10.5" r="7"/><path d="m16 16 5 5"/></svg>
        </button>
      </form>
      <label v-if="activeNav === '短剧库'" class="catalog-sort">
        <select :value="sort" aria-label="Sort stories" @change="refine({ sort: $event.target.value })">
          <option value="popular">Popular</option><option value="latest">Newest</option><option value="rating">Top rated</option>
        </select>
        <svg viewBox="0 0 20 20" aria-hidden="true"><path d="m5 8 5 5 5-5" /></svg>
      </label>
      <div class="genre-tabs" role="group" aria-label="Filter by genre">
        <button :class="{ active: !genre }" :aria-pressed="!genre" @click="refine({ genre: '' })">All</button>
        <button v-for="item in genres" :key="item" :class="{ active: genre === item }" :aria-pressed="genre === item" @click="refine({ genre: item })">{{ label(item) }}</button>
      </div>
    </div>
    <div v-if="busy" aria-hidden="true" class="drama-grid recommendation-grid catalog-skeleton">
      <div v-for="n in 6" :key="n"><span></span></div>
    </div>
    <div v-else-if="error" class="empty-state" role="alert"><h2>Couldn't load stories</h2><p>{{ error }}</p><button class="ghost-button" @click="loadPage">Try again</button></div>
    <template v-else>
      <div v-if="result.items.length" class="drama-grid recommendation-grid">
        <DramaCard v-for="(drama, index) in result.items" :key="drama.id" :drama="drama" :favorite="saved.has(drama.id)"
          :rank="activeNav === '排行榜' && !genre && !query ? (result.page - 1) * 24 + index + 1 : undefined"
          @play="emit('play', $event)" @favorite="emit('favorite', $event)" />
      </div>
      <div v-else-if="myList && accountReady && !authenticated" class="empty-state">
        <h2>Log in to see your favorites</h2>
        <button class="ghost-button" @click="emit('login')">Log in</button>
      </div>
      <div v-else-if="genre || query" class="empty-state">
        <h2>{{ query ? 'No matches for “' + query + '”' : 'No stories in this category yet' }}</h2>
        <button class="ghost-button" @click="refine({ q: '', genre: '' })">Clear filters</button>
      </div>
      <div v-else class="empty-state">
        <h2>{{ myList ? 'Your saved stories will appear here' : 'No stories available yet' }}</h2>
        <button v-if="myList" class="ghost-button" @click="browse()">Explore the library</button>
      </div>
      <CatalogPagination :page="result.page" :pages="result.pages" :total="result.total" @change="refine({ page: $event })" />
    </template>
  </section>
</template>

