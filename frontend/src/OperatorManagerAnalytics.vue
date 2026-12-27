<script setup>
import StudioDialog from './StudioDialog.vue'
import { computed, inject, ref } from 'vue'
import OperatorDashboard from './OperatorDashboard.vue'
import MarketingAnalytics from './MarketingAnalytics.vue'
import OperatorWatchAnalytics from './OperatorWatchAnalytics.vue'
import OperatorTraffic from './OperatorTraffic.vue'
import OperatorLibrary from './OperatorLibrary.vue'
import AdminIcon from './AdminIcon.vue'
import { useOperatorPermission } from './operator-permissions.js'

defineProps({ api: Function })
const can = useOperatorPermission()
const review = inject('trafficReview',null)
const scope = inject('adminPreferenceScope',ref(''))
function openSection(id){
  if(id==='watch' && !review?.watch && review?.last?.scope===scope.value){
    const {from,to,dramaId}=review.last.filters
    review.watch={from,to,dramaId}
  }
  selected.value=id
}
const selected = ref('')
const sections = computed(() => [
  { id: 'my-traffic', name: '我的投流数据', icon: 'target', component: OperatorDashboard },
  { id: 'marketing', name: '消耗与 ROI', icon: 'target', component: MarketingAnalytics },
  { id: 'watch', name: '观看数据分析', icon: 'play', component: OperatorWatchAnalytics },
  { id: 'traffic', name: '投流与归因', icon: 'target', component: OperatorTraffic },
  { id: 'library', name: '片库管理', icon: 'film', component: OperatorLibrary }
].filter(section => can(section.id + '.view')))
const current=computed(()=>sections.value.find(item=>item.id===selected.value))
</script>

<template>
  <section v-if="can('manager-analysis.view')" class="manager-analysis">
    <header><h2>已授权数据模块 <small>{{ sections.length }}</small></h2><p>选择模块，在弹窗中查看已分配的数据与功能。</p></header>
    <button v-for="section in sections" type="button" :key="section.id" class="manager-section"
      aria-haspopup="dialog" @click="openSection(section.id)">
      <span><AdminIcon :name="section.icon" :size="18" />{{ section.name }}</span>
      <span class="manager-section-action">查看<AdminIcon name="chevron" :size="18" /></span>
    </button>
    <StudioDialog v-if="current" :title="current.name" size="full" stable @close="selected=''">
      <component :is="current.component" :api="api" v-bind="current.id === 'marketing' ? { operator:true } : {}" />
    </StudioDialog>
    <p v-if="!sections.length" class="manager-empty">暂无已分配的数据模块，请联系管理员分配权限。</p>
  </section>
</template>

<style scoped>
.manager-analysis{display:grid;grid-template-columns:minmax(0,1fr);gap:14px;min-width:0;color:var(--ui-ink);font-size:15px}
.manager-analysis h2{display:flex;align-items:center;gap:8px;font-size:17px;margin:0 0 6px}
.manager-analysis h2 small{display:inline-grid;place-items:center;background:var(--indigo-3);color:var(--ui-accent);border-radius:7px;font-weight:600;min-width:23px;height:23px;padding-inline:5px;font-size:13px}
.manager-analysis header p{margin:0 0 5px;color:var(--ui-muted);font-size:14px}
.manager-section{background:var(--ui-paper);border:1px solid var(--ui-line);border-radius:15px;min-width:0;box-shadow:0 2px 5px #15234c04}
.manager-section{display:flex;align-items:center;justify-content:space-between;gap:12px;padding:17px 20px;cursor:pointer;list-style:none;font-size:16px;font-weight:600;color:var(--ui-ink)}
.manager-section>span{display:flex;align-items:center;gap:10px}
.manager-section>span:first-child :deep(svg){color:var(--ui-accent)}
.manager-section:hover{background:var(--ui-wash)}
.manager-section:focus-visible{outline:2px solid var(--indigo-8);outline-offset:2px}
.manager-section-action{color:var(--ui-muted);font-size:13px;font-weight:500;white-space:nowrap}
.manager-section-action :deep(svg){transition:transform .2s}
.manager-empty{padding:22px;border:1px dashed var(--ui-line);border-radius:12px;color:var(--ui-muted);text-align:center}
@media(max-width:670px){
 .manager-section{padding:13px 12px;font-size:15px}
 .manager-section-action{gap:4px}
}
@media(prefers-reduced-motion:reduce){.manager-section-action :deep(svg){transition:none}}
</style>
