import test from 'node:test'
import assert from 'node:assert/strict'
import { adminDay, adminDate, adminRange, adminExportValue } from '../src/admin-time.js'

test('UTC−7 day switches exactly at 07:00 UTC', () => {
  assert.equal(adminDay('2026-11-05T06:59:59Z'), '2026-11-04')
  assert.equal(adminDay('2026-11-05T07:00:00Z'), '2026-11-05')
  assert.equal(adminDate('2026-11-05 07:00:00'), '2026-11-05 00:00:00')
})
test('explicit timezone offsets describe the same instant', () => {
  for (const value of ['2026-11-05T07:00:00Z', '2026-11-05T15:00:00+08:00', '2026-11-05T00:00:00-07:00']) {
    assert.equal(adminDate(value), '2026-11-05 00:00:00')
  }
})
test('fixed offset has no daylight saving transition', () => {
  assert.equal(adminDate('2026-01-01T07:00:00Z'), '2026-01-01 00:00:00')
  assert.equal(adminDate('2026-07-01T07:00:00Z'), '2026-07-01 00:00:00')
})
test('yesterday and ranges cross month, year and leap boundaries', () => {
  assert.deepEqual(adminRange(1, 1, Date.parse('2026-01-01T07:00:00Z')), { from: '2025-12-31', to: '2025-12-31' })
  assert.deepEqual(adminRange(7, 0, Date.parse('2026-01-01T07:00:00Z')), { from: '2025-12-26', to: '2026-01-01' })
  assert.deepEqual(adminRange(1, 1, Date.parse('2024-03-01T07:00:00Z')), { from: '2024-02-29', to: '2024-02-29' })
})
test('empty timestamps and exports are handled without altering identifiers', () => {
  for (const value of [null, undefined, '', 'invalid']) assert.equal(adminDate(value), '—')
  assert.equal(adminExportValue('created_at', '2026-11-05T07:00:00Z'), '2026-11-05 00:00:00')
  assert.equal(adminExportValue('startedAt', '2026-11-05T07:00:00Z'), '2026-11-05 00:00:00')
  assert.equal(adminExportValue('orderId', '2026-11-05'), '2026-11-05')
})
