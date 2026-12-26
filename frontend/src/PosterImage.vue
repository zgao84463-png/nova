<script setup>
import { computed, ref, watch } from 'vue'
import { imageUrl } from './image-url.js'
import { posterCandidates } from './poster-sizes.js'

const props = defineProps({ src: String, variants: Object, sizes: String, thumbnail: Boolean })
const emit = defineEmits(['error'])
const fallback = ref(false)
const sources = computed(() => fallback.value ? undefined : posterCandidates(props.variants, props.thumbnail))
watch(() => props.src, () => { fallback.value = false })
function retry(event) {
  if (sources.value) fallback.value = true
  else emit('error', event)
}
</script>

<template>
  <img :key="src + ':' + fallback" :sizes="sources ? sizes : undefined" :srcset="sources" :src="imageUrl(src)" @error="retry" />
</template>
