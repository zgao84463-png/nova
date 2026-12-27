import test from 'node:test'
import assert from 'node:assert/strict'
import { planPriceDisplay } from '../src/plan-price-display.js'
import { displayPrice, vipDisplayPrice } from '../src/billing-price.js'
import { phasedRenewal } from '../src/billing-price.js'
import { billingPlacement } from '../src/billing-flow.js'
import { readFile } from 'node:fs/promises'
import vm from 'node:vm'
const quarterly = { kind:'TIME', price_minor:4999, initial_price_minor:4999, currency:'USD', duration_hours:2160, checkout_type:'SUBSCRIPTION', billing_interval:'month', interval_count:3, vip_entitlement_mode:'FIXED_DURATION' }
test('full mode always shows the actual initial amount', () => {
  for (const [hours,price] of [[168,999],[720,2999],[2160,4999]]) {
    const p={...quarterly,duration_hours:hours,price_minor:price,initial_price_minor:price,price_display_mode:'FULL'}
    assert.equal(planPriceDisplay(p),displayPrice(p))
  }
})
test('daily mode handles weekly, monthly and quarterly durations', () => {
  for (const [hours,price,text] of [[168,999,'$1.43/day'],[720,2999,'$1.00/day'],[2160,4999,'$0.56/day'],[168,499,'$0.71/day']])
    assert.equal(planPriceDisplay({...quarterly,duration_hours:hours,initial_price_minor:price,price_display_mode:'DAILY'}),text)
})
test('legacy mode preserves current display including quarterly full price', () => {
  for (const mode of [undefined,'AUTO']) for (const hours of [168,720,2160]) {
    const p={...quarterly,duration_hours:hours,price_display_mode:mode}
    assert.equal(planPriceDisplay(p),vipDisplayPrice(p))
  }
})
test('display uses initial amount and access duration, independently of renewal amount or frequency', () => {
  const p={...quarterly,price_display_mode:'DAILY',price_minor:29999,billing_interval:'day',interval_count:1,first_renewal_days:3,second_renewal_days:7}
  const before=structuredClone(p)
  assert.equal(planPriceDisplay(p),'$0.56/day');assert.deepEqual(p,before)
  assert.equal(displayPrice(p),'$49.99')
})
test('coin plans and invalid daily durations safely show full amount', () => {
  for (const hours of [0,-1,undefined,NaN,Infinity]) {
    const p={...quarterly,duration_hours:hours,price_display_mode:'DAILY'}
    assert.equal(planPriceDisplay(p),displayPrice(p))
  }
  const p={...quarterly,kind:'COINS',price_display_mode:'DAILY'}
  assert.equal(planPriceDisplay(p),displayPrice(p))
})
test('admin can edit each display mode and toggle availability without losing payment fields', async () => {
  const source=(await readFile(new URL('../src/AdminBilling.vue',import.meta.url),'utf8')).match(/<script setup>([\s\S]*?)<\/script>/)[1].replace(/^import .*$/gm,'')
  const payloads=[]
  const props={api:async(path,options)=>{if(options?.method==='PUT')payloads.push(JSON.parse(options.body));return []}}
  const c=vm.createContext({useAdminConfirm:()=>async()=>false,defineProps:()=>props,ref:value=>({value}),computed:get=>({get value(){return get()}}),watch(){},onMounted(){},usePagination:()=>({page:{value:1},size:{value:20}}),billingPlacement,phasedRenewal,planPriceDisplay})
  vm.runInContext(source+'\nglobalThis.adminTest={edit,save,toggle,form};',c)
  const product={...quarterly,id:'regular-quarter',enabled:true,sort_order:30,coins:0,display_stage:'PRIMARY',display_price_minor:55,display_price_unit:'day',price_display_style:'COIN'}
  for (const mode of ['FULL','DAILY','AUTO']) {
    c.adminTest.edit({...product,price_display_mode:mode})
    assert.equal(c.adminTest.form.value.priceDisplayMode,mode);assert.equal(c.adminTest.form.value.priceDisplayStyle,'COIN')
    await c.adminTest.save()
    const saved=payloads.at(-1)
    assert.equal(saved.priceDisplayMode,mode);assert.equal(saved.priceMinor,4999);assert.equal(saved.initialPriceMinor,4999)
    assert.equal(saved.billingInterval,'month');assert.equal(saved.intervalCount,3);assert.equal(saved.durationHours,2160)
    assert.equal(saved.firstRenewalDays,null);assert.equal(saved.secondRenewalDays,null)
    assert.equal(saved.priceDisplayStyle,'COIN');assert.equal(saved.displayPriceMinor,55);assert.equal(saved.displayPriceUnit,'day')
  }
  await c.adminTest.toggle({...product,price_display_mode:'DAILY'})
  assert.deepEqual(payloads.at(-1),{enabled:false},'下架仅提交状态，不发送旧套餐字段')
  c.adminTest.edit({...product,price_display_style:'STANDARD'});await c.adminTest.save()
  assert.equal(payloads.at(-1).priceDisplayStyle,'STANDARD')
  c.adminTest.edit({...product,price_display_style:undefined});assert.equal(c.adminTest.form.value.priceDisplayStyle,'STANDARD')
  c.adminTest.edit(null);assert.equal(c.adminTest.form.value.priceDisplayStyle,'STANDARD')
})

