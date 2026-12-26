import assert from 'node:assert/strict'
import test from 'node:test'
import { changedFilters, createSystemRead, emptyPage, pageSnapshot, queryUrl } from '../src/system-query.js'
import { botCard, botDrill, botPercent, botQuery } from '../src/bot-traffic.js'
import { adminReadTimeout } from '../src/admin-read.js'

function pending() {
  const calls = []
  const query = createSystemRead((url, { signal }) => new Promise((resolve, reject) => {
    calls.push({ url, signal, resolve, reject })
  }), args => queryUrl('/read', args), emptyPage())
  return { calls, query }
}
test('shared system query cancels superseded reads, deduplicates repeated clicks and ignores late failures', async () => {
  const { calls, query } = pending()
  const first = query.run({ q: 'old' })
  const other = query.run({ q: 'new' })
  assert.equal(query.run({ q: 'new' }), other)
  assert.equal(calls.length, 2)
  assert.equal(calls[0].signal.aborted, true)
  calls[1].resolve({ total: 1 })
  await other
  calls[0].reject(new Error('old offline'))
  await first
  assert.equal(query.data.total, 1)
  assert.equal(query.applied.q, 'new')
  assert.equal(query.error, '')
  assert.equal(query.busy, false)
  const late = query.run({ q: 'later' })
  query.clear()
  calls[2].resolve({ total: 42 })
  await late
  assert.equal(query.data.total, 0)
  assert.equal(query.applied, null)
})

test('report state freezes applied filters and retries the requested page, never past permission loss', async () => {
  const { calls, query } = pending()
  const draft = { level: 'WARN', path: '/a', min_ms: '1000' }
  const a = query.run({ ...draft, page: 1, size: 10 })
  calls[0].resolve({ total: 42, page: 1, snapshot: 'win-one' })
  await a
  assert.equal(pageSnapshot(query, draft), 'win-one')
  const next = query.run({ ...draft, page: 2, size: 10, snapshot: pageSnapshot(query, draft) })
  draft.level = 'INFO'
  assert.equal(changedFilters(draft, query.applied), true)
  assert.equal(pageSnapshot(query, draft), undefined)
  calls[1].reject(new TypeError('network'))
  await next
  assert.equal(query.data.page, 1)
  assert.equal(query.applied.level, 'WARN')
  assert.match(query.error, /网络/)
  const retry = query.retry()
  assert.equal(calls[1].url, calls[2].url)
  calls[2].reject(Object.assign(new Error('revoked'), { status: 403 }))
  await retry
  assert.equal(query.applied, null)
  assert.equal(query.failed, null)
  assert.equal(query.data.total, 0)
  query.retry()
  assert.equal(calls.length, 3)
})

test('an aborted request does not leak the error of another dialog and a timeout remains retryable', async () => {
  const { calls, query } = pending()
  const first = query.run()
  calls[0].reject(Object.assign(new Error(), { name: 'TimeoutError' }))
  await first
  assert.match(query.error, /超时/)
  const again = query.retry()
  query.clear()
  assert.ok(calls[1].signal.aborted)
  calls[1].reject(new Error('disconnected'))
  await again
  assert.equal(query.busy, false)
  assert.equal(query.error, '')
})

test('plain log queries drop only empty terms and retain literal search characters', () => {
  const text = '20%_! /api?value=+#'
  const q = queryUrl('/logs', { q: text, path: '', page: 1, min_ms: '500', snapshot: undefined })
  const search = new URL(q, 'https://studio.invalid').searchParams
  assert.equal(search.get('q'), text)
  assert.equal(search.get('min_ms'), '500')
  assert.equal(search.has('path'), false)
  assert.equal(search.has('snapshot'), false)
  assert.equal(queryUrl('/logs', {}), '/logs')
})

const period = { from: '2026-12-01', to: '2026-12-23', throughId: '9007199254740993' }
test('bot rankings keep full raw values and use the upper ID from the overview, with no numeric rounding', () => {
  for (const [field, value] of [['q', ' agent ' + 'x'.repeat(500) + '  '], ['path','/'], ['ip','192.0.2.1']]) {
    const exact = botDrill(field, value, period)
    const sent = new URLSearchParams(botQuery(exact, 2, 50, 'window'))
    assert.equal(sent.get('throughId'), period.throughId)
    assert.equal(sent.get(field), value)
    assert.equal(sent.get('exact'), field)
    assert.equal(sent.get('snapshot'), 'window')
    assert.equal(sent.get('page'), '2')
  }
  assert.equal(botDrill('ip', '', period), null)
  assert.equal(botDrill('unrelated', 'something', period), null)
  assert.deepEqual(botDrill('day', '2026-12-15', period), {
    from: '2026-12-15', to: '2026-12-15', throughId: period.throughId,
  })
  const byKind = new URLSearchParams(botQuery(botDrill('kind', 'BLOCKED', period)))
  assert.equal(byKind.get('kind'), 'BLOCKED')
  assert.equal(byKind.has('exact'), false)
  assert.equal(new URLSearchParams(botQuery({ ...period, exact: 'ip', ip: '' })).has('exact'), false)
})

test('empty and low-volume groups do not imply an incorrect rate', () => {
  assert.equal(botCard(null).total, 0)
  assert.equal(botPercent(0,0), '—')
  assert.equal(botPercent(0,50), '0.0%')
  assert.equal(botPercent(1,5000), '<0.1%')
  assert.equal(botPercent(4999,5000), '>99.9%')
  assert.equal(botPercent(2,3), '66.7%')
})
test('deadlines cover the two read-only screens but never modify POST behavior', () => {
  assert.equal(adminReadTimeout('/api/admin/logs/archives/example?size=10','GET'), 90000)
  for (const route of ['logs', 'logs/status', 'logs/detail/example', 'logs/archives', 'bot-traffic', 'bot-traffic/summary', 'bot-traffic/ranking']) {
    assert.equal(adminReadTimeout('/api/admin/'+route+'?page=1','GET'), 45000)
  }
  assert.equal(adminReadTimeout('/api/admin/logs/maintenance','POST'), 0)
})
