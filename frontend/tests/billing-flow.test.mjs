import test from 'node:test'
import assert from 'node:assert/strict'
import { billingScreens, nextBillingStep } from '../src/billing-flow.js'

const coin = (id, price, extra = {}) => ({ id, kind: 'COINS', price_minor: price, sort_order: 0, ...extra })
test('Legacy coin products belong only to primary; empty retention screens never borrow them', () => {
  const products = [coin('a', 999), coin('b', 399), coin('c', 2999), coin('d', 1999)]
  const before = JSON.stringify(products), screens = billingScreens(products)
  assert.deepEqual(screens[0].coins.map(p => p.id), ['a', 'b', 'c', 'd'])
  assert.equal(screens[1].coins.length, 0)
  assert.deepEqual(screens[2].coins.map(p => p.id), [])
  assert.equal(JSON.stringify(products), before)
})
test('Dedicated placements isolate primary, gift and bonus products; disabled packs stay hidden', () => {
  const screens = billingScreens([coin('regular', 2999, {display_stage:'PRIMARY'}), coin('gift',1999,{display_stage:'GIFT'}), coin('small',399,{display_stage:'BONUS'}), coin('disabled',1,{enabled:false}), coin('disabled-zero',1,{enabled:0})])
  assert.deepEqual(screens.map(s => s.coins.map(p => p.id)), [['regular'], ['gift'], ['small']])
  assert.equal(nextBillingStep(0, screens), 1)
  assert.equal(nextBillingStep(1, screens), 2)
  assert.equal(nextBillingStep(2, screens), -1)
})
test('VIP products belong only to gift; disabled passes stay hidden', () => {
  const screens = billingScreens([{id:'day',kind:'TIME',duration_hours:24},{id:'custom',kind:'TIME',duration_hours:24,display_stage:'GIFT'},{id:'week',kind:'TIME',duration_hours:168},{id:'year',kind:'TIME',duration_hours:8760},{id:'month',kind:'TIME',duration_hours:720},{id:'off',kind:'TIME',duration_hours:720,enabled:false}])
  assert.deepEqual(screens[1].passes.map(p => p.id), ['year','month','week','custom','day'])
  assert.equal(nextBillingStep(0,screens),1)
  assert.equal(nextBillingStep(1,screens),-1)
})
test('Empty stages are skipped and the final close always terminates', () => {
  const screens = billingScreens([coin('only-bonus',399,{display_stage:'BONUS'})])
  assert.equal(nextBillingStep(0,screens),2)
  assert.equal(nextBillingStep(2,screens),-1)
  assert.equal(nextBillingStep(0,billingScreens([])),-1)
})

test('Time and coin plans stay in their selected screen without changing prices or billing periods', () => {
  const products = ['PRIMARY','GIFT','BONUS'].flatMap((stage,i) => [
    coin('coins-'+i,999,{display_stage:stage}),
    {id:'time-'+i,kind:'TIME',duration_hours:168,price_minor:999,initial_price_minor:999,billing_interval:'week',interval_count:1,display_stage:stage}
  ])
  const original=JSON.stringify(products),screens=billingScreens(products)
  for(let i=0;i<3;i++){
    assert.deepEqual(screens[i].coins.map(p=>p.id),['coins-'+i])
    assert.deepEqual(screens[i].passes.map(p=>p.id),['time-'+i])
    assert.equal(screens[i].passes[0].price_minor,999)
    assert.equal(screens[i].passes[0].interval_count,1)
  }
  assert.equal(JSON.stringify(products),original)
})
