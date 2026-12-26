<script setup>
import StudioDialog from './StudioDialog.vue'
const showHistory=ref(false)
import { X } from '@lucide/vue' 
import { computed, onMounted, ref, watch } from 'vue'
import AdminDateRange from './AdminDateRange.vue'
import SearchableSelect from './SearchableSelect.vue'
import { adminRange } from './admin-time.js'
const props = defineProps({ api: Function, operator: Boolean, options: Object, initial: Object })
const emit = defineEmits(['close', 'saved'])
const dialog = ref(null), owner = ref(props.initial && !props.operator ? props.initial.operatorId || '' : props.initial?.operatorId || props.options.operators[0]?.value || ''), day = ref(props.initial?.day || adminRange(1, 1).from)
const accounts = ref([]), dramas = ref([]), known = ref(new Map()), busy = ref(false), saving = ref(false), error = ref('')
const priorTotals = ref(new Map())
const historyAccounts = ref([]), removingAccount = ref(''), canManageHistory = ref(false)
const working = computed(() => busy.value || saving.value || !!removingAccount.value)
const blankAccount = () => ({ accountId: '', originalAccountId: '', total: '', previousTotal: '' })
const blankDrama = () => ({ dramaId: '', accountId: '', amount: '', saved: false })
const cents = value => Math.round(Number(value || 0) * 100)
const amounts = new Intl.NumberFormat('en-US', { style: 'currency', currency: 'USD' })
const money = value => amounts.format(value / 100)
const accountKey = id => String(id).trim().toLowerCase()
const rowAccountKey = row => accountKey(row.originalAccountId || row.accountId)
const savedPrevious = row => known.value.get(rowAccountKey(row)) ?? null
const priorTotal = row => priorTotals.value.get(rowAccountKey(row))
const previous = row => row.correctPrevious ? cents(row.previousTotal) : savedPrevious(row)
const previousDay = computed(() => new Date(Date.parse(day.value + 'T00:00:00Z') - 86400000).toISOString().slice(0, 10))
const corrections = computed(() => accounts.value.filter(row => row.correctPrevious))
const renamedAccounts = computed(() => accounts.value.some(row =>
  row.originalAccountId && row.accountId && row.originalAccountId.toLowerCase() !== row.accountId.toLowerCase()))
function togglePrevious(row) {
  row.correctPrevious = !row.correctPrevious
  row.previousTotal = row.correctPrevious ? (savedPrevious(row) / 100).toFixed(2) : ''
}
const accountSum = computed(() => accounts.value.reduce((sum, row) => sum + (cents(row.total) - (previous(row) ?? cents(row.previousTotal))), 0))
const dramaSum = computed(() => dramas.value.reduce((sum, row) => sum + cents(row.amount), 0))
let version = 0
async function load() {
  const current = ++version; busy.value = true; error.value = ''
  historyAccounts.value = []
  canManageHistory.value = false
  accounts.value = []
  dramas.value = []
  known.value = new Map()
  priorTotals.value = new Map()
  if(!props.operator && !owner.value){busy.value=false;return}
  try {
    const entry = await props.api('/api/admin/marketing/spend-entry?' + new URLSearchParams({ day: day.value, operatorId: owner.value }))
    if (version !== current) return
    historyAccounts.value = entry.historyAccounts || []
    canManageHistory.value = !!entry.canManageHistory
    known.value = new Map(entry.accounts.filter(a => a.previousMinor != null).map(a => [accountKey(a.accountId), Number(a.previousMinor)]))
    priorTotals.value = new Map((entry.priorTotals || []).map(a => [accountKey(a.accountId), a]))
    accounts.value = entry.accounts.filter(a => a.totalMinor != null).map(a => ({
      accountId: a.accountId, originalAccountId: a.accountId, total: (a.totalMinor / 100).toFixed(2), previousTotal: ''
    }))
    dramas.value = entry.dramas.map(a => ({ ...a, amount: (a.amountMinor / 100).toFixed(2), saved: true }))
    if (!accounts.value.length) accounts.value.push(blankAccount())
    if (!dramas.value.length) dramas.value.push(blankDrama())
  } catch (e) { if (current === version) error.value = e.message }
  finally { if (current === version) busy.value = false }
}
async function removeHistoricalAccount(accountId) {
  if (working.value) return
  removingAccount.value = accountId
  error.value = ''
  try {
    const query = new URLSearchParams({ operatorId: owner.value, accountId })
    await props.api('/api/admin/marketing/spend-entry?' + query, { method: 'DELETE' })
    historyAccounts.value = historyAccounts.value.filter(id => id !== accountId)
  } catch (e) {
    error.value = e.message
  } finally {
    removingAccount.value = ''
  }
}
async function save() {
  if (working.value) return
  if(!props.operator && !owner.value){error.value='请先选择需要修改消耗的投手';return}
  saving.value = true; error.value = ''
  try {
    const result = await props.api('/api/admin/marketing/spend-batch', { method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ operatorId: owner.value, day: day.value, accounts: accounts.value.filter(a => a.accountId || a.total !== '').map(a => ({ ...a, ...(a.correctPrevious ? { expectedPreviousMinor: savedPrevious(a) } : {}) })), dramas: dramas.value.filter(a => a.dramaId || a.amount !== '') }) })
    emit('saved', { ...result, day: day.value, operatorId: owner.value }); emit('close')
  } catch (e) { error.value = e.message } finally { saving.value = false }
}
watch([day, owner], load)
onMounted(() => { dialog.value.showModal(); void load() })
</script>

