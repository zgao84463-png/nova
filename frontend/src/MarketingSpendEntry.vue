<script setup>
import StudioDialog from './StudioDialog.vue'
import { X } from '@lucide/vue' 
import { computed, nextTick, inject, onMounted, ref, watch } from 'vue'
import { useAdminConfirm } from './admin-confirm.js'
import { priorAccounts, carryAccounts, dailyDelta, blankAccount, blankDrama, cents, accountKey, rowAccountKey, originalAccounts, spendChanges, compareSpend, mergeSpend } from './marketing-spend.js'
import AdminDateRange from './AdminDateRange.vue'
import SearchableSelect from './SearchableSelect.vue'
import { adminRange } from './admin-time.js'
const showHistory = ref(false)
const confirm = useAdminConfirm()
const site = inject('adminSite', ref(''))
const props = defineProps({ api: Function, operator: Boolean, options: Object, initial: Object })
const emit = defineEmits(['close', 'saved'])
const dialog = ref(null)
const owner = ref(Number(props.initial?.operatorId) > 0 ? props.initial.operatorId : '')
const day = ref(props.initial?.day || adminRange(1, 1).from)
const accounts = ref([]), dramas = ref([]), known = ref(new Map()), busy = ref(false), saving = ref(false), error = ref('')
const priorTotals = ref(new Map())
const historyAccounts = ref([]), removingAccount = ref(''), canManageHistory = ref(false)
const working = computed(() => busy.value || saving.value || !!removingAccount.value)
const conflict = ref(null), ready = ref(false), loadedOwner = ref(null)
const changes = computed(() => spendChanges(accounts.value, dramas.value, known.value))
const dirtyCount = computed(() => changes.value.accounts.length + changes.value.dramas.length)
const ownerLabel = computed(() => props.operator ? '本人 #' + (loadedOwner.value || '—') :
  props.options.operators.find(o => String(o.value) === String(owner.value))?.label || '未选投手')
