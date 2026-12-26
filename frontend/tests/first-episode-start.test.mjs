import test from 'node:test'
import assert from 'node:assert/strict'
import vm from 'node:vm'
import { startLanding } from '../landing-start.js'
import { firstFragmentBytes, isFirstEpisodeLanding, isPublicFirstManifest } from '../src/hls-loader.js'

function landing(search, { native = false, path = '/', fail = false, prerendering = false, session, navigator = {} } = {}) {
  const links = [], requests = [], currentScript = {}
  const context = {
    performance, navigator,
    location: { pathname: path, search }, AbortSignal, URLSearchParams,
    fetch: async (url, options) => {
      requests.push([url, options.credentials])
      if (fail) throw new Error('network unavailable')
      return { ok: true, json: () => ({ code: 0, data: url.endsWith('/stream') ? { url: '/test.m3u8' } : session || { authenticated: false } }) }
    },
    document: {
      currentScript, prerendering, documentElement: { setAttribute() {} },
      createElement: () => ({ canPlayType: () => native ? 'maybe' : '' }),
      head: { appendChild(link) { links.push(link.href) } }
    }
  }
  const files = { js: ['app.js'], css: ['app.css'], sameOriginApi: true, hls: 'hls.js' }
  vm.runInNewContext(`(${startLanding})(${isFirstEpisodeLanding}, ${JSON.stringify(files)},${isPublicFirstManifest})`, context)
  return { links, requests, session: currentScript.sessionRequest, script: currentScript }
}

test('direct traffic opens one session and preloads HLS only if needed', async () => {
  const query = '?traffic_id=example&drama=1002&episode=1&utm_source=facebook'
  for (const native of [true, false]) {
    const result = landing(query, { native })
    assert.deepEqual(result.requests, [['/api/auth/me?firstDrama=1002', 'include']])
    assert.equal((await result.session).authenticated, false)
    assert.equal((await result.script.firstStream.request).url, '/test.m3u8')
    assert.deepEqual(result.requests[1], ['/api/dramas/1002/episodes/1/stream', 'include'])
    assert.equal(result.requests.length, 2)
    assert.ok(result.links.includes('app.js') && result.links.includes('app.css'))
    assert.equal(result.links.includes('hls.js'), !native)
  }
  assert.equal(await landing(query, { fail: true }).session, null)
  for (const skipped of [landing(query, { path: '/admin' }), landing(query, { prerendering: true }),
    landing(query + '&payment_order=order'), landing(query + '&login=success'), landing('', { prerendering: true }), landing('', { path: '/admin' })]) {
    assert.deepEqual(skipped.links, [])
    assert.deepEqual(skipped.requests, [])
  }
})

test('only ordinary first episode links start the decoder during app loading', () => {
  const direct = query => isFirstEpisodeLanding(new URLSearchParams(query))
  assert.equal(direct('drama=886&traffic_id=example'), true)
  assert.equal(direct('drama=886&episode=1'), true)
  for (const query of ['', 'drama=0', 'drama=886&episode=3', 'drama=886&login_code=test',
    'drama=886&login=success', 'drama=886&payment_order=test']) {
    assert.equal(direct(query), false, query)
  }
})

test('first fragment parsing responds to bandwidth, latency and data saver', () => {
  const fast = { effectiveType: '4g', downlink: 3, rtt: 100 }
  assert.equal(firstFragmentBytes(fast), 256 * 1024)
  assert.equal(firstFragmentBytes({ ...fast, downlink: 6 }), 128 * 1024)
  assert.equal(firstFragmentBytes({ ...fast, rtt: 300 }), 512 * 1024)
  for (const delta of [{ downlink: 2 }, { saveData: true }, { effectiveType: '3g' }]) {
    assert.equal(firstFragmentBytes({ ...fast, ...delta }), 0)
  }
  assert.equal(firstFragmentBytes(undefined), 0)
})

test('combined promotion startup uses only the authorized guest stream once',async()=>{
  const query='?traffic_id=campaign&drama=886&episode=1'
  const url='https://cdn.novadramasshort.com/nova/imports/test/886/hls/1/abcdef012345abcdef012345/index.m3u8'
  const session={authenticated:false, firstStream:{dramaId:886,url}}
  for(const options of [{},{native:true},{navigator:{connection:{saveData:true}}},{navigator:{connection:{effectiveType:'2g'}}}]){
    const x=landing(query,{session,...options})
    await x.session
    assert.deepEqual(x.requests,[['/api/auth/me?firstDrama=886','include']])
    assert.equal((await x.script.firstStream.request).url,url)
    assert.equal(x.links.includes(url),!options.native&&!options.navigator)
    assert.ok(x.script.firstStream.ready>=x.script.firstStream.requested)
  }
  for(const protectedUrl of ['/api/media/1/hls/index.m3u8',url+'?signature=test',url.replace('cdn.novadramasshort.com','other.invalid')]){
    const x=landing(query,{session:{...session,firstStream:{dramaId:886,url:protectedUrl}}})
    await x.session
    assert.ok(!x.links.includes(protectedUrl))
  }
  for(const other of [{...session,authenticated:true},{...session,firstStream:{dramaId:123,url}},{authenticated:false}]){
    const x=landing(query,{session:other})
    await x.session
    assert.equal(x.requests[1][0],'/api/dramas/886/episodes/1/stream')
    assert.ok(!x.links.includes(url))
  }
  const guest=landing(query,{session:{...session,checkoutGuest:{}}})
  await guest.session
  assert.equal(guest.script.firstStream,undefined)
  for(const search of ['?drama=886&episode=1','?drama=886&traffic_id=test','?drama=2147483648&episode=1&traffic_id=test']){
    const x=landing(search)
    await x.session
    assert.equal(x.requests[0][0],'/api/auth/me')
  }
})

test('current short first segments use the same safe path checks as legacy CDN releases',async()=>{
  const root='https://cdn.novadramasshort.com/nova/'
  const end='/886/hls/1/startup-1p5-v1/abcdef012345abcdef012345/index.m3u8'
  for(const url of [root+'maintenance/traffic-first-episode/20261220'+end,root+'imports/test'+end]){
    assert.ok(isPublicFirstManifest(url))
    const x=landing('?traffic_id=test&drama=886&episode=1',{session:{authenticated:false,firstStream:{dramaId:886,url}}})
    await x.session
    assert.equal(x.links.filter(h=>h===url).length,1)
    for(const bad of [url+'?s=1',url+'#x',url.replace('/1/','/2/'),url.replace('startup-1p5-v1','other'),url.replace('cdn.','untrusted.'),url.replace('index.m3u8','file.ts')]){
      assert.equal(isPublicFirstManifest(bad),false)
    }
  }
})


test('plain home starts one public feed alongside viewer resources only', async () => {
  const home = landing('')
  assert.deepEqual(home.links, ['app.js', 'app.css'])
  assert.deepEqual(home.requests, [['/api/home', 'include']])
  assert.equal((await home.script.homeRequest).ok, true)
  assert.equal(await landing('', { fail: true }).script.homeRequest, null)
  assert.equal(home.session, undefined)
})
