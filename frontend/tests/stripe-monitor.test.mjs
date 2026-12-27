import { test } from 'node:test'
import assert from 'node:assert/strict'
import { accountFailures, accountReport, failureSources, filterCharges, chargeHours, chargesInHour, amounts, dailyReport,
  disputeReason, money, problem, rate, siteFailures, stripeLink, intentOutcomes, receiptTiming, settlementOptions } from '../src/stripe-monitor.js'
import { adminReadTimeout } from '../src/admin-read.js'
import { canRetryRead, evidenceStatus, orderTimeline } from '../src/stripe-details.js'

test('settlement counts cover the full group, independent of the filtered page',()=>{
  const summary={groupsTotal:40,paid:11,unmatched:29,paidAmount:8700}
  const options=settlementOptions(summary,true)
  assert.deepEqual(options.map(x=>[x.id,x.count]),[['all',40],['paid',11],['unmatched',29]])
  assert.equal(options[0].label,'全部账单')
  assert.equal(settlementOptions(summary,false)[0].label,'全部订单')
  assert.equal(rate(summary.paid,summary.groupsTotal),'27.5%')
})

test('local receipt timing uses UTC-7 and never assumes payment followed a failure',()=>{
  const item={firstAt:'2024-02-29T10:00:00Z'}
  const describe=paidAt=>receiptTiming({...item,paidAt},'2024-02-29')
  assert.equal(describe(null),'')
  assert.equal(describe('2024-02-29T09:59:59Z'),'早于本组首次失败')
  assert.equal(describe(item.firstAt),'')
  assert.equal(describe('2024-03-01T06:59:59Z'),'')
  assert.equal(describe('2024-03-01T07:00:00Z'),'选期后入账')
})

test('only temporary Stripe read failures offer an immediate retry',()=>{
  for(const code of ['timeout','busy','unavailable','interrupted']) assert.equal(canRetryRead(code),true)
  for(const code of ['limited','authentication','permission','order_mismatch','mismatch','expired_record',
    'ambiguous_invoice','unconfigured','monitor_credential',undefined,'']) assert.equal(canRetryRead(code),false)
})

test('evidence on file is distinct from evidence actually submitted',()=>{
  assert.equal(evidenceStatus({hasEvidence:true,submissions:0}),'已备材料，未提交')
  assert.equal(evidenceStatus({hasEvidence:false,submissions:0}),'暂未提供材料')
  assert.equal(evidenceStatus({hasEvidence:true,submissions:2}),'已提交 2 次')
  assert.equal(evidenceStatus({}),'未提供举证状态')
  assert.equal(stripeLink('invoices','in_Bill123'),'https://dashboard.stripe.com/invoices/in_Bill123')
  assert.equal(stripeLink('invoices','in_Bill123_secret_xyz'),'')
})

test('timeline normalizes seconds and ISO timestamps and keeps selected evidence visible',()=>{
  const timeline=orderTimeline({
    order:{createdAt:'2026-01-01T00:00:00Z',paidAt:'2026-01-01T00:04:00Z',status:'PAID',title:'套餐',currency:'USD',amount:450},
    local:[{at:'2026-01-01T00:01:00Z',source:'BROWSER',stage:'CONFIRM',reason:'银行卡被拒',selected:true}],
    provider:{history:[{at:1767225720,status:'failed',currency:'USD',amount:450,reason:'rule',method:'card'}],
      disputes:[{created:1767312000,reason:'duplicate',amount:450,currency:'USD'}]}
  })
  assert.deepEqual(timeline.map(e=>e.title),['持卡人提出争议','本站确认到账','Stripe 扣款失败','付款确认 · 浏览器上报 · 未核验','本站创建订单'])
  assert.equal(timeline[3].selected,true)
  assert.equal(timeline[0].time,'2026-01-01 17:00:00')
  assert.match(timeline[2].note,/自定义规则/)
  assert.deepEqual(orderTimeline({provider:{unlinked:true}}),[])
})

test('a dedicated-key error does not prompt a change to the checkout account', () => {
  assert.match(problem('monitor_credential'), /独立监控密钥配置不可用/)
  assert.match(problem('monitor_identity'), /无法确认监控密钥与收款账户一致/)
  assert.match(problem('mismatch'), /所选账户不匹配/)
})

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

