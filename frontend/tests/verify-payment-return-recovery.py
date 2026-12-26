"""Isolated WebKit/Chromium mobile return recovery regression; no real orders."""
import asyncio,json,os,uuid
from pathlib import Path
from urllib.parse import urlparse
from playwright.async_api import async_playwright

BASE=os.environ.get('NOVA_RETURN_TEST_BASE','http://127.0.0.1:5173')
OUT=Path(__file__).resolve().parents[2]/'deploy/payment-return-recovery-20261127/browser-regression'
OUT.mkdir(parents=True,exist_ok=True)
VIDEO=(Path(r'E:\xm\exports\mobile-iab-simulation-20261127')/'fixture.mp4').read_bytes()
PROFILES=[('iphone-facebook','webkit',393,852,'Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 Mobile/15E148 [FBAN/FBIOS;FBAV/490.0.0.0.0;]'),
 ('iphone-instagram','webkit',393,852,'Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 Mobile/15E148 Instagram 355.0.0.0.0'),
 ('android-facebook','chromium',412,915,'Mozilla/5.0 (Linux; Android 14; Pixel 8; wv) AppleWebKit/537.36 Version/4.0 Chrome/131.0.0.0 Mobile Safari/537.36 [FB_IAB/FB4A;FBAV/490.0.0.0.0;]'),
 ('android-instagram','chromium',412,915,'Mozilla/5.0 (Linux; Android 14; Pixel 8; wv) AppleWebKit/537.36 Version/4.0 Chrome/131.0.0.0 Mobile Safari/537.36 Instagram 355.0.0.0.0 Android')]
DRAMA={'id':25,'title':'Payment return regression','en':'Payment return regression','description':'Isolated fixture','episodes':2,'genre':'Romance','image':'data:image/svg+xml,<svg xmlns="http://www.w3.org/2000/svg" width="180" height="320"/>'}
results=[]

