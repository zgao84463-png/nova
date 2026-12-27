import test from 'node:test'
import assert from 'node:assert/strict'
import { effectScope } from 'vue'
import { shareOrder, receiveOrder, orderContext } from '../src/marketing-order.js'
import { useReportPage } from '../src/report-page.js'
import { adminReadTimeout } from '../src/admin-read.js'

const site = 'glows.invalid', scope = 'admin-' + site
const order = { orderId:'order_12', from:'2026-12-26', to:'2026-12-26', currency:'USD' }
const applied = { dimension:'OPERATOR', operatorId:11, from:order.from, to:order.to, currency:'USD', accountId:'' }
const state = { page:2, size:20, applied, filter:applied }

test('separate tab obtains a scoped order and a restorable ROI page without sharing customer data', async () => {
  const channel = shareOrder(() => ({site,scope, order:{...order, email:'omit'},state:{...state,rows:['omit'],applied:{...applied,snapshot:'omit'}}}))
  try {
    assert.match(channel.key, /^[a-f0-9]{32}$/)
    const message = await receiveOrder(channel.key)
    assert.equal(message.site,site)
    assert.deepEqual(orderContext(message,scope), {order,state})
    assert.equal(orderContext(message,'admin-other.invalid'), null)
    assert.equal(orderContext(message,'operator-7-'+site), null)
  } finally { channel.close() }
  assert.equal(await receiveOrder(channel.key,20),null)
  assert.equal(await receiveOrder('legacy'),null)
})

test('an incomplete order or invalid report state cannot fall back to a default lookup', () => {
  for (const partial of [null,{}, {order:{...order,orderId:''},state}, {order:{...order,to:'2026-12-24'},state},
    {order,state:{...state,page:0}}, {order,state:{...state,applied:null}}]) {
    assert.equal(orderContext({scope,...partial},scope), null)
  }
})

function pageHarness(t) {
  const queue = []
  const scope = effectScope()
  const table = scope.run(() => useReportPage((url,{signal}) => new Promise((resolve,reject) => {
    queue.push({url, signal, resolve, reject})
  }), '/groups'))
  t.after(()=>scope.stop())
  return {table,queue,scope}
}
const query = (dimension='account', page=2) => new URLSearchParams({dimension,page,size:20,sort:'visits'})
const page = (dimensionId, page=2) => ({items:[{dimensionId}], page, size:20, total:40})

test('a failed regroup keeps the original dimension and freezes row actions until the precise retry succeeds', async t => {
  const {table,queue}=pageHarness(t)
  const a=table.load(query('link',1))
  queue[0].resolve(page(101,1))
  await a
  const b=table.load(query())
  assert.ok(table.blocked.value)
  queue[1].reject(new Error('offline'))
  await b
  assert.ok(table.blocked.value)
  assert.equal(table.query.dimension,'link')
  assert.equal(table.result.value.page,1)
  const retry=table.retry()
  assert.equal(queue[2].url,queue[1].url)
  queue[2].resolve(page('AD-A'))
  await retry
  assert.equal(table.blocked.value,false)
  assert.equal(table.query.dimension,'account')
  assert.equal(table.result.value.items[0].dimensionId,'AD-A')
  assert.equal(table.result.value.page,2)
})

test('late successes, denials, changed filters and teardown never republish obsolete rows', async t => {
  const {table,queue,scope}=pageHarness(t)
  const a=table.load(query('link'))
  const b=table.load(query())
  assert.ok(queue[0].signal.aborted)
  queue[1].resolve(page('AD-B'))
  await b
  queue[0].resolve(page(101))
  await a
  assert.equal(table.result.value.items[0].dimensionId,'AD-B')
  const c=table.load(query())
  queue[2].reject(Object.assign(new Error('denied'),{status:403}))
  await c
  assert.deepEqual(table.result.value.items,[])
  const d=table.load(query(),true)
  scope.stop()
  assert.ok(queue[3].signal.aborted)
  queue[3].resolve(page('AD-C'))
  await d
  assert.deepEqual(table.result.value.items,[])
})

test('report reads time out, writes remain untouched', () => {
  for (const endpoint of ['watch/report','operator/analytics/groups','traffic/analytics/details']) {
    assert.equal(adminReadTimeout('/api/admin/'+endpoint, 'GET'), 45000)
    assert.equal(adminReadTimeout('/api/admin/'+endpoint, 'POST'), 0)
  }
})
