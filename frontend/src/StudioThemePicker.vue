<script setup>
import { Moon, Sun, SunDim } from '@lucide/vue'
import { ToggleGroupRoot, ToggleGroupItem } from 'reka-ui'

const theme = defineModel({ type: String, required: true })
const themes = [['day','日间',Sun], ['dim','柔和',SunDim], ['night','夜间',Moon]]
</script>

<template>
  <ToggleGroupRoot class="studio-themes" type="single" orientation="horizontal" aria-label="后台配色"
    :model-value="theme" @update:model-value="value => { if (value) theme = value }">
    <ToggleGroupItem v-for="[value,label,icon] in themes" :key="value" :value="value" class="studio-theme-toggle"
      :data-theme-choice="value" :aria-label="label+'模式'" :title="label+'模式'">
      <component :is="icon" :size="17" aria-hidden="true" /><span>{{ label }}</span>
    </ToggleGroupItem>
  </ToggleGroupRoot>
</template>
