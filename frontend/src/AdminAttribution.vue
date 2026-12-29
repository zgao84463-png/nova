<script setup>
import StudioDialog from './StudioDialog.vue'
import { adminDate } from './admin-time.js'
import { useAdminConfirm } from './admin-confirm.js'
const askAdmin = useAdminConfirm()
import { computed, onMounted, ref } from 'vue'
const props = defineProps({ api: Function, user: Object, dramas: Array })
const emit = defineEmits(['close', 'assigned'])
const data = ref(null), selected = ref(''), reason = ref(''), saving = ref(false), error = ref('')
const operator = ref('')
const owners = computed(() => [...new Map((data.value?.options || []).map(o => [o.id,o.name])).entries()])
const choices = computed(() => (data.value?.options || []).filter(o => o.id === operator.value))
const titles = computed(() => new Map(props.dramas.map(d=>[d.id,d.chineseTitle || d.title])))
function close() { if (!saving.value) emit('close') }
onMounted(async () => {
  if (props.user.attribution === 'manual') return
  try { data.value = await props.api('/api/admin/attribution?subject='+encodeURIComponent(props.user.subject)) }
  catch(e) { error.value = e.message }
})
async function submit() {
  if (saving.value || !selected.value || !operator.value || !reason.value.trim()) return
  const {site,subject,orders} = data.value
  if (!(await askAdmin('确认将 '+site+' 的 '+data.value.email+' 和 '+orders+' 笔未归因订单归给 '+new Map(owners.value).get(operator.value)+'？这会改变投手报表。', '确认归属'))) return
  saving.value = true
  try {
    await props.api('/api/admin/attribution',{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify({
      subject,site,expectedOrders:orders,operatorId:operator.value,dramaId:selected.value,reason:reason.value.trim()
    })})
    emit('assigned')
  } catch(e) { error.value=e.message } finally { saving.value=false }
}
</script>
<template>
  <StudioDialog title="人工归属" size="small" :stable="user.attribution!=='manual'" :locked="saving"
    :error="error" @close="close">
    <form class="studio-form" @submit.prevent="submit">
      <strong>{{ user.email || user.subject }}</strong>
      <template v-if="user.attribution === 'manual'">
        <p>{{ user.owner_name }} · 剧目 #{{ user.assigned_drama }} · 操作时 {{ user.assigned_orders }} 笔订单</p>
        <p>{{ user.assignment_reason }}</p>
        <small>操作账号 {{ user.assigned_by }} · {{ adminDate(user.assigned_at) }} UTC−7</small>
      </template>
      <template v-else-if="data">
        <p>{{ data.site }} · {{ data.orders }} 笔未归因订单，其中 {{ data.paid }} 笔已支付</p>
        <small v-if="data.firstDrama.length">首次观看 #{{ data.firstDrama[0] }} {{ titles.get(data.firstDrama[0]) }}，仅供核对</small>
        <label>归属投手<select required v-model="operator" @change="selected=''"><option disabled value="">请选择投手</option><option v-for="[id,name] in owners" :key="id" :value="id">{{ name }}</option></select></label>
        <label>归属剧目<select required v-model="selected" :disabled="!operator"><option disabled value="">请选择该投手推广的剧目</option><option v-for="d in choices" :key="d.drama_id" :value="d.drama_id">#{{ d.drama_id }} {{ titles.get(d.drama_id) }}</option></select></label>
        <label>归属依据<textarea v-model="reason" required maxlength="255" rows="3" placeholder="请填写核实来源和调整原因"></textarea></label>
        <p>历史及后续无推广来源的订单计入该投手。保留真实推广记录，不生成广告点击或像素回传。提交后无法在此改派。</p>
        <button class="admin-primary" :disabled="saving || !selected || !reason.trim()">{{ saving ? '提交中…' : '确认人工归属' }}</button>
      </template>
      <p v-else-if="!error">正在核对订单…</p>
    </form>
  </StudioDialog>
</template>
<style scoped>
form,label{display:grid;gap:12px;min-width:0}label{gap:6px;font-size:14px}header{display:flex;align-items:center;justify-content:space-between}
h2,p{margin:0}p,small{color:var(--night-text,#53677e);line-height:1.6;font-size:13px}strong,p,small{overflow-wrap:anywhere}
select,textarea{font:inherit;color:inherit;background:var(--night-surface,white);max-width:100%;width:100%;border-radius:8px;border:1px solid var(--night-edge,#b8c5d6);padding:10px;box-sizing:border-box}
</style>
