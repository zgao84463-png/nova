// Real Stripe sandbox + isolated local DB. Never uses production user accounts or live keys.
const {chromium}=require(process.env.PLAYWRIGHT_MODULE||'playwright')
const {execFileSync}=require('node:child_process'),fs=require('node:fs'),path=require('node:path'),assert=require('node:assert/strict')
const root=path.resolve(__dirname,'../..'),out=path.join(root,'deploy/phased-renewal-update');fs.mkdirSync(out,{recursive:true})
const secret=execFileSync(process.env.PWSH_EXE || 'pwsh',['-NoProfile','-Command',"[System.Net.NetworkCredential]::new('',(ConvertTo-SecureString ([IO.File]::ReadAllText('"+path.join(root,'deployment-private/stripe-test-secret.dpapi')+"')))).Password"],{encoding:'utf8'}).trim()
assert.ok(secret.startsWith('sk_test_'))
const stripe=async(method,resource,fields={})=>{const r=await fetch('https://api.stripe.com/v1/'+resource,{method,headers:{Authorization:'Bearer '+secret,'Stripe-Version':'2025-06-30.basil','Content-Type':'application/x-www-form-urlencoded'},...(method!=='GET'?{body:new URLSearchParams(fields)}:{})});const body=await r.json();if(!r.ok)throw new Error(body.error?.message||'Stripe test API failed');return body}
const sql=q=>execFileSync('C:/Program Files/MySQL/MySQL Server 8.0/bin/mysql.exe',['-uroot','-N','-s','nova_stripe_sandbox_e2e','-e',q],{encoding:'utf8',env:{...process.env,MYSQL_PWD:'123456'}}).trim()
const checks=[];const first=Number(process.env.TEST_INITIAL_MINOR||100),repeat=237;const kind=process.env.TEST_PLAN_KIND||'COINS',early=process.env.TEST_EARLY_CANCEL==='true';const scenario=kind.toLowerCase()+'-'+(first<repeat?'lower':'higher')
async function main(){
 const browser=await chromium.launch({channel:'chrome',headless:true});let customer,clock,subId
 const context=await browser.newContext({viewport:{width:390,height:844}}),page=await context.newPage()
 try{
  const api=async(route,method='GET',body)=>{
   const csrf=(await (await context.request.get('http://127.0.0.1:4174/api/auth/csrf')).json()).data.token
   const r=await context.request.fetch('http://127.0.0.1:4174'+route,{method,headers:{'X-XSRF-TOKEN':csrf},...(body?{data:body}:{})});const value=await r.json()
   if(!r.ok()||value.code!==0)throw new Error(route+': '+(value.message||value.msg||r.status()));return value.data
  }
  await api('/api/admin/login','POST',{username:'admin',password:'123456'})
  const pid='stripe-sandbox-'+Date.now()
  await api('/api/admin/billing/products/'+pid,'PUT',{title:'Sandbox phased '+kind+' plan',kind,priceMinor:repeat,initialPriceMinor:first,coins:kind==='COINS'?700:0,bonusCoins:kind==='COINS'?100:0,durationHours:0,enabled:true,offerOnly:false,displayStage:kind==='TIME'?'GIFT':'PRIMARY',sortOrder:0,checkoutType:'SUBSCRIPTION',billingInterval:'day',intervalCount:5,firstRenewalDays:3,secondRenewalDays:7})
  const email='stripe-e2e-'+Date.now()+'@example.com';await api('/api/auth/login','POST',{email})
  const subject=sql("SELECT subject FROM nova_user WHERE email='"+email+"'");assert.ok(/^[\w:-]+$/.test(subject))
  clock=await stripe('POST','test_helpers/test_clocks',{frozen_time:String(Math.floor(Date.now()/1000)),name:'NOVA custom subscription isolated E2E'})
  customer=await stripe('POST','customers',{email,test_clock:clock.id,'metadata[origin]':'nova-local-stripe-test'})
  sql("INSERT INTO nova_stripe_customer(subject,environment,customer_id) VALUES ('"+subject+"','test','"+customer.id+"')")
  await page.goto('http://127.0.0.1:4174/',{waitUntil:'networkidle'});await page.locator('.billing-wallet-button').click()
  if(kind==='TIME')await page.getByRole('button',{name:'Close',exact:true}).click();await page.locator('[data-product-id="'+pid+'"]').click()
  await page.locator('.billing-checkout-summary').waitFor()
  assert.ok((await page.locator('.billing-disclosure').allTextContents()).join(' ').includes('$'+(first/100).toFixed(2)+' charged today, then $2.37 after 3 days, again 7 days later, then every 5 days'));checks.push('Day-zero charge, day-three renewal, seven-day next gap and five-day fixed cycle disclosed')
  await page.getByRole('button',{name:/Continue to payment/}).click()
  await page.locator('.stripe-checkout-form').waitFor();if(await page.locator('.stripe-checkout-form input[type="email"]').isEditable())await page.locator('.stripe-checkout-form input[type="email"]').fill(email)
  await page.screenshot({path:path.join(out,'stripe-sandbox-form-'+scenario+'-mobile.png'),fullPage:true})
  // Stripe owns all card fields inside a cross-origin iframe.
  let cardFrame
  for(let attempt=0;attempt<40;attempt++){
   for(const frame of page.frames())if(await frame.locator('input[name="number"]').count()){cardFrame=frame;break}
   if(cardFrame)break
   const error=await page.locator('.stripe-checkout-form .billing-error').textContent().catch(()=>null);if(error)throw new Error(error)
   await page.waitForTimeout(500)
  }
  assert.ok(cardFrame,'Stripe Payment Element card frame mounted');checks.push('Real Stripe sandbox Payment Element initialized')
  await cardFrame.locator('input[name="number"]').fill('4242424242424242');await cardFrame.locator('input[name="expiry"]').fill('1230');await cardFrame.locator('input[name="cvc"]').fill('123')
  const postcode=cardFrame.locator('input[name="postalCode"]');if(await postcode.count())await postcode.fill('94107')
  await page.getByRole('button',{name:'Pay $'+(first/100).toFixed(2)+' & subscribe',exact:true}).click()
  await page.waitForTimeout(7000)
  const row=sql("SELECT id,status FROM nova_payment_order WHERE subject='"+subject+"' AND product_id='"+pid+"' ORDER BY created_at DESC LIMIT 1").split('\t');assert.ok(row[0])
  const paid=await api('/api/billing/orders/'+row[0]+'/pay','POST');assert.equal(paid.status,'PAID');checks.push('Test card confirmed and server verified exact paid invoice')
  assert.equal(paid.price_minor,first);assert.equal(paid.renewal_price_minor,repeat);const firstInvoice=await stripe('GET','invoices/'+sql("SELECT provider_ref FROM nova_payment_order WHERE id='"+row[0]+"'"));assert.equal(firstInvoice.amount_paid,first);checks.push('Real Stripe initial invoice matches separately configured first charge');const wallet=await api('/api/billing/account');assert.equal(wallet.coins,kind==='COINS'?700:0);if(kind==='TIME')assert.equal(wallet.subscribed,true);await api('/api/billing/orders/'+row[0]+'/pay','POST');assert.equal((await api('/api/billing/account')).coins,kind==='COINS'?700:0);checks.push('Initial paid entitlement is granted exactly once')
  let subscriptions=await api('/api/billing/subscriptions');assert.equal(subscriptions.items.length,1);subId=subscriptions.items[0].id
  const sub=await stripe('GET','subscriptions/'+subId);assert.equal(sub.items.data[0].price.recurring.interval,'day');assert.equal(sub.items.data[0].price.recurring.interval_count,3);assert.equal(sub.items.data[0].price.unit_amount,repeat);checks.push('Stripe subscription matches the backend custom amount and period')
  assert.ok(sub.schedule);const schedule=await stripe('GET','subscription_schedules/'+sub.schedule);assert.equal(schedule.end_behavior,'release');assert.equal(schedule.phases.length,3);let boundary=sub.start_date;for(const [i,days] of [3,7,5].entries()){assert.equal(schedule.phases[i].start_date,boundary);boundary+=days*86400;assert.equal(schedule.phases[i].end_date,boundary)}checks.push('Stripe owns an exact three-phase schedule that releases into the final repeating price')
  const signingSecret=execFileSync(process.env.PWSH_EXE || 'pwsh',['-NoProfile','-Command',"[System.Net.NetworkCredential]::new('',(ConvertTo-SecureString ([IO.File]::ReadAllText('"+path.join(root,'deployment-private/stripe-webhook-secret.dpapi')+"')))).Password"],{encoding:'utf8'}).trim()
  const crypto=require('node:crypto');let paidCount=1
  for(const [day,period] of (early?[[3,7]]:[[3,7],[10,5],[15,5],[20,5]])){
   await stripe('POST','test_helpers/test_clocks/'+clock.id+'/advance',{frozen_time:String(clock.frozen_time+day*86400+100)})
   for(let i=0;i<60;i++){const c=await stripe('GET','test_helpers/test_clocks/'+clock.id);if(c.status==='ready')break;await page.waitForTimeout(1000)}
   const renewed=await stripe('GET','subscriptions/'+subId);let latest=await stripe('GET','invoices/'+renewed.latest_invoice)
   if(latest.status==='draft')latest=await stripe('POST','invoices/'+latest.id+'/finalize',{})
   if(latest.status==='open')latest=await stripe('POST','invoices/'+latest.id+'/pay',{})
   const signedInvoice=await stripe('GET','invoices/'+latest.id);assert.ok(['subscription_cycle','subscription_update'].includes(signedInvoice.billing_reason));assert.equal(signedInvoice.status,'paid');assert.equal(signedInvoice.amount_paid,repeat)
   assert.equal(renewed.items.data[0].price.recurring.interval_count,period)
   const line=signedInvoice.lines.data[0];assert.equal(line.period.start,sub.start_date+day*86400);assert.equal(line.period.end,line.period.start+period*86400)
   const body=JSON.stringify({id:'evt_LocalPhase'+day+Date.now(),type:'invoice.paid',livemode:false,data:{object:signedInvoice}}),t=Math.floor(Date.now()/1000),signature='t='+t+',v1='+crypto.createHmac('sha256',signingSecret).update(t+'.'+body).digest('hex')
   for(let i=0;i<2;i++){const r=await context.request.post('http://127.0.0.1:4174/api/billing/stripe/webhook',{data:body,headers:{'Content-Type':'application/json','Stripe-Signature':signature}});assert.equal(r.status(),200,await r.text())}
   paidCount++;assert.equal((await api('/api/billing/account')).coins,kind==='COINS'?paidCount*700:0)
   assert.equal(Number(sql("SELECT COUNT(*) FROM nova_payment_order WHERE subject='"+subject+"' AND charge_type='RENEWAL' AND price_minor=237")),paidCount-1)
   if(kind==='TIME')assert.equal((await api('/api/billing/account')).subscribed,true)
   checks.push('Day '+day+' charges US$2.37 once and grants the correct '+period+'-day paid period');console.log('Verified sandbox phase day '+day)
  }
  if(!early){assert.equal((await stripe('GET','subscription_schedules/'+sub.schedule)).status,'released');checks.push('Final fixed cycle continues after Stripe releases the introductory schedule')}
  await api('/api/billing/subscriptions/'+subId+'/cancel','POST');assert.equal((await stripe('GET','subscriptions/'+subId)).cancel_at_period_end,true);if(early)assert.equal((await stripe('GET','subscription_schedules/'+sub.schedule)).status,'released');checks.push(early?'Owner cancellation releases an active schedule and stops all later phases at paid period end':'Owner cancellation stops renewal at period end')
  assert.equal(Number(sql("SELECT COUNT(*) FROM nova_ad_delivery d JOIN nova_ad_event e ON e.id=d.event_id WHERE e.subject='"+subject+"'")),0);checks.push('Sandbox activity produced no external pixel deliveries')
  fs.writeFileSync(path.join(out,'sandbox-'+scenario+'-verification.json'),JSON.stringify({passed:checks.length,checks,environment:'Stripe sandbox + isolated local database',initialAmountMinor:first,renewalAmountMinor:repeat,interval:'3 days, 7 days, then every 5 days',kind,actualCharge:false},null,2));console.log(JSON.stringify({passed:checks.length,checks},null,2))
 }catch(e){await page.screenshot({path:path.join(out,'stripe-sandbox-failure.png'),fullPage:true}).catch(()=>{});throw e}
 finally{if(subId)await stripe('DELETE','subscriptions/'+subId).catch(()=>{});if(customer)await stripe('DELETE','customers/'+customer.id).catch(()=>{});if(clock)await stripe('DELETE','test_helpers/test_clocks/'+clock.id).catch(()=>{});await browser.close()}
}
main().catch(e=>{console.error(String(e).replace(/(?:sk_test_|whsec_|cs_test_)[A-Za-z0-9_]+/g,'[REDACTED]'));process.exitCode=1})


