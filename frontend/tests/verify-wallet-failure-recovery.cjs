// Actual Vue component with Stripe state guards. No requests leave the local test server.
const {chromium}=require('C:/Users/17425/.cache/codex-runtimes/codex-primary-runtime/dependencies/node/node_modules/playwright')
const assert=require('node:assert/strict'),fs=require('node:fs'),path=require('node:path')
const output=path.resolve(__dirname,'../../deploy/payment-flow-fix-20261203')
async function main(){
 const browser=await chromium.launch({channel:'chrome',headless:true}),checks=[],errors=[]
 try{
  const page=await browser.newPage({viewport:{width:390,height:844}})
  page.on('pageerror',e=>errors.push(e.message))
  await page.route('https://**/*',r=>r.abort())
  await page.addInitScript(()=>{
   window.probes={status:'PENDING',confirmations:0,manualFailures:0,verifications:0,reports:0,paid:0,mode:'decline',handlers:{},busy:[]}
   window.Stripe=()=>({initCheckout:async()=>({
    updateEmail:async()=>window.probes.mode==='email'||window.probes.mode==='email-callback-throws'?{type:'error',error:{code:'invalid_email',message:'Enter a valid email address.'}}:{type:'success'},
    createPaymentElement:()=>{const h={};return{on:(n,f)=>h[n]=f,mount:el=>{el.innerHTML='<input id="card-input" value="preserved">';queueMicrotask(()=>h.ready())},destroy(){}}},
    createExpressCheckoutElement:()=>({on:(n,f)=>window.probes.handlers[n]=f,mount:()=>queueMicrotask(()=>window.probes.handlers.ready({availablePaymentMethods:{googlePay:true}})),destroy(){}}),
    confirm:async options=>{
     window.probes.confirmations++;if(options?.expressCheckoutConfirmEvent)options.expressCheckoutConfirmEvent.consumed=true
     if(window.probes.mode==='network')throw Object.assign(Error('Connection interrupted'),{code:'api_connection_error'})
     if(window.probes.mode==='decline')return{type:'error',error:{code:'card_declined',decline_code:'insufficient_funds',message:'Your card has insufficient funds.'}}
     return{type:'success'}
    },destroy(){}
   })})
  })
  await page.route('**/wallet-recovery-fixture',r=>r.fulfill({contentType:'text/html',body:`<html><body style="background:#101010;color:white"><div id="app"></div><script type="module">
import {createApp,h} from '/node_modules/.vite/deps/vue.js';import Checkout from '/src/StripeCheckout.vue';import '/src/billing.css';
createApp({render:()=>h(Checkout,{checkout:{clientSecret:'fixture',publishableKey:'pk_test_fixture',emailLocked:false,email:'viewer@example.test'},order:{id:'fixture',checkout_type:'ONE_TIME',price_minor:499,currency:'USD'},api:async path=>{if(path.endsWith('/failures')){probes.reports++;return {}};if(path.endsWith('/pay')){probes.verifications++;return{status:probes.status,mode:'stripe_test'}};throw Error('Unexpected API')},onPaid:()=>probes.paid++,onBusy:value=>probes.busy.push(value)})}).mount('#app')
window.walletEvent=()=>({consumed:false,paymentFailed(){probes.manualFailures++;if(this.consumed||probes.mode==='email-callback-throws')throw Error('Unexpected call to paymentFailed()')}})
</script></body></html>`}))
  await page.goto('http://127.0.0.1:5179/wallet-recovery-fixture')
  await page.waitForFunction(()=>!document.querySelector('button[type=submit]')?.disabled&&window.probes.handlers.confirm)
  const submit=()=>page.evaluate(()=>probes.handlers.confirm(walletEvent()))
  await submit();await page.locator('dialog[open]').waitFor()
  assert.equal(await page.evaluate(()=>probes.manualFailures),0);assert.equal(await page.evaluate(()=>probes.reports),1)
  assert.equal(await page.evaluate(()=>probes.verifications),0);checks.push('SDK-owned decline opens recovery dialog without a second failure callback or false payment verification')
  await submit();assert.equal(await page.evaluate(()=>probes.confirmations),1);checks.push('Failure dialog prevents duplicate wallet submission')
  await page.getByRole('button',{name:'Try another card',exact:true}).click()
  assert.equal(await page.locator('#card-input').inputValue(),'preserved');checks.push('Recovery retains the original checkout and card form')
  await page.evaluate(()=>probes.mode='email');await submit()
  assert.equal(await page.evaluate(()=>probes.manualFailures),1);assert.equal(await page.evaluate(()=>probes.confirmations),1)
  await page.getByRole('alert').filter({hasText:'Enter a valid email address.'}).waitFor();checks.push('Pre-confirm email failure completes the wallet event once and never submits a payment')
  await page.evaluate(()=>probes.mode='email-callback-throws');await submit()
  await page.getByRole('alert').filter({hasText:'Enter a valid email address.'}).waitFor();assert.equal(await page.evaluate(()=>probes.manualFailures),2);checks.push('A wallet failure callback error cannot replace the original validation error')
  await page.evaluate(()=>probes.mode='network');await submit()
  assert.equal(await page.evaluate(()=>probes.manualFailures),2);assert.equal(await page.locator('dialog[open]').count(),0)
  await page.getByRole('alert').filter({hasText:'Connection interrupted'}).waitFor();checks.push('Network failure after handoff never repeats the SDK callback or claims a card decline')
  await page.evaluate(()=>probes.mode='pending');await submit()
  assert.equal(await page.evaluate(()=>probes.verifications),1);assert.equal(await page.evaluate(()=>probes.paid),0)
  assert.equal(await page.getByRole('button',{name:'Pay',exact:true}).isDisabled(),true);checks.push('Pending payment locks another submission until server confirmation')
  await page.evaluate(()=>probes.status='PAID');await page.getByRole('button',{name:'Check payment status',exact:true}).click()
  assert.equal(await page.evaluate(()=>probes.paid),1);checks.push('Only a PAID response grants frontend success')
  assert.deepEqual(errors,[]);checks.push('No unhandled promise or browser error across recovery scenarios')
  await page.goto('http://127.0.0.1:5179/tests/payment-retry.html')
  await page.waitForFunction(()=>['passed','failed'].includes(window.probe?.status))
  const existing=await page.evaluate(()=>({status:probe.status,error:probe.error,checks:probe.checks}))
  assert.equal(existing.status,'passed',existing.error);checks.push(...existing.checks)
  const result={passed:true,count:checks.length,checks,realOrders:0,realCharges:0}
  fs.writeFileSync(path.join(output,'browser-result.json'),JSON.stringify(result,null,2));console.log(JSON.stringify(result))
 }finally{await browser.close()}
}
main().catch(e=>{console.error(e);process.exitCode=1})
