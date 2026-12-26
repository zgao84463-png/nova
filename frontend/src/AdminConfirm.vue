<script setup>
import { AlertDialogRoot, AlertDialogPortal, AlertDialogOverlay, AlertDialogContent, AlertDialogTitle, AlertDialogDescription, AlertDialogCancel, AlertDialogAction } from 'reka-ui'
import { TriangleAlert, CircleHelp } from '@lucide/vue'
import { confirmation as request, finishConfirmation as finish } from './admin-confirm.js'
import { onBeforeUnmount } from 'vue'
let previous
function focusCancel(event) {
  event.preventDefault()
  previous = request.value?.focus
  document.querySelector('.studio-confirm-cancel')?.focus({preventScroll:true})
}
function restore(event) {
  event.preventDefault()
  if (previous?.isConnected) previous.focus({ preventScroll:true })
}
onBeforeUnmount(() => finish())
</script>
<template>
  <AlertDialogRoot :open="!!request" @update:open="value => { if (!value) finish() }">
    <AlertDialogPortal v-if="request" :to="request.target">
      <AlertDialogOverlay class="studio-scrim" />
      <AlertDialogContent class="studio-popup studio-confirm" @open-auto-focus="focusCancel" @close-auto-focus="restore" @escape-key-down.prevent="finish(false)">
        <div class="confirm-symbol" :class="{danger:request.danger}"><component :is="request.danger ? TriangleAlert : CircleHelp" :size="23" /></div>
        <AlertDialogTitle>{{ request.action === '确认' ? '确认操作' : request.action }}</AlertDialogTitle>
        <AlertDialogDescription>{{ request.message }}</AlertDialogDescription>
        <footer>
          <AlertDialogCancel type="button" class="studio-confirm-cancel">取消</AlertDialogCancel>
          <AlertDialogAction type="button" class="studio-accept" :class="{danger:request.danger}" @click.capture="finish(true)">{{ request.action }}</AlertDialogAction>
        </footer>
      </AlertDialogContent>
    </AlertDialogPortal>
  </AlertDialogRoot>
</template>
