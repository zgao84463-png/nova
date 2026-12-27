<script setup>
import { computed, ref, watch } from 'vue'
import StudioDialog from './StudioDialog.vue'
const props = defineProps({ rows: Array, currency: String, threshold: Number, resourceLabel: { type: Function, default: row => row.label } })
const emit = defineEmits(['select'])
const moneyFormat = computed(() => new Intl.NumberFormat('en-US', {
  style: 'currency', currency: props.currency || 'USD'
}))
const money = value => moneyFormat.value.format(Number(value || 0) / 100)
const percent = new Intl.NumberFormat('zh-CN', { style: 'percent', maximumFractionDigits: 2 })
const spend = row => row.checkedSpendMinor ?? row.spendMinor
const points = computed(() => (props.rows || []).filter(r => r.firstRoi != null))
const maxSpend = computed(() => Math.max(1,...points.value.map(spend)))
const maxRoi = computed(() => Math.max(1,Number(props.threshold??1)*1.2,...points.value.map(r=>r.firstRoi)))
const x = r => 65+Number(spend(r))/maxSpend.value*830
const y = r => 235-Number(r.firstRoi)/maxRoi.value*195
const color = r => ({PROFIT:'var(--mk-teal)',WATCH:'var(--night-warning,#ae710f)',LOSS:'var(--night-danger,#bf4058)'}[r.health]||'var(--mk-muted)')
const groups = computed(()=>{
  const byPoint=new Map()
  for(const row of points.value){
    const key=Number(spend(row))+'/'+Number(row.firstRoi)
    if(!byPoint.has(key))byPoint.set(key,{key,first:row,items:[]})
    byPoint.get(key).items.push(row)
  }
  return [...byPoint.values()]
})
const selection=ref(null)
watch(groups,()=>{selection.value=null})
function choose(row) { selection.value=null;emit('select',row) }
function pick(group) {
  if(group.items.length===1)choose(group.first)
  else selection.value=group
}
const ranks = computed(() => [...points.value].sort((a,b)=>b.firstRoi-a.firstRoi||spend(b)-spend(a)).slice(0,10))
</script>
<template>
  <section class="comparison"><div class="comparison-heading"><div><h3>消耗 × 当日 ROI</h3><p>所选范围按资源合并 · 只计已核对批次的主动充值和消耗</p></div><div class="legend"><span>超过目标</span><span>接近目标</span><span>低于目标区间</span></div></div><div v-if="points.length" class="comparison-layout"><div><svg viewBox="0 0 960 290" role="img" aria-label="消耗与当日 ROI 散点图"><line x1="65" y1="235" x2="895" y2="235" stroke="var(--mk-line)"/><line x1="65" y1="40" x2="65" y2="235" stroke="var(--mk-line)"/><line x1="65" :y1="y({firstRoi:threshold??1})" x2="895" :y2="y({firstRoi:threshold??1})" stroke="var(--slate-9)" stroke-dasharray="6 5"/><text x="70" y="22">当日 ROI · 最高 {{ percent.format(maxRoi) }}</text><text x="65" y="268">0</text><text x="895" y="268" text-anchor="end">消耗最高 {{ money(maxSpend) }}</text><g v-for="group in groups" :key="group.key">
          <circle :cx="x(group.first)" :cy="y(group.first)" :r="group.items.length>1?19:9" aria-haspopup="dialog"
            :fill="group.items.length>1?'var(--indigo-11)':color(group.first)" tabindex="0" role="button"
            :aria-label="(group.items.length>1?group.items.length+' 个重合资源':resourceLabel(group.first))+' · 消耗 '+money(spend(group.first))+' · ROI '+percent.format(group.first.firstRoi)"
            @click="pick(group)" @keydown.enter.prevent="pick(group)" @keydown.space.prevent="pick(group)">
            <title>{{group.items.length>1?group.items.length+' 个资源，点击查看全部':resourceLabel(group.first)}} · {{money(spend(group.first))}} / {{percent.format(group.first.firstRoi)}}</title>
          </circle>
          <text v-if="group.items.length>1" class="overlap-count" :x="x(group.first)" :y="y(group.first)" text-anchor="middle" dy=".34em">{{group.items.length}}</text>
        </g></svg></div><ol><li v-for="(r,i) in ranks" :key="r.operatorId+'-'+r.resourceId"><button aria-haspopup="dialog" @click="emit('select',r)"><b>{{ i+1 }}</b><span>{{ resourceLabel(r) }}<small>{{ r.operatorName }} · {{ money(spend(r)) }}<template v-if="r.missingSpendBatches"> · 未录 {{ r.missingSpendBatches }} 批</template></small></span><strong :style="{color:color(r)}">{{ percent.format(r.firstRoi) }}</strong></button></li></ol></div><p v-else class="comparison-empty">暂无可比较数据。消耗未录入或为 0 的资源不绘制 ROI 点位。</p></section>
  <StudioDialog v-if="selection" :title="'重合资源（'+selection.items.length+'）'" :subtitle="'消耗 '+money(spend(selection.first))+' · ROI '+percent.format(selection.first.firstRoi)" @close="selection=null">
    <div class="overlap-list"><button type="button" v-for="r in selection.items" :key="r.operatorId+'-'+r.resourceId" class="admin-secondary" @click="choose(r)">
      {{resourceLabel(r)}} · {{r.operatorName}} #{{r.operatorId}} <span v-if="r.resourceId && String(r.resourceId)!==resourceLabel(r)">· {{r.resourceId}}</span>
    </button></div>
  </StudioDialog>
