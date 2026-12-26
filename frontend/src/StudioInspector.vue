<script setup>
import { ref } from 'vue'
import StudioDialog from './StudioDialog.vue'

// Keep the adjacent inspector in wide layouts. If it is below the list or
// offscreen, show the same controls in a modal instead of scrolling the page.
defineProps({ title: String })
const pane = ref(null), popup = ref(false), reserve = ref(0)
function reveal() {
  const rect = pane.value?.getBoundingClientRect()
  if (!rect || popup.value) return
  if (window.innerWidth <= 980 || rect.top < -24 || rect.top > window.innerHeight - 180) {
    reserve.value = rect.height
    popup.value = true
  }
}
defineExpose({reveal})
</script>
<template>
  <div ref="pane" class="studio-inspector" :style="popup ? {minHeight:reserve+'px'} : undefined">
    <StudioDialog v-if="popup" size="wide" :title="title" stable @close="popup=false">
      <slot />
    </StudioDialog>
    <slot v-else />
  </div>
</template>
<style scoped>
.studio-inspector{min-width:0}
.studio-inspector :deep(.studio-dialog-body>.library-main>.admin-card){padding:0;border:0;box-shadow:none;background:none}
.studio-inspector :deep(.studio-dialog-body>.library-main>.admin-card+.admin-card){padding-top:18px;border-top:1px solid var(--ui-line);border-radius:0}
</style>