test('pricing failure, mismatched response and late responses never unlock stale form', async () => {
  const source=(await readFile(new URL('../src/AdminBilling.vue',import.meta.url),'utf8')).match(/<script setup>([\s\S]*?)<\/script>/)[1].replace(/^import .*$/gm,'')
  let reads=[],writes=[]
  const props={api(path,options) {
    if(options) { writes.push([path,JSON.parse(options.body)]);return Promise.resolve() }
    return new Promise((resolve,reject)=>reads.push({resolve,reject}))
  }}
  const c=vm.createContext({useAdminConfirm:()=>async()=>false,defineProps:()=>props,ref:value=>({value}),computed:get=>({get value(){return get()}}),watch(){},onMounted(){},usePagination:()=>({})})
  vm.runInContext(source+'\nglobalThis.page={loadPricing,savePricing,policy,selectedDrama,pricingReady};',c)
  const {selectedDrama,loadPricing,savePricing,policy,pricingReady}=c.page
  const a={dramaId:1,freeEpisodes:1,coinPrice:120}, b={dramaId:2,freeEpisodes:2,coinPrice:650}
  selectedDrama.value=1
  let task=loadPricing();reads.shift().reject(Error('no response'));await task;await savePricing()
  task=loadPricing();reads.shift().resolve(a);await task
  assert.equal(pricingReady.value,true)
  selectedDrama.value=2
  task=loadPricing();assert.equal(policy.value,null);reads.shift().reject(Error('no response'));await task;await savePricing()
  task=loadPricing();reads.shift().resolve(a);await task;await savePricing()
  assert.equal(writes.length,0)
  selectedDrama.value=1;const first=loadPricing()
  selectedDrama.value=2;const second=loadPricing()
  reads[1].resolve(b);await second;reads[0].resolve(a);await first;await savePricing()
  assert.deepEqual(writes,[['/api/admin/billing/pricing/2',b]])
})
test('new one-time plan has one amount, no renewal and a distinct edit intent',async()=>{
  const source=(await readFile(new URL('../src/AdminBilling.vue',import.meta.url),'utf8')).match(/<script setup>([\s\S]*?)<\/script>/)[1].replace(/^import .*$/gm,'')
  const writes=[]
  const props={api:async(path,options)=>{if(options)writes.push([path,JSON.parse(options.body)]);return []}}
  const c=vm.createContext({useAdminConfirm:()=>async()=>false,defineProps:()=>props,ref:value=>({value}),computed:get=>({get value(){return get()}}),watch(){},onMounted(){},usePagination:()=>({}),billingPlacement,phasedRenewal})
  vm.runInContext(source+'\nglobalThis.page={edit,save,form,products,error};',c)
  const {edit,save,form,products,error}=c.page
  edit(null)
  Object.assign(form.value,{id:'demo-1',title:'once',checkoutType:'ONE_TIME',initialPrice:'6.50',price:'',intervalCount:''})
  products.value=[{id:'demo-1',title:'original'}]
  await save()
  assert.match(error.value,/original/);assert.equal(writes.length,0)
  form.value.id='demo-2'
  await save()
  const [path,body]=writes[0]
  assert.doesNotMatch(path,/edit=true/)
  assert.equal(body.priceMinor,650);assert.equal(body.initialPriceMinor,650);assert.equal(body.intervalCount,0)
  assert.equal(body.firstRenewalDays,null);assert.equal(body.secondRenewalDays,null)
  edit(null);Object.assign(form.value,{checkoutType:'SUBSCRIPTION',intervalCount:''})
  await save();assert.equal(writes.length,1)
})