test('site initial results count confirmations separately without treating validation as a decline',()=>{
  const client=[
    {failureCode:'card_declined',reason:'银行卡被拒',events:4,formError:0,lastAt:'now'},
    {failureCode:'incomplete_number',reason:'卡号未填写完整',events:12,formError:1,lastAt:'now'}
  ]
  const events=[{failureCode:'card_declined',events:6,initialEvents:0,renewalEvents:5}]
  const initial=siteFailures(events,'initial',client)
  assert.deepEqual([initial.total,initial.browser,initial.stripe],[4,4,0])
  assert.equal(initial.items[0].browser,true)
  const all=siteFailures(events,'all',client)
  assert.deepEqual([all.total,all.browser,all.stripe],[10,4,6])
  assert.equal(all.items.length,2)
  assert.equal(siteFailures(events,'renewal',client).total,5)
  assert.equal(siteFailures(events,'other',client).total,1)
  assert.equal(siteFailures(events,'initial').total,0)
})

test('disputes and declines have distinct labels and links can only target Stripe objects',()=>{
  assert.equal(disputeReason('fraudulent'),'涉嫌欺诈')
  assert.equal(stripeLink('payments','pi_123'),'https://dashboard.stripe.com/payments/pi_123')
  assert.equal(stripeLink('disputes','du_987',true),'https://dashboard.stripe.com/test/disputes/du_987')
  for (const id of ['pi_123_secret_value','pi_/.','https://example.org','ch_1']) assert.equal(stripeLink('payments',id),'')
  assert.equal(stripeLink('customers','pi_123'),'')
  assert.equal(accountReport({disputes:{rows:[{status:'appeal_needs_response'}]}}).pending.length,1)
})

test('a fast balance preview includes neither imaginary zero transactions nor missing-scope alerts',()=>{
  const summary=accountReport({access:{chargesEnabled:true},balance:{available:[]},partial:true})
  assert.equal(summary.succeeded,undefined)
  assert.equal(summary.pending,undefined)
  assert.equal(summary.failed,undefined)
  assert.deepEqual(summary.alerts,[])
  assert.deepEqual(summary.errors,[])
})

test('Stripe outcome classifications supplement the shared issuer dictionary without inferring a bank decision',()=>{
  const block = 'previously_declined_do_not_retry'
  const report=accountFailures({ rows:[
    {status:'failed',failure:block,created:91},{status:'failed',failure:'rule',created:92},
    {status:'failed',failure:'expired_card',created:93}
  ],reasons:{[block]:'未知原因',rule:'未知原因',expired_card:'银行卡已过期'} })
  const labels = Object.fromEntries(report.items.map(r=>[r.code,r.label]))
  assert.equal(labels[block],'重试过多，Stripe 已拦截')
  assert.equal(labels.rule,'命中 Stripe 自定义规则')
  assert.equal(labels.expired_card,'银行卡已过期')
  assert.equal(siteFailures([{failureCode:block,events:1,initialEvents:1}]).items[0].label,labels[block])
})

test('only monitor reads inherit the timeout',()=>{
  assert.equal(adminReadTimeout('/api/admin/stripe-monitor/account?profile=base','GET'),20000)
  assert.equal(adminReadTimeout('/api/admin/stripe-monitor/site','GET'),20000)
  assert.equal(adminReadTimeout('/api/admin/stripe-monitor/site','POST'),0)
  assert.equal(adminReadTimeout('/api/admin/billing/stripe/accounts','GET'),0)
})

