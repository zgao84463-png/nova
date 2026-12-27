<script setup>
import StudioDialog from './StudioDialog.vue'
import {ref, watch, computed} from 'vue'
import { X, Download, ArrowUpRight, Search, ReceiptText } from '@lucide/vue'
import AdminPagination from './AdminPagination.vue'
import AdminCopy from './AdminCopy.vue'
import StripeOrderDiagnosis from './StripeOrderDiagnosis.vue'
import {adminDate} from './admin-time.js'
const props=defineProps({details:{type:Object,required:true},busy:Boolean,allowExport:Boolean,paid:Boolean,error:String,diagnosticsApi:Function})
const status=defineModel('status',{type:String,default:''})
const orderId=defineModel('orderId',{type:String,default:''})
const emit=defineEmits(['load','export','close'])
const box=ref(null),scroller=ref(null),expanded=ref('')
const rows=computed(()=>props.details.items||[])
const expandedRow=computed(()=>rows.value.find(row=>row.id===expanded.value))
const states={PAID:'已支付',PENDING:'待支付',CANCELLED:'已取消',EXPIRED:'已过期'}
const fields={subject:'用户编号',kind:'类型',mode:'支付模式',linkId:'链接编号',link_name:'链接',traffic_id:'投流编号',platform:'平台',operator_name:'投手',account:'账户',drama_id:'剧目编号',country:'国家 / 地区',campaignId:'广告系列 ID',campaignName:'广告系列',adsetId:'广告组 ID',adsetName:'广告组',adId:'广告 ID',adName:'广告名称',failure_code:'错误码',failure_decline_code:'拒绝码',failure_type:'错误类型',manual_attribution:'人工归属',deleted:'链接已删除',country_code:'国家代码'}
function attributes(row){
  return Object.entries(fields).filter(([key])=>row[key]!=null && row[key]!=='').map(([key,label])=>[label,['deleted','manual_attribution'].includes(key)?(Number(row[key])?'是':'否'):row[key]])
}
function amount(row) {
  return row.price_minor==null?'':(row.currency||'USD')+' '+(Number(row.price_minor)/100).toFixed(2)
}
function state(row){
  if(row.result==='SUCCESS')return '已支付'
  if(row.result==='REQUIRES_ACTION')return '待验证'
  if(row.result==='EXPIRED')return '已过期'
  if(row.failure_expired && row.status==='PENDING')return '已过期'
  return states[row.status]||'未支付'
}
function showModal(){expanded.value='';box.value?.showModal()}
function close(){box.value?.close();expanded.value=''}
defineExpose({showModal,close,get open(){return box.value?.open}})
watch(rows,()=>{expanded.value='';if(scroller.value)scroller.value.scrollTo?.(0,0)})
</script>
<template>
  <Teleport to="body">
    <dialog ref="box" class="traffic-order-dialog" lang="zh-CN" translate="no" aria-labelledby="traffic-order-title" @cancel.prevent="emit('close')">
      <header>
        <div><h2 id="traffic-order-title"><ReceiptText :size="18" aria-hidden="true" />{{ paid ? '成交订单明细' : '提交订单明细' }} <span>{{ details.total || 0 }} 笔</span></h2>
          <p>{{ paid ? '按实际到账时间统计' : '按下单时间统计' }} · UTC−7 · 同一订单的相同原因只显示一次</p></div>
        <button type="button" class="od-close" aria-label="关闭订单明细" @click="emit('close')"><X :size="18"/></button>
      </header>
      <form @submit.prevent="emit('load',1)">
        <select v-if="!paid" v-model="status" :disabled="busy" aria-label="订单结果"><option value="">全部结果</option><option value="SUCCESS">已支付</option><option value="REQUIRES_ACTION">待验证</option><option value="PENDING">待支付</option><option value="EXPIRED">已过期</option><option value="FAILED">已取消或失败</option></select>
        <label><Search :size="16"/><input v-model.trim="orderId" :disabled="busy" maxlength="100" aria-label="搜索订单编号" placeholder="搜索订单编号" /></label>
        <button class="od-submit" :disabled="busy">{{ busy?'查询中…':'查询' }}</button>
        <button v-if="allowExport" type="button" :disabled="busy||!rows.length" @click="emit('export')"><Download :size="15"/>导出当前页</button>
      </form>
      <p v-if="error" class="od-error" role="alert">{{ error }}</p>
      <div ref="scroller" class="od-scroll" :aria-busy="busy" tabindex="0" role="region" :aria-label="paid ? '成交订单列表' : '提交订单列表'">
        <table><colgroup><col style="width:27%"><col style="width:18%"><col><col style="width:17%"><col style="width:76px"></colgroup>
          <thead><tr><th>用户 / 订单编号</th><th>套餐 / 结果</th><th>支付尝试记录</th><th>下单 / 支付时间</th><th>操作</th></tr></thead>
          <tbody>
            <template v-for="r in rows" :key="r.id">
              <tr class="od-row">
                <td><div class="od-line"><b>{{ r.email || '未关联邮箱' }}</b><AdminCopy :value="r.email" label="邮箱"/></div>
                  <div class="od-line"><code>{{ r.id }}</code><AdminCopy :value="r.id" label="订单编号"/></div></td>
                <td><b>{{ r.title || '未关联套餐' }}</b><div class="od-cost"><span class="od-tag" :class="{paid:r.result==='SUCCESS'}">{{ state(r) }}</span>{{ amount(r) }}</div><small v-if="r.result==='REQUIRES_ACTION' || r.result==='PENDING'">仍可能支付成功，未计入最终失败</small></td>
                <td class="od-causes">
                  <small v-if="r.result==='SUCCESS' && r.failure_records">曾有未完成的支付尝试，最终支付成功</small>
                  <div v-if="r.failure_verified" class="od-reason">{{ r.failure_verified }}</div>
                  <div v-if="r.failure_browser" class="od-browser"><span>浏览器上报 · 未核验</span>{{ r.failure_browser }}</div>
                  <div v-if="r.failure_expired" class="od-expired">支付会话已过期</div>
                  <span v-if="!r.failure_browser && !r.failure_verified && !r.failure_expired">{{ r.failure_reason_label || r.failure_reason || (r.result==='SUCCESS'?'—':'暂无可核实的尝试原因') }}</span>
                  <small v-if="r.failure_records>1">共 {{ r.failure_records }} 条记录</small>
                </td>
                <td><time>{{ adminDate(r.created_at) }}</time><small>{{ r.paid_at ? adminDate(r.paid_at) : r.result==='SUCCESS'?'支付时间未记录':'未支付' }}</small></td>
                <td><button type="button" class="od-toggle" aria-haspopup="dialog" @click="expanded=r.id">详情<ArrowUpRight :size="14"/></button></td>
              </tr>
            </template>
            <tr v-if="!rows.length && !error"><td colspan="5" class="od-empty">{{ busy?'正在读取订单…':'没有匹配的订单，请调整筛选条件。' }}</td></tr>
          </tbody>
        </table>
      </div>
      <AdminPagination :page="details.page" :size="details.size" :total="details.total" :busy="busy" @update:page="emit('load',$event)" @update:size="emit('load',1,$event)" />
    </dialog>
  </Teleport>
  <StudioDialog v-if="expandedRow" title="订单归因详情" size="wide" :subtitle="expandedRow.id" @close="expanded=''">
    <StripeOrderDiagnosis v-if="diagnosticsApi" :api="diagnosticsApi" :order-id="expandedRow.id" :mode="expandedRow.mode" />
    <dl class="studio-pairs">
      <dt>套餐</dt><dd>{{ expandedRow.title || '—' }}</dd>
      <dt>订单金额</dt><dd>{{ amount(expandedRow) }}</dd>
      <dt>支付状态</dt><dd>{{ state(expandedRow) }}</dd>
      <dt>下单时间</dt><dd>{{ adminDate(expandedRow.created_at) }} UTC−7</dd>
      <template v-for="[label,value] in attributes(expandedRow)" :key="label"><dt>{{ label }}</dt><dd>{{ value }}</dd></template>
    </dl>
  </StudioDialog>
