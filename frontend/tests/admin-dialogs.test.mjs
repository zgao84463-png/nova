import test from 'node:test'
import assert from 'node:assert/strict'
import vm from 'node:vm'
import { readFile } from 'node:fs/promises'
import { computed, createSSRApp, reactive, ref, shallowRef, effectScope } from 'vue'
import { usePaymentAccess } from '../src/staff-access.js'
import { useReportPage } from '../src/report-page.js'
import { createSystemRead, emptyPage, changedFilters, queryUrl, pageSnapshot } from '../src/system-query.js'
import { adminDate, adminDay, adminRange } from '../src/admin-time.js'

// Exercise the Vue setup state without a browser, including deliberately reversed
// responses. These tests must never call the real reporting or payments APIs.
async function fixture(component, props, names) {
  const source = await readFile(new URL('../src/' + component + '.vue', import.meta.url), 'utf8')
  const setup = source.match(/<script setup>([\s\S]*?)<\/script>/)[1].replace(/^import .*$/gm, '').replaceAll('import.meta.env', '({})')
  const app = createSSRApp({})
  app.provide('isAdmin', ref(!props.operator && !props.restricted && !props.staff))
  const context = vm.createContext({
    usePaymentAccess: () => app.runWithContext(usePaymentAccess),
    defineProps: () => props, defineEmits: () => () => {}, ref, shallowRef, computed, reactive, AbortController,
    onMounted() {}, onUnmounted() {}, onBeforeUnmount() {}, nextTick: async () => {},
    inject: (_, fallback) => fallback, useDramaTitle: () => row => row.title,
    useOperatorPermission: () => key => !props.denied?.includes(key),
    useAdminConfirm: () => async () => false, isDemoAdmin: () => false,
    URLSearchParams, useReportPage, createSystemRead, emptyPage, changedFilters, queryUrl, pageSnapshot, adminDate, adminDay, adminRange
  })
  effectScope().run(() => vm.runInContext(setup + '\nglobalThis.subject={' + names + '}', context))
  return context.subject
}
function pending() {
  const requests = []
  const api = path => new Promise((resolve, reject) => requests.push({ path, resolve, reject }))
  return { requests, api }
}
test('order drilldown reads the exact order and uses the UTC−7 payment day', async () => {
  const { requests, api } = pending()
  const subject = await fixture('AdminOrderDetail', {
    order: { id: 'wanted', paid_at: '2026-12-25T06:59:59Z', currency: 'USD' }, api
  }, 'load,item,error')
  const first = subject.load()
  const p = new URL(requests[0].path, 'https://example.invalid').searchParams
  assert.equal(p.get('orderId'), 'wanted')
  assert.equal(p.get('from'), '2026-12-24')
  assert.equal(p.get('to'), '2026-12-24')
  assert.equal(p.get('dateField'), 'paid')
  requests[0].resolve({ items: [{ id: 'wanted-suffix' }] })
  await first
  assert.ok(!subject.item.value)
  assert.match(subject.error.value, /没有找到/)
  const retry = subject.load()
  requests[1].resolve({ items: [{ id: 'wanted-suffix' }, { id: 'wanted' }] })
  await retry
  assert.equal(subject.item.value.id, 'wanted')
})
test('order dialog keeps the parent activity filters and rejects a late result after closing', async () => {
  const { requests, api } = pending()
  const s = await fixture('AdminTrafficAnalytics', {
    api, restricted: true, fixedFilters: { operatorId: '42', initialPaymentsOnly: 'true' }
  }, 'openOrderDetails,closeOrderDetails,orderDetailsDialog,orderRows,detailType,details,detailId,event,status')
  s.orderDetailsDialog.value = { showModal() {}, close() {} }
  s.detailType.value = 'visits'
  s.details.value = { page: 3, items: [{ id: 'preserved' }], size: 10 }
  s.detailId.value = 'visitor'
  const first = s.openOrderDetails(true)
  await Promise.resolve()
  await new Promise(resolve => setImmediate(resolve))
  const q = new URL(requests[0].path, 'https://example.invalid').searchParams
  assert.equal(q.get('operatorId'), '42')
  assert.equal(q.get('initialPaymentsOnly'), 'true')
  assert.equal(q.get('dateField'), 'paid')
  s.closeOrderDetails()
  requests[0].resolve({ items: [{ id: 'late' }] })
  await first
  assert.equal(s.details.value.page, 3)
  assert.equal(s.details.value.items[0].id, 'preserved')
  assert.equal(s.detailType.value, 'visits')
  assert.equal(s.detailId.value, 'visitor')
  assert.equal(s.orderRows.value.items.length, 0)
})
test('missing operator detail permissions cannot issue an order request', async () => {
  const { requests, api } = pending()
  const s = await fixture('AdminTrafficAnalytics', {
    api, restricted: true, denied: ['my-traffic.details'], fixedFilters: {}
  }, 'openOrderDetails,loadOrders,loadDetails')
  await s.openOrderDetails(true)
  await s.loadOrders()
  await s.loadDetails()
  assert.equal(requests.length, 0)
})
test('late or failed log and archive requests do not replace a newer selection', async () => {
  const { requests, api } = pending()
  const s = await fixture('AdminLogs', { api }, 'detail,selected,closeDetail,readArchive,closeArchive,file')
  const first = s.detail({ id: 1 })
  s.closeDetail()
  const second = s.detail({ id: 2 })
  requests[1].resolve({ id: 2, message: 'correct' })
  await second
  requests[0].resolve({ id: 1, message: 'stale' })
  await first
  assert.equal(s.selected.value.id, 2)
  s.closeDetail()
  const a = s.readArchive({ id: 3 })
  s.closeArchive()
  const b = s.readArchive({ id: 4 })
  requests[3].resolve({ items: [{ id: 4 }] })
  await b
  requests[2].reject(new Error('previous archive'))
  await a
  assert.equal(s.file.data.items[0].id, 4)
  assert.equal(s.file.error, '')
})
test('closing a batch invalidates both its chart and the nested receipts request', async () => {
  const { requests, api } = pending()
  const s = await fixture('MarketingAnalytics', { api }, 'openBatch,closeBatch,loadPayments,curve,payments,showPayments,data,applied,page')
  s.data.value = { dimension: 'OPERATOR' }
  s.applied.value = { from: '2026-12-01', to: '2026-12-25', operatorId: 2 }
  s.page.value = 2
  const row = day => ({ operatorId: 2, resourceId: '2', label: '演示', day })
  s.openBatch(row('2026-12-02'))
  s.closeBatch()
  s.openBatch(row('2026-12-03'))
  requests[1].resolve({ cohortDay: '2026-12-03' })
  await new Promise(resolve => setImmediate(resolve))
  requests[0].resolve({ cohortDay: '2026-12-02' })
  await new Promise(resolve => setImmediate(resolve))
  assert.equal(s.curve.value.cohortDay, '2026-12-03')
  const pay = s.loadPayments()
  s.closeBatch()
  requests[2].resolve({ items: [{ id: 8 }] })
  await pay
  assert.equal(s.payments.value, null)
  assert.equal(s.showPayments.value, false)
  assert.equal(s.page.value, 2)
  assert.equal(s.applied.value.from, '2026-12-01')
})