test('failure sources reconcile with the failure total and never guess an issuer for missing outcomes',()=>{
  const rows=[
    {status:'failed',type:'issuer_declined',failure:'card_declined'},
    {status:'failed',type:'blocked',failure:'rule'},
    {status:'failed',type:'blocked',failure:'previously_declined_do_not_retry'},
    {status:'failed',type:'invalid'}, {status:'failed'},
    {status:'succeeded',type:'authorized'}, {status:'pending'}
  ]
  const groups=failureSources(rows)
  assert.deepEqual(groups,[['issuer_declined',1],['blocked',2],['other',2]])
  assert.equal(groups.reduce((n,[,v])=>n+v,0),accountFailures({rows}).total)
  for (const [source,n] of groups) assert.equal(filterCharges(rows,{stage:'failed',source}).length,n)
  assert.deepEqual(filterCharges(rows,{stage:'failed',source:'blocked',reason:'rule'}),[rows[1]])
  assert.deepEqual(filterCharges(rows,{stage:'failed',source:'issuer_declined',reason:'rule'}),[])
  assert.deepEqual(filterCharges(rows,{stage:'pending',source:'blocked'}),[rows[6]])
  assert.equal(filterCharges(rows,{stage:'all',metric:'failedIntents'}).length,7)
  assert.deepEqual(failureSources(),[])
})

test('attempt counts open their exact rows even with repeats, unlinked failures and a later success',()=>{
  const rows=[
    {status:'failed',failureIndex:3,failureCount:3,type:'blocked',failure:'rule'},
    {status:'succeeded'},
    {status:'failed',failureIndex:2,failureCount:3,type:'issuer_declined',failure:'generic_decline',recoveredAt:21},
    {status:'failed',failureIndex:1,failureCount:3,type:'issuer_declined',failure:'generic_decline',recoveredAt:21},
    {status:'failed',failureIndex:1,failureCount:1,type:'blocked',failure:'rule'},
    {status:'failed',failureIndex:0}
  ]
  const pick=(metric,more={})=>filterCharges(rows,{stage:'failed',metric,...more})
  assert.deepEqual(pick('recovered'),[rows[3]])
  assert.deepEqual(pick('failedIntents'),[rows[3],rows[4]])
  assert.deepEqual(pick('repeatFailures'),[rows[0],rows[2]])
  assert.deepEqual(pick('unlinkedFailures'),[rows[5]])
  assert.deepEqual(pick('repeatFailures',{reason:'rule',source:'blocked'}),[rows[0]])
  assert.equal(pick('repeatFailures').length+pick('failedIntents').length+pick('unlinkedFailures').length,5)
  assert.equal(pick('').length,5)
})

test('UTC-7 hourly drilldowns partition the snapshot without losing the exact boundary seconds',()=>{
  const end=Date.parse('2026-12-27T07:05:10Z')/1000, first=end-86400
  const rows=[
    {created:first,status:'failed'}, {created:first+3599,status:'succeeded'},
    {created:first+3600,status:'pending'}, {created:end-1,status:'failed'}, {created:end,status:'succeeded'}
  ]
  const hours=chargeHours({generatedAt:'2026-12-27T07:05:10.982Z',charges:{rows}})
  assert.equal(hours.length,24)
  assert.deepEqual([hours[0].day,hours[0].label],['2026-12-26','00:05'])
  assert.equal(hours[0].count,2)
  assert.equal(hours[1].count,1)
  assert.equal(hours[23].count,2)
  assert.deepEqual(hours.flatMap(h=>chargesInHour(rows,h)),rows)
  assert.equal(hours.reduce((v,h)=>v+h.failed,0),2)
  assert.equal(hours.reduce((v,h)=>v+h.paid,0),2)
  assert.equal(chargesInHour(rows,null),rows)
  assert.deepEqual(chargeHours({generatedAt:'invalid'}),[])
})
test('truncated windows distinguish uncovered hours from hours with zero attempts',()=>{
  const generatedAt='2026-12-27T07:05:10.982Z'
  const hours=chargeHours({generatedAt,charges:{more:true,rows:[{created:Math.floor(Date.parse(generatedAt)/1000)-7200,status:'failed'}]}})
  assert.equal(hours[21].observed,false)
  assert.equal(hours[22].observed,true)
  assert.deepEqual(hours.filter(h=>h.partial),[hours[22]])
  assert.equal(hours[23].count,0)
  assert.equal(hours[23].observed,true)
})

