import {test} from 'node:test'
import assert from 'node:assert/strict'
import {recoveryMetrics} from '../src/marketing-recovery.js'
const row = (spendMinor, ...amounts) => ({spendMinor,cells:amounts.map(revenueMinor=>({revenueMinor}))})
test('payback includes partial windows, excludes future and preserves amounts above 100%',()=>{
  const r=row(10000,500,1400,3600,5200,3100)
  r.cells.push({future:true,revenueMinor:123})
  assert.deepEqual(recoveryMetrics(r),{total:13800,percent:'138.00%',progress:100,covered:true})
  assert.equal(recoveryMetrics(row(1145212,229768)).percent,'20.06%')
  assert.equal(recoveryMetrics(row(10000,0)).percent,'0.00%')
  assert.equal(recoveryMetrics(row(10000,10000)).percent,'100.00%')
  assert.equal(recoveryMetrics(row(100000,99999)).percent,'>99.99%')
})
test('missing or zero account spend never produces a payback rate',()=>{
  for(const r of [row(0,100),row(undefined,100),{...row(100,100),spendRecorded:false}]){
    assert.equal(recoveryMetrics(r).percent,'—')
    assert.equal(recoveryMetrics(r).progress,null)
  }
})
