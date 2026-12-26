<script setup>
import { onBeforeMount, onBeforeUnmount, onMounted, ref, useId } from 'vue'
import { X } from '@lucide/vue'

// Keep the dialog in the page's component tree for theme and permission scopes.
// showModal puts it in the browser top layer, outside clipping/scrolling ancestors.
const props = defineProps({
  title: { type: String, required: true },
  subtitle: String,
  size: { type: String, default: 'medium' },
  stable: Boolean,
  locked: Boolean,
  error: String,
  closeLabel: String,
})
const emit = defineEmits(['close'])
const dialog = ref(null)
const titleId = useId()
let opener
function requestClose() {
  if (!props.locked) emit('close')
}
onBeforeMount(() => { opener = document.activeElement })
onMounted(() => {
  if (dialog.value?.isConnected && !dialog.value.open) dialog.value.showModal()
})
onBeforeUnmount(() => {
  dialog.value?.close()
  if (opener?.isConnected && !opener.disabled) opener.focus({preventScroll:true})
})
</script>

<template>
  <dialog ref="dialog" class="studio-dialog" :data-size="size" :class="{'studio-stable':stable}"
    role="dialog" aria-modal="true" :aria-labelledby="titleId" @cancel.prevent="requestClose">
    <div class="studio-dialog-head">
      <div>
        <h2 :id="titleId">{{ title }}</h2>
        <p v-if="subtitle">{{ subtitle }}</p>
      </div>
      <button type="button" class="studio-dialog-close" :aria-label="closeLabel || '关闭'+title"
        title="关闭" :disabled="locked" autofocus @click="requestClose"><X :size="18" aria-hidden="true"/></button>
    </div>
    <div v-if="error" class="studio-dialog-error" role="alert">{{ error }}</div>
    <div class="studio-dialog-body"><slot /></div>
    <div v-if="$slots.footer" class="studio-dialog-footer"><slot name="footer" /></div>
  </dialog>
</template>

<style scoped>
dialog.studio-dialog{
  --dialog-width:760px;
  position:fixed;inset:0;box-sizing:border-box;margin:auto;
  width:min(var(--dialog-width),100vw - 32px);max-height:calc(100dvh - 40px);
  padding:0;border:1px solid var(--ui-line);border-radius:16px;
  overflow:visible;background:var(--ui-paper);color:var(--ui-ink);text-align:start;
  font:inherit;line-height:1.55;font-variant-numeric:tabular-nums;
}
.studio-dialog[data-size=small]{--dialog-width:504px}
.studio-dialog[data-size=wide]{--dialog-width:1040px}
.studio-dialog[data-size=full]{--dialog-width:1340px}
.studio-dialog[open]{display:flex;flex-flow:column nowrap}
.studio-dialog.studio-stable{height:min(800px,84dvh)}
.studio-dialog.studio-stable[data-size=medium]{height:min(648px,84dvh)}
.studio-dialog.studio-stable[data-size=small]{height:min(520px,84dvh)}
.studio-dialog-head,.studio-dialog-footer{display:flex;align-items:center;gap:12px;flex:none;padding:16px 22px}
.studio-dialog-head{background:var(--ui-paper);justify-content:space-between;border-bottom:1px solid var(--ui-line);border-radius:16px 16px 0 0}
.studio-dialog-head>div{min-width:0}
.studio-dialog .studio-dialog-head h2{margin:0;font-size:18px;font-weight:650;line-height:1.45;color:var(--ui-ink);overflow-wrap:anywhere;letter-spacing:0}
.studio-dialog .studio-dialog-head p{margin:3px 0 0;font-size:13px;line-height:1.5;color:var(--ui-muted);overflow-wrap:anywhere}
.studio-dialog-head h2,.studio-dialog-head p{display:-webkit-box;-webkit-line-clamp:2;-webkit-box-orient:vertical;overflow:hidden}
.studio-dialog .studio-dialog-head button.studio-dialog-close{display:grid;place-items:center;padding:0;width:34px;height:34px;flex:none;min-height:34px;background:var(--ui-wash);border:1px solid var(--ui-line);border-radius:10px;color:var(--ui-muted)}
.studio-dialog .studio-dialog-close:enabled:hover{background:var(--ui-tint);color:var(--ui-accent)}
.studio-dialog-body{min-height:0;min-width:0;overflow:auto;overscroll-behavior:contain;scrollbar-width:thin;flex:1 1 auto;padding:20px 22px;overflow-wrap:anywhere}
.studio-dialog-footer{justify-content:flex-end;flex-wrap:wrap;border-top:1px solid var(--ui-line);padding-block:12px}
.studio-dialog-error{flex:none;max-height:18dvh;overflow:auto;background:var(--night-danger-soft,#fff1f3);color:var(--ui-danger);padding:10px 22px;font-size:14px;overflow-wrap:anywhere}
@media(max-width:640px),(max-height:540px){
 dialog.studio-dialog{width:min(var(--dialog-width),100vw - 20px);max-height:calc(100dvh - 24px)}
 .studio-dialog.studio-stable{height:calc(100dvh - 24px)}
 .studio-dialog-head,.studio-dialog-footer{padding:12px 14px;gap:8px}
 .studio-dialog-body{padding:14px}
 .studio-dialog .studio-dialog-head h2{font-size:16px}
 .studio-dialog .studio-dialog-head p{font-size:12px}
 .studio-dialog-error{padding:8px 14px}
}
</style>
