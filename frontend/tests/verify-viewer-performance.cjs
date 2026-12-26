// Run on local production builds. No requests are allowed to leave the fixture.
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || 'playwright')
const fs = require('node:fs'), path = require('node:path'), assert = require('node:assert/strict')
const gzip = require('node:zlib').gzipSync
const drama = {id:1, title:'A midsummer night', en:'A midsummer night', episodes:35, image:'', genre:'Romance'}
async function run(browser,root,site,baseline) {
  const origin = site==='NOVA' ? 'https://novadramasshort.com' : 'https://glowsshort.com'
  const page=await browser.newPage({viewport:{width:390,height:844},hasTouch:true})
  page.setDefaultTimeout(6000)
  const files=new Map(),api=[],errors=[]
  let signedIn=false
  page.on('pageerror',error=>errors.push(error.message))
  await page.route('**/*',async route=>{
    const u=new URL(route.request().url()),p=u.pathname
    if(u.origin!==origin) return route.abort()
    if(p==='/fixture.mp4') return route.fulfill({status:204,body:''})
    if(p.startsWith('/api/')) {
      api.push(p)
      if(p==='/api/client-errors')errors.push(route.request().postDataJSON().message)
      const catalog={mode:'mock',coins:[],passes:[],products:[],currency:'USD'}
      const data={
        '/api/dramas/1':{...drama,episodes:125,description:'A city wakes up to a different history. '.repeat(10),
          episodeList:Array.from({length:125},(_,i)=>({number:i+1,title:'Episode '+(i+1)})),
          pricing:{freeEpisodes:100,coinPrice:20}},
        '/api/dramas/1/episodes/95/stream':{url:'/fixture.mp4'},
        '/api/dramas/1/engagement':{liked:false,likeCount:4,favoriteCount:2},
        '/api/dramas/1/comments':{items:[],total:0},
        '/api/home':{hero:{enabled:true,items:[drama]},sections:[]},'/api/dramas/genres':[],
        '/api/auth/me':signedIn?{authenticated:true,user:{name:'Test user',email:'user@example.test'}}:{authenticated:false},
        '/api/auth/csrf':{token:'local'},'/api/me/favorites':[],'/api/me/progress':[],
        '/api/billing/account':{coins:10,unlocks:[]},'/api/billing/products':catalog,
        '/api/dramas/page':{items:[drama],total:1,pages:1,page:1}
      }[p]||{}
      return route.fulfill({json:{code:0,data}})
    }
    const asset=p.startsWith('/assets/')?p.substring(1):'index.html'
    const file=path.resolve(root,asset)
    if(!file.startsWith(root+path.sep)||!fs.existsSync(file)) return route.abort()
    if(asset.endsWith('.css')||asset.endsWith('.js')) files.set(asset,fs.readFileSync(file))
    return route.fulfill({path:file})
  })
  try {
    await page.goto(origin)
    await page.locator('.spotlight').waitFor()
    assert.equal(api.filter(x=>x==='/api/home').length,1)
    const size=[...files.values()].reduce((a,b)=>a+gzip(b).length,0)
    console.log(site,baseline?'before':'after',size,'gzip bytes',files.size,'files',api.filter(x=>x==='/api/dramas/genres').length,'genre requests')
    if(baseline)return size
    assert.equal(api.includes('/api/dramas/genres'),false)
    if(site==='NOVA') assert.equal([...files.keys()].some(f=>/BillingModal|LegalDocument/.test(f)),false)
    await page.goto(origin+'/discover')
    await page.waitForFunction(()=>!!document.querySelector('.showcase-card'))
    assert.ok(api.includes('/api/dramas/genres'))
    await page.goto(origin+'/terms')
    await page.locator('.legal-page').waitFor()
    assert.ok((await page.locator('main').innerText()).length>500)
    signedIn=true
    await page.goto(origin)
    await page.locator('.avatar-button').click()
    await page.locator('.profile-popover').waitFor()
    await page.keyboard.press('Escape')
    assert.equal(await page.locator('.profile-popover').count(),0)
    await page.locator('.billing-wallet-button').click()
    await page.locator('.billing-modal:not(.viewer-panel-wait) .billing-close').waitFor()
    await page.keyboard.press('Escape')
    await page.locator('.billing-modal .billing-close').waitFor({state:'hidden'})
    await page.goto(origin+'/?drama=1&episode=95')
    await page.getByRole('button',{name:'Choose episodes'}).click()
    const picker=page.locator('.mobile-sheet-grid')
    await picker.locator('[aria-current="true"]').waitFor()
    assert.match(await picker.locator('[aria-current="true"]').innerText(),/95/)
    await page.locator('.mobile-sheet-groups button').first().click()
    await page.locator('.mobile-sheet-status .jump-current').click()
    assert.match(await picker.locator('[aria-current="true"]').innerText(),/95/)
    await page.keyboard.press('Escape')
    await page.setViewportSize({width:1366,height:768})
    await page.locator('.watch-episode-groups button').first().click()
    await page.locator('.watch-current-episode .jump-current').click()
    assert.equal(await page.locator('.episode-picker [aria-current="true"]').innerText(),'95')
    await page.locator('.synopsis-more').click()
    assert.equal(await page.locator('.synopsis-more').getAttribute('aria-expanded'),'true')
    assert.equal(api.filter(p=>p.endsWith('/stream')).length,1)
    assert.equal(api.some(p=>p.includes('/orders')||p.endsWith('/checkout')||p.endsWith('/unlock')),false)
    assert.deepEqual(errors,[])
    return size
  } finally {await page.close()}
}
;(async()=>{
  const browser=await chromium.launch({channel:'chrome',headless:true})
  try {
    for(const dir of process.argv.slice(2)){
      const site=dir.toUpperCase().endsWith('GLOWS')?'GLOWS':'NOVA'
      await run(browser,path.resolve(dir),site,path.basename(dir).startsWith('night-'))
    }
  } finally {await browser.close()}
})().catch(error=>{console.error(error);process.exitCode=1})