const sampleReport = (day, page = 1, snapshot = 'one') => ({
  from: day, to: day, page, snapshot, currency: 'USD', dimension: 'OPERATOR', total: 25,
  thresholds: { profitRoi: 1.2, watchBand: .1, zeroRevenueMinor: 100, highSpendMinor: 400 },
  roiDaily: { total: 1, items: [{ day }] }
})
const marketing = api => fixture('MarketingAnalytics', { api },
  'load,refresh,filter,applied,data,failed,page,size,summaryFilter,daily,readOnly,error')

test('same report snapshot preserves the daily series and its query reference', async () => {
  const { requests, api } = pending()
  const s = await marketing(api)
  const day = s.filter.value.from
  const a = s.load()
  requests[0].resolve(sampleReport(day))
  await a
  const first = s.summaryFilter.value, rows = s.daily.value
  const b = s.load(2, false, true)
  assert.match(requests[1].path,/hasDaily=1/)
  requests[1].resolve({ ...sampleReport(day,2), roiDaily: undefined })
  await b
  assert.equal(s.page.value,2)
  assert.equal(s.summaryFilter.value,first)
  assert.equal(s.daily.value,rows)
  const c = s.refresh()
  assert.doesNotMatch(requests[2].path,/snapshot=|history=daily|hasDaily=/)
  requests[2].resolve(sampleReport(day,1,'next'))
  await c
  assert.notEqual(s.summaryFilter.value,first)
  assert.notEqual(s.daily.value,rows)
})

