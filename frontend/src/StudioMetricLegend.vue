<script setup>
import { ref } from 'vue'
import { ToggleGroupRoot, ToggleGroupItem } from 'reka-ui'
import { Users, Activity, ReceiptText, Clock3, Wallet, Megaphone, Percent, Check } from '@lucide/vue'

defineProps({ items: { type: Array, required: true } })
const active = ref(null)
const categories = {
  people: ['人数', Users],
  volume: ['次数', Activity],
  orders: ['订单', ReceiptText],
  duration: ['时长', Clock3],
  income: ['金额', Wallet],
  spend: ['消耗', Megaphone],
  rate: ['比例', Percent],
}
</script>

<template>
  <ToggleGroupRoot v-model="active" type="single" orientation="horizontal" class="metric-key"
    :data-active="active || undefined" aria-label="高亮同类数据" @keydown.esc="active=null">
    <span>高亮同类数据</span>
    <ToggleGroupItem v-for="key in items" :key="key" :value="key" :data-metric="key"
      :aria-label="'高亮'+categories[key][0]" :title="active===key ? '取消高亮' : '高亮'+categories[key][0]+'，不筛选数据'">
      <component :is="active===key ? Check : categories[key][1]" :size="15" aria-hidden="true" />
      {{ categories[key][0] }}
    </ToggleGroupItem>
  </ToggleGroupRoot>
</template>
