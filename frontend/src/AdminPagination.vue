<script setup>
import { computed, ref, watch } from 'vue'
const props=defineProps({page:{type:Number,default:1},size:{type:Number,default:20},sizes:{type:Array,default:()=>[10,20,50,100]},total:{type:Number,default:0},busy:Boolean})
const emit=defineEmits(['update:page','update:size'])
const pages=computed(()=>Math.max(1,Math.ceil(props.total/props.size))),jump=ref(props.page)
watch(()=>props.page,v=>jump.value=v)
// Keep the controls on the displayed result until the parent accepts the new page.
function go(value) {
  const n = Math.max(1, Math.min(pages.value, Math.floor(Number(value) || 1)))
  jump.value = props.page
  emit('update:page', n)
}
function resize(event) {
  const size = Number(event.target.value)
  event.target.value = props.size
  emit('update:size', size)
}
</script>
<template>
  <nav class="admin-pagination" aria-label="数据分页">
    <span>共 {{ total.toLocaleString() }} 条 · {{ total ? (page-1)*size+1 : 0 }}–{{ Math.min(page*size,total) }}</span>
    <label>每页 <select :value="size" :disabled="busy" @change="resize"><option v-for="n in sizes" :key="n" :value="n">{{ n }}</option></select> 条</label>
    <button type="button" :disabled="busy||page<=1" @click="go(1)">首页</button><button type="button" :disabled="busy||page<=1" @click="go(page-1)">上一页</button>
    <div class="admin-pagination-jump"><input v-model="jump" type="number" min="1" :max="pages" :disabled="busy" aria-label="跳转页码" @keydown.enter.prevent.stop="go(jump)" /><span>/ {{ pages }} 页</span><button type="button" :disabled="busy" @click="go(jump)">跳转</button></div>
    <button type="button" :disabled="busy||page>=pages" @click="go(page+1)">下一页</button><button type="button" :disabled="busy||page>=pages" @click="go(pages)">末页</button>
  </nav>
</template>
<style>
.admin-pagination-jump{display:flex;align-items:center;gap:6px}
.admin-shell .admin-pagination>label{display:flex;align-items:center;gap:6px;white-space:nowrap;flex-shrink:0}.admin-shell .admin-pagination select{width:auto;margin:0;min-height:0}.admin-shell .admin-pagination input{width:65px;margin:0;min-height:0}.admin-shell .admin-pagination button,.admin-pagination-jump>span{white-space:nowrap;flex-shrink:0}
.admin-pagination{display:flex;align-items:center;gap:9px;flex-wrap:wrap;padding:17px 0 2px;color:var(--night-muted,#867393);font-size:15px}.admin-pagination>span{margin-right:auto}.admin-pagination label,.admin-pagination form{display:flex;align-items:center;gap:6px}.admin-pagination select,.admin-pagination input,.admin-pagination button{font:inherit;color:var(--night-accent,#75518b);border:1px solid var(--night-line,#e2d9eb);border-radius:7px;background:var(--night-surface,#fff);padding:7px 9px}.admin-pagination input{width:65px}.admin-pagination button{cursor:pointer}.admin-pagination button:disabled{opacity:.4;cursor:default}
</style>