test('failed date change keeps the last successful result until live retry, never after revocation', async () => {
  const { requests, api } = pending()
  const s = await marketing(api)
  const previous = '2026-08-02', wanted = '2026-09-03'
  s.filter.value.from = previous
  const a = s.load()
  requests[0].resolve(sampleReport(previous))
  await a
  s.filter.value.from = wanted
  const b = s.load()
  requests[1].reject(new TypeError('Failed to fetch'))
  await b
  assert.equal(s.applied.value.from,previous)
  assert.equal(s.data.value.from,previous)
  assert.equal(s.readOnly.value,true)
  assert.match(s.error.value,/网络/)
  const retry = s.refresh()
  assert.match(requests[2].path,/from=2026-09-03/)
  requests[2].resolve(sampleReport(wanted))
  await retry
  assert.equal(s.applied.value.from,wanted)
  assert.equal(s.readOnly.value,false)
  const denied = s.refresh()
  requests[3].reject(Object.assign(new Error('denied'),{status:403}))
  await denied
  assert.equal(s.data.value,null)
  assert.equal(s.summaryFilter.value,null)
  assert.equal(s.daily.value,null)
})

test('an older response cannot erase a more recent successful report', async () => {
  const { requests, api } = pending()
  const s = await marketing(api)
  const a = s.load()
  s.filter.value.from = '2026-09-01'
  const b = s.load()
  requests[1].resolve(sampleReport('2026-09-01'))
  await b
  requests[0].reject(new Error('late failure'))
  await a
  assert.equal(s.error.value,'')
  assert.equal(s.failed.value,null)
  assert.equal(s.data.value.from,'2026-09-01')
})

test('options retry is single-flight and cannot open an incomplete spend form', async () => {
  const { requests, api } = pending()
  const s = await fixture('MarketingAnalytics', { api },
    'queryOptions,optionsFailed,optionsLoading,openEntry,showEntry,applied,filter')
  const first = s.queryOptions()
  await s.queryOptions()
  assert.equal(requests.length, 1)
  assert.equal(s.optionsLoading.value, true)
  s.openEntry()
  assert.equal(s.showEntry.value, false)
  requests[0].reject(Error('offline'))
  await first
  assert.equal(s.optionsFailed.value, true)
  assert.equal(s.optionsLoading.value, false)
  s.applied.value = { ...s.filter.value }
  const retry = s.queryOptions()
  requests[1].resolve({ operators: [], dramas: [], accounts: [] })
  await retry
  assert.equal(s.optionsFailed.value, false)
  assert.equal(requests.length, 2)
  s.openEntry()
  assert.equal(s.showEntry.value, true)
})

test('retry a failed page in place, but honor a changed draft on refresh', async () => {
  const { requests, api } = pending()
  const s = await marketing(api)
  const day = s.filter.value.from
  const first = s.load()
  requests[0].resolve(sampleReport(day))
  await first
  const second = s.load(2, false, true)
  requests[1].reject(new TypeError('Failed to fetch'))
  await second
  assert.equal(s.page.value, 1)
  const retry = s.refresh()
  assert.match(requests[2].path, /page=2/)
  assert.doesNotMatch(requests[2].path, /history=|snapshot=/)
  requests[2].reject(new TypeError('Failed to fetch'))
  await retry
  s.filter.value.sort = 'spend'
  const changed = s.refresh()
  assert.match(requests[3].path, /sort=spend/)
  assert.match(requests[3].path, /page=1/)
  assert.doesNotMatch(requests[3].path, /history=|snapshot=/)
  requests[3].resolve(sampleReport(day))
  await changed
  assert.equal(s.applied.value.sort, 'spend')
  assert.equal(s.readOnly.value, false)
})

