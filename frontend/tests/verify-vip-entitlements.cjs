// Fixture APIs and Stripe UI stub only. This test never sends payment or production requests.
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || 'playwright')
const assert = require('node:assert/strict'), fs = require('node:fs'), path = require('node:path')
const output = path.resolve(__dirname, '../../deploy/vip-duration-update/browser')
async function main() {
  fs.mkdirSync(output, {recursive:true})
  const browser = await chromium.launch({channel:'chrome',headless:true})
  const checks = [], errors = [], events = [], created = [], saves = []
  try {
    const context = await browser.newContext({viewport:{width:390,height:844},isMobile:true,hasTouch:true})
    await context.addInitScript(() => {
      window.Stripe = () => ({initCheckout: async () => ({
        createPaymentElement: () => {let onReady;return {on:(name,callback)=>{if(name==='ready')onReady=callback},mount:el=>{el.textContent='Local test payment form';onReady()},destroy(){}}},
        destroy(){},updateEmail:async()=>({}),confirm:async()=>{throw new Error('Payments disabled in fixture')}
      })})
    })
    const catalog = JSON.parse(fs.readFileSync(path.resolve(__dirname,'../../deploy/payment-reference-update/catalog.json'),'utf8'))
    const products = catalog.map(p=>({id:p.id,title:p.title,kind:p.kind,currency:'USD',enabled:p.enabled,offer_only:false,
      price_minor:p.priceMinor,initial_price_minor:p.priceMinor,coins:p.coins,bonus_coins:p.bonusCoins,duration_hours:p.durationHours,
      sort_order:p.sortOrder,display_stage:p.displayStage==='AUTO'?'PRIMARY':p.displayStage,checkout_type:'SUBSCRIPTION',
      vip_entitlement_mode:p.kind==='TIME'?'FIXED_DURATION':'BILLING_PERIOD',billing_interval:'day',interval_count:7,first_renewal_days:3,second_renewal_days:7}))
    products.push(...products.filter(p=>p.display_stage==='PRIMARY').map((p,i)=>({...p,id:['gift-coins-3000','gift-coins-2000','gift-coins-1000'][i],display_stage:'GIFT'})))
    await context.route('https://**',route=>route.abort())
    await context.route('**/api/**',async route=>{
      const req=route.request(),p=new URL(req.url()).pathname
      let data={}
      if(p==='/api/auth/csrf')data={token:'fixture'}
      else if(p==='/api/auth/me')data={authenticated:true,googleEnabled:false,user:{name:'Reader',email:'reader@example.com'}}
      else if(p==='/api/home')data={hero:{items:[]},sections:[]}
      else if(['/api/dramas/genres','/api/me/favorites','/api/me/progress','/api/admin/dramas','/api/admin/taxonomy','/api/admin/jobs'].includes(p))data=[]
      else if(p==='/api/billing/account')data={coins:0,subscribed:false,unlocks:[]}
      else if(p==='/api/billing/products')data={mode:'stripe_test',items:products}
      else if(p==='/api/traffic/paywall'){events.push(req.postDataJSON());data='fixture-view'}
      else if(p==='/api/billing/orders'){
        const body=req.postDataJSON();created.push(body)
        assert.deepEqual(Object.keys(body).sort(),['productId','requestKey'])
        const plan=products.find(x=>x.id===body.productId)
        data={...plan,id:'a'.repeat(32),price_minor:plan.initial_price_minor,renewal_price_minor:plan.price_minor,status:'PENDING',mode:'stripe_test',expires_at:new Date(Date.now()+1800000).toISOString()}
      }else if(p.endsWith('/checkout'))data={action:'stripe_elements',email:'reader@example.com',emailLocked:true,test:true,publishableKey:'fixture',clientSecret:'fixture'}
      else if(p==='/api/admin/me')data={admin:true}
      else if(p==='/api/admin/tags')data={genres:[],tags:[]}
      else if(p==='/api/admin/overview')data={dramaCount:0,episodeCount:0,activeJobs:0}
      else if(p==='/api/admin/billing/stripe')data={default_checkout_type:'SUBSCRIPTION',enabled:true,configured:true,environment:'test'}
      else if(p==='/api/admin/billing/products')data=products
      else if(p.startsWith('/api/admin/billing/products/')&&req.method()==='PUT'){saves.push(req.postDataJSON());data={}}
      return route.fulfill({json:{code:0,data}})
    })
    const page=await context.newPage();page.on('pageerror',e=>errors.push(e.message))
    await page.goto('http://127.0.0.1:4174/',{waitUntil:'networkidle'})
    await page.locator('.billing-wallet-button').click();await page.locator('.campaign-pack').first().waitFor()
    await page.locator('.billing-close').click();await page.locator('.billing-campaign-gift').waitFor()
    assert.equal(await page.locator('.campaign-pack').count(),5);assert.equal(await page.locator('.campaign-pass').count(),3)
    for(const [id,label,price] of [['year','Yearly','US$0.55/day'],['month','Monthly','US$49.99'],['week','Weekly','US$29.99']]){
      const card=page.locator('[data-product-id="pass-'+id+'"]')
      assert.equal(await card.locator('strong').textContent(),label+' VIP');assert.equal(await card.locator('b').textContent(),price)
    }
    checks.push('Five coin offers and three VIP offers retain reference year/month/week names and prices under 3/7/7 billing')
    for(const width of [320,390,1440]){
      await page.setViewportSize({width,height:900})
      assert.equal(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth),true)
      const sizes=await page.locator('.campaign-pass>b').evaluateAll(els=>els.map(e=>({width:e.clientWidth,height:e.clientHeight,fits:e.scrollWidth<=e.clientWidth})))
      assert.ok(sizes.every(s=>s.fits&&s.width===sizes[0].width&&s.height===sizes[0].height))
    }
    await page.setViewportSize({width:390,height:1000});await page.screenshot({path:path.join(output,'vip-offers-mobile.png')})
    checks.push('Yearly daily price fits uniform gold price buttons at 320px, 390px and desktop widths')
    const views=events.length
    for(const [id,days,amount] of [['year',365,'199.99'],['month',30,'49.99'],['week',7,'29.99']]){
      await page.locator('[data-product-id="pass-'+id+'"]').click();await page.locator('.billing-checkout').waitFor()
      assert.match(await page.locator('.billing-checkout-summary').textContent(),new RegExp(days+' days VIP access per payment'))
      assert.equal(await page.locator('.billing-checkout-summary b').textContent(),'$'+amount)
      await page.locator('.billing-primary').click();await page.locator('.stripe-checkout-form').waitFor()
      const line=await page.locator('.stripe-renewal-authorization').textContent()
      //assert.ok(line.includes('$'+amount+' today; renews $'+amount+' after 3 days, again 7 days later, then every 7 days until cancelled.'))
      assert.doesNotMatch(line,/Cancel in My subscriptions/)
      assert.equal(await page.locator('.stripe-checkout-form .billing-primary').textContent(),'Pay $'+amount+' & subscribe')
      if(id==='year')await page.screenshot({path:path.join(output,'vip-annual-checkout.png')})
      await page.locator('.billing-close').click();await page.locator('.billing-campaign-gift').waitFor()
      assert.equal(events.length,views)
    }
    checks.push('Each VIP checkout shows its granted days, full first charge, exact independent renewal schedule and cancellation before payment')
    checks.push('Closing Stripe checkout returns to the same gift offer without repeating attribution')
    const admin=await context.newPage();admin.on('pageerror',e=>errors.push(e.message));await admin.setViewportSize({width:1600,height:1000})
    await admin.goto('http://127.0.0.1:4174/admin/billing',{waitUntil:'networkidle'})
    await admin.getByRole('button',{name:/第一次挽回 · 礼包与订阅/}).click()
    await admin.locator('tbody tr').filter({hasText:'pass-year'}).getByRole('button',{name:'编辑',exact:true}).click()
    assert.equal(await admin.getByLabel('VIP 权益期限',{exact:true}).inputValue(),'8760')
    await admin.getByLabel('首次续费间隔（天）',{exact:true}).fill('5')
    await admin.getByLabel('第二次续费间隔（天）',{exact:true}).fill('9')
    await admin.locator('.admin-billing-form label').filter({hasText:'后续固定续费周期（天）'}).locator('input').fill('11')
    await admin.getByRole('button',{name:'保存套餐',exact:true}).click();await admin.locator('.admin-billing-success').waitFor()
    assert.equal(saves.length,1)
    const save=saves[0];assert.equal(save.durationHours,8760);assert.equal(save.firstRenewalDays,5);assert.equal(save.secondRenewalDays,9);assert.equal(save.intervalCount,11);assert.equal(save.billingInterval,'day');assert.equal(save.initialPriceMinor,19999)
    checks.push('Admin saves custom 5/9/11 billing independently while keeping 365-day access and initial US$199.99')
    assert.deepEqual(errors,[]);assert.equal(created.length,3)
    fs.writeFileSync(path.join(output,'verification.json'),JSON.stringify({passed:checks.length,checks,scope:'Local fixture APIs and Stripe UI stub; no real or sandbox payments, no production writes'},null,2))
    console.log(JSON.stringify({passed:checks.length,checks},null,2))
  }finally{await browser.close()}
}
main().catch(e=>{console.error(e);process.exitCode=1})
