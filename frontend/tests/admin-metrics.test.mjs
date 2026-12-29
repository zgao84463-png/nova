import test from 'node:test'
import assert from 'node:assert/strict'
import { fieldTone, metricCategory, metricTone, roiTone, deliveryTone, reportTone, qualityReference, amountTone } from '../src/admin-metrics.js'
import { reportColumns, restoreColumns, sortReportRows } from '../src/admin-report-table.js'

test('only explicit metrics receive colour, unknown and zero counts remain neutral', () => {
  assert.equal(metricTone(undefined, 99), undefined)
  for (const value of [0, '0.00', null, undefined, false, NaN, Infinity, '', ' ', '—', '12%', []]) {
    assert.equal(metricTone('danger', value), 'muted')
  }
  assert.equal(metricTone('income', '123.45'), 'income')
  assert.equal(metricTone('income', -1), 'danger')
  assert.equal(metricTone('spend', 50), 'spend')
  assert.equal(metricTone('volume', 308), 'volume')
})

test('server verdict drives first-day ROI even when a custom threshold differs from 100%', () => {
  assert.equal(roiTone(1.06, 'WATCH'), 'warning')
  assert.equal(roiTone(1.06, 'LOSS'), 'danger')
  assert.equal(roiTone(0, 'LOSS'), 'danger')
  assert.equal(roiTone(0.88, 'PROFIT'), 'income')
  assert.equal(roiTone(1.06), 'rate')
  assert.equal(roiTone(0.88), 'rate')
  assert.equal(roiTone(0, 'NO_SPEND'), 'muted')
  assert.equal(roiTone(0, 'NOT_APPLICABLE'), 'muted')
  for (const value of [null, undefined, '', ' ', NaN, '—']) {
    assert.equal(roiTone(value, 'LOSS'), 'muted')
  }
})

test('accepted, waiting and failed deliveries are distinct, events with no failures are not alerting', () => {
  assert.equal(deliveryTone('SENT', 2), 'income')
  assert.equal(deliveryTone('PENDING', 1), 'warning')
  assert.equal(deliveryTone('RETRY', 1), 'warning')
  assert.equal(deliveryTone('FAILED', 1), 'danger')
  assert.equal(deliveryTone('FAILED', 0), 'muted')
  assert.equal(deliveryTone('OTHER', 24), 'muted')
  assert.equal(deliveryTone('toString', 1), 'muted')
})

test('multi-currency balances never offset negative amounts or colour failed reads as receipts', () => {
  const rows = [{currency:'USD',amount:10500},{currency:'eur',amount:-20}]
  assert.equal(amountTone('income',{},rows),'danger')
  assert.equal(amountTone('income',{error:'permission'},rows),'muted')
  assert.equal(amountTone('income',{},[]),'muted')
  assert.equal(amountTone('income',{},[{currency:'USD',amount:0}]),'muted')
  assert.equal(amountTone('warning',{},[{currency:'EUR',amount:130}]),'warning')
  assert.equal(amountTone('income',{},[{currency:'USD',captured:1900}],'captured'),'income')
  assert.equal(amountTone('income',{},[{currency:null,amount:1900}]),'muted')
})

test('pinned and reordered report columns keep their own metric without changing sort or export values', () => {
  const columns = [{key:'day'}, {key:'firstRevenueMinor',metric:'income'}, {key:'spendMinor',metric:'spend'}]
  const saved = [{key:'spendMinor',pinned:true},{key:'day',visible:false}]
  const row = Object.freeze({day:'2026-01-01',firstRevenueMinor:105,spendMinor:99,spendRecorded:true})
  for (const width of [350, 1200]) {
    const visible = reportColumns(columns, restoreColumns(columns, saved), width)
    assert.deepEqual(visible.map(col => reportTone(col, row)), ['spend', 'income'])
    assert.equal(reportTone(visible[0], {...row,spendRecorded:false}), 'muted')
    assert.equal(reportTone(columns[0], row), undefined)
    const rows = [row,{...row,spendMinor:1200}]
    assert.deepEqual(sortReportRows(rows, visible[0], true).map(r => r.spendMinor), [1200,99])
    assert.deepEqual(visible.map(c => row[c.key]), [99,105])
  }
})

test('playback references honour 30 observations and the strict limits already used by the monitor', () => {
  const atLimit = {visits:100,plays:85,frames:30,median:2500,p90:5000,
    observed:100,stalled:5,failed:2,blocked:5,cached:100,hits:90}
  for (const [key, value, flag] of [
    ['plays',84,'偏低'], ['median',2501,'偏高'], ['p90',5001,'偏高'],
    ['stalled',6,'偏高'], ['failed',3,'偏高'], ['blocked',6,'偏高'], ['hits',89,'偏低'],
  ]) {
    assert.equal(qualityReference(key, atLimit).flag, undefined)
    const over = qualityReference(key,{...atLimit,[key]:value})
    assert.equal(over.flag, flag)
    assert.equal(over.tone, key === 'failed' ? 'danger' : 'warning')
    assert.equal(qualityReference(key,{...atLimit,[key]:value,visits:29}).flag, undefined)
    assert.equal(qualityReference(key,{...atLimit,[key]:null}).tone, 'muted')
  }
  assert.equal(qualityReference('failed',{visits:30,failed:1}).tone, 'danger')
  assert.equal(qualityReference('failed',{visits:1000,failed:0}).flag, undefined)
  assert.equal(qualityReference('plays',{visits:0,plays:0}).tone, 'muted')
  assert.equal(qualityReference('hits',{visits:100,cached:29,hits:1}).flag, undefined)
  assert.equal(qualityReference('stalled',{visits:100,observed:2,stalled:2}).flag, undefined)
  assert.equal(qualityReference('median',{visits:100,frames:29,median:8210}).flag, undefined)
  assert.equal(qualityReference('p90',{visits:120,frames:30,p90:8210}).tone, 'warning')
})

test('data families use the field key regardless of column order, label or unit', () => {
  const keys = ['visits','visitors','paidOrders','revenueMinor','spendMinor','totalRoi','watchedSeconds']
  const tones = ['volume','people','orders','income','spend','rate','duration']
  assert.deepEqual(keys.map(metricCategory),tones)
  const columns = keys.map(key=>({key,label:'同名',metric:metricCategory(key)}))
  const row = Object.fromEntries(keys.map(key=>[key,12]))
  row.spendRecorded=true
  const preferences = restoreColumns(columns,[{key:'paidOrders',pinned:true},{key:'visits',visible:false}])
  for (const width of [320,1280]) {
    const visible = reportColumns(columns,preferences,width)
    assert.equal(visible[0].key,'paidOrders')
    assert.deepEqual(visible.map(c=>reportTone(c,row)),['orders','people','income','spend','rate','duration'])
  }
  for (const key of keys) {
    assert.equal(fieldTone(key,0),'muted')
    assert.equal(fieldTone(key,null),'muted')
  }
  assert.equal(fieldTone('revenueMinor',-5),'danger')
  assert.equal(fieldTone('unknown',42),undefined)
  assert.equal(metricCategory('toString'),undefined)
})

test('time and percentages keep their units below the sample limit without false warnings', () => {
  assert.deepEqual(qualityReference('median',{visits:12,frames:10,median:4600}),{tone:'duration'})
  assert.deepEqual(qualityReference('plays',{visits:12,plays:3}),{tone:'rate'})
  assert.deepEqual(qualityReference('failed',{visits:120,failed:0}),{tone:'muted'})
  assert.deepEqual(qualityReference('median',{visits:120,frames:110,median:4500}),{tone:'warning',flag:'偏高'})
})