<template>
  <Teleport to="body"><dialog ref="dialog" class="spend-dialog" lang="zh-CN" translate="no" aria-labelledby="spend-entry-title" @cancel.prevent="!saving && emit('close')">
    <header><div><h2 id="spend-entry-title">消耗录入</h2><p>账户累计总消耗与剧集昨日消耗同时填写 · USD · UTC−7</p></div><button type="button" :disabled="saving" aria-label="关闭" @click="emit('close')"><X :size="18"/></button></header>
    <form @submit.prevent="save"><fieldset :disabled="working"><div class="spend-entry-meta"><label v-if="!operator">归属投手<SearchableSelect v-model="owner" :options="options.operators" required :disabled="working" /></label><AdminDateRange v-model="day" single label="消耗归属日期" min="2000-01-02" :max="adminRange(1, 1).from" :disabled="working" /></div></fieldset>
      <p v-if="error && !showHistory" class="spend-entry-error" role="alert">{{ error }}</p><p v-if="busy" role="status">正在读取已保存消耗…</p>
      <fieldset :disabled="working"><h3>广告账户消耗</h3><p class="spend-entry-note">当日消耗 = 当日累计 − 前一日累计。前一日未录入时，请补填该日的累计。</p>
        <div v-for="(row,index) in accounts" :key="index" class="spend-account-row">
          <label>广告账户 ID<input v-model.trim="row.accountId" list="spend-entry-accounts" maxlength="100" :readonly="!row.originalAccountId && row.correctPrevious" :required="row.total !== '' || !!row.accountId" @input="!row.originalAccountId && (row.previousTotal = '')" /></label>
          <label>昨日累计总消耗<input v-model="row.total" type="number" min="0" max="100000000" step="0.01" :required="!!row.accountId" /></label>
          <div class="spend-account-baseline">
            <label>前一日累计总消耗<small>{{ previousDay }}</small>
              <input v-if="savedPrevious(row) == null || row.correctPrevious" v-model="row.previousTotal" type="number" min="0" max="100000000" step="0.01" :required="!!row.accountId" :placeholder="row.correctPrevious ? '输入正确的历史累计' : '补填前一日累计'" />
              <strong v-else>{{ money(previous(row)) }}</strong>
            </label>
            <button v-if="savedPrevious(row) != null" type="button" @click="togglePrevious(row)">{{ row.correctPrevious ? '取消修正' : '修改前一日累计' }}</button>
          </div>
          <label>昨日总消耗<strong :class="{negative:cents(row.total) < (previous(row) ?? cents(row.previousTotal))}">{{ money(cents(row.total) - (previous(row) ?? cents(row.previousTotal))) }}</strong></label>
          <button v-if="!row.originalAccountId" type="button" @click="accounts.splice(index,1)">移除</button>
          <div v-if="savedPrevious(row) == null && priorTotal(row)" class="spend-account-reference">
            <small>最近已保存 {{ priorTotal(row).day }} · {{ money(priorTotal(row).totalMinor) }}</small>
            <button type="button" @click="row.previousTotal = (priorTotal(row).totalMinor / 100).toFixed(2)">前一日累计相同，沿用</button>
          </div>
        </div>
        <p v-if="renamedAccounts" class="spend-entry-note" role="status">保存后，该投手在本站的相关 USD 消耗记录会同步使用新的广告账户 ID。</p>
        <p v-if="corrections.length" class="spend-entry-note" role="status">将修正 {{ previousDay }} 的历史累计，并重新计算受影响的账户每日消耗；初始基准不会计为当天消耗。剧集消耗仍需按实际数据单独核对。</p>
        <datalist id="spend-entry-accounts"><option v-for="id in historyAccounts" :key="id" :value="id" /></datalist>
        <button type="button" :disabled="accounts.length >= 100" @click="accounts.push(blankAccount())">＋ 添加广告账户</button>
        <button v-if="canManageHistory" type="button" aria-haspopup="dialog" @click="showHistory=true">管理历史账户 ID</button>
        <h3>剧集消耗（仅对账，不计入 ROI）</h3><div v-for="(row,index) in dramas" :key="index" class="spend-drama-row"><label>短剧名称 / ID<SearchableSelect drama v-model="row.dramaId" :options="options.dramas" :disabled="row.saved" :required="row.amount !== '' || !!row.dramaId" /></label><label>昨日总消耗<input v-model="row.amount" type="number" min="0" max="100000000" step="0.01" :required="!!row.dramaId" /></label><button v-if="!row.saved" type="button" @click="dramas.splice(index,1)">移除</button></div><button type="button" :disabled="dramas.length >= 100" @click="dramas.push(blankDrama())">＋ 添加剧集</button>
      </fieldset><div class="spend-reconcile"><article><span>账户昨日总消耗</span><strong>{{ money(accountSum) }}</strong></article><article><span>剧集消耗合计</span><strong>{{ money(dramaSum) }}</strong></article><article :class="{negative:accountSum !== dramaSum}"><span>差额（账户 − 剧集）</span><strong>{{ money(accountSum - dramaSum) }}</strong></article></div><p class="spend-entry-note">已保存的行支持覆盖更新；不再产生消耗可填 0。历史累计修正会同步重算下一天差额。保存结果以服务端计算为准。</p><footer><button type="button" :disabled="saving" @click="emit('close')">取消</button><button class="spend-save" :disabled="busy || saving">{{ saving ? '保存中…' : '保存并刷新看板' }}</button></footer>
    </form>
  </dialog></Teleport>
  <StudioDialog v-if="showHistory && canManageHistory" title="管理历史账户 ID" :locked="!!removingAccount"
    :error="error" @close="showHistory=false">
    <div class="spend-account-history">
          <p class="studio-dialog-note">删除后，该 ID 会从当前投手的录入建议中移除。历史消耗仍可在报表中查询。</p>
          <ul v-if="historyAccounts.length">
            <li v-for="id in historyAccounts" :key="id">
              <span>{{ id }}</span>
              <button type="button" class="danger-link" :disabled="working" :aria-label="'删除历史账户 ' + id" @click="removeHistoricalAccount(id)">{{ removingAccount === id ? '正在删除…' : '删除' }}</button>
            </li>
          </ul>
          <p v-else class="studio-dialog-note">暂无历史账户 ID</p>

    </div>
  </StudioDialog>
