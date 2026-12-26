import { planPriceDisplay } from '../src/plan-price-display.js'
import { test } from 'node:test'
import assert from 'node:assert/strict'
import { displayPrice, vipDisplayPrice, vipLabel, initialPrice, renewalPrice, renewalSchedule } from '../src/billing-price.js'

test('card shows actual initial amount; renewal stays separately configured', () => {
 const p={kind:'TIME',price_minor:237,initial_price_minor:100,currency:'USD',billing_interval:'day',interval_count:3,display_price_minor:55,display_price_unit:'day'}
 assert.equal(displayPrice(p),'$1.00');assert.equal(initialPrice(p),100)
 assert.equal(displayPrice({...p,price_minor:499}),'$1.00')
 assert.equal(renewalPrice({price_minor:100,renewal_price_minor:237}),237)
})
test('legacy products and orders retain original actual amount when no initial price is set', () => {
 assert.equal(displayPrice({kind:'COINS',price_minor:499,currency:'USD'}),'$4.99')
 assert.equal(displayPrice({kind:'TIME',price_minor:19999,currency:'USD',duration_hours:8760}),'$199.99')
 assert.equal(renewalPrice({price_minor:499}),499)
})

test('phased renewal explicitly means day 3, day 10, then the configured fixed days', () => {
 const p={price_minor:100,renewal_price_minor:237,currency:'USD',first_renewal_days:3,second_renewal_days:7,interval_count:5,billing_interval:'day'}
 assert.equal(renewalSchedule(p,p.renewal_price_minor),'$2.37 after 3 days, again 7 days later, then every 5 days')
 assert.equal(renewalSchedule({...p,interval_count:9},237),'$2.37 after 3 days, again 7 days later, then every 9 days')
 assert.equal(renewalSchedule({...p,first_renewal_days:null},237),'$2.37 every 5 days')
})

test('annual VIP daily equivalent follows actual annual initial amount; checkout still uses full amount', () => {
 const p={kind:'TIME',checkout_type:'SUBSCRIPTION',billing_interval:'year',interval_count:1,price_minor:19999,initial_price_minor:19999,currency:'USD'}
 assert.equal(vipDisplayPrice(p),'$0.55/day')
 assert.equal(displayPrice(p),'$199.99')
 assert.equal(initialPrice(p),19999)
 assert.equal(vipDisplayPrice({...p,initial_price_minor:9999}),'$0.27/day')
 assert.equal(renewalSchedule(p),'$199.99 every 1 year')
})

test('legacy weekly and monthly VIP use their own daily rates while FULL and checkout show the full charge', () => {
 const p={kind:'TIME',checkout_type:'SUBSCRIPTION',billing_interval:'year',interval_count:1,price_minor:19999,currency:'USD'}
 for (const [interval, price, daily, full] of [['month',4999,'$1.67/day','$49.99'],['week',2999,'$4.28/day','$29.99']]) {
   const plan={...p,billing_interval:interval,price_minor:price}
   assert.equal(vipDisplayPrice(plan),daily)
   assert.equal(planPriceDisplay({...plan,price_display_mode:'AUTO'}),daily)
   assert.equal(planPriceDisplay({...plan,price_display_mode:'FULL'}),full)
   assert.equal(displayPrice(plan),full)
   assert.equal(initialPrice(plan),price)
 }
 assert.equal(vipDisplayPrice({...p,billing_interval:'day',interval_count:7,first_renewal_days:3,second_renewal_days:7}),'$199.99')
 assert.equal(vipDisplayPrice({...p,first_renewal_days:3,second_renewal_days:7}),'$199.99')
 assert.equal(vipDisplayPrice({...p,checkout_type:'ONE_TIME'}),'$199.99')
})

test('fixed VIP access retains year/month/week offers independently of staged charge cadence', () => {
 const p={kind:'TIME',vip_entitlement_mode:'FIXED_DURATION',checkout_type:'SUBSCRIPTION',billing_interval:'day',interval_count:7,first_renewal_days:3,second_renewal_days:7,currency:'USD'}
 for(const [hours,price,label,display,full] of [[8760,19999,'Yearly','$0.55/day','$199.99'],[720,4999,'Monthly','$1.67/day','$49.99'],[168,2999,'Weekly','$4.28/day','$29.99']]) {
   const plan={...p,duration_hours:hours,initial_price_minor:price,price_minor:237}
   assert.equal(displayPrice(plan),full)
   assert.equal(planPriceDisplay({...plan,price_display_mode:'FULL'}),full)
   assert.equal(planPriceDisplay({...plan,price_display_mode:'DAILY'}),display)
   assert.equal(vipLabel(plan),label);assert.equal(vipDisplayPrice(plan),display)
   assert.equal(initialPrice(plan),price);assert.equal(renewalSchedule(plan),'$2.37 after 3 days, again 7 days later, then every 7 days')
   assert.equal(vipLabel({...plan,first_renewal_days:5,interval_count:11}),label)
   assert.equal(vipDisplayPrice({...plan,first_renewal_days:5,interval_count:11}),display)
 }
 assert.equal(vipLabel({...p,vip_entitlement_mode:'BILLING_PERIOD',duration_hours:8760}),'7 days')
 assert.equal(vipDisplayPrice({...p,vip_entitlement_mode:'BILLING_PERIOD',duration_hours:8760,price_minor:19999}),'$199.99')
})
