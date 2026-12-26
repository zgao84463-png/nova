// Real Stripe sandbox rendering only. No card is entered and confirm() is never called.
const {chromium}=require(process.env.PLAYWRIGHT_MODULE||'playwright')
const {execFileSync}=require('node:child_process'),fs=require('node:fs'),path=require('node:path'),assert=require('node:assert/strict')
const root=path.resolve(__dirname,'../..'),output=process.env.WALLET_OUTPUT_DIR||path.join(root,'deploy/stripe-site-authorization')
const secretFile=path.join(root,'deployment-private/stripe-test-secret.dpapi')
const publishable=fs.readFileSync(path.join(root,'deployment-private/stripe-test-publishable.txt'),'utf8').trim()
const secret=execFileSync(process.env.PWSH_EXE||'pwsh',['-NoProfile','-Command',"[System.Net.NetworkCredential]::new('',(ConvertTo-SecureString ([IO.File]::ReadAllText('"+secretFile+"')))).Password"],{encoding:'utf8'}).trim()
assert.ok(secret.startsWith('sk_test_')&&publishable.startsWith('pk_test_'),'Sandbox credentials required')
const stripe=async(method,resource,fields={})=>{
 const r=await fetch('https://api.stripe.com/v1/'+resource,{method,headers:{Authorization:'Bearer '+secret,'Stripe-Version':'2025-06-30.basil','Content-Type':'application/x-www-form-urlencoded'},body:new URLSearchParams(fields)})
 const value=await r.json();if(!r.ok)throw new Error(value.error?.message||'Stripe sandbox request failed');assert.equal(value.livemode,false,'Sandbox environment required');return value
}
async function main(){
 let session,browser,result
 fs.mkdirSync(output,{recursive:true})
 try{
  session=await stripe('POST','checkout/sessions',{'ui_mode':'custom','locale':'en','mode':'subscription','customer_email':'stripe-display@example.com','return_url':'http://localhost:5194/tests/stripe-display-only.html','payment_method_types[0]':'card','line_items[0][price_data][currency]':'usd','line_items[0][price_data][unit_amount]':'499','line_items[0][price_data][product_data][name]':'NOVA sandbox display only','line_items[0][price_data][recurring][interval]':'day','line_items[0][price_data][recurring][interval_count]':'3','line_items[0][quantity]':'1','wallet_options[link][display]':'never'})
  assert.ok(session.client_secret.startsWith('cs_test_'))
  browser=await chromium.launch({channel:'chrome',headless:true});const page=await browser.newPage({viewport:{width:390,height:844}}),errors=[];page.on('pageerror',e=>errors.push(e.message))
  await page.addInitScript(checkoutPreview=>window.checkoutPreview=checkoutPreview,{displayOnly:true,checkout:{action:'stripe_elements',publishableKey:publishable,clientSecret:session.client_secret,email:'stripe-display@example.com',test:true,emailLocked:false},order:{id:'sandbox-authorization-display',checkout_type:'SUBSCRIPTION',price_minor:499,renewal_price_minor:499,currency:'USD',billing_interval:'day',interval_count:3}})
  await page.goto('http://127.0.0.1:5194/tests/stripe-display-only.html')
  await page.waitForFunction(()=>document.querySelector('.stripe-checkout-form .billing-primary')?.disabled===false,{},{timeout:60000})
  let cardFrame
  for(const frame of page.frames())if(await frame.locator('input[name="number"]').count()){cardFrame=frame;break}
  assert.ok(cardFrame,'Real Stripe card iframe required')
  const cardText=await cardFrame.locator('body').innerText()
  assert.doesNotMatch(cardText,/By subscribing, you authorize|until you cancel/i)
  assert.equal(await page.locator('.stripe-subscription-authorization').count(), 0)
  assert.doesNotMatch(await page.locator('.stripe-checkout-form').innerText(), /Auto-renewal:/i)
  assert.equal(await page.locator('#app').getAttribute('inert'),'')
  assert.deepEqual(errors,[]);await page.screenshot({path:path.join(output,'real-stripe-site-authorization-mobile.png'),fullPage:true})
  result={passed:1,realStripeSandboxRendered:true,nativeSubscriptionSentenceAbsent:true,siteRenewalNoticeAbsent:true,hostedCardFields:['number','expiry','cvc'],realChargePerformed:false}
 }finally{
  try{if(session){const expired=await stripe('POST','checkout/sessions/'+session.id+'/expire');assert.equal(expired.status,'expired');if(result)result.testSessionExpired=true}}finally{await browser?.close()}
 }
 fs.writeFileSync(path.join(output,'sandbox-display-verification.json'),JSON.stringify(result,null,2));console.log(JSON.stringify(result,null,2))
}
main().catch(e=>{console.error(String(e).replace(/(?:sk_test_|whsec_|cs_test_)[A-Za-z0-9_]+/g,'[REDACTED]'));process.exitCode=1})
