<script setup>
import StudioCity from './StudioCity.vue'
import StudioWhale from './StudioWhale.vue'
import StudioGate from './StudioGate.vue'
import StudioLantern from './StudioLantern.vue'
import StudioClassic from './StudioClassic.vue'
import StudioPremiere from './StudioPremiere.vue'

defineProps({ brand: String, theme: String, scene: String, paused: Boolean, playing: Boolean })
defineEmits(['finish'])
const panoramas = { city: StudioCity, whale: StudioWhale, gate: StudioGate, lantern: StudioLantern }
</script>

<template>
  <Transition name="cut" :css="!paused && !playing">
    <div v-if="panoramas[scene]" class="panorama" :key="scene">
      <component :is="panoramas[scene]" :paused="paused || playing" />
    </div>
    <div v-else class="classic" :key="scene">
      <StudioClassic :brand="brand" :theme="theme" :prism="scene === 'prism'" :paused="paused || playing" />
    </div>
  </Transition>
  <StudioPremiere v-if="playing" :brand="brand" :scene="scene" @finish="$emit('finish')" />
</template>

<style scoped>
.cut-enter-active {transition:opacity .55s ease,scale .82s cubic-bezier(.14,.64,.2,1)}
.cut-leave-active {transition:opacity .6s ease;pointer-events:none}
.cut-enter-from {opacity:0;scale:1.07}
.cut-leave-to {opacity:0}
</style>