const amounts = new Intl.NumberFormat('en-US', { style: 'currency', currency: 'USD' })
const money = value => amounts.format(value / 100)
const display = value => value == null ? '未录' : money(value)
const savedPrevious = row => known.value.get(rowAccountKey(row))?.previousMinor ?? null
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
const previousChoices=computed(()=>priorAccounts(known.value,accounts.value,historyAccounts.value))
const omitted=ref(new Set()), collapsed=ref(new Set())
const selectedPrior=computed(()=>previousChoices.value.filter(row=>!omitted.value.has(row.accountId)))
function importPrior() {
  const next=carryAccounts(accounts.value,selectedPrior.value)
  if (next.length>100) {error.value='每批最多 100 个账户，请减少勾选数量';return}
  error.value=''; accounts.value=next
}
function delta(row) {
  if (row.correctPrevious && row.previousTotal==='') return null
  return dailyDelta(row,previous(row) ?? (row.previousTotal==='' ? null : cents(row.previousTotal)))
}
const filled=computed(()=>accounts.value.filter(row=>delta(row)!=null).length)
const accountSum = computed(() => accounts.value.reduce((sum,row)=>sum+(delta(row) ?? 0),0))
const issues = computed(()=>{
  const counts = new Map()
  for (const row of accounts.value) if (row.accountId) {
    const id=accountKey(row.accountId)
    counts.set(id,(counts.get(id)||0)+1)
  }
  return accounts.value.map(row=>{
    if (counts.get(accountKey(row.accountId))>1) return '账户重复'
    if (row.total==='' && (row.originalAccountId || row.correctPrevious || (!row.carried && row.accountId))) return '请填写当日累计'
    if (row.total!=='' && !row.accountId) return '请填写账户'
    if (row.total!=='' && delta(row)==null) return '请补齐前一日累计'
    if (delta(row)<0) return '当日累计低于前一日'
    return ''
  })
})
const issueCount=computed(()=>issues.value.filter(Boolean).length)
async function jumpIssue(){
  const index=issues.value.findIndex(Boolean)
  if(index<0)return
  collapsed.value.delete(accounts.value[index])
  await nextTick()
  const target=dialog.value?.querySelectorAll('.spend-account-row')[index]
  target?.scrollIntoView({block:'center'})
  target?.querySelector('input:invalid, input:not([readonly])')?.focus({preventScroll:true})
}
const dramaSum = computed(() => dramas.value.reduce((sum, row) => sum + cents(row.amount), 0))
const readEntry = () => props.api('/api/admin/marketing/spend-entry?' + new URLSearchParams({ day: day.value, operatorId: owner.value }))
function applyEntry(entry, edits) {
  const draft = mergeSpend(entry, edits)
  historyAccounts.value = entry.historyAccounts || []
  canManageHistory.value = !!entry.canManageHistory
  loadedOwner.value = entry.operatorId
  known.value = originalAccounts(entry)
  priorTotals.value = new Map((entry.priorTotals || []).map(a => [accountKey(a.accountId), a]))
  omitted.value.clear();collapsed.value.clear()
  accounts.value = draft.accounts
  dramas.value = draft.dramas
  conflict.value = null
  ready.value = true
  error.value = ''
}
const mayDiscard = () => !dirtyCount.value || confirm('尚有未保存的修改，确定放弃吗？', '放弃修改', true)
async function closeEntry() {
  if (!saving.value && !removingAccount.value && await mayDiscard()) emit('close')
}
async function selectScope(field, value) {
  const target = field === 'day' ? day : owner
  if (!working.value && value !== target.value && await mayDiscard()) target.value = value
}
async function resolveConflict(keep) {
  if (!conflict.value || (!keep && !await mayDiscard())) return
  applyEntry(conflict.value.entry, keep ? changes.value : undefined)
}
let version = 0
async function load() {
  const current = ++version; busy.value = true; error.value = ''
  ready.value = false
  conflict.value = null
  historyAccounts.value = []
  canManageHistory.value = false
  accounts.value = []
  dramas.value = []
  known.value = new Map()
  priorTotals.value = new Map()
  if(!props.operator && !owner.value){busy.value=false;return}
  try {
    const entry = await readEntry()
    if (current === version) applyEntry(entry)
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
  if (!ready.value || conflict.value || !dirtyCount.value) return
  // The server receives changed rows only, so also check them against
  // untouched rows still visible in this editor.
  const accountIds = accounts.value.filter(a => a.accountId).map(a => accountKey(a.accountId))
  const dramaIds = dramas.value.filter(d => d.dramaId).map(d => String(d.dramaId))
  if (new Set(accountIds).size !== accountIds.length || new Set(dramaIds).size !== dramaIds.length) {
    error.value = '广告账户或剧集重复，请在已有行中修改。'
    dialog.value?.scrollTo({ top: 0 })
    return
  }
  if(issueCount.value){ error.value='请先核对标记的异常行';await jumpIssue();return }
  const edits = changes.value
  saving.value = true
  error.value = ''
  try {
    const result = await props.api('/api/admin/marketing/spend-batch', {
      method: 'POST', headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ operatorId: owner.value, day: day.value, ...edits })
    })
    emit('saved', { ...result, day: day.value, operatorId: owner.value })
    emit('close')
  } catch (e) {
    error.value = e.message
    if (e.status === 409) {
      try {
        const entry = await readEntry()
        const rows = compareSpend(edits, entry)
        if (rows.length) conflict.value = { entry, rows }
      } catch { error.value += ' 最新数据读取失败，已保留输入。请重试。' }
    }
    dialog.value?.scrollTo({ top: 0 })
  } finally { saving.value = false }
}
watch([day, owner], load)
onMounted(() => { dialog.value.showModal(); void load() })
</script>

