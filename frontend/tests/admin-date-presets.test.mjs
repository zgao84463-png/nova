import test from 'node:test'
import assert from 'node:assert/strict'
import {datePresets} from '../src/admin-date-presets.js'
import {adminDay} from '../src/admin-time.js'
test('calendar presets respect the UTC-7 day and Monday week start across years',()=>{
  const d=adminDay(Date.parse('2027-01-02T06:59:00Z'))
  assert.equal(d,'2027-01-01')
  assert.deepEqual(datePresets(d,false,true),[
    ['本周','2026-12-28','2027-01-01'],['本月','2027-01-01','2027-01-01'],['上月','2026-12-01','2026-12-31']])
})
test('leap year and single-date shortcuts',()=>{
  assert.deepEqual(datePresets('2024-03-01').at(-1),['上月','2024-02-01','2024-02-29'])
  assert.deepEqual(datePresets('2024-03-01',true),[['今天','2024-03-01','2024-03-01'],['昨天','2024-02-29','2024-02-29']])
})
