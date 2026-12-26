<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import CloseIcon from './CloseIcon.vue'
import { channelShareUrl, isAppleDevice, shareWithDevice } from './playback-share.js'
import './playback-share.css'

const props = defineProps({ data: { type: Object, required: true } })
const emit = defineEmits(['close'])
const sheet = ref(null), linkInput = ref(null), status = ref(''), busy = ref(false)
const apple = isAppleDevice(navigator)
const deviceShareAvailable = typeof navigator.share === 'function'
const channels = computed(() => [
  { id: 'whatsapp', label: 'WhatsApp', color: '#25d366', url: channelShareUrl('whatsapp', props.data) },
  { id: 'imessage', label: 'iMessage', color: '#55c85b', url: apple ? channelShareUrl('imessage', props.data) : null },
  { id: 'messenger', label: 'Messenger', color: '#8664ff' },
  { id: 'snapchat', label: 'Snapchat', color: '#ffec27' },
  { id: 'telegram', label: 'Telegram', color: '#35a9e1', url: channelShareUrl('telegram', props.data) },
])
const paths = {
  whatsapp: ['M20 11.5a8 8 0 0 1-12 7L3 20l1.5-5a8 8 0 1 1 15.5-3.5Z', 'M8 7c-2 3 2 7 5 8l2-2-3-1-1 1-2-2 1-1Z'],
  imessage: ['M20 11a8 8 0 0 1-9 8l-6 2 1-5A8 8 0 1 1 20 11Z', 'M8 11h.01M12 11h.01M16 11h.01'],
  messenger: ['M21 11a9 9 0 0 1-13 8l-5 2 1-5a9 9 0 1 1 17-5Z', 'm7 13 4-5 3 3 4-2-4 5-3-3Z'],
  snapchat: ['M7 10V8a5 5 0 0 1 10 0v2l3 1-3 2c0 3 2 4 3 4l-3 1-1 2-4-1-4 1-1-2-3-1c1 0 3-1 3-4l-3-2Z'],
  telegram: ['m3 11 18-7-4 16-6-5-4 3 1-6 10-6-8 8Z'],
}
let previousFocus
onMounted(() => { previousFocus = document.activeElement; sheet.value?.querySelector('button')?.focus({ preventScroll: true }) })
onBeforeUnmount(() => { previousFocus?.focus({ preventScroll: true }) })
function close() { emit('close') }
async function nativeShare(channel = '') {
  if (busy.value) return
  status.value = channel ? `Choose ${channel} in your device's share menu.` : ''
  busy.value = true
  // Call before any await: iOS requires the click's transient user activation.
  const result = await shareWithDevice(props.data, navigator)
  busy.value = false
  if (result === 'unavailable') status.value = channel
    ? `${channel} sharing is not available in this browser. Copy the link below and paste it into the app.`
    : 'Your browser does not support device sharing. Copy the link below instead.'
  else if (result === 'cancelled') status.value = ''
  else status.value = 'Link handed to your device. Finish sending in the selected app.'
}
function choose(channel) {
  if (channel.id === 'imessage' && !apple) {
    status.value = 'iMessage is available on Apple devices. Copy the link to send it from Messages.'; return
  }
  void nativeShare(channel.id === 'messenger' ? 'Facebook Messenger' : channel.label)
}
async function copyLink() {
  try { await navigator.clipboard.writeText(props.data.url); status.value = 'Link copied.' }
  catch {
    await nextTick(); linkInput.value?.focus(); linkInput.value?.select()
    status.value = 'Select and copy the link below.'
  }
}
defineExpose({ dismiss: close })
</script>

<template>
  <div class="playback-share-backdrop" @click.self="close">
    <section ref="sheet" class="playback-share-sheet" role="dialog" aria-modal="true" aria-labelledby="playback-share-title" aria-describedby="playback-share-description" tabindex="-1" @keydown.esc.stop="close">
      <span class="playback-share-handle" aria-hidden="true"></span>
      <header><div><h2 id="playback-share-title">Share this episode</h2><p id="playback-share-description">{{ data.text }}</p></div><button type="button" class="playback-share-close" aria-label="Close sharing" @click="close"><CloseIcon /></button></header>
      <div class="playback-share-channels">
        <component :is="channel.url ? 'a' : 'button'" v-for="channel in channels" :key="channel.id" :href="channel.url" :target="channel.url && channel.id !== 'imessage' ? '_blank' : undefined" :rel="channel.url ? 'noopener noreferrer' : undefined" :type="channel.url ? undefined : 'button'" :disabled="channel.url ? undefined : busy" :aria-label="`Share via ${channel.id === 'messenger' ? 'Facebook Messenger' : channel.label}`" @click="!channel.url && choose(channel)">
          <span class="playback-channel-icon" :class="channel.id" :style="{ '--channel-color': channel.color }" aria-hidden="true"><svg viewBox="0 0 24 24"><path v-for="(path, index) in paths[channel.id]" :key="index" :d="path" /></svg></span><span>{{ channel.label }}</span>
        </component>
      </div>
      <p class="playback-share-note">For Messenger or Snapchat, select the app in your device's share menu. It must be installed and support sharing. Messages uses iMessage or SMS for the recipient.</p>
      <button v-if="deviceShareAvailable" type="button" class="playback-device-share" :disabled="busy" @click="nativeShare()">{{ busy ? 'Opening share menu…' : 'More apps · Share with device' }}</button>
      <div class="playback-share-link"><input ref="linkInput" :value="data.url" readonly aria-label="Episode link" @focus="$event.target.select()" /><button type="button" @click="copyLink">Copy link</button></div>
      <p class="playback-share-status" role="status" aria-live="polite">{{ status }}</p>
    </section>
  </div>
</template>