</template>
<style scoped>
.comparison{background:var(--mk-paper);padding:var(--mk-pad);border:1px solid var(--mk-line);border-radius:16px;min-width:0}
.comparison-heading,.legend,.legend span{display:flex;align-items:center;gap:12px;flex-wrap:wrap}
.comparison-heading{justify-content:space-between}
.comparison h3{margin:0;font-size:17px}
.comparison p,.legend,.point-detail{font-size:13px;color:var(--mk-muted)}
.comparison p{margin:5px 0 0}
.legend span{gap:5px}
.legend span:before{content:'';width:8px;height:8px;border-radius:50%;background:var(--mk-teal)}
.legend span:nth-child(2):before{background:var(--night-warning,#ae710f)}
.legend span:last-child:before{background:var(--night-danger,#bf4058)}
.comparison-layout{display:grid;grid-template-columns:minmax(0,2fr) minmax(250px,1fr);gap:24px}
.comparison-layout>div{min-width:0;overflow:auto}
.comparison svg{width:100%;min-width:510px;display:block;margin-top:16px}
.comparison text{font-size:17px;fill:var(--mk-muted)}
.comparison circle{cursor:pointer;stroke:var(--mk-paper);stroke-width:2}
.comparison ol{list-style:none;padding:0;margin:10px 0;max-height:340px;overflow:auto}
.comparison li button{display:flex;gap:12px;width:100%;align-items:center;text-align:left;background:var(--mk-paper);border:0;border-bottom:1px solid var(--mk-line);padding:10px 6px;color:var(--mk-ink);cursor:pointer;font:inherit}
.comparison li button:hover{background:var(--indigo-2)}
.comparison li b{padding:4px;background:var(--mk-wash);border-radius:6px;min-width:23px;text-align:center;color:var(--mk-accent)}
.comparison li span{flex:1;min-width:0;overflow-wrap:anywhere}
.comparison small{display:block;color:var(--mk-muted);font-size:12px;margin-top:4px}
.comparison-empty{padding:22px 8px;text-align:center;line-height:1.6}
@container marketing (max-width:860px){.comparison-layout{grid-template-columns:minmax(0,1fr);gap:8px}}
.comparison text.overlap-count{fill:white;font-size:18px;font-weight:700;pointer-events:none}
.comparison circle:focus-visible{stroke:var(--indigo-9);stroke-width:5}
.overlap-list{display:grid;gap:8px;grid-template-columns:repeat(auto-fit,minmax(min(100%,220px),1fr))}
.overlap-list button{white-space:normal;overflow-wrap:anywhere;text-align:left;min-height:44px}
</style>