</template>
<style scoped>
.spend-dialog{
 --entry-bg:var(--night-surface,#fff);--entry-line:var(--slate-6);--entry-muted:var(--slate-11);--entry-accent:var(--indigo-11);
 width:min(1080px,calc(100vw - 36px));max-height:90dvh;padding:24px;box-sizing:border-box;border:1px solid var(--entry-line);border-radius:18px;background:var(--entry-bg);color:var(--slate-12);box-shadow:0 18px 68px #121d3a30;font:inherit;font-size:14px;font-variant-numeric:tabular-nums;overflow:auto
}
.spend-dialog::backdrop{background:#07182b70}
.spend-dialog header,.spend-dialog footer,.spend-entry-meta,.spend-account-history li,.spend-account-reference{display:flex;align-items:center;justify-content:space-between;gap:12px}
.spend-dialog header{border-bottom:1px solid var(--entry-line);padding-bottom:15px}
.spend-dialog h2{font-size:20px;margin:0}
.spend-dialog header p,.spend-entry-note{color:var(--entry-muted);font-size:13px;line-height:1.65;margin:6px 0}
.spend-dialog button{display:inline-flex;align-items:center;justify-content:center;font:inherit;cursor:pointer;padding:9px 12px;color:var(--entry-accent);background:var(--entry-bg);border:1px solid var(--entry-line);border-radius:9px}
.spend-dialog button:hover:not(:disabled){background:var(--indigo-2);border-color:var(--indigo-7)}
.spend-dialog header button{padding:8px}
.spend-dialog fieldset{border:0;padding:0;margin:0;min-width:0}
.spend-dialog label{display:flex;flex-direction:column;gap:7px;min-width:0;color:var(--entry-muted)}
.spend-dialog input{font:inherit;color:var(--slate-12);background:var(--entry-bg);padding:9px 11px;border:1px solid var(--slate-7);border-radius:9px;min-width:0;min-height:40px;width:100%;box-sizing:border-box}
.spend-dialog strong{display:block;padding:8px 0;font-size:18px;font-weight:650;color:var(--slate-12);overflow-wrap:anywhere}
.spend-entry-meta{justify-content:start;flex-wrap:wrap;align-items:end;margin:17px 0}
.spend-entry-meta>label{min-width:min(240px,100%);max-width:100%}
.spend-entry-meta :deep(.admin-date-range){min-width:0;max-width:100%}
.spend-entry-meta :deep(.admin-date-trigger){display:flex;align-items:center;gap:6px;min-height:40px;font-size:14px;color:var(--slate-12);border-color:var(--slate-7)}
.spend-account-row,.spend-drama-row{display:grid;grid-template-columns:1.2fr 1fr 1fr 1fr 64px;align-items:end;gap:14px;padding:13px;margin:12px 0;background:var(--slate-2);border-radius:10px}
.spend-drama-row{grid-template-columns:2fr 1fr 64px}
.spend-dialog h3{font-size:16px;margin:22px 0 6px}
.spend-reconcile{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:12px;margin-top:20px}
.spend-reconcile article{padding:14px;background:var(--slate-3);border-radius:10px}
.spend-reconcile span{font-size:13px;color:var(--entry-muted)}
.spend-reconcile strong{padding:6px 0 0}
.spend-dialog strong.negative,.spend-reconcile .negative strong,.spend-entry-error,.spend-account-history button{color:var(--night-danger,#ad3747)}
.spend-entry-error{background:var(--night-danger-soft,#fff0f1);padding:12px;border-radius:8px}
.spend-dialog footer{justify-content:end;margin-top:18px}
.spend-dialog .spend-save{background:var(--indigo-9);color:white;border-color:transparent}
.spend-dialog .spend-save:hover:not(:disabled){background:var(--indigo-10)}
.spend-dialog button:disabled{opacity:.5;cursor:wait}
.spend-account-row label small{font-size:12px;color:var(--entry-muted)}
.spend-account-baseline>button,.spend-account-reference>button{font-size:13px;padding:6px 9px}
.spend-account-reference{grid-column:3/5;flex-wrap:wrap}
.spend-account-history{margin-top:12px}
.spend-account-history summary{width:fit-content;cursor:pointer;color:var(--entry-accent)}
.spend-account-history ul{margin:0;padding:0;max-height:220px;overflow:auto;list-style:none}
.spend-account-history li{display:flex;align-items:center;justify-content:space-between;padding:6px 0;border-bottom:1px solid var(--ui-line);overflow-wrap:anywhere}
.spend-account-history li button{padding:5px 10px;flex-shrink:0}
@media(max-width:850px){
 .spend-dialog{width:calc(100vw - 24px);padding:15px}
 .spend-account-row{grid-template-columns:repeat(2,minmax(0,1fr));align-items:start}
 .spend-account-row>label:first-child,.spend-account-reference{grid-column:1/-1}
 .spend-drama-row{grid-template-columns:minmax(0,1fr)}
}
@media(max-width:520px){
 .spend-account-row,.spend-reconcile{grid-template-columns:minmax(0,1fr)}
 .spend-reconcile article{display:flex;align-items:center;justify-content:space-between;gap:8px}
 .spend-dialog input{font-size:16px}
 .spend-entry-meta>*{width:100%;min-width:0}
}
</style>
