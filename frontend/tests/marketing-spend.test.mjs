import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import vm from 'node:vm'
import { computed, ref, watch, nextTick } from 'vue'
import { adminRange } from '../src/admin-time.js'
import * as spend from '../src/marketing-spend.js'

const fixture = () => ({
  operatorId: 8,
  accounts: [
    { accountId: 'AD-X', previousMinor: 100000, totalMinor: 105000 },
    { accountId: 'AD-Y', previousMinor: 50000, totalMinor: 53000 }
  ],
  dramas: [{ dramaId: 11, amountMinor: 0, accountId: 'AD-X' }]
})
function patch(draft, before) {
  return spend.spendChanges(draft.accounts, draft.dramas, spend.originalAccounts(before))
}

test('the two editors send independent patches with the displayed original values', () => {
  const before = fixture()
  const first = spend.mergeSpend(before)
  const second = spend.mergeSpend(before)
  first.accounts[0].total = 1065
  second.accounts[1].total = 540
  for (const [draft, id, initial, previous] of [[first, 'AD-X', 105000, 100000], [second, 'AD-Y', 53000, 50000]]) {
    const result = patch(draft, before)
    assert.equal(result.accounts.length, 1)
    assert.equal(result.accounts[0].accountId, id)
    assert.equal(result.accounts[0].expectedTotalMinor, initial)
    assert.equal(result.accounts[0].expectedPreviousMinor, previous)
    assert.deepEqual(result.dramas, [])
  }
})

test('blank rows and equivalent amounts do not dirty a form, zero and missing stay distinct', () => {
  const before = fixture()
  const draft = spend.mergeSpend(before)
  draft.accounts[0].total = 1050
  draft.accounts.push(spend.blankAccount())
  draft.dramas.push(spend.blankDrama())
  assert.deepEqual(patch(draft, before), { accounts: [], dramas: [] })
  draft.dramas[0].amount = 0.01
  Object.assign(draft.dramas[1], { dramaId: 12, amount: 0 })
  Object.assign(draft.accounts[2], { accountId: 'new', total: 0, previousTotal: 0 })
  const result = patch(draft, before)
  assert.equal(result.dramas[0].expectedAmountMinor, 0)
  assert.equal(result.dramas[1].expectedAmountMinor, null)
  assert.equal(result.accounts[0].expectedTotalMinor, null)
  assert.equal(result.accounts[0].expectedPreviousMinor, null)
})

test('renaming, correcting a baseline and backfilling an earlier baseline carry separate versions', () => {
  const before = fixture()
  before.accounts.push({ accountId: 'base', baselineMinor: 100, totalMinor: null })
  const draft = spend.mergeSpend(before)
  draft.accounts[0].accountId = 'renamed'
  Object.assign(draft.accounts[1], { correctPrevious: true, previousTotal: 490 })
  draft.accounts.push({ ...spend.blankAccount(), accountId: 'BASE', total: 1, previousTotal: 0 })
  const edited = patch(draft, before).accounts
  assert.equal(edited[0].originalAccountId, 'AD-X')
  assert.equal(edited[0].expectedPreviousMinor, 100000)
  assert.equal(edited[1].expectedPreviousMinor, 50000)
  assert.equal(edited[2].expectedTotalMinor, 100)
  assert.equal(edited[2].expectedBaseline, true)
})

test('an explicit rebase keeps drafts, adopts untouched changes and checks the refreshed originals', () => {
  const before = fixture(), latest = fixture()
  const draft = spend.mergeSpend(before)
  draft.accounts[1].total = 540
  draft.dramas[0].amount = 5
  latest.accounts[0].totalMinor = 106500
  latest.accounts[1].totalMinor = 53600
  latest.accounts[1].previousMinor = 50500
  latest.dramas[0].amountMinor = 600
  const changes = patch(draft, before)
  assert.deepEqual(spend.compareSpend(changes, latest).map(r => [r.before, r.latest, r.mine]),
    [[53000, 53600, 54000], [50000, 50500, 50000], [0, 600, 500]])
  const merged = spend.mergeSpend(latest, changes)
  assert.equal(merged.accounts[0].total, '1065.00')
  const revised = patch(merged, latest)
  assert.equal(revised.accounts[0].expectedTotalMinor, 53600)
  assert.equal(revised.accounts[0].expectedPreviousMinor, 50500)
  assert.equal(revised.accounts[0].total, 540)
  assert.equal(revised.dramas[0].expectedAmountMinor, 600)
  assert.equal(revised.dramas[0].amount, 5)
})

const source = await readFile(new URL('../src/MarketingSpendEntry.vue', import.meta.url), 'utf8')
const setup = source.split('<script setup>')[1].split('</script>')[0].replace(/^import .*$/gm, '')
function editor(api, confirm = async () => false, props = {}) {
  const events = []
  const context = vm.createContext({
    ...spend, ref, computed, watch, adminRange, URLSearchParams,
    defineProps: () => ({ api, operator: true, options: { operators: [] }, ...props }),
    defineEmits: () => (...args) => events.push(args),
    onMounted() {}, inject: (_, fallback) => fallback, useAdminConfirm: () => confirm
  })
  vm.runInContext(setup + '\nglobalThis.subject={accounts,day,save,load,accountSum,selectScope,closeEntry,resolveConflict,conflict,error}', context)
  return { ...context.subject, events }
}

