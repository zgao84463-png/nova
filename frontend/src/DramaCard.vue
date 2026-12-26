<script setup>
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import PosterImage from './PosterImage.vue'
import { useSiteLanguage } from './site-i18n.js'
import { siteName } from './site-brand.js'
import { publicDescription } from './public-text.js'
import { compactViews, whenPosterNear } from './catalog-poster.js'

const props = defineProps({ drama: Object, favorite: Boolean, detailed: Boolean, rank: Number })
defineEmits(['play', 'favorite'])
const { label } = useSiteLanguage()
const failed = ref(false), near = ref(false), cover = ref(null)
const title = computed(() => props.drama.en || props.drama.title)
const description = computed(() => publicDescription(props.drama.description) || 'Discover a new story, one episode at a time.')
const views = computed(() => compactViews(props.drama.views))
watch(() => props.drama.image, () => { failed.value = false })
let release
onMounted(() => { release = whenPosterNear(cover.value, () => { near.value = true }) })
onUnmounted(() => release?.())
</script>
<template>
  <article class="drama-card showcase-card" :class="{ 'detail-card': detailed }">
    <button type="button" class="story-hit" :aria-label="`Play ${title}`" @click="$emit('play', drama)"></button>
    <div ref="cover" class="poster-wrap" :style="{ '--poster-accent': drama.color || '#9865b9' }">
      <template v-if="drama.image && !failed">
        <PosterImage v-if="near" :key="drama.image" :src="drama.image" :variants="drama.posterSizes" sizes="(max-width: 640px) 45vw, (max-width: 1040px) 24vw, 210px" :alt="title" width="320" height="480" loading="lazy" decoding="async" @error="failed = true" />
      </template>
      <div v-else class="poster-placeholder"><span>{{ siteName }}</span><strong>{{ title }}</strong></div>
      <div class="poster-overlay"></div>
      <span v-if="rank" class="story-rank" :class="{ podium: rank <= 3 }">#{{ rank }}</span>
      <button type="button" class="card-favorite" :aria-label="favorite ? `Remove ${title} from favorites` : `Save ${title}`" :aria-pressed="favorite" @click="$emit('favorite', drama)">
        <svg viewBox="0 0 24 24" aria-hidden="true"><path d="M20.8 4.6a5.5 5.5 0 0 0-7.8 0l-1 1-1-1a5.5 5.5 0 0 0-7.8 7.8l1 1L12 21l7.8-7.6 1-1a5.5 5.5 0 0 0 0-7.8Z" :fill="favorite ? 'currentColor' : 'none'" stroke="currentColor" stroke-width="1.8" stroke-linejoin="round"/></svg>
      </button>
      <span class="card-play" aria-hidden="true"><svg viewBox="0 0 24 24"><path d="M7 4 20 12 7 20Z" fill="currentColor"/></svg></span>
      <span class="poster-views"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M7 4 20 12 7 20Z" fill="currentColor"/></svg>{{ views }} views</span>
    </div>
    <div class="card-body">
      <h3 :title="title">{{ title }}</h3>
      <p class="card-category">{{ label(drama.genre) }}<span v-if="drama.genre"> · </span>{{ drama.episodes }} episodes</p>
      <p v-if="detailed" class="card-description">{{ description }}</p>
      <span v-if="detailed" class="detail-play">Watch now <b>↗</b></span>
    </div>
  </article>
</template>

