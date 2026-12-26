// Fixture-only browser verification; never debits real accounts or creates live orders.
const {chromium}=require(process.env.PLAYWRIGHT_MODULE || 'playwright')
const assert=require('node:assert/strict'),fs=require('node:fs'),path=require('node:path')
const output=path.resolve(__dirname,process.env.TEST_OUTPUT || '../../deploy/auto-unlock-update')
;(async()=>{
  fs.mkdirSync(output,{recursive:true})
  const browser=await chromium.launch({channel:'chrome',headless:true}),checks=[]
  try {
    const context=await browser.newContext({viewport:{width:390,height:844},isMobile:true,hasTouch:true})
    const page=await context.newPage(),errors=[]
    page.on('pageerror',e=>errors.push(e.message))
    await page.route('https://**',r=>r.abort())
    const drama={id:25,title:'Fixture story',en:'Fixture story',description:'Test',episodes:5,image:'data:image/svg+xml,<svg xmlns="http://www.w3.org/2000/svg" width="300" height="500"/>'}
    let balance=900,owned=new Set(),authenticated=true,subscribed=false,expiredOnServer=false,failUnlock=false,delayUnlock=0,requests=[],debits=[]
    const account=()=>({coins:balance,unlocks:[...owned].map(episode=>({dramaId:25,episode})),subscribed,subscriptionUntil:subscribed?new Date(Date.now()+86400000).toISOString():null})
    const catalog=JSON.parse(fs.readFileSync(path.resolve(__dirname,'../../deploy/payment-reference-update/catalog.json'))).map(p=>({id:p.id,title:p.title,kind:p.kind,currency:'USD',enabled:p.enabled,price_minor:p.priceMinor,coins:p.coins,bonus_coins:p.bonusCoins,duration_hours:p.durationHours,display_stage:p.displayStage==='AUTO'?'PRIMARY':p.displayStage,sort_order:p.sortOrder,checkout_type:'ONE_TIME'}))
    for(const original of catalog.filter(p=>p.display_stage==='PRIMARY'))catalog.push({...original,id:'gift-'+original.id,display_stage:'GIFT'})
    await page.route('**/api/**',async r=>{
      const req=r.request(),p=new URL(req.url()).pathname
      requests.push(p)
      let data={}
      if(p==='/api/auth/csrf')data={token:'fixture'}
      else if(p==='/api/auth/me')data={authenticated,user:authenticated?{name:'Reader',email:'reader@example.com'}:null}
      else if(p==='/api/auth/login'){authenticated=true;data={newAccount:false}}
      else if(p==='/api/home')data={hero:{items:[drama]},sections:[]}
      else if(['/api/dramas/genres','/api/me/favorites','/api/me/progress'].includes(p))data=[]
      else if(p==='/api/billing/account')data=account()
      else if(p==='/api/dramas/25')data={...drama,episodeList:[1,2,3,4,5].map(number=>({number,title:'Episode '+number})),pricing:{freeEpisodes:1,coinPrice:300}}
      else if(p.endsWith('/engagement'))data={liked:false,likeCount:0,favoriteCount:0}
      else if(p.endsWith('/comments'))data={total:0,items:[]}
      else if(/\/episodes\/\d+\/unlock$/.test(p)){
        assert.equal(req.method(),'POST');assert.equal(req.headers()['x-xsrf-token'],'fixture')
        if(delayUnlock)await new Promise(resolve=>setTimeout(resolve,delayUnlock))
        if(failUnlock)return r.fulfill({status:503,json:{message:'Fixture unlock unavailable'}})
        const n=Number(p.match(/episodes\/(\d+)/)[1])
        if(!owned.has(n)&&(!subscribed||expiredOnServer)) {
          if(balance<300)return r.fulfill({status:402,json:{message:'Insufficient coins'}})
          balance-=300;owned.add(n);debits.push(n)
        }
        data=account()
      } else if(/\/episodes\/\d+\/stream$/.test(p)){
        const n=Number(p.match(/episodes\/(\d+)/)[1])
        if(n>1&&!owned.has(n)&&(!subscribed||expiredOnServer))return r.fulfill({status:402,json:{message:'Episode locked'}})
        data={url:'/fixture.mp4?episode='+n}
      } else if(p==='/api/billing/products')data={mode:'mock',items:catalog}
      else if(p==='/api/billing/orders'){
        const product=catalog.find(x=>x.id===req.postDataJSON().productId)
        data={...product,id:'a'.repeat(32),status:'PENDING',mode:'mock',expires_at:new Date(Date.now()+1800000).toISOString()}
      } else if(p.endsWith('/checkout'))data={action:'capture'}
      else if(p.endsWith('/pay')){balance=600;data={status:'PAID'}}
      return r.fulfill({json:{code:0,data}})
    })
    await page.route('**/fixture.mp4*',r=>r.fulfill({status:204,body:''}))
    const open=async episode=>{await page.goto('http://127.0.0.1:4174/?drama=25&episode='+episode,{waitUntil:'networkidle'});await page.locator('.watch-mobile-title').waitFor()}
    const episode=async n=>{await page.locator('.episode-picker button').nth(n-1).dispatchEvent('click')}
    const played=async n=>{await page.waitForFunction(n=>document.querySelector('video')?.getAttribute('src')?.includes('episode='+n),n)}
    await open(1);await played(1)
    assert.equal(debits.length,0)
    await episode(2);await played(2);assert.equal(balance,600);assert.deepEqual(debits,[2]);assert.equal(await page.locator('.billing-modal').count(),0)
    checks.push('Free episode never debits; selecting a paid episode automatically spends exactly 300 coins and starts playback')
    await episode(1);await played(1);await episode(2);await played(2);assert.deepEqual(debits,[2])
    checks.push('Replaying an already owned episode never spends twice')
    await page.locator('video').dispatchEvent('ended');await played(3);assert.equal(balance,300)
    checks.push('Automatic next episode unlocks and plays without a payment click')
    await episode(4);await played(4);assert.equal(balance,0)
    await episode(5);await page.locator('.campaign-pack').first().waitFor()
    assert.deepEqual(debits,[2,3,4]);assert.equal(await page.locator('video').count(),0)
    assert.equal((await page.locator('.billing-locked-prompt').innerText()).trim(),'Get more coins')
    assert.equal(await page.locator('.billing-locked-prompt small, .billing-locked-prompt h3, .billing-locked-prompt p').count(),0)
    checks.push('Insufficient balance opens recharge immediately without a debit or locked stream')
    await page.locator('.billing-close').click();await page.locator('.campaign-passes').waitFor()
    assert.equal(await page.locator('.campaign-pack').count(),5);assert.equal(await page.locator('.campaign-pass').count(),3)
    const packs=await page.locator('.campaign-pack').evaluateAll(els=>els.map(el=>({base:el.querySelector('.campaign-amount strong').textContent,bonus:el.querySelector('.campaign-extra').textContent,price:el.querySelector('.campaign-price').textContent})))
    assert.deepEqual(packs.map(p=>[p.base,p.bonus,p.price]),[['3,000','+ 1,800 bonus coins','US$29.99'],['2,000','+ 600 bonus coins','US$19.99'],['1,000','+ 100 bonus coins','US$9.99'],['10,000','+ 10,000 bonus coins','US$99.99'],['6,000','+ 3,000 bonus coins','US$59.99']])
    for(const width of [320,390,1440]){
      await page.setViewportSize({width,height:844})
      assert.ok(await page.locator('.billing-modal').evaluate(el=>el.scrollWidth<=el.clientWidth+1))
      const prices=await page.locator('.campaign-price').evaluateAll(els=>els.map(el=>({height:el.getBoundingClientRect().height,width:el.getBoundingClientRect().width,fits:el.scrollWidth<=el.clientWidth})))
      assert.ok(prices.every(p=>p.fits&&Math.abs(p.height-prices[0].height)<1&&Math.abs(p.width-prices[0].width)<1))
    }
    await page.setViewportSize({width:390,height:844});await page.screenshot({path:path.join(output,'gift-options-mobile.png')})
    checks.push('First retention has five matching reference coin bundles and three VIP options; uniform buttons fit 320px/mobile/desktop')
    await page.locator('.campaign-pack').first().click();await page.locator('.billing-checkout-summary').waitFor();await page.locator('.billing-primary').click();await played(5)
    assert.equal(balance,300);assert.deepEqual(debits,[2,3,4,5])
    checks.push('Successful top-up automatically unlocks the waiting episode and resumes playback')
    balance=900;owned=new Set();debits=[];authenticated=false;await open(4);await page.locator('.login-modal').waitFor();assert.deepEqual(debits,[])
    checks.push('Anonymous paid playback requires login and never debits')
    authenticated=true;subscribed=true;await open(4);await played(4);assert.deepEqual(debits,[])
    checks.push('Valid VIP access plays without coin spending')
    expiredOnServer=true;await open(4);await played(4);assert.deepEqual(debits,[4])
    checks.push('A server-expired cached VIP is rechecked once and unlocks with coins')
    subscribed=false;expiredOnServer=false;owned=new Set();debits=[];failUnlock=true;await open(4);await page.locator('.billing-locked-prompt [role=alert]').waitFor();assert.equal(await page.locator('.billing-modal').count(),0);assert.deepEqual(debits,[])
    checks.push('Network failure is shown with retry, without unwanted recharge or silent retries')
    failUnlock=false;delayUnlock=200;await page.getByRole('button',{name:'Try again',exact:true}).click();await episode(1);await played(1);await page.waitForTimeout(300);assert.equal(await page.locator('.billing-modal').count(),0);assert.ok((await page.locator('video').getAttribute('src')).includes('episode=1'))
    checks.push('Late unlock response does not replace a newer selected episode')
    assert.deepEqual(errors,[])
    fs.writeFileSync(path.join(output,'auto-unlock-browser.json'),JSON.stringify({passed:checks.length,checks,scope:'Fixture APIs only; no live accounts, orders or writes'},null,2))
    console.log(JSON.stringify({passed:checks.length,checks},null,2))
  }finally{await browser.close()}
})().catch(e=>{console.error(e);process.exit(1)})
