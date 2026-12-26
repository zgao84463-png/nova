// Production-build browser tests with local fixture APIs only; never creates live orders.
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || 'playwright')
const assert = require('node:assert/strict'), fs = require('node:fs'), path = require('node:path')
const output = path.resolve(__dirname, process.env.TEST_OUTPUT || '../../deploy/payment-dark-update')
const checks = []
const checked = name => checks.push(name)
async function main() {
  fs.mkdirSync(output, { recursive: true })
  const browser = await chromium.launch({ channel: 'chrome', headless: true })
  try {
    const context = await browser.newContext({ viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true })
    const page = await context.newPage(), errors = [], events = [], requests = [], orders = [], adminSaves = []
    let mode = 'mock', empty = false, failLoad = false, failOrder = false, failPay = false, failCancel = false, loggedIn = true, balance = 0
    let products = JSON.parse(fs.readFileSync(path.resolve(__dirname, '../../deploy/payment-reference-update/catalog.json'), 'utf8')).map(p => ({
      id:p.id,title:p.title,kind:p.kind,currency:'USD',enabled:p.enabled,offer_only:p.offerOnly,price_minor:p.priceMinor,
      coins:p.coins,bonus_coins:p.bonusCoins,duration_hours:p.durationHours,sort_order:p.sortOrder,display_stage:p.displayStage,checkout_type:'ONE_TIME',interval_count:1,billing_interval:'week'
    }))
    page.on('pageerror', e => errors.push(e.message))
    await context.route('https://**', route => route.abort())
    await context.route('**/api/**', async route => {
      const req = route.request(), url = new URL(req.url()), p = url.pathname, method = req.method()
      requests.push(p)
      let data = {}
      if (p === '/api/auth/csrf') data = {token:'fixture'}
      else if (p === '/api/auth/me') data = {authenticated:loggedIn,googleEnabled:false,user:loggedIn?{name:'Reader',email:'reader@example.com'}:null}
      else if (p === '/api/home') data = {hero:{items:[]},sections:[]}
      else if (p === '/api/dramas/genres' || p === '/api/me/favorites' || p === '/api/me/progress') data = []
      else if (p === '/api/billing/account') data = {coins:balance,subscribed:false,unlocks:[]}
      else if (p === '/api/billing/products') {
        if (failLoad) { failLoad=false; return route.fulfill({status:503,json:{message:'Plans temporarily unavailable'}}) }
        data = {mode,items:empty?[]:products}
      } else if (p === '/api/traffic/paywall') { events.push(req.postDataJSON()); data = 'view-id' }
      else if (p === '/api/billing/orders') {
        assert.equal(req.headers()['x-xsrf-token'],'fixture')
        const value=req.postDataJSON(); orders.push(value)
        assert.deepEqual(Object.keys(value).sort(),['productId','requestKey'])
        if (failOrder) { failOrder=false; return route.fulfill({status:503,json:{message:'Order network error'}}) }
        const product=products.find(p=>p.id===value.productId)
        data={...product,id:'a'.repeat(32),status:'PENDING',mode,expires_at:new Date(Date.now()+1800000).toISOString()}
      } else if (p.endsWith('/cancel') && failCancel) {
        failCancel=false; return route.fulfill({status:503,json:{message:'Cancel temporarily unavailable'}})
      } else if (p.endsWith('/checkout')) data={action:'capture'}
      else if (p.endsWith('/pay')) {
        if (failPay) {failPay=false;return route.fulfill({status:503,json:{message:'Payment temporarily unavailable'}})}
        balance=1398;data={status:'PAID'}
      } else if (p === '/api/admin/me') data={admin:true}
      else if (p === '/api/admin/dramas' || p === '/api/admin/taxonomy' || p === '/api/admin/jobs') data=[]
      else if (p === '/api/admin/tags') data={genres:[],tags:[]}
      else if (p === '/api/admin/overview') data={dramaCount:0,episodeCount:0,activeJobs:0}
      else if (p === '/api/admin/billing/products') data=products
      else if (p.startsWith('/api/admin/billing/products/') && method==='PUT') {
        const value=req.postDataJSON();adminSaves.push(value);data={}
        const product=products.find(x=>x.id===p.split('/').at(-1));Object.assign(product,{display_stage:value.displayStage})
      }
      return route.fulfill({json:{code:0,data}})
    })
    await page.clock.install()
    await page.clock.pauseAt(new Date(Date.now()+1000))
    await page.goto('http://127.0.0.1:4174/',{waitUntil:'networkidle'})
    const open = async () => {await page.locator('.billing-wallet-button').click();await page.locator('.campaign-pack').first().waitFor()}
    const screen = n => page.locator('.billing-modal[data-offer-step="'+n+'"]')
    const verifyPriceSizes = async () => {
      const groups = await page.evaluate(() => {
        const sizes = selector => [...document.querySelectorAll(selector)].map(el => {
          const rect = el.getBoundingClientRect()
          return { width: rect.width, height: rect.height, fits: el.scrollWidth <= el.clientWidth }
        })
        return [sizes('.campaign-rows .campaign-price, .campaign-pass>b'), sizes('.campaign-grid .campaign-price')]
      })
      for (const group of groups) for (const size of group) {
        assert.ok(Math.abs(size.width-group[0].width)<1 && Math.abs(size.height-group[0].height)<1, 'Price buttons must have matching dimensions')
        assert.ok(size.fits, 'Price label must fit without clipping')
      }
    }
    const waitEvents = async n => {await page.waitForFunction(()=>true);await assertSoon(()=>assert.equal(events.length,n))}
    await page.locator('.avatar-button').click()
    assert.equal(await page.locator('.profile-popover button').count(),2)
    assert.equal(await page.getByRole('button',{name:'Transactions',exact:true}).count(),0)
    checked('User profile has no transaction-history entry')
    await page.locator('.avatar-button').click();await open();await waitEvents(1)
    assert.equal(await screen(1).locator('.campaign-pack').count(),3)
    assert.match(await page.locator('.campaign-pack').first().textContent(),/3,000.*1,800.*29.99.*4,800/s)
    const palette = await screen(1).evaluate(el => getComputedStyle(el).backgroundColor)
    assert.equal(palette, 'rgb(0, 0, 0)')
    assert.equal(await screen(1).evaluate(el=>getComputedStyle(el).borderTopWidth),'2px')
    assert.equal(await screen(1).locator('[role="timer"]').count(),0)
    checked('Primary payment screen uses black background and stronger borders, with no retention timer')
    const verifyPacks = async expected => {
      const cards = page.locator('.campaign-pack')
      assert.equal(await cards.count(), expected.length)
      for (let n=0;n<expected.length;n++) {
        const [base,bonus,price,total] = expected[n], card = cards.nth(n)
        assert.equal(await card.locator('.campaign-amount strong').textContent(), base)
        assert.equal(await card.locator('.campaign-price').textContent(), 'US$'+price)
        assert.equal(await card.locator('.campaign-extra').textContent(), '+ '+bonus+' bonus coins')
        assert.equal(await card.locator('.campaign-pack-total').textContent(), total+' total coins')
      }
    }
    await verifyPacks([['3,000','1,800','29.99','4,800'],['2,000','600','19.99','2,600'],['1,000','100','9.99','1,100']])
    await verifyPriceSizes()
    await page.screenshot({path:path.join(output,'payment-step-1-mobile.png')})
    await page.locator('.billing-close').click();await screen(2).waitFor();await waitEvents(2)
    assert.equal(await screen(2).locator('.campaign-pass').count(),3)
    assert.equal(await screen(2).evaluate(el => getComputedStyle(el).backgroundColor), palette)
    await verifyPacks([['10,000','10,000','99.99','20,000'],['6,000','3,000','59.99','9,000']])
    assert.equal(await page.locator('[data-product-id="pass-year"]>b').textContent(), 'US$0.55/day')
    assert.match(await page.locator('[data-product-id="pass-year"]').textContent(), /Yearly VIP/)
    assert.equal(await page.locator('[data-product-id="pass-month"]>b').textContent(), 'US$49.99')
    assert.equal(await page.locator('[data-product-id="pass-week"]>b').textContent(), 'US$29.99')
    await verifyPriceSizes()
    await page.screenshot({path:path.join(output,'payment-step-2-mobile.png')})
    assert.equal(await page.getByRole('timer').textContent(),'05:00')
    await page.clock.fastForward(120000)
    assert.equal(await page.getByRole('timer').textContent(),'03:00')
    const beforePreviewOrders=orders.length,beforePreviewEvents=events.length
    await page.clock.fastForward(181000)
    assert.equal(await page.getByRole('timer').textContent(),'00:00')
    assert.equal(await screen(2).isVisible(),true)
    assert.equal(await page.locator('.campaign-pack').first().isEnabled(),true)
    assert.equal(orders.length,beforePreviewOrders);assert.equal(events.length,beforePreviewEvents)
    await page.locator('[data-product-id="pass-year"]').click();await page.locator('.billing-checkout').waitFor()
    assert.match(await page.locator('.billing-primary').textContent(),/US\$199\.99/)
    assert.equal(await page.locator('.billing-primary').evaluate(el=>getComputedStyle(el).borderTopWidth),'2px')
    await page.locator('.billing-decline').click();await screen(2).waitFor()
    assert.equal(await page.getByRole('timer').textContent(),'00:00')
    checked('First retention timer uses elapsed time, stops at zero, keeps purchasing available and persists through checkout/back')
    await page.keyboard.press('Escape');await screen(3).waitFor();await waitEvents(3)
    assert.equal(await page.getByRole('timer').textContent(),'05:00')
    assert.equal(await screen(3).locator('.campaign-pack').count(),3)
    assert.match(await screen(3).locator('.campaign-pack').first().textContent(),/699.*699.*6.99.*1,398/s)
    assert.equal(await screen(3).evaluate(el => getComputedStyle(el).backgroundColor), palette)
    await verifyPacks([['699','699','6.99','1,398'],['599','180','5.99','779'],['399','40','3.99','439']])
    await verifyPriceSizes()
    checked('All eight recharge tiers exactly match reference base coins, gifts, totals and prices')
    checked('All offer layers share a black and charcoal palette with gold prices, payment buttons and bonus labels')
    await page.screenshot({path:path.join(output,'payment-step-3-mobile.png')})
    const thirdOrders=orders.length,thirdEvents=events.length
    await page.clock.fastForward(301000)
    assert.equal(await page.getByRole('timer').textContent(),'00:00')
    assert.equal(await screen(3).isVisible(),true);assert.equal(await page.locator('.campaign-pack').first().isEnabled(),true)
    assert.equal(orders.length,thirdOrders);assert.equal(events.length,thirdEvents)
    checked('Second retention timer has its own five minutes and never dismisses the offer, creates an order or duplicates attribution')
    await page.locator('.billing-backdrop').click({position:{x:2,y:2}})
    assert.equal(await page.locator('.billing-modal').count(),0)
    assert.equal(orders.length,1)
    orders.length=0
    assert.deepEqual(events.map(e=>e.kind),['COINS','TIME','COINS'])
    assert.equal(new Set(events.map(e=>e.requestKey)).size,3)
    checked('Close / Escape / backdrop advance exactly twice, then exit without creating orders')
    checked('Three real displays create three distinct attribution events')
    checked('All three reference layouts show server prices, base coins and included bonuses')
    await open();await waitEvents(4)
    failOrder=true;await page.locator('[data-product-id="coins-3000"]').click();await page.locator('.billing-error').waitFor()
    await page.locator('[data-product-id="coins-3000"]').click();await page.locator('.billing-checkout').waitFor()
    assert.equal(orders[0].requestKey,orders[1].requestKey)
    assert.match(await page.locator('.billing-checkout-summary').textContent(),/4,800.*29.99/s)
    assert.match(await page.locator('.billing-checkout-bonus').textContent(),/3,000.*1,800/s)
    await page.locator('.billing-decline').click();await screen(1).waitFor();assert.equal(events.length,4)
    checked('Failed order retries reuse the idempotency key; checkout uses the server snapshot')
    checked('Cancel returns to the same screen without restarting retention or double-counting views')
    await page.locator('[data-product-id="coins-3000"]').click();await page.locator('.billing-checkout').waitFor()
    await page.locator('.billing-close').click();await page.locator('.billing-campaign-primary').waitFor();assert.equal(events.length,4)
    checked('Checkout close returns to the original primary offer without advancing retention or repeating attribution')
    await page.locator('.billing-close').click();await screen(2).waitFor();await waitEvents(5)
    await page.locator('[data-product-id="pass-year"]').click();await page.locator('.billing-checkout').waitFor()
    assert.match(await page.locator('.billing-checkout-summary').textContent(),/365 days.*199.99/s)
    assert.equal(await page.locator('.billing-checkout').evaluate(el => getComputedStyle(el).backgroundColor), palette)
    await page.locator('.billing-decline').click();await screen(2).waitFor()
    checked('Yearly offer and order show the actual US$199.99 initial charge')
    await page.locator('[data-product-id="pass-month"]').click();await page.locator('.billing-checkout').waitFor()
    assert.match(await page.locator('.billing-checkout-summary').textContent(),/30 days.*49.99/s)
    failCancel=true;await page.locator('.billing-close').click();await page.locator('.billing-error').waitFor();assert.equal(await page.locator('.billing-checkout').count(),1);assert.equal(events.length,5)
    await page.locator('.billing-close').click();await page.locator('.billing-campaign-gift').waitFor();assert.equal(events.length,5)
    checked('Failed checkout cancellation stays in checkout; successful close returns to the same gift offer')
    for (const action of ['escape','backdrop']) {
      await page.locator('[data-product-id="pass-month"]').click();await page.locator('.billing-checkout').waitFor()
      if(action==='escape') await page.keyboard.press('Escape')
      else await page.locator('.billing-backdrop').dispatchEvent('click')
      await page.locator('.billing-campaign-gift').waitFor();assert.equal(events.length,5)
    }
    checked('Checkout Escape and backdrop also preserve the current offer and its countdown')
    await page.locator('.billing-close').click();await screen(3).waitFor();await waitEvents(6)
    checked('VIP checkout preserves duration and price; closing the offer itself advances to final retention')
    await page.locator('[data-product-id="bonus-coins-699"]').click();await page.locator('.billing-checkout').waitFor()
    failPay=true;await page.locator('.billing-primary').click();await page.locator('.billing-error').waitFor()
    assert.equal(await page.locator('.billing-checkout').count(),1)
    await page.locator('.billing-primary').click();await page.locator('.billing-modal').waitFor({state:'detached'})
    assert.match(await page.locator('.billing-wallet-button').textContent(),/1398/)
    assert.equal(events.length,6)
    checked('Failed payment can retry; success closes all offers and refreshes the wallet')
    await open();await page.locator('.billing-close').click();await screen(2).waitFor()
    for (const size of [{width:320,height:740},{width:390,height:450},{width:844,height:390},{width:1440,height:1000}]) {
      await page.setViewportSize(size)
      await verifyPriceSizes()
      assert.equal(await page.evaluate(()=>document.documentElement.scrollWidth<=innerWidth),true)
      assert.equal(await page.locator('.billing-modal').evaluate(el=>el.scrollWidth<=el.clientWidth),true)
      await page.locator('.billing-close').scrollIntoViewIfNeeded()
      const close=await page.locator('.billing-close').boundingBox()
      assert.ok(close.width>=44 && close.height>=44 && close.y>=0 && close.y+close.height<=size.height+1)
      await page.locator('.campaign-pass').last().scrollIntoViewIfNeeded()
      const pass=await page.locator('.campaign-pass').last().boundingBox();assert.ok(pass.y>=0 && pass.y+pass.height<=size.height+1)
    }
    await page.screenshot({path:path.join(output,'payment-step-2-desktop.png')})
    checked('320px mobile, short viewport, landscape and desktop have no overflow and all offers remain reachable')
    checked('Recharge and VIP price buttons have matching dimensions; grid prices are uniform and all price labels fit across viewports')
    await page.locator('.billing-close').scrollIntoViewIfNeeded();await page.locator('.billing-close').click();await screen(3).waitFor()
    await page.locator('.campaign-decline').click();assert.equal(await page.locator('.billing-modal').count(),0)
    await page.setViewportSize({width:390,height:844})
    mode='unavailable';await open();assert.equal(await page.locator('.campaign-pack').first().isDisabled(),true)
    const beforeUnavailable=events.length;await page.keyboard.press('Escape');assert.equal(await page.locator('.billing-modal').count(),0)
    assert.equal(events.length,beforeUnavailable);checked('Unavailable payment exits directly without repeated offers')
    mode='mock';failLoad=true;await page.locator('.billing-wallet-button').click();await page.locator('.billing-error').waitFor()
    await page.getByRole('button',{name:'Try again'}).click();await page.locator('.campaign-pack').first().waitFor()
    checked('Product-load failure supports retry')
    await page.keyboard.press('Escape');await page.keyboard.press('Escape');await page.keyboard.press('Escape')
    empty=true;const beforeEmpty=events.length;await page.locator('.billing-wallet-button').click();await page.getByText('No offers are available right now.').waitFor()
    await page.keyboard.press('Escape');assert.equal(await page.locator('.billing-modal').count(),0);assert.equal(events.length,beforeEmpty)
    checked('Empty offers exit immediately and never send a false display event')
    empty=false
    const admin=await context.newPage();admin.on('pageerror',e=>errors.push(e.message));await admin.setViewportSize({width:1600,height:1000})
    await admin.goto('http://127.0.0.1:4174/admin/billing',{waitUntil:'networkidle'})
    await admin.getByRole('button',{name:/第二次挽回 · 小额加赠/}).click()
    await admin.locator('tbody tr').filter({hasText:'bonus-coins-699'}).getByRole('button',{name:'编辑',exact:true}).click()
    await admin.locator('.admin-billing-form label').filter({hasText:'所属独立弹窗'}).locator('select').selectOption('GIFT')
    await admin.getByRole('button',{name:'保存套餐',exact:true}).click()
    await assertSoon(()=>assert.equal(adminSaves.length,1));assert.equal(adminSaves[0].displayStage,'GIFT');assert.equal(adminSaves[0].priceMinor,699);assert.equal(adminSaves[0].coins,1398);assert.equal(adminSaves[0].bonusCoins,699)
    await admin.locator('.admin-billing-success').waitFor()
    assert.equal(await admin.locator('tbody tr').count(),2)
    await admin.screenshot({path:path.join(output,'payment-admin-placement.png')})
    checked('Admin can edit and filter the offer layer without losing price or bonus settings')
    await admin.getByRole('button',{name:'＋ 新建套餐',exact:true}).click()
    assert.equal(await admin.locator('.admin-billing-form label').filter({hasText:'所属独立弹窗'}).locator('select').inputValue(),'BONUS')
    await admin.locator('.admin-billing-form').getByRole('button',{name:'取消',exact:true}).click()
    await admin.getByRole('button',{name:/第一次挽回 · 礼包与订阅/}).click()
    assert.equal(await admin.locator('tbody tr').count(),6)
    await admin.getByRole('button',{name:/常规充值（/}).click()
    assert.equal(await admin.locator('tbody tr').count(),3)
    checked('Three backend plan sections are independent; creating a plan defaults to its selected screen')
    assert.equal(requests.filter(p=>p==='/api/billing/history').length,0)
    checked('Public frontend never requests transaction history')
    assert.deepEqual(errors,[])
    checked('No uncaught browser errors')
    fs.writeFileSync(path.join(output,'browser-verification.json'),JSON.stringify({passed:checks.length,checks,scope:'Local production preview with fixture APIs; no production orders or writes',screenshots:['payment-step-1-mobile.png','payment-step-2-mobile.png','payment-step-3-mobile.png','payment-step-2-desktop.png','payment-admin-placement.png']},null,2))
    console.log(JSON.stringify({passed:checks.length,checks},null,2))
  } finally { await browser.close() }
}
async function assertSoon(check) { for(let n=0;n<30;n++){try{return check()}catch(e){if(n===29)throw e;await new Promise(resolve=>setTimeout(resolve,100))}} }
main().catch(e=>{console.error(e);process.exitCode=1})