<template>
  <Teleport to="body"><dialog ref="dialog" class="spend-dialog" lang="zh-CN" translate="no" aria-labelledby="spend-entry-title" @cancel.prevent="closeEntry">
    <header><div><h2 id="spend-entry-title">消耗录入</h2><p>按所选日期录入账户累计和剧集消耗 · USD · UTC−7</p></div><button type="button" :disabled="saving" aria-label="关闭" @click="closeEntry"><X :size="18"/></button></header>
    <form @submit.prevent="save"><fieldset :disabled="working"><div class="spend-entry-meta"><label v-if="!operator">归属投手<SearchableSelect :model-value="owner" @update:model-value="selectScope('owner', $event)" :options="options.operators" placeholder="请选择归属投手" required :disabled="working" /></label><AdminDateRange :model-value="day" @update:model-value="selectScope('day', $event)" single label="消耗归属日期" min="2000-01-02" :max="adminRange(1, 1).from" :disabled="working" /></div></fieldset>
      <p v-if="!operator && !owner" class="spend-entry-note" role="status">请先选择归属投手，再录入消耗。</p>
      <p v-if="error && !showHistory" class="spend-entry-error" role="alert">{{ error }}</p><p v-if="busy" role="status">正在读取已保存消耗…</p>
      <button v-if="!ready && !busy && error" type="button" @click="load">重试读取</button>
      <section v-if="conflict" class="spend-conflict" aria-label="消耗冲突" role="alert">
        <h3>记录已变化，本次修改尚未保存</h3>
        <table><thead><tr><th>项目</th><th>原值</th><th>最新值</th><th>本次输入</th></tr></thead>
          <tbody><tr v-for="item in conflict.rows" :key="item.label">
            <th>{{ item.label }}</th><td data-label="原值">{{ display(item.before) }}</td><td data-label="最新值">{{ display(item.latest) }}</td><td data-label="本次输入">{{ display(item.mine) }}</td>
          </tr></tbody>
        </table>
        <p v-if="conflict.rows.some(r => r.disappeared)">原账户可能已更名，请核对后重新录入。</p>
        <template v-else>
          <p>继续编辑会保留本次修改，未主动修正的前一日累计采用最新值。请核对重算结果后再保存。</p>
          <button type="button" @click="resolveConflict(true)">保留修改，重新计算</button>
        </template>
        <button type="button" @click="resolveConflict(false)">放弃全部修改，使用最新数据</button>
      </section>
      <fieldset :disabled="working || !!conflict || !ready"><h3>广告账户消耗</h3><p class="spend-entry-note">当日消耗 = 当日累计 − 前一日累计。前一日未录入时，请补填该日的累计。</p>
        <div v-if="previousChoices.length" class="prior-tools">
          <button type="button" :disabled="!selectedPrior.length" @click="importPrior">带入前一日账户（{{selectedPrior.length}}）</button>
          <details><summary>选择账户和查看基准</summary>
            <div><label v-for="row in previousChoices" :key="row.accountId"><input type="checkbox" :checked="!omitted.has(row.accountId)" @change="$event.target.checked?omitted.delete(row.accountId):omitted.add(row.accountId)">{{row.accountId}} · {{money(row.previousMinor)}}</label></div>
          </details>
          <small>仅带入账户和基准。当日累计留空时不提交该行。</small>
        </div>
        <div v-for="(row,index) in accounts" :key="row" class="spend-account-row" :class="{warning:issues[index]}">
          <button v-if="collapsed.has(row) && !issues[index]" class="spend-checked" type="button" @click="collapsed.delete(row)">{{row.accountId}} · {{money(delta(row))}} · 已核对，展开</button>
          <template v-else>
          <label>广告账户 ID<input v-model.trim="row.accountId" list="spend-entry-accounts" maxlength="100" :readonly="row.carried || (!row.originalAccountId && row.correctPrevious)" :required="!!row.originalAccountId || row.total !== '' || !!row.accountId" @input="!row.originalAccountId && (row.previousTotal = '')" /></label>
          <label>当日累计总消耗<input v-model="row.total" type="number" min="0" max="100000000" step="0.01" :required="!!row.accountId && (!row.carried || row.correctPrevious)" /></label>
          <div class="spend-account-baseline">
            <label>前一日累计总消耗<small>{{ previousDay }}</small>
              <input v-if="savedPrevious(row) == null || row.correctPrevious" v-model="row.previousTotal" type="number" min="0" max="100000000" step="0.01" :required="!!row.accountId" :placeholder="row.correctPrevious ? '输入正确的历史累计' : '补填前一日累计'" />
              <strong v-else>{{ money(previous(row)) }}</strong>
            </label>
            <button v-if="savedPrevious(row) != null" type="button" @click="togglePrevious(row)">{{ row.correctPrevious ? '取消修正' : '修改前一日累计' }}</button>
          </div>
          <label>当日总消耗<strong :class="{negative:delta(row)<0}">{{ display(delta(row)) }}</strong></label>
          <div class="row-tools"><button v-if="!issues[index] && delta(row)!=null" type="button" @click="collapsed.add(row)">核对并折叠</button>
          <button v-if="!row.originalAccountId" type="button" @click="accounts.splice(index,1)">移除</button></div>
          <small v-if="issues[index]" class="spend-entry-error">{{issues[index]}}</small>
          <div v-if="savedPrevious(row) == null && priorTotal(row)" class="spend-account-reference">
            <small>最近已保存 {{ priorTotal(row).day }} · {{ money(priorTotal(row).totalMinor) }}</small>
            <button type="button" @click="row.previousTotal = (priorTotal(row).totalMinor / 100).toFixed(2)">前一日累计相同，沿用</button>
          </div>
        </template></div>
        <p v-if="renamedAccounts" class="spend-entry-note" role="status">保存后，该投手在本站的相关 USD 消耗记录会同步使用新的广告账户 ID。</p>
        <p v-if="corrections.length" class="spend-entry-note" role="status">将修正 {{ previousDay }} 的历史累计，并重新计算受影响的账户每日消耗；初始基准不会计为当天消耗。剧集消耗仍需按实际数据单独核对。</p>
        <datalist id="spend-entry-accounts"><option v-for="id in historyAccounts" :key="id" :value="id" /></datalist>
        <button type="button" :disabled="accounts.length >= 100" @click="accounts.push(blankAccount())">＋ 添加广告账户</button>
        <button v-if="canManageHistory" type="button" aria-haspopup="dialog" @click="showHistory=true">管理历史账户 ID</button>
        <h3>剧集消耗（仅对账，不计入 ROI）</h3><div v-for="(row,index) in dramas" :key="index" class="spend-drama-row"><label>短剧名称 / ID<SearchableSelect drama v-model="row.dramaId" :options="options.dramas" :disabled="row.saved || !!conflict || working" :required="row.amount !== '' || !!row.dramaId" /></label><label>当日总消耗<input v-model="row.amount" type="number" min="0" max="100000000" step="0.01" :required="!!row.dramaId" /></label><button v-if="!row.saved" type="button" @click="dramas.splice(index,1)">移除</button></div><button type="button" :disabled="dramas.length >= 100" @click="dramas.push(blankDrama())">＋ 添加剧集</button>
      </fieldset><div class="spend-reconcile"><article><span>账户当日总消耗</span><strong>{{ money(accountSum) }}</strong></article><article><span>剧集消耗合计</span><strong>{{ money(dramaSum) }}</strong></article><article :class="{negative:accountSum !== dramaSum}"><span>差额（账户 − 剧集）</span><strong>{{ money(accountSum - dramaSum) }}</strong></article></div><p class="spend-entry-note">只保存修改过的行。零消耗请填写与前一日相同的累计值。历史累计修正会同步重算下一天差额。保存结果以服务端计算为准。</p><footer :class="{resolving:conflict}">
        <div v-if="ready" class="spend-live" role="status"><b>已填 {{filled}} · 未填 {{accounts.length-filled}} · 合计 {{money(accountSum)}}</b>
          <button v-if="issueCount" type="button" :disabled="working" @click="jumpIssue">定位异常（{{issueCount}}）</button>
        </div><span>{{ site }} · {{ ownerLabel }} · {{ day }} · 已修改 {{ dirtyCount }} 行</span><button type="button" :disabled="saving" @click="closeEntry">取消</button><button class="spend-save" :disabled="working || !!conflict || !ready || !dirtyCount">{{ saving ? '保存中…' : '保存并刷新看板' }}</button></footer>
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
.spend-dialog footer{position:sticky;bottom:-24px;background:var(--entry-bg);border-top:1px solid var(--entry-line);padding:12px 0;justify-content:end;flex-wrap:wrap;margin:18px 0 -12px}
.spend-dialog footer.resolving{position:static}
.spend-dialog footer span{flex:1;min-width:min(100%,180px);overflow-wrap:anywhere;color:var(--entry-muted);font-size:13px}
.spend-conflict{overflow:auto;padding:14px;background:var(--slate-2);border-radius:12px}
.spend-conflict h3{margin-top:0}
.spend-conflict table{border-collapse:collapse;width:100%}
.spend-conflict td,.spend-conflict th{padding:8px;text-align:left;overflow-wrap:anywhere;border-bottom:1px solid var(--entry-line)}
.spend-conflict button{margin:5px 8px 0 0}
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
 .spend-dialog footer{bottom:-15px}
 .spend-account-row{grid-template-columns:repeat(2,minmax(0,1fr));align-items:start}
 .spend-account-row>label:first-child,.spend-account-reference{grid-column:1/-1}
 .spend-drama-row{grid-template-columns:minmax(0,1fr)}
}
@media(max-width:520px){
 .spend-conflict thead{position:absolute;width:1px;height:1px;clip-path:inset(50%);overflow:hidden}
 .spend-conflict table,.spend-conflict tbody,.spend-conflict tr,.spend-conflict th{display:block}
 .spend-conflict td{display:flex;justify-content:space-between;gap:8px}
 .spend-conflict td::before{content:attr(data-label);flex-shrink:0;color:var(--entry-muted)}
 .spend-dialog footer{gap:8px}
 .spend-dialog footer span{flex:0 0 100%}
 .spend-account-row,.spend-reconcile{grid-template-columns:minmax(0,1fr)}
 .spend-reconcile article{display:flex;align-items:center;justify-content:space-between;gap:8px}
 .spend-dialog input{font-size:16px}
 .spend-entry-meta>*{width:100%;min-width:0}
}
.spend-dialog .prior-tools{display:flex;flex-wrap:wrap;gap:10px;align-items:center;margin-block:10px}
.prior-tools summary{cursor:pointer;color:var(--entry-accent)}
.prior-tools details[open]{flex:1 0 100%}
.prior-tools details div{max-height:180px;overflow:auto;display:grid;grid-template-columns:repeat(auto-fit,minmax(220px,1fr))}
.spend-dialog .prior-tools label{flex-direction:row;align-items:center;padding:6px;overflow-wrap:anywhere}
.spend-dialog .prior-tools input{width:18px;min-height:18px;flex-shrink:0}
.spend-live{flex:1 0 100%;display:flex;align-items:center;justify-content:space-between;gap:6px;flex-wrap:wrap;font-size:14px}
.spend-dialog .spend-live button{padding:4px 8px;color:var(--night-danger,#ad3747)}
.spend-checked,.spend-account-row small.spend-entry-error{grid-column:1/-1;overflow-wrap:anywhere}
.spend-account-row.warning{outline:1px solid var(--night-danger,#ad3747)}
.spend-dialog .row-tools{display:flex;flex-wrap:wrap;gap:5px}
.spend-dialog .row-tools button{padding:6px;font-size:13px}
.spend-dialog footer{z-index:2}
.spend-dialog{scroll-padding-block:40px 170px}
@media(max-width:520px){.spend-dialog footer{gap:5px;padding-block:7px}.spend-dialog footer span{font-size:11px}.spend-dialog .spend-live{font-size:13px}}
</style>
