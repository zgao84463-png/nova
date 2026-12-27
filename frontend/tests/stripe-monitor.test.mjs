import { test } from 'node:test'
import assert from 'node:assert/strict'
import { accountFailures, accountReport, amounts, dailyReport, money, rate, siteFailures } from '../src/stripe-monitor.js'
import { adminReadTimeout } from '../src/admin-read.js'

test('Stripe uses integer minor units and currency buckets', () => {
  assert.equal(money(-29, 'usd'), '-0.29 USD')
  assert.equal(money(2900, 'jpy'), '2,900 JPY')
  assert.equal(money(1230, 'kwd'), '1.230 KWD')
  assert.equal(money(700, 'isk'), '7.00 ISK')
  assert.equal(money(700, 'ugx'), '7.00 UGX')
  assert.equal(money(null, 'usd'), '—')
  assert.deepEqual(amounts([{amount:88,currency:'usd'}, {amount:21,currency:'jpy'}, {amount:-11,currency:'USD'}]), ['21 JPY','0.77 USD'])
})

test('site days include gaps and creation cohorts stay separate from the settlement day', () => {
  const {rows,total} = dailyReport({ from:'2024-02-28',to:'2024-03-01',
    payments:[{day:'2024-03-01',paid:2,grossMinor:'350',renewals:1,renewalMinor:100}],
    submissions:[{day:'2024-02-28',submitted:4,converted:1}] })
  assert.equal(rows.length,3)
  assert.equal(rows[1].day,'2024-02-29')
  assert.equal(rows[0].grossMinor,0)
  assert.equal(rows[2].submitted,0)
  assert.equal(total.grossMinor,350)
  assert.equal(rate(total.converted,total.submitted),'25.0%')
  assert.equal(rate(0,0),'—')
})

test('account warnings preserve incomplete reads and ignore resolved disputes', () => {
  const summary=accountReport({
    access:{chargesEnabled:false,payoutsEnabled:true},
    balance:{available:[{amount:-1}]},
    refunds:{error:'permission'},events:{rows:[{pending:0}],more:true},
    charges:{rows:[{status:'succeeded'},{status:'pending'},{status:'failed'}]},
    disputes:{rows:[{status:'won'},{status:'needs_response',due:12},{status:'warning_needs_response',due:9}]}
  })
  assert.deepEqual(summary.pending.map(d=>d.due),[9,12])
  assert.equal(summary.succeeded.length,1)
  assert.equal(summary.failed.length,1)
  assert.equal(summary.returned,undefined)
  assert.equal(summary.errors.length,1)
  assert.deepEqual(summary.missing,['refunds'])
  assert.match(summary.errors[0],/退款.*权限/)
  assert.match(summary.alerts.join(' '),/暂停收款.*负数.*争议待回复.*投递未成功/)
})

test('account reason ranking counts only failed attempts and finds the latest matching event', () => {
  const report = accountFailures({
    rows: [{ status:'failed', failure:'a', created:11 },{ status:'succeeded',created:14 },
      { status:'pending', created:17 },{ status:'failed',failure:'a',created:12 },{ status:'failed',created:15 }],
    reasons: { a:'原因 A' }
  })
  assert.equal(report.total,3)
  assert.deepEqual(report.items[0],{code:'a',label:'原因 A',last:12000,count:2})
  assert.equal(report.items[1].code,'unknown')
  assert.equal(accountFailures({error:'permission'}).total,0)
})

test('stage ranking recalculates totals and timestamps without summing distinct accounts', () => {
  const records = [
    { failureCode:'issuer',events:12,initialEvents:1,renewalEvents:10,lastAt:'latest',initialAt:'first',renewalAt:'renew' },
    { failureCode:'limit',events:5,initialEvents:5,renewalEvents:0,initialAt:'yesterday' }
  ]
  assert.equal(siteFailures(records).total,17)
  assert.equal(siteFailures(records,'initial').total,6)
  assert.equal(siteFailures(records,'initial').items[0].code,'limit')
  assert.equal(siteFailures(records,'initial').items[1].last,'first')
  assert.equal(siteFailures(records,'other').total,1)
  assert.equal(siteFailures(records,'renewal').items[0].last,'renew')
  assert.equal(siteFailures(records,'renewal').items.length,1)
})

test('only actual 403 resource denials prompt a read-access request',()=>{
  const report=accountReport({balance:{error:'permission'},payouts:{error:'timeout'},
    events:{error:'authentication'},disputes:{error:'permission'}})
  assert.deepEqual(report.missing,['balance','disputes'])
  assert.equal(report.errors.length,4)
})

test('only monitor reads inherit the timeout',()=>{
  assert.equal(adminReadTimeout('/api/admin/stripe-monitor/account?profile=base','GET'),20000)
  assert.equal(adminReadTimeout('/api/admin/stripe-monitor/site','GET'),20000)
  assert.equal(adminReadTimeout('/api/admin/stripe-monitor/site','POST'),0)
  assert.equal(adminReadTimeout('/api/admin/billing/stripe/accounts','GET'),0)
})