</template>
<style>
.traffic-order-dialog{box-sizing:border-box;width:min(1220px,95vw);max-height:90dvh;padding:0;border:1px solid var(--slate-6);border-radius:16px;box-shadow:0 20px 68px #0f234026;background:var(--night-surface,white);color:var(--slate-12);font:14px/1.55 -apple-system,BlinkMacSystemFont,"Segoe UI","PingFang SC","Microsoft YaHei",sans-serif;font-variant-numeric:tabular-nums;overflow:auto}
.traffic-order-dialog[open]{display:flex;flex-direction:column}
.traffic-order-dialog :is(header,form){display:flex;align-items:center;gap:12px;padding:18px 22px 0;flex-shrink:0}
.traffic-order-dialog::backdrop{background:rgb(14 24 48 / 38%)}
.traffic-order-dialog h2 svg{color:var(--indigo-11)}
.traffic-order-dialog h2{display:flex;align-items:center;flex-wrap:wrap;gap:8px;margin:0;font-size:18px;color:var(--slate-12);font-weight:650}
.traffic-order-dialog h2 span{color:var(--indigo-11);background:var(--indigo-3);padding:3px 9px;border-radius:7px;font-size:13px;vertical-align:middle}
.traffic-order-dialog p{margin:4px 0 0;color:var(--slate-11);font-size:13px}
.traffic-order-dialog button,.traffic-order-dialog select,.traffic-order-dialog form label{border-radius:9px;background:var(--night-surface,white);border:1px solid var(--slate-7);height:36px;display:inline-flex;align-items:center;justify-content:center;gap:6px;color:inherit;padding:0 12px;font:inherit;cursor:pointer;white-space:nowrap}
.traffic-order-dialog .od-close{margin-left:auto;border:none;background:var(--slate-3);border-radius:50%;padding:0;width:36px;flex:none}
.traffic-order-dialog form{padding-block:14px;flex-wrap:wrap}
.traffic-order-dialog form label{flex:1;max-width:390px;min-width:160px;color:var(--slate-11);cursor:text}
.traffic-order-dialog form input{flex:1;min-width:0;border:none;outline:none;color:var(--slate-12);font:inherit;background:var(--night-surface,white)}
.traffic-order-dialog form label:focus-within,.traffic-order-dialog :is(button,select):focus-visible{outline:3px solid var(--indigo-6);outline-offset:1px}
.traffic-order-dialog button:hover{background:var(--slate-3)}
.traffic-order-dialog button:disabled{opacity:.5;cursor:default}
.traffic-order-dialog form .od-submit{background:var(--indigo-9);color:white;border:none;padding-inline:20px}
.traffic-order-dialog .od-error{padding:8px 22px;color:var(--red-11)}
.od-scroll{overflow:auto;min-height:130px;overscroll-behavior:contain;border-block:1px solid var(--slate-6)}
@media(max-height:540px),(max-width:560px) and (max-height:680px){
 .traffic-order-dialog .od-scroll{flex:none;min-height:0;overscroll-behavior-y:auto}
}
.od-scroll table{border-spacing:0;border-collapse:separate;width:100%;min-width:955px;table-layout:fixed;text-align:left;color:var(--slate-12)}
.od-scroll :is(th,td){height:auto;vertical-align:top;white-space:normal;overflow-wrap:anywhere;word-break:normal;font:inherit;line-height:1.55;border:none;border-bottom:1px solid var(--slate-5);padding:14px 12px}
.od-scroll th{position:sticky;top:0;z-index:1;font-size:13px;font-weight:600;color:var(--slate-11);background:var(--slate-3);padding-block:10px;text-align:left}
.od-scroll :is(td,th):first-child{padding-left:22px}
.od-scroll b{font-weight:600}
.od-row:hover{background:var(--indigo-2)}
.od-scroll small,.od-line code,.od-expired{display:block;font:inherit;color:var(--slate-11);font-size:12px;margin-top:4px;white-space:normal}
.od-line{display:flex;align-items:center;gap:3px;min-width:0}
.od-line>*{min-width:0;overflow-wrap:anywhere}
.traffic-order-dialog .studio-copy{padding:3px;border:0;height:auto;background:none;color:var(--slate-11);flex:none;font-size:11px;gap:2px}
.traffic-order-dialog .studio-copy:hover{color:var(--indigo-11)}
.traffic-order-dialog .studio-copy span:empty{display:none}
.od-cost{display:flex;flex-wrap:wrap;align-items:center;gap:7px;margin-top:5px;font-size:13px}
.od-tag{border-radius:6px;padding:1px 7px;background:var(--red-3);color:var(--red-11);font-size:12px;font-weight:600}
.od-tag.paid{color:var(--night-success,#076553);background:var(--night-success-soft,#e5f7f1)}
.od-reason{color:var(--red-11);font-weight:550}
.od-browser span{display:block;color:var(--night-warning,#8e550d);font-size:12px;margin:3px 0}
.traffic-order-dialog .od-toggle{font-size:13px;border:none;padding:0 3px;gap:2px;color:var(--indigo-11);background:transparent}
.od-toggle[aria-expanded=true] svg{transform:rotate(180deg)}

.traffic-order-dialog .admin-pagination{flex-shrink:0;flex-wrap:wrap;margin:0;padding:12px 20px;border:none}
.od-scroll .od-empty{text-align:center;padding:36px}
@media(max-width:820px){
 .traffic-order-dialog[open]{width:96vw;height:94dvh;max-height:94dvh}
 .traffic-order-dialog h2{font-size:16px}
 .traffic-order-dialog header p{font-size:12px}
 .traffic-order-dialog header{align-items:flex-start}
 .traffic-order-dialog :is(header,form){padding-inline:14px;gap:7px}
 .traffic-order-dialog form label{order:-1;flex:1 0 100%;max-width:none;box-sizing:border-box}
 .traffic-order-dialog form :is(select,button){font-size:13px;padding-inline:9px}
 .od-scroll :is(table,tbody,tr,td){display:block;min-width:0;width:100%;box-sizing:border-box}
 .od-scroll :is(thead,colgroup){display:none}
 .od-scroll tr.od-row{display:grid;grid-template-columns:minmax(0,1fr) auto;gap:8px 12px;padding:15px;border-bottom:1px solid var(--slate-6)}
 .od-scroll .od-row td,.od-scroll .od-row td:first-child{padding:0;border:none;grid-column:1/-1}
 .od-scroll .od-row td:nth-child(2){display:flex;align-items:center;gap:8px;flex-wrap:wrap}
 .od-scroll .od-row td:nth-child(4){grid-column:1;font-size:12px}
 .od-scroll .od-row td:last-child{grid-column:2}
 .od-scroll time:before{content:"下单 "}
 .od-scroll .od-cost{margin:0}
 .traffic-order-dialog .admin-pagination{font-size:12px;padding:8px;gap:4px;justify-content:center}
 .traffic-order-dialog .admin-pagination button{padding:0 7px;height:31px}
}
</style>