test('initial timeout keeps editing locked until a valid result arrives', async () => {
  const { requests, api } = pending()
  const s = await marketing(api)
  const first = s.load()
  requests[0].reject(Object.assign(new Error('timeout'), { name: 'TimeoutError' }))
  await first
  assert.match(s.error.value, /超时/)
  assert.equal(s.readOnly.value, true)
  const recover = s.refresh()
  requests[1].resolve(sampleReport(s.filter.value.from))
  await recover
  assert.equal(s.readOnly.value, false)
  const lost = s.refresh()
  requests[2].reject(Object.assign(new Error('denied'), { status: 403 }))
  await lost
  assert.equal(s.data.value, null)
  assert.equal(s.readOnly.value, true)
})

test('a smaller result requests the last valid page with the new snapshot and its daily rows', async () => {
  const { requests, api } = pending()
  const s = await marketing(api)
  const day = s.filter.value.from
  const first = s.load()
  requests[0].resolve({ ...sampleReport(day), total: 120 })
  await first
  const moved = s.load(6, false, true)
  requests[1].resolve({ ...sampleReport(day, 6, 'new'), items: [] })
  await Promise.resolve()
  await new Promise(resolve => setImmediate(resolve))
  assert.equal(requests.length, 3)
  assert.match(requests[2].path, /page=2/)
  assert.match(requests[2].path, /snapshot=new/)
  assert.doesNotMatch(requests[2].path, /hasDaily=/)
  requests[2].resolve(sampleReport(day, 2, 'new'))
  await moved
  assert.equal(s.page.value, 2)
  assert.equal(s.data.value.snapshot, 'new')
  assert.equal(s.daily.value.items[0].day, day)
  const empty = s.load(2, false, true)
  requests[3].resolve({ ...sampleReport(day, 2, null), items: [], total: 0 })
  await empty
  assert.equal(s.page.value, 1)
  assert.equal(requests.length, 4)
})

test('superseded out-of-range pages cannot schedule a correction or replace new rows', async () => {
  const { requests, api } = pending()
  const s = await marketing(api)
  const old = s.load(5)
  const current = s.load(1)
  requests[0].resolve({ ...sampleReport('2026-09-01', 5), items: [] })
  await old
  assert.equal(requests.length, 2)
  requests[1].resolve(sampleReport('2026-09-02', 1))
  await current
  assert.equal(s.data.value.from, '2026-09-02')
})

test('resource detail remembers pageSize returned by the server and drops rows on revocation', async () => {
  const { requests, api } = pending()
  const s = await fixture('MarketingAnalytics', { api },
    'resource,resourcePage,resourceSize,loadResource')
  s.resource.value = { filters: { dimension: 'ACCOUNT' } }
  let read = s.loadResource(1, 50)
  requests[0].resolve({ page: 1, pageSize: 50, total: 85, snapshot: 'details' })
  await read
  assert.equal(s.resourceSize.value, 50)
  read = s.loadResource(2)
  assert.match(requests[1].path, /size=50/)
  assert.match(requests[1].path, /snapshot=details/)
  assert.doesNotMatch(requests[1].path, /dashboard|hasDaily/)
  requests[1].reject(Object.assign(new Error('denied'), { status: 403 }))
  await read
  assert.equal(s.resourcePage.value, null)
})

test('cached amount formatting tracks the report currency and keeps exact minor-unit display', async () => {
  const s = await fixture('MarketingAnalytics', {}, 'data,money,moneyFormat')
  const first = s.moneyFormat.value
  assert.equal(s.money(123456), '$1,234.56')
  assert.equal(s.money(-1), '-$0.01')
  assert.equal(first, s.moneyFormat.value)
  s.data.value = { currency: 'EUR' }
  assert.equal(s.money(123456), '€1,234.56')
  assert.notEqual(first, s.moneyFormat.value)
})

