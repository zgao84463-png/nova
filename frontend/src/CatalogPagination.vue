<script setup>
import { computed, onMounted, onUnmounted, ref } from 'vue'

const props = defineProps({ page: Number, pages: Number, total: Number })
const emit = defineEmits(['change'])
const windowSize = ref(7)
let mobile, narrow
function updateSize() { windowSize.value = narrow.matches ? 1 : mobile.matches ? 3 : 7 }
onMounted(() => {
  mobile = window.matchMedia('(max-width: 720px)')
  narrow = window.matchMedia('(max-width: 400px)')
  updateSize()
  mobile.addEventListener('change', updateSize)
  narrow.addEventListener('change', updateSize)
})
onUnmounted(() => {
  mobile?.removeEventListener('change', updateSize)
  narrow?.removeEventListener('change', updateSize)
})
const pageNumbers = computed(() => {
  const current = props.page, total = props.pages, count = windowSize.value
  if (total <= Math.max(5, count + 2)) return Array.from({ length: total }, (_, index) => index + 1)
  let start = Math.max(1, Math.min(current - Math.floor(count / 2), total - count + 1))
  let end = start + count - 1
  if (count === 1 && current <= 3) { start = 1; end = 3 }
  if (count === 1 && current >= total - 2) { start = total - 2; end = total }
  const pages = [...new Set([1, ...Array.from({ length: end - start + 1 }, (_, index) => start + index), total])]
  return pages.flatMap((page, index) => {
    const gap = page - pages[index - 1]
    return gap === 2 ? [page - 1, page] : gap > 2 ? [`gap-${page}`, page] : [page]
  })
})
function change(page) {
  if (page >= 1 && page <= props.pages && page !== props.page) emit('change', page)
}
</script>

<template>
  <nav v-if="pages > 1" class="catalog-pagination" aria-label="Story pages">
    <button type="button" class="catalog-page catalog-page-arrow" :disabled="page <= 1" aria-label="Previous page" @click="change(page - 1)">
      <svg viewBox="0 0 20 20" aria-hidden="true"><path d="m12 5-5 5 5 5" /></svg>
    </button>
    <template v-for="number in pageNumbers" :key="number">
      <span v-if="typeof number === 'string'" class="catalog-page catalog-page-gap" aria-hidden="true">…</span>
      <button v-else type="button" class="catalog-page" :class="{ active: number === page }" :aria-label="`Page ${number}`" :aria-current="number === page ? 'page' : undefined" @click="change(number)">{{ number }}</button>
    </template>
    <button type="button" class="catalog-page catalog-page-arrow" :disabled="page >= pages" aria-label="Next page" @click="change(page + 1)">
      <svg viewBox="0 0 20 20" aria-hidden="true"><path d="m8 5 5 5-5 5" /></svg>
    </button>
    <span class="pagination-status" role="status">Page {{ page }} of {{ pages }} · {{ total }} stories</span>
  </nav>
</template>

<style scoped>
.catalog-pagination { display: flex; align-items: center; justify-content: center; flex-wrap: nowrap; gap: 10px; margin: 44px 0 6px; }
.catalog-page { box-sizing: border-box; display: inline-flex; align-items: center; justify-content: center; flex: 0 0 auto; min-width: 38px; height: 38px; padding: 0 10px; border: 1px solid #ffffff2a; border-radius: 8px; background: #211e22; color: #e7e5e8; font-family: inherit; font-size: 14px; font-weight: 650; line-height: 1; cursor: pointer; transition: background .15s, border-color .15s; }
.catalog-page:not(.active):enabled:hover { background: #30282f; border-color: #ff365e80; }
.catalog-page.active { background: #ff365e; border-color: #ff365e; color: #fff; font-weight: 700; cursor: default; }
.catalog-page:focus-visible { outline: 2px solid #ff8ba3; outline-offset: 3px; }
.catalog-page-arrow { width: 38px; padding: 0; }
.catalog-page-arrow svg { display: block; width: 18px; height: 18px; fill: none; stroke: currentColor; stroke-width: 1.8; stroke-linecap: round; stroke-linejoin: round; }
.catalog-page-arrow:disabled { opacity: 1; background: #2a272c; border-color: #ffffff36; color: #8f8992; cursor: default; }
.catalog-page-gap { cursor: default; }
.pagination-status { position: absolute; width: 1px; height: 1px; padding: 0; margin: -1px; overflow: hidden; clip-path: inset(50%); white-space: nowrap; }
@media (max-width: 720px) {
  .catalog-pagination { gap: 4px; margin-top: 30px; }
  .catalog-page { min-width: 36px; height: 40px; padding: 0 8px; font-size: 13px; }
  .catalog-page-arrow { width: 36px; }
}
@media (prefers-reduced-motion: reduce) { .catalog-page { transition: none; } }
</style>