async def scenario(browser,profile,kind):
    name,_,width,height,ua=profile
    context=await browser.new_context(viewport={'width':width,'height':height},user_agent=ua,is_mobile=True,has_touch=True,locale='en-US')
    page=await context.new_page();page.set_default_timeout(15000)
    state={'released':False,'verified':False,'accountFailed':False,'networkFailed':False}
    calls=[];errors=[];oid=uuid.uuid4().hex
    page.on('pageerror',lambda e:errors.append(str(e)))
    async def api(route):
        path=urlparse(route.request.url).path;method=route.request.method;calls.append((path,method));data={};status=200
        if path=='/api/auth/csrf':data={'token':'fixture'}
        elif path=='/api/auth/me':data={'authenticated':True,'googleEnabled':False,'user':{'name':'Fixture','email':'return@example.test'}}
        elif path in ['/api/me/favorites','/api/me/progress','/api/dramas/genres']:data=[]
        elif path=='/api/home':data={'hero':{'items':[DRAMA]},'sections':[]}
        elif path=='/api/dramas/25':data={**DRAMA,'episodeList':[{'number':n,'title':'Episode '+str(n)} for n in [1,2]],'pricing':{'freeEpisodes':1,'coinPrice':350}}
        elif path.endswith('/comments'):data={'items':[],'total':0}
        elif path=='/api/dramas/25/engagement':data={'liked':False,'likeCount':0,'favoriteCount':0}
        elif path=='/api/billing/account':
            if kind=='account_error' and state['verified'] and not state['accountFailed']:
                state['accountFailed']=True;status=503
            else:data={'coins':0,'subscribed':state['verified'],'subscriptionUntil':'2099-01-01T00:00:00Z','unlocks':[]}
        elif path=='/api/billing/orders/'+oid:
            if kind=='network_error' and not state['networkFailed']:
                state['networkFailed']=True;await route.abort();return
            data={'id':oid,'mode':'stripe_test','status':'PAID' if state['verified'] else 'PENDING'}
        elif path=='/api/billing/orders/'+oid+'/pay':
            state['verified']=state['released']
            data={'id':oid,'mode':'stripe_test','status':'PAID' if state['verified'] else 'PENDING'}
        elif path.endswith('/cancel'):data={}
        elif path.endswith('/unlock'):
            if not state['verified']:status=402
            else:data={'coins':0,'subscribed':True,'subscriptionUntil':'2099-01-01T00:00:00Z','unlocks':[]}
        elif path.endswith('/stream'):data={'url':'/fixture-video.mp4'}
        await route.fulfill(status=status,json={'code':0 if status==200 else status,'data':data,'msg':'Temporary fixture outage' if status!=200 else 'success'})
    await context.route('**/api/**',api)
    await context.route('https://**/*',lambda r:r.abort())
    await context.route('**/fixture-video.mp4',lambda r:r.fulfill(body=VIDEO,content_type='video/mp4'))
    row={'profile':name,'scenario':kind,'passed':False,'realCharges':False}
    try:
        await page.goto(BASE+'/?drama=25&episode=2&payment_order='+oid+'&payment_action='+('cancel' if kind=='cancel' else 'return'),wait_until='domcontentloaded')
        await page.locator('.watch-mobile-title').wait_for()
        if kind=='cancel':
            assert not await page.locator('.payment-return-status').count()
            assert not any(path.endswith('/pay') for path,_ in calls)
            assert sum(path.endswith('/cancel') for path,_ in calls)==1
        else:
            await page.locator('.payment-return-status').wait_for()
            assert 'payment_order=' in page.url
            assert not await page.locator('.billing-modal').count()
            assert not any(path.endswith('/unlock') for path,_ in calls)
            assert await page.locator('.payment-return-status button').count()==1
            if kind=='reload':
                # Remove URL parameters to prove storage also recovers the order.
                await page.evaluate("history.replaceState({}, '', '/?drama=25&episode=2')")
                await page.reload(wait_until='domcontentloaded')
                await page.locator('.payment-return-status').wait_for()
                assert not await page.locator('.billing-modal').count()
            # Desktop Chromium can put its test window into fullscreen when the
            # player restores. Exit before asking CDP to resize that window.
            await page.evaluate('async()=>{if(document.fullscreenElement)await document.exitFullscreen()}')
            await asyncio.sleep(.2)
            for w,h in [(320,568),(852,393),(width,height)]:
                await page.set_viewport_size({'width':w,'height':h})
                assert await page.evaluate('document.documentElement.scrollWidth<=innerWidth+1')
                box=await page.locator('.payment-return-status').bounding_box()
                assert box and box['x']>=-1 and box['x']+box['width']<=w+1
            await page.screenshot(path=str(OUT/(name+'-'+kind+'-pending.png')))
            state['released']=True
            if kind=='resume':
                await page.evaluate("window.dispatchEvent(new PageTransitionEvent('pageshow',{persisted:true}));document.dispatchEvent(new Event('visibilitychange'));window.dispatchEvent(new Event('focus'))")
            elif kind in ('reload','manual','network_error','account_error'):
                await page.locator('.payment-return-status button').click()
            # automatic scenario intentionally has no manual click or lifecycle event.
            if kind=='account_error':
                await page.wait_for_function("document.querySelector('.payment-return-status')?.textContent.includes('Unable to check')")
                assert not await page.locator('.billing-modal').count()
                await page.locator('.payment-return-status button').click()
            await page.locator('.payment-return-status').wait_for(state='detached',timeout=18000)
            await page.locator('video').wait_for()
            assert state['verified'] and not await page.locator('.billing-modal').count()
            assert 'payment_order=' not in page.url
            assert 'EP.2' in await page.locator('.watch-mobile-title').inner_text()
            assert not await page.evaluate("sessionStorage.getItem('nova-pending-payment-return')")
        assert not any(path=='/api/billing/orders' and method=='POST' for path,method in calls)
        assert not errors,errors
        row.update(passed=True,statusChecks=sum(path.endswith('/pay') for path,_ in calls),newOrders=0,noPageErrors=True)
        await page.screenshot(path=str(OUT/(name+'-'+kind+'-result.png')))
    except Exception as e:
        row['error']=str(e)[:350];await page.screenshot(path=str(OUT/(name+'-'+kind+'-failure.png')))
    finally:
        results.append(row);await context.close();print(json.dumps(row),flush=True)

async def main():
    async with async_playwright() as p:
        browsers={}
        try:
            for profile in PROFILES:
                selected=os.environ.get('NOVA_RETURN_TEST_PROFILES','').split(',')
                if selected!=[''] and profile[0] not in selected:continue
                engine=profile[1]
                if engine not in browsers:browsers[engine]=await getattr(p,engine).launch(headless=True)
                for case in ['automatic','manual','reload','resume','network_error','account_error','cancel']:await scenario(browsers[engine],profile,case)
        finally:
            for b in browsers.values():await b.close()
    summary={'cases':results,'passed':sum(x['passed'] for x in results),'total':len(results),'realOrders':0,'businessAPIsMocked':True}
    (OUT/Path(os.environ.get('NOVA_RETURN_TEST_RESULT','results.json')).name).write_text(json.dumps(summary,ensure_ascii=False,indent=2),encoding='utf-8')
    assert summary['passed']==summary['total'],'Some browser regression cases failed; see results JSON'
if __name__=='__main__':asyncio.run(main())