test('tracing uses the displayed dates alone and ignores the edited log form', async () => {
  const { requests, api } = pending()
  const s = await fixture('AdminLogs', { api }, 'filters,load,trace,related')
  Object.assign(s.filters, { from: '2026-12-15', to: '2026-12-21', level: 'ERROR', http: '5xx', min_ms: '1000', path: '/original', q: 'offline' })
  const original = s.load()
  requests[0].resolve({ items: [], total: 36, size: 20, page: 1, snapshot: 'not-shared' })
  await original
  s.filters.from = '2026-12-16'
  const lookup = s.trace('trace-123')
  const params = Object.fromEntries(new URL(requests[1].path, 'https://studio.invalid').searchParams)
  assert.deepEqual(params, { from: '2026-12-15', to: '2026-12-21', trace_id: 'trace-123', page: '1', size: '20' })
  requests[1].resolve({ items: [], total: 41, size: 20, page: 1, snapshot: 'trace-only' })
  await lookup
  const next = s.trace('trace-123', 2, 20, true)
  assert.match(requests[2].path, /snapshot=trace-only/)
  requests[2].resolve({ items: [], total: 41, size: 20, page: 2, snapshot: 'trace-only' })
  await next
  assert.equal(s.related.data.page, 2)
})

test('archive tracing stays on the selected file, never queries live data, and closing clears the search', async () => {
  const { requests, api } = pending()
  const s = await fixture('AdminLogs', { api }, 'readArchive,detail,trace,archiveQuery,closeArchive')
  const open = s.readArchive({ id: 'archive-id' })
  requests[0].resolve({ items: [{ id: 1 }], size: 20, page: 1, total: 1 })
  await open
  await s.detail({ id: 1, trace_id: 'trace-id' })
  assert.equal(requests.length, 1)
  const read = s.trace('trace-id')
  assert.match(requests[1].path, /logs\/archives\/archive-id\?page=1&size=20&q=trace-id/)
  requests[1].resolve({ items: [], size: 20, page: 1, total: 0 })
  await read
  s.closeArchive()
  assert.equal(s.archiveQuery.value, '')
})

test('cancelling maintenance never calls the write endpoint', async () => {
  const { requests, api } = pending()
  const s = await fixture('AdminLogs', { api }, 'maintain,loadStatus')
  const pendingStatus = s.loadStatus()
  requests[0].resolve({ archiveEnabled: true, r2Enabled: true })
  await pendingStatus
  await s.maintain()
  assert.equal(requests.length, 1)
  assert.equal(requests[0].path, '/api/admin/logs/status')
})

test('a failed comment refresh after a review removes stale actions and only retries the applied page', async () => {
  const item = { id: 'reply', parentId: 'root', status: 'PENDING' }
  const writes = [], reads = []
  async function api(path, options) {
    if (options?.method === 'PUT') {
      writes.push({ path, body: JSON.parse(options.body) })
      return { publiclyVisible: false, parentStatus: 'HIDDEN' }
    }
    reads.push(path)
    if (reads.length === 2) throw new TypeError('offline')
    return { items: reads.length === 1 ? [item] : [], page: 2, size: 50, total: 51 }
  }
  const s = await fixture('AdminComments', { api }, 'load,filters,openReview,review,read,reason,message,reviewing')
  await s.load(3, 50, { q: 'original +', status: 'PENDING', type: 'REPLY' })
  s.filters.q = 'unsent'
  s.openReview(item, 'APPROVED')
  s.reason.value = ' checked '
  await Promise.all([s.review(), s.review()])
  assert.equal(s.reviewing.value, null)
  assert.match(s.message.value, /主评未公开/)
  assert.match(s.read.error, /网络/)
  assert.equal(s.read.data.items.length, 0)
  assert.equal(s.read.applied, null)
  await s.read.retry()
  assert.deepEqual(Object.fromEntries(new URL(reads[1], 'https://studio.invalid').searchParams),
    { q: 'original +', status: 'PENDING', type: 'REPLY', page: '2', size: '50' })
  assert.equal(reads[2], reads[1])
  assert.equal(s.read.error, '')
  assert.equal(s.filters.q, 'unsent')
  assert.deepEqual(writes, [{ path: '/api/admin/comments/reply/review',
    body: { expectedStatus: 'PENDING', status: 'APPROVED', reason: 'checked' } }])
})


test('receipt lookup never uses today for an omitted payment timestamp', async () => {
  for (const order of [{ id: 'test' }, { id: 'test', paid_at: null }, { id: 'test', paid_at: 'invalid' }]) {
    let calls = 0
    const s = await fixture('AdminOrderDetail', { order, api: async () => { calls++ } }, 'load,error')
    await s.load()
    assert.equal(calls, 0)
    assert.match(s.error.value, /缺少订单编号或到账日/)
  }
})
