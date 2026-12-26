import test from 'node:test'
import assert from 'node:assert/strict'
import vm from 'node:vm'
import { readFile } from 'node:fs/promises'
const source = await readFile(new URL('../src/AdminStripeAccounts.vue', import.meta.url), 'utf8')
function fixture(api, decision = true) {
  const setup = source.match(/<script setup>([\s\S]*?)<\/script>/)[1].replace(/^import .*$/gm, '')
  const context = vm.createContext({ defineProps: () => ({ api }), ref: value => ({ value }), onMounted: () => {}, useAdminConfirm: () => async () => decision })
  vm.runInContext(setup + '\nglobalThis.subject={accounts,busy,error,message,form,load,edit,save,activate};', context)
  return context.subject
}
test('configuration writes secrets once and clears form after saving', async () => {
  const requests = [], state = fixture(async (path, options) => { requests.push({ path, options }); return options ? 'profile1' : [] })
  state.edit(); Object.assign(state.form.value, { name: 'Test', secretKey: 'test-secret', publishableKey: 'test-public', webhookSecret: 'test-webhook' })
  await state.save()
  assert.equal(requests[0].options.method, 'POST'); assert.equal(JSON.parse(requests[0].options.body).secretKey, 'test-secret')
  assert.equal(requests[1].options, undefined); assert.equal(state.form.value, null)
})
test('editing never copies secrets out of a listed account', () => {
  const state = fixture(async () => []); state.edit({ id: 'p1', name: 'Saved', secretKey: 'must-not-use', publishableKey: 'must-not-use', webhookSecret: 'must-not-use' })
  assert.equal(state.form.value.id, 'p1'); assert.equal(state.form.value.secretKey, ''); assert.equal(state.form.value.webhookSecret, ''); assert.equal(state.form.value.publishableKey, '')
})
test('switch uses the dedicated administrator endpoint without payment requests', async () => {
  const requests = [], state = fixture(async (path, options) => { requests.push({ path, options }); return [] })
  await state.activate({ id: 'p1', name: 'New account' }); assert.equal(requests[0].path, '/api/admin/billing/stripe/accounts/p1/activate'); assert.equal(requests[0].options.method, 'POST'); assert.equal(requests.length, 2)
})
test('failed saves retain user input and expose an actionable message', async () => {
  const state = fixture(async () => { throw new Error('Accounts read permission is missing') }); state.edit(); state.form.value.name = 'Keep draft'
  await state.save(); assert.equal(state.form.value.name, 'Keep draft'); assert.equal(state.error.value, 'Accounts read permission is missing'); assert.equal(state.busy.value, false)
})
test('canceling the account switch never sends a request', async () => {
  const requests = []
  const state = fixture(async path => { requests.push(path) }, false)
  await state.activate({ id:'p1', name:'New account' })
  assert.deepEqual(requests, [])
})
