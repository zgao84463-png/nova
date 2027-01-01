<script setup>
import { computed, ref } from 'vue'
import { changePermission, dailyPermissions, readOnlyPermissions } from './operator-permissions.js'

const props = defineProps({ menus: Array, modelValue: Array, disabled: Boolean, creating: Boolean })
const emit = defineEmits(['update:modelValue'])
const expanded = ref(!props.creating)
const available = computed(() => props.menus.flatMap(menu => menu.functions.map(item => item.key)))
const presets = [
  { name: '仅看投放', keys: readOnlyPermissions, description: '查看本人投流和 ROI 概览。' },
  { name: '日常投放', keys: dailyPermissions, description: '另可看片、管理本人链接、录入和修改消耗。' }
]
function selected(keys) {
  return props.modelValue.length === keys.length && keys.every(key => props.modelValue.includes(key))
}
function setKeys(keys) {
  if (!props.disabled) emit('update:modelValue', keys.filter(key => available.value.includes(key)))
}
</script>

<template>
  <section class="permission-fields" aria-label="投手权限">
    <div class="permission-heading"><b>工作台权限</b><span>已选 {{ modelValue.length }} / {{ available.length }} 项</span></div>
    <div class="permission-presets">
      <button v-for="preset in presets" type="button" :key="preset.name" :disabled="disabled"
        :aria-pressed="selected(preset.keys)" @click="setKeys(preset.keys)">
        <b>{{ preset.name }}</b><span>{{ preset.description }}</span>
      </button>
      <button type="button" :disabled="disabled" :aria-expanded="expanded" @click="expanded=!expanded">
        <b>自定义</b><span>{{ expanded ? '收起逐项设置' : '展开逐项设置' }}</span>
      </button>
    </div>
    <p>两种预设均不含明细、导出、全站观看和像素管理。这些功能需另行勾选。共享产品和像素只读。</p>
    <p v-if="modelValue.includes('watch.view') || modelValue.includes('traffic.pixels.manage')" class="permission-warning">
      <span v-if="modelValue.includes('watch.view')">观看数据覆盖所选站点所有观众，不限投手和链接。</span>
      <span v-if="modelValue.includes('traffic.pixels.manage')">可修改本人独立像素，影响事件回传。</span>
    </p>
    <div v-if="expanded">
      <div class="permission-actions">
        <button type="button" :disabled="disabled" @click="setKeys(available)">全选工作台功能</button>
        <button type="button" :disabled="disabled" @click="setKeys([])">全部取消</button>
      </div>
      <fieldset v-for="menu in menus" :key="menu.id" :disabled="disabled">
        <legend>{{ menu.name }} <small>{{ menu.functions.filter(item=>modelValue.includes(item.key)).length }} / {{ menu.functions.length }}</small></legend>
        <label v-for="item in menu.functions" :key="item.key">
          <input type="checkbox" :checked="modelValue.includes(item.key)"
            @change="setKeys(changePermission(modelValue, menu, item.key, $event.target.checked))"/>{{ item.name }}
        </label>
      </fieldset>
      <p>管理者数据分析只汇集已授权功能。投手只能查看主动付款。续订数据和管理员菜单不在可分配范围内。</p>
    </div>
    <p v-else-if="!presets.some(preset=>selected(preset.keys))">已按自定义权限设置，展开后可逐项核对。</p>
  </section>
</template>

<style scoped>
.permission-fields{font-size:14px;line-height:1.6;min-width:0}
.permission-heading,.permission-actions,.permission-fields label{display:flex;align-items:center;gap:8px}
.permission-heading{justify-content:space-between;margin-bottom:10px}
.permission-fields p,.permission-heading span,.permission-fields small{font-size:13px;color:var(--ui-muted);font-weight:400;margin:8px 0}
.permission-fields .permission-warning{border-radius:9px;background:var(--night-warning-soft,#fff6e5);color:var(--night-warning,#854d10);padding:10px}
.permission-warning span{display:block}
.permission-presets{display:grid;grid-template-columns:repeat(2,minmax(0,1fr)) minmax(120px,.62fr);gap:8px}
.permission-fields button{padding:9px 12px;color:var(--ui-ink);border:1px solid var(--ui-line);background:var(--ui-paper);border-radius:10px;text-align:left;font:inherit;cursor:pointer}
.permission-presets button{display:flex;flex-direction:column;gap:2px}
.permission-presets span{font-size:13px}
.permission-fields button:disabled{opacity:.55;cursor:default}
.permission-fields button:hover:enabled{border-color:var(--ui-accent)}
.permission-presets [aria-pressed=true],.permission-presets [aria-expanded=true],.permission-fields label:has(input:checked){background:var(--ui-tint);color:var(--ui-accent)}
.permission-presets [aria-pressed=true]{border-color:var(--ui-accent)}
.permission-actions{flex-wrap:wrap;margin:12px 0}
.permission-actions button{padding:6px 10px;font-size:13px}
.permission-fields fieldset{min-width:0;margin:10px 0;padding:8px 10px 10px;border:1px solid var(--ui-line);border-radius:10px;display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:6px}
.permission-fields legend{font-weight:600;padding-inline:6px}
.permission-fields label{border-radius:7px;padding:6px;cursor:pointer;overflow-wrap:anywhere}
.permission-fields input{width:16px;height:16px;accent-color:var(--ui-accent);flex:none;margin:0}
@media(max-width:620px){
 .permission-presets{grid-template-columns:1fr}
 .permission-fields fieldset{grid-template-columns:repeat(2,minmax(0,1fr))}
}
@media(max-width:400px){.permission-fields fieldset{grid-template-columns:1fr}}
</style>
