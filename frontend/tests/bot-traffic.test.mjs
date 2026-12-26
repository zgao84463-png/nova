import test from 'node:test'
import assert from 'node:assert/strict'
import { botKindLabel, botActionLabel, botCard, botQuery, formatCount } from '../src/bot-traffic.js'

test('bot kinds and actions have Chinese labels; unknown codes stay visible', () => {
  assert.equal(botKindLabel('AI_AGENT'), 'AI 抓取（meta-externalagent）')
  assert.equal(botKindLabel('CRAWLER_FAKE'), '冒充 Meta 爬虫')
  assert.equal(botKindLabel('CRAWLER_VERIFIED'), '真 Meta 爬虫（已验证 IP）')
  assert.equal(botKindLabel('NEW_KIND'), '未知类型（NEW_KIND）')
  assert.equal(botActionLabel('BLOCKED'), '已拦截（403）')
  assert.equal(botActionLabel('ALLOWED'), '已放行，不计统计')
})

test('summary cards tolerate missing counts', () => {
  assert.deepEqual(botCard({ total: 5, blocked: 3, allowed: 2, AI_AGENT: 1, CRAWLER_FAKE: 2, CRAWLER_VERIFIED: 2 }),
    { total: 5, blocked: 3, allowed: 2, agent: 1, fake: 2, verified: 2, unverified: 0 })
  assert.deepEqual(botCard(undefined), { total: 0, blocked: 0, allowed: 0, agent: 0, fake: 0, verified: 0, unverified: 0 })
  assert.equal(formatCount(12345), '12,345')
})

test('detail query omits empty filters and trims keywords', () => {
  const q = new URLSearchParams(botQuery({ from: '2026-11-01', to: '2026-11-21', kind: '', ip: ' 8.8.', q: 'facebookexternalhit ', path: '' }, 2, 50))
  assert.equal(q.get('from'), '2026-11-01'); assert.equal(q.get('to'), '2026-11-21')
  assert.equal(q.get('ip'), '8.8.'); assert.equal(q.get('q'), 'facebookexternalhit')
  assert.equal(q.get('page'), '2'); assert.equal(q.get('size'), '50')
  assert.equal(q.has('kind'), false); assert.equal(q.has('path'), false)
})