test('administrator entry requires an explicit owner and preserves a selected operator', async () => {
  const options = { operators: [{value: 99}, {value: 8}] }
  for (const initial of [null, {operatorId: 0}, {operatorId: '0'}, {operatorId: '8'}]) {
    const requests = []
    const view = editor(async (url, init) => {
      requests.push(init ? JSON.parse(init.body).operatorId : new URLSearchParams(url.split('?')[1]).get('operatorId'))
      return fixture()
    }, undefined, { operator: false, options, initial })
    await view.load()
    if (initial?.operatorId !== '8') {
      await view.save()
      assert.deepEqual(requests, [])
      await view.selectScope('owner', '8')
      await new Promise(resolve => setImmediate(resolve))
    }
    view.accounts.value[0].total = 1060
    await view.save()
    assert.deepEqual(requests, ['8', '8'])
  }
})

test('409 triggers one read, no silent retry, and no close until the editor explicitly submits again', async () => {
  let writes = 0, reads = 0
  const view = editor(async (_, options) => {
    if (options?.method === 'POST') {
      writes++
      if (writes === 1) throw Object.assign(Error('changed'), { status: 409 })
      assert.equal(JSON.parse(options.body).accounts[0].expectedTotalMinor, 53600)
      return { accountSpendMinor: 10500 }
    }
    const result = fixture()
    if (++reads > 1) {
      result.accounts[0].totalMinor = 106500
      result.accounts[1].totalMinor = 53600
    }
    return result
  })
  await view.load()
  view.accounts.value[1].total = 540
  await view.save()
  await view.save()
  assert.equal(view.conflict.value.rows.length, 1)
  assert.equal(writes, 1)
  assert.equal(reads, 2)
  assert.deepEqual(view.events, [])
  await view.resolveConflict(true)
  assert.equal(view.accountSum.value, 10500)
  assert.equal(writes, 1)
  await view.save()
  assert.deepEqual(view.events.map(e => e[0]), ['saved', 'close'])
})

test('close and date switch confirm only dirty values, cancellation preserves the draft', async () => {
  let prompts = 0
  const view = editor(async () => fixture(), async () => { prompts++; return false })
  await view.load()
  const date = view.day.value
  view.accounts.value[0].total = 1080
  await view.selectScope('day', '2024-04-20')
  await nextTick()
  await view.closeEntry()
  assert.equal(view.day.value, date)
  assert.equal(view.accounts.value[0].total, 1080)
  assert.equal(prompts, 2)
  assert.deepEqual(view.events, [])
  view.accounts.value[0].total = 1050
  await view.closeEntry()
  assert.equal(prompts, 2)
  assert.deepEqual(view.events, [['close']])
})

test('failed reads cannot create or overwrite spend from an empty form', async () => {
  let calls = 0
  const view = editor(async () => { calls++; throw Error('offline') })
  await view.load()
  await view.save()
  assert.equal(view.error.value, 'offline')
  assert.equal(calls, 1)
})

test('a new row cannot silently replace an unchanged visible account', async () => {
  let calls = 0
  const view = editor(async () => { calls++; return fixture() })
  await view.load()
  view.accounts.value.push({ ...spend.blankAccount(), accountId: 'ad-x', total: 1070 })
  await view.save()
  assert.match(view.error.value, /重复/)
  assert.equal(calls, 1)
  assert.deepEqual(view.events, [])
})

test('bring forward only visible prior-day accounts, never submit untouched balances or treat blanks as zero',()=>{
  const entry={accounts:Array.from({length:12},(_,index)=>({accountId:'ad-'+index,previousMinor:10000*(index+1)})),dramas:[]}
  const known=spend.originalAccounts(entry)
  const history=entry.accounts.map(row=>row.accountId)
  const rows=spend.carryAccounts([spend.blankAccount()],spend.priorAccounts(known,[],history))
  assert.equal(rows.length,12)
  assert.equal(spend.priorAccounts(known,rows,history).length,0)
  assert.equal(spend.priorAccounts(known,[],history.slice(1)).length,11)
  assert.equal(spend.spendChanges(rows,[],known).accounts.length,0)
  assert.equal(spend.dailyDelta(rows[0],10000),null)
  rows[0].total=100;rows[1].total=210
  const edits=spend.spendChanges(rows,[],known)
  assert.equal(edits.accounts.length,2)
  assert.equal(edits.accounts[0].expectedPreviousMinor,10000)
  assert.equal(spend.dailyDelta(rows[0],10000),0)
  assert.equal(spend.dailyDelta(rows[1],20000),1000)
  assert.ok(!('carried' in edits.accounts[0]))
  for (let i=0;i<12;i++)rows[i].total=100*(i+1)+10
  assert.equal(rows.reduce((sum,row,i)=>sum+spend.dailyDelta(row,10000*(i+1)),0),12000)
})
