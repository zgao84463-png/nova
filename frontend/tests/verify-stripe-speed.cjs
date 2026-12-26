// Controlled slow-network fixtures only; no production API or real payment.
const {chromium}=require(process.env.PLAYWRIGHT_MODULE||'playwright')
const assert=require('node:assert/strict'),fs=require('node:fs'),path=require('node:path')
const output=process.env.WALLET_OUTPUT_DIR||path.resolve(__dirname,'../../deploy/stripe-payment-speed')
const script=`window.loadingProbe.scriptLoaded=true;window.Stripe=()=>{window.loadingProbe.stripeConstructors=(window.loadingProbe.stripeConstructors||0)+1;return {initCheckout:async()=>{const p=window.loadingProbe;p.initCalls++;return {
createPaymentElement:()=>{const h={};return {on:(n,f)=>h[n]=f,mount:el=>{p.cardMountVisible=el.getBoundingClientRect().height>0&&el.checkVisibility();el.textContent='Secure card form';p.cardReady=()=>h.ready();p.cardError=()=>h.loaderror();if(!p.holdCard)setTimeout(p.cardReady,10)},destroy:()=>p.cardDestroyed=(p.cardDestroyed||0)+1}},
createExpressCheckoutElement:()=>{const h={};return {on:(n,f)=>h[n]=f,mount:()=>setTimeout(()=>{p.walletReady=true;h.ready({availablePaymentMethods:{googlePay:true}})},10),destroy(){}}},
updateEmail:async()=>({}),confirm:async()=>{p.confirmations++;return {}},destroy:()=>p.destroyed++}}}}`
async function main(){
 const browser=await chromium.launch({channel:'chrome',headless:true}),checks=[],errors=[]
 try{
  const page=await browser.newPage({viewport:{width:390,height:844},reducedMotion:'reduce'});let scriptRequests=0
  page.on('pageerror',e=>errors.push(e.message))
  await page.addInitScript(()=>window.loadingProbe={checkoutRequests:0,confirmations:0,initCalls:0,destroyed:0,holdCard:true})
  await page.route('https://js.stripe.com/basil/stripe.js',async route=>{scriptRequests++;await route.fulfill({contentType:'text/javascript',body:script})})
  let billingApiCalls=0
  await page.route('**/api/**',route=>{
   const url=new URL(route.request().url());if(url.pathname.startsWith('/api/billing/'))billingApiCalls++
   const data=url.pathname==='/api/home'?{items:[],sections:[],featured:[]}:url.pathname==='/api/auth/csrf'?{token:'fixture'}:{items:[],authenticated:false}
   return route.fulfill({json:{code:0,data}})
  })
  await page.goto('http://127.0.0.1:5194/');await page.waitForFunction(()=>window.loadingProbe.scriptLoaded)
  assert.equal(scriptRequests,1);assert.equal(billingApiCalls,0);assert.equal(await page.locator('.billing-modal').count(),0)
  checks.push('Public browsing starts one nonblocking Stripe SDK load before offers, without creating orders or sessions')
  const open=async()=>{await page.goto('http://127.0.0.1:5194/tests/stripe-checkout-loading.html');await page.locator('.campaign-price').first().waitFor();await page.waitForFunction(()=>window.loadingProbe.scriptLoaded)}
  const ready=()=>page.waitForFunction(()=>document.querySelector('.stripe-checkout-form .billing-primary')?.disabled===false)
  await open();await page.waitForFunction(()=>window.loadingProbe.stripeConstructors===1)
  assert.deepEqual(await page.evaluate(()=>[window.loadingProbe.orderAttempts.length,window.loadingProbe.checkoutRequests,window.loadingProbe.initCalls]),[0,0,0])
  checks.push('Browsing offers warms the Stripe client before making any order or session request')
  await page.evaluate(()=>window.loadingProbe.holdCheckout=true);await page.locator('.campaign-price').first().click()
  await page.locator('.billing-payment-loading').waitFor();assert.equal(await page.locator('.billing-payment-loading input').count(),0)
  assert.equal(await page.locator('.billing-payment-loading').evaluate(el=>el.getBoundingClientRect().height>350),true)
  await page.screenshot({path:path.join(output,'payment-immediate-skeleton-mobile.png'),fullPage:true}).catch(e=>{fs.mkdirSync(output,{recursive:true});throw e})
  checks.push('A non-editable payment skeleton is visible immediately while the checkout API is still pending')
  await page.waitForFunction(()=>typeof window.loadingProbe.releaseCheckout==='function');await page.evaluate(()=>window.loadingProbe.releaseCheckout())
  await page.waitForFunction(()=>window.loadingProbe.walletReady)
  assert.equal(await page.evaluate(()=>window.loadingProbe.cardMountVisible),true)
  await page.locator('.stripe-card-skeleton').waitFor();assert.equal(await page.locator('.stripe-checkout-form .billing-primary').isDisabled(),true)
  assert.equal(await page.locator('.stripe-card-skeleton .payment-skeleton-heading').evaluate(el=>getComputedStyle(el).animationName),'none')
  checks.push('Stripe mounts in layout behind the skeleton; wallet readiness cannot enable an unready card; reduced motion is respected')
  await page.evaluate(()=>window.loadingProbe.cardReady());await ready();await page.locator('.stripe-card-skeleton').waitFor({state:'detached'})
  await page.getByRole('button',{name:'Back to offers',exact:true}).click();await page.locator('.campaign-price').first().click();await ready()
  assert.deepEqual(await page.evaluate(()=>({init:window.loadingProbe.initCalls,checkout:window.loadingProbe.checkoutRequests,orders:window.loadingProbe.orderAttempts.length,confirmations:window.loadingProbe.confirmations})),{init:1,checkout:1,orders:1,confirmations:0})
  checks.push('Returning to the same package reuses the ready card form immediately without API requests, Stripe initialization, or charging')
  await open();await page.locator('.campaign-price').first().click();await page.waitForFunction(()=>typeof window.loadingProbe.cardError==='function');await page.evaluate(()=>window.loadingProbe.cardError())
  await page.getByRole('alert').filter({hasText:'Unable to load the secure payment form'}).waitFor();await page.getByRole('button',{name:'Try again',exact:true}).click()
  await page.waitForFunction(()=>window.loadingProbe.initCalls===2);await page.evaluate(()=>window.loadingProbe.cardReady());await ready()
  assert.deepEqual(await page.evaluate(()=>({checkout:window.loadingProbe.checkoutRequests,orders:window.loadingProbe.orderAttempts.length,destroyed:window.loadingProbe.destroyed,confirmations:window.loadingProbe.confirmations})),{checkout:1,orders:1,destroyed:1,confirmations:0})
  checks.push('Failed card loading retries with the same order and session while disposing the failed form, without charging')
  await page.evaluate(()=>window.testApp.unmount());assert.equal(await page.evaluate(()=>window.loadingProbe.destroyed),2)
  checks.push('Unmount releases the reused and retried Stripe resources')
  await open();await page.locator('.campaign-price').first().click();await page.waitForFunction(()=>typeof window.loadingProbe.cardReady==='function');await page.getByRole('button',{name:'Back to offers',exact:true}).click()
  assert.equal(await page.locator('.stripe-checkout-form').count(),0);await page.evaluate(()=>window.loadingProbe.holdCard=false);await page.locator('.campaign-price').first().click();await ready()
  assert.deepEqual(await page.evaluate(()=>({checkout:window.loadingProbe.checkoutRequests,orders:window.loadingProbe.orderAttempts.length,init:window.loadingProbe.initCalls,destroyed:window.loadingProbe.destroyed})),{checkout:1,orders:1,init:2,destroyed:1})
  checks.push('Closing a still-loading form safely disposes it and reopening retries the existing unpaid session')
  assert.deepEqual(errors,[]);fs.mkdirSync(output,{recursive:true});fs.writeFileSync(path.join(output,'speed-verification.json'),JSON.stringify({passed:checks.length,checks,realChargePerformed:false},null,2));console.log(JSON.stringify({passed:checks.length,checks},null,2))
 }finally{await browser.close()}
}
fs.mkdirSync(output,{recursive:true});main().catch(e=>{console.error(e);process.exitCode=1})
