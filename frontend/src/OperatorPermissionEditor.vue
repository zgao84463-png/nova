<script setup>
import { ShieldCheck, X } from '@lucide/vue'
import { onMounted, ref } from 'vue'
const props=defineProps({api:Function,operator:Object})
const emit=defineEmits(['close','saved'])
const dialog=ref(null),menus=ref([]),granted=ref([]),busy=ref(true),saving=ref(false),error=ref('')
const request=(method,body)=>({method,headers:{'Content-Type':'application/json'},body:JSON.stringify(body)})
function change(menu,key,checked){
  const values=new Set(granted.value)
  if(checked){values.add(menu.id+'.view');values.add(key)}else{values.delete(key);if(key===menu.id+'.view')for(const item of menu.functions)values.delete(item.key)}
  granted.value=[...values]
}
async function save(){if(busy.value)return;busy.value=true;saving.value=true;error.value='';try{await props.api('/api/admin/operators/'+props.operator.id+'/permissions',request('PUT',granted.value));emit('saved');emit('close')}catch(e){error.value=e.message}finally{busy.value=false;saving.value=false}}
onMounted(async()=>{dialog.value.showModal();try{const result=await props.api('/api/admin/operators/'+props.operator.id+'/permissions');menus.value=result.menus;granted.value=result.granted}catch(e){error.value=e.message}finally{busy.value=false}})
</script>
<template>
  <Teleport to="body"><dialog ref="dialog" class="permission-dialog" aria-labelledby="permission-title" @cancel.prevent="!saving&&emit('close')">
    <form @submit.prevent="save"><header><div><h2 id="permission-title"><ShieldCheck :size="19"/>权限分配 · {{ operator.name }}</h2><p>菜单及功能独立设置，保存后立即生效。</p></div><button type="button" :disabled="saving" aria-label="关闭权限分配" @click="emit('close')"><X :size="18"/></button></header>
      <p v-if="error" role="alert" class="permission-error">{{ error }}</p>
      <div class="permission-shortcuts"><button type="button" :disabled="busy" @click="granted=menus.flatMap(m=>m.functions.map(f=>f.key))">全选工作台功能</button><button type="button" :disabled="busy" @click="granted=[]">全部取消</button></div>
      <fieldset v-for="menu in menus" :key="menu.id" :disabled="busy"><legend>{{ menu.name }} <small>{{ menu.functions.filter(item=>granted.includes(item.key)).length }} / {{ menu.functions.length }}</small></legend><label v-for="item in menu.functions" :key="item.key"><input type="checkbox" :checked="granted.includes(item.key)" @change="change(menu,item.key,$event.target.checked)"/>{{ item.name }}</label></fieldset>
      <p class="permission-note">勾选“管理者数据分析”后显示新入口，以上已授权的五类内容会在其中以弹窗展示。未勾选的模块及子功能隐藏，数据归属隔离不变；总充 ROI、持续扣款客户数及其他总后台菜单不在可分配范围内。</p>
      <footer><button type="submit" :disabled="busy||!menus.length">{{ busy?'处理中…':'保存权限' }}</button><button type="button" :disabled="busy" @click="emit('close')">取消</button></footer>
    </form>
  </dialog></Teleport>
</template>
<style scoped>
.permission-dialog{width:min(720px,calc(100vw - 24px));max-height:90dvh;overflow:auto;border:1px solid var(--slate-6);border-radius:16px;padding:22px;color:var(--slate-12);background:var(--night-surface,#fff);font:14px/1.6 -apple-system,BlinkMacSystemFont,"Segoe UI","Microsoft YaHei",sans-serif;box-sizing:border-box}
.permission-dialog::backdrop{background:rgb(13 21 40 / 52%);backdrop-filter:blur(3px)}
header,footer,.permission-shortcuts,header h2,button,label{display:flex;align-items:center;gap:8px}
header{justify-content:space-between;align-items:flex-start}
header h2{font-size:18px;margin:0;overflow-wrap:anywhere}
header h2 svg{flex-shrink:0;color:var(--indigo-11)}
header p,.permission-note{font-size:13px;color:var(--slate-11);line-height:1.7;margin:5px 0}
button{padding:8px 13px;border:1px solid var(--slate-7);border-radius:9px;background:var(--night-surface,#fff);color:var(--slate-12);font:inherit;cursor:pointer}
button:hover:not(:disabled){background:var(--slate-3)}
button:disabled{opacity:.5;cursor:default}
header button{padding:7px;border:0;color:var(--slate-11)}
.permission-shortcuts{flex-wrap:wrap;margin:14px 0}
fieldset{min-width:0;margin:13px 0;padding:10px 12px 12px;border:1px solid var(--slate-6);border-radius:12px;display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:5px}
legend{font-weight:650;padding:0 7px}
legend small{font-size:12px;font-weight:500;color:var(--slate-11);margin-left:4px}
label{border-radius:7px;padding:6px;cursor:pointer;overflow-wrap:anywhere}
label:has(input:checked){background:var(--indigo-2);color:var(--indigo-11)}
input{width:16px;height:16px;accent-color:var(--indigo-9);flex:none;margin:0}
footer{justify-content:flex-end;margin-top:16px;position:sticky;bottom:-22px;background:var(--night-surface,#fff);padding:14px 0 18px;border-top:1px solid var(--slate-6);margin-bottom:-17px}
footer button:first-child{background:var(--indigo-9);border-color:transparent;color:white}
footer button:first-child:hover:not(:disabled){background:var(--indigo-10)}
.permission-error{padding:12px;background:var(--night-danger-soft,#fff0f2);color:var(--night-danger,#ae2444);border-radius:9px}
@media(max-width:610px){
 .permission-dialog{padding:15px}
 fieldset{grid-template-columns:repeat(2,minmax(0,1fr));padding:9px}
 .permission-shortcuts button{font-size:13px;padding:8px 10px}
 footer{bottom:-15px;margin-bottom:-12px;padding:12px 0}
 footer button{justify-content:center;flex:1}
}
@media(max-width:375px){fieldset{grid-template-columns:1fr}}
</style>