test('outcomes use the first failure even if later attempts change source and reason',()=>{
  const rows=[
    {status:'failed',created:90,failure:'rule',type:'blocked',failureIndex:2,failureCount:2},
    {status:'succeeded',created:80},
    {status:'failed',created:80,failure:'rule',failureIndex:1,recoveredAt:80},
    {status:'failed',created:70,failure:'funds',type:'issuer_declined',failureIndex:1,failureCount:2,recoveredAt:80},
    {status:'failed',created:65,failure:'funds',failureIndex:0},
    {status:'failed',created:50,failure:'funds',failureIndex:1},
    {status:'failed',created:45,failure:'funds',failureIndex:1}
  ]
  const report=intentOutcomes({rows,reasons:{funds:'余额不足'}})
  assert.deepEqual(report,{
    total:4,recovered:2,unrecovered:2,unlinked:1,sameSecond:1,
    items:[
      {code:'funds',label:'余额不足',count:3,recovered:1,unrecovered:2},
      {code:'rule',label:'命中 Stripe 自定义规则',count:1,recovered:1,unrecovered:0}
    ]
  })
  for (const item of report.items) {
    for (const metric of ['failedIntents','recovered','unrecovered']) {
      const matches=filterCharges(rows,{stage:'failed',reason:item.code,metric})
      assert.equal(matches.length,metric==='failedIntents'?item.count:item[metric])
      assert.ok(matches.every(r=>r.failureIndex===1))
    }
  }
  assert.deepEqual(filterCharges(rows,{stage:'failed',metric:'unrecovered',source:'blocked'}),[])
  assert.deepEqual(filterCharges(rows,{stage:'failed',metric:'recovered',source:'issuer_declined'}),[rows[3]])
})

test('missing reasons share one bucket for ranking, outcomes and drilldown',()=>{
  const rows=[null,'','unknown',undefined].map((failure,i)=>({status:'failed',created:i+1,failure,failureIndex:1}))
  const charges={rows:[...rows,{status:'pending'},{status:'succeeded'}]}
  assert.equal(accountFailures(charges).items[0].count,4)
  assert.equal(intentOutcomes(charges).items[0].unrecovered,4)
  assert.deepEqual(filterCharges(charges.rows,{stage:'failed',reason:'unknown'}),rows)
})

test('missing and unlinked attempts cannot be inferred to be unrecovered',()=>{
  const rows=[{status:'failed',failureIndex:0},{status:'failed'},{status:'pending'}]
  assert.deepEqual(intentOutcomes({rows}),{total:0,recovered:0,unrecovered:0,unlinked:1,sameSecond:0,items:[]})
  assert.deepEqual(filterCharges(rows,{stage:'failed',metric:'unrecovered'}),[])
  assert.equal(intentOutcomes({error:'timeout'}).total,0)
})

test('hourly sources add up and preserve pending-only buckets and cross-hour recovery',()=>{
  const generatedAt='2026-12-27T07:05:10Z', end=Date.parse(generatedAt)/1000
  const rows=[
    {created:end,status:'succeeded'},
    {created:end-3601,status:'failed',type:'issuer_declined',failureIndex:1,recoveredAt:end},
    {created:end-3602,status:'failed',type:'blocked',failureIndex:2},
    {created:end-3603,status:'failed',type:'invalid',failureIndex:1},
    {created:end-3604,status:'failed',failureIndex:0},
    {created:end-86400,status:'pending'}
  ]
  const hours=chargeHours({generatedAt,charges:{rows}})
  assert.equal(hours[0].pending,1)
  assert.equal(hours.some(h=>h.partial),false)
  assert.deepEqual(hours[22].sources,{issuer_declined:1,blocked:1,other:2})
  for (const h of hours) {
    assert.equal(h.paid+h.failed+h.pending,h.count)
    assert.equal(Object.values(h.sources).reduce((a,b)=>a+b,0),h.failed)
    for(const [source,n] of Object.entries(h.sources))
      assert.equal(filterCharges(chargesInHour(rows,h),{stage:'failed',source}).length,n)
  }
  const seen=filterCharges(rows,{stage:'failed',metric:'recovered'})
  assert.deepEqual(chargesInHour(seen,hours[22]),[rows[1]])
  assert.deepEqual(chargesInHour(seen,hours[23]),[])
})
