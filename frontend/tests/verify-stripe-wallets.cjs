// Local component fixture: no Stripe API, payment, or production account is used.
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || 'playwright')
const assert = require('node:assert/strict'), path = require('node:path'), fs = require('node:fs')
async function main() {
  const browser = await chromium.launch({channel:'chrome',headless:true})
  const output = path.resolve(process.env.WALLET_OUTPUT_DIR || path.resolve(__dirname,'../../deploy/stripe-wallet-update'));fs.mkdirSync(output,{recursive:true})
  const page = await browser.newPage({viewport:{width:390,height:844},locale:'zh-CN'})
  const checks = [], errors = [];page.on('pageerror', e => errors.push(e.message))
  async function open(eligible, failWallet = false) {
    await page.addInitScript(({eligible,failWallet}) => {
      window.probes = {verifications:0,paid:0,busy:[],confirmations:[],status:'PENDING',fail:false,handlers:{},destroyed:[]}
      window.Stripe = (key, options) => {
        window.probes.locale = options.locale
        return { initCheckout:async () => ({
          updateEmail:async () => window.probes.fail ? {type:'error',error:{message:'Enter a valid email address.'}} : {type:'success'},
          confirm:async value => { window.probes.confirmations.push(value || {});return {type:'success'} },
          createPaymentElement:() => {let onReady;return {on:(name,callback)=>{if(name==='ready')onReady=callback},mount:node => {node.textContent='Secure card form';setTimeout(()=>onReady(),10)},destroy:() => window.probes.destroyed.push('card')}},
          createExpressCheckoutElement:options => {
            window.probes.walletOptions = options
            if(failWallet) throw new Error('Wallet unavailable')
            return {on:(name,handler) => window.probes.handlers[name]=handler,
              mount:node => { window.probes.walletMountVisible=getComputedStyle(node.parentElement).display!=='none';node.textContent='Apple Pay / Google Pay';setTimeout(()=>window.probes.handlers.ready({availablePaymentMethods:eligible === true ? {applePay:true,googlePay:true} : eligible || undefined}),20) },
              destroy:() => window.probes.destroyed.push('wallet')}
          },destroy:() => window.probes.destroyed.push('checkout')
        })}
      }
    }, {eligible,failWallet})
    await page.goto('http://127.0.0.1:5194/tests/stripe-wallet.html');await page.getByRole('button',{name:'Pay $4.99 & subscribe',exact:true}).waitFor()
  }
  try {
    await open(true)
    assert.equal(await page.evaluate(() => window.probes.locale),'en')
    assert.equal(await page.locator('form').getAttribute('lang'),'en')
    await page.getByText('Or pay with',{exact:true}).waitFor();checks.push('English form and eligible wallets displayed on a Chinese-locale browser')
    const layout=await page.evaluate(()=>{const card=document.querySelector('.stripe-payment-element').getBoundingClientRect(),pay=document.querySelector('.billing-primary').getBoundingClientRect(),wallet=document.querySelector('.stripe-wallet-buttons').getBoundingClientRect();return {cardBelowPay:card.bottom<=pay.top,walletBelowPay:wallet.top>=pay.bottom,overflow:document.documentElement.scrollWidth>innerWidth}})
    assert.equal(layout.cardBelowPay,true);assert.equal(layout.walletBelowPay,true);assert.equal(layout.overflow,false);checks.push('Card form comes first, with wallet buttons below the card payment button and no mobile overflow')
    assert.deepEqual(await page.evaluate(()=>window.probes.walletOptions.buttonTheme),{applePay:'black',googlePay:'black'});assert.deepEqual(await page.evaluate(()=>window.probes.walletOptions.buttonType),{applePay:'plain',googlePay:'plain'});checks.push('Apple Pay and Google Pay use compact native buttons matching the dark payment dialog')
    assert.equal(await page.evaluate(() => window.probes.walletMountVisible),true);checks.push('Wallet mounts in a visible container before asynchronous availability detection')
    assert.deepEqual(await page.evaluate(() => window.probes.walletOptions.paymentMethods),{applePay:'always',googlePay:'always',link:'never',amazonPay:'never',paypal:'never',klarna:'never'});checks.push('Supported browsers can offer wallet setup without a saved card; Link stays disabled')
    await page.evaluate(async () => {window.probes.walletEvent={expressPaymentType:'apple_pay',paymentFailed:() => window.probes.walletFailed=true};await window.probes.handlers.confirm(window.probes.walletEvent)})
    assert.equal(await page.evaluate(() => window.probes.confirmations[0].expressCheckoutConfirmEvent===window.probes.walletEvent),true)
    assert.equal(await page.evaluate(() => window.probes.verifications),1);assert.equal(await page.evaluate(() => window.probes.paid),0)
    await page.getByRole('alert').filter({hasText:'Payment is still processing'}).waitFor();checks.push('Wallet confirmation passes Stripe event; pending server response never grants access')
    assert.equal(await page.getByRole('button',{name:'Pay $4.99 & subscribe',exact:true}).isDisabled(),true)
    await page.evaluate(() => window.probes.status='PAID');await page.getByRole('button',{name:'Check payment status',exact:true}).click()
    assert.equal(await page.evaluate(() => window.probes.paid),1);checks.push('Only verified PAID server response emits payment success')
    await page.screenshot({path:path.join(output,'english-wallet-form-mobile.png'),fullPage:true})
    await open(true);await page.getByText('Or pay with',{exact:true}).waitFor()
    await page.evaluate(() => {window.probes.fail=true});await page.evaluate(async () => window.probes.handlers.confirm({paymentFailed:()=>window.probes.walletFailed=true}))
    assert.equal(await page.evaluate(() => window.probes.walletFailed),true)
    assert.equal(await page.evaluate(() => window.probes.confirmations.length),0);checks.push('Invalid email fails wallet confirmation without a payment attempt')
    await page.evaluate(() => window.testApp.unmount());assert.deepEqual(await page.evaluate(() => window.probes.destroyed),['wallet','card','checkout']);checks.push('Closing checkout destroys both Elements and the Checkout instance')
    await open({googlePay:true});await page.waitForFunction(()=>document.querySelector('.stripe-native-google'));assert.equal(await page.getByRole('button',{name:'Apple Pay',exact:true}).isDisabled(),true);assert.equal(await page.getByRole('button',{name:'Google Pay',exact:true}).count(),0);assert.equal(await page.locator('.stripe-wallet-options').innerText().then(t=>/not available|not supported|browser/i.test(t)),false);checks.push('Google Pay remains native while unavailable Apple Pay stays visible and disabled without explanatory text')
    await open({applePay:true});await page.waitForFunction(()=>!document.querySelector('.stripe-wallet-apple'));assert.equal(await page.getByRole('button',{name:'Google Pay',exact:true}).isDisabled(),true);checks.push('Apple Pay remains native while unavailable Google Pay stays visible and disabled')
    await open(false);await page.locator('.stripe-native-wallets').waitFor({state:'hidden'});assert.equal(await page.getByRole('button',{name:'Apple Pay',exact:true}).isDisabled(),true);assert.equal(await page.getByRole('button',{name:'Google Pay',exact:true}).isDisabled(),true)
    await page.getByRole('button',{name:'Pay $4.99 & subscribe',exact:true}).click();assert.equal(await page.evaluate(() => window.probes.confirmations.length),1);checks.push('Both unavailable wallets stay visible without an active payment action; card checkout remains usable')
    await open(false,true);await page.getByRole('button',{name:'Pay $4.99 & subscribe',exact:true}).click();assert.equal(await page.evaluate(() => window.probes.verifications),1);checks.push('Wallet initialization failure preserves card checkout')
    assert.deepEqual(errors,[]);fs.writeFileSync(path.join(output,'browser-verification.json'),JSON.stringify({passed:checks.length,checks,actualCharge:false},null,2));console.log(JSON.stringify({passed:checks.length,checks},null,2))
  } finally {await browser.close()}
}
main().catch(e=>{console.error(e);process.exitCode=1})
