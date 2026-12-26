<script setup>
import { onBeforeUnmount, ref } from 'vue'
import { Copy, Check } from '@lucide/vue'
const props=defineProps({value:String,label:String})
const result=ref('')
let timer
async function copy() {
  clearTimeout(timer)
  try {
    await navigator.clipboard.writeText(props.value)
    result.value='已复制'
  } catch {
    result.value='请手动复制'
  }
  timer=setTimeout(()=>result.value='',2400)
}
onBeforeUnmount(()=>clearTimeout(timer))
</script>
<template>
  <button v-if="value" class="studio-copy" type="button" :aria-label="'复制'+label" :title="'复制'+label" @click.stop="copy">
    <Check v-if="result==='已复制'" :size="14"/><Copy v-else :size="14"/>
    <span role="status">{{ result }}</span>
  </button>
</template>
<style>
.admin-shell .studio-copy{display:inline-flex;align-items:center;justify-content:center;gap:4px;padding:3px 5px;min-height:26px;vertical-align:middle;color:var(--slate-11);background:none;border:0;border-radius:7px;font-size:12px}
.studio-copy span:empty{display:none}
.admin-shell .studio-copy:hover,.admin-shell .studio-copy:focus-visible{color:var(--indigo-11);background:var(--indigo-3)}
</style>
