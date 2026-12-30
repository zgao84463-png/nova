import test from 'node:test'
import assert from 'node:assert/strict'
import vm from 'node:vm'
import { readLimited, firstVodSegment } from '../src/episode-preload.js'
import { startLanding } from '../landing-start.js'
import { heroSizes, posterCandidates } from '../src/poster-sizes.js'
import { firstFragmentBytes, isFirstEpisodeLanding, isPublicFirstManifest, preferAndroidMse } from '../src/hls-loader.js'

function landing(search, { native = false, path = '/', fail = false, prerendering = false, session, navigator = {}, sameOriginApi = true, responsive = true, MediaSource, cached, hidden = false } = {}) {
  const links = [], requests = [], currentScript = {}, images = [], hints = []
  const context = {
    performance, navigator, MediaSource, ReadableStream, TextDecoder, URL,
    location: { pathname: path, search }, AbortSignal, URLSearchParams,
    fetch: async (url, options) => {
      requests.push([url, options.credentials])
      if (fail) throw new Error('network unavailable')
      if (cached && url.endsWith('.m3u8')) return cached(url, options)
      return { ok: true, json: async () => ({ code: 0, data: url.endsWith('/stream') ? { url: '/test.m3u8' } : session || { authenticated: false } }) }
    },
    document: {
      currentScript, prerendering, hidden, documentElement: { setAttribute() {} },
      createElement: () => ({ ...(responsive ? {imageSrcset:''} : {}), canPlayType: () => native ? 'maybe' : '' }),
      head: { appendChild(link) { hints.push(link); if (link.as === 'image') images.push(link); else links.push(link.href) } }
    }
  }
  const files = { js: ['app.js'], css: ['app.css'], sameOriginApi, hls: 'hls.js', androidHls: 'light.js', heroSizes,
    admin: { js: ['admin.js'], css: ['admin.css'] }, catalog: { js: ['catalog.js'], css: ['catalog.css'] } }
  vm.runInNewContext(`(${startLanding})(${isFirstEpisodeLanding}, ${JSON.stringify(files)},${isPublicFirstManifest},${posterCandidates},${preferAndroidMse}, ${firstVodSegment}, ${readLimited})`, context)
  return { hints, page: context.document, source: context.location, network: navigator.connection, links, images, requests, session: currentScript.sessionRequest, script: currentScript }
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
  for (const skipped of [landing(query, { path: '/disputes' }), landing(query, { prerendering: true }),
    landing(query + '&payment_order=order'), landing(query + '&login=success'), landing('', { prerendering: true }), landing('', { path: '/terms' })]) {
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
  assert.equal(firstFragmentBytes({...fast,downlink:2},true),192 * 1024)
  assert.equal(firstFragmentBytes({...fast,downlink:6},true),128 * 1024)
  assert.equal(firstFragmentBytes({...fast,saveData:true},true),0)
  for (const network of [undefined, {effectiveType:'3g'}, {...fast, downlink:1.5}, {...fast, rtt:220}]) {
    assert.equal(firstFragmentBytes(network, true), 256 * 1024)
  }
})

test('only Android with MSE and a verified short TS playlist preloads the light decoder', async () => {
  const src = 'https://cdn.novadramasshort.com/nova/imports/test/123/hls/1/startup-1p5-v1/' + 'a'.repeat(24) + '/index.m3u8'
  const device = { userAgent: 'Android 14' }
  const supported = { isTypeSupported: type => type.includes('avc1') && type.includes('mp4a') }
  for (const [url, navigator, MediaSource, useLight] of [
    [src, device, supported, true], [src, device], [src, device, {isTypeSupported:()=>false}],
    [src, {userAgent:'iPhone'}, supported], [src, {...device, connection:{saveData:true}}, supported],
    [src, {...device, connection:{effectiveType:'2g'}}, supported],
    ...[src + '?signed=1', src.replace('startup-1p5-v1/', ''), src.replace('/1/', '/2/'),
      src.replace('cdn.', 'other.'), '/api/video/index.m3u8'].map(url => [url,device,supported])
  ]) {
    const session = { authenticated:false, firstStream:{ dramaId:123, url } }
    const x = landing('?traffic_id=demo&drama=123&episode=1', {native:true,session,navigator,MediaSource})
    await x.session
    assert.equal(x.links.includes('light.js'), !!useLight)
    assert.equal(x.links.includes(url), !!useLight)
    assert.ok(!x.links.includes('hls.js'))
    assert.equal((await x.script.firstStream.request).url, url)
  }
})

test('only warm one small public Android opener while the verified guest stream is still current', async () => {
  const url = 'https://cdn.novadramasshort.com/nova/imports/test/886/hls/1/startup-1p5-v1/' + 'a'.repeat(24) + '/index.m3u8'
  const session = { authenticated: false, firstStream: { dramaId: 886, url } }
  const query = '?drama=886&episode=1&traffic_id=sample'
  const playlist = '#EXTM3U\n#EXTINF:1.800000,\npart-0.ts\n#EXTINF:8,\npart-1.ts\n#EXT-X-ENDLIST'
  const network = { effectiveType: '4g', downlink: 6, rtt: 120, saveData: false }
  const launch = (changes = {}, manifest = playlist, cache = 'public, immutable') => landing(query, {
    native: true, session, MediaSource: { isTypeSupported: () => true },
    navigator: { userAgent: 'Android', connection: { ...network } },
    cached: (path, options) => {
      assert.equal(path, url)
      assert.equal(options.cache, 'force-cache')
      assert.equal(options.redirect, 'error')
      return new Response(manifest, { headers: { 'Cache-Control': cache } })
    },
    ...changes
  })
  const active = launch()
  await active.session
  const preload = active.hints.find(link => link.href === url)
  assert.equal(typeof preload.onload, 'function')
  await preload.onload()
  const segment = active.hints.filter(link => link.href.endsWith('.ts'))
  assert.equal(segment.length, 1)
  assert.equal(segment[0].href, new URL('part-0.ts', url).href)
  assert.equal(segment[0].crossOrigin, 'anonymous')
  assert.equal(segment[0].as, 'fetch')
  assert.equal(segment[0].rel, 'preload')
  for (const networkChange of [{ saveData: true }, { effectiveType: '3g' }, { downlink: 1 }, { rtt: 350 }]) {
    const x = launch({ navigator: { userAgent: 'Android', connection: { ...network, ...networkChange } } })
    await x.session
    assert.ok(!x.hints.some(link => link.onload))
  }
  for (const options of [
    { native: false }, { navigator: { userAgent: 'iPhone', connection: network } },
    { hidden: true }, { session: { ...session, authenticated: true } },
    { session: { ...session, firstStream: { dramaId: 888, url } } },
    { session: { ...session, firstStream: { dramaId: 886, url: url + '?private=test' } } },
    { session: { ...session, firstStream: { dramaId: 886, url: '/api/media/1/index.m3u8' } } }
  ]) {
    const x = launch(options)
    await x.session
    assert.ok(!x.hints.some(link => link.onload))
  }
  for (const change of [
    x => { delete x.script.firstStream }, x => { x.page.hidden = true },
    x => { x.source.search = '?drama=2' }, x => { x.network.saveData = true }
  ]) {
    const x = launch()
    await x.session
    change(x)
    await x.hints.find(link => link.href === url).onload()
    assert.equal(x.requests.length, 1)
  }
  for (const sample of [
    launch({}, playlist.replace('1.800000', '8.00')), launch({}, playlist.replace('#EXT-X-ENDLIST', '')),
    launch({}, playlist.replace('part-0.ts', '../other.ts')), launch({}, playlist.replace('part-1.ts', 'https://other.invalid/data.ts')),
    launch({}, playlist.replace('#EXTINF', '#EXT-X-KEY')), launch({}, playlist.replace('#EXTINF', '#EXT-X-BYTERANGE')),
    launch({}, playlist + 'a'.repeat(65536)), launch({}, playlist, 'private, no-store'),
    launch({ cached: () => { throw new TypeError('unavailable') } })
  ]) {
    await sample.session
    await sample.hints.find(link => link.href === url).onload()
    assert.equal(sample.links.some(href => href.endsWith('.ts')), false)
    assert.equal((await sample.script.firstStream.request).url, url)
  }
  const consumed = launch({ cached: () => {
    delete consumed.script.firstStream
    return new Response(playlist, { headers: { 'Cache-Control': 'public, immutable' } })
  } })
  await consumed.session
  await consumed.hints.find(link => link.href === url).onload()
  assert.ok(!consumed.links.some(href => href.endsWith('.ts')))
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
  assert.deepEqual(home.links, ['app.js', 'app.css', 'catalog.js', 'catalog.css'])
  assert.deepEqual(home.requests, [['/api/home', 'include']])
  assert.equal((await home.script.homeRequest).response.ok, true)
  assert.equal(await landing('', { fail: true }).script.homeRequest, null)
  assert.equal(home.session, undefined)
})

test('workspaces preload their own assets only and make no inline requests', () => {
  for (const path of ['/admin','/admin/marketing','/adminadmin','/adminadmin/marketing']) {
    const result = landing('?drama=18&episode=1', { path })
    assert.deepEqual(result.links, ['admin.js','admin.css'])
    assert.deepEqual(result.requests, [])
  }
  assert.deepEqual(landing('', { path: '/admin', prerendering: true }).links, [])
  assert.deepEqual(landing('', { sameOriginApi: false }).requests, [])
  assert.ok(!landing('?drama=18&episode=1').links.includes('catalog.js'))
})

test('the first responsive cover uses the same srcset and sizes as the viewer', async () => {
  for (const prefix of ['', 'sites/glowsshort.com/']) {
    const root = 'https://cdn.novadramasshort.com/' + prefix + 'nova/posters/v1/' + 'a'.repeat(64) + '/'
    const posterSizes = { 128: root+'128.jpg', 384: root+'384.jpg', 576: root+'576.jpg' }
    const item = { image: root+'original.jpg', posterSizes }
    const session = { hero: { enabled: true, items: [item, item] } }
    const result = landing('', { session })
    const { payload } = await result.script.homeRequest
    assert.equal((await payload).data, session)
    assert.equal(result.images.length, 1)
    const hint = result.images[0]
    assert.equal(hint.rel, 'preload')
    assert.equal(hint.imageSrcset, posterCandidates(posterSizes))
    assert.equal(hint.imageSizes, heroSizes)
    assert.equal(hint.fetchPriority, 'high')
    assert.equal(hint.href, undefined)
    assert.equal(hint.crossOrigin, undefined)
  }
})

test('skip speculative cover requests on slow connections, unsupported browsers and untrusted sources', async () => {
  const cover = 'https://cdn.novadramasshort.com/nova/posters/v1/' + 'b'.repeat(64) + '/384.jpg'
  const item = { image: 'original', posterSizes: {384: cover} }
  const session = { hero: { enabled: true, items: [item] } }
  for (const options of [
    { navigator: { connection: { saveData: true } } },
    { navigator: { connection: { effectiveType: 'slow-2g' } } },
    { responsive: false },
    { session: { hero: { enabled: false, items: [item] } } },
    ...[cover + '?signed=demo',cover.replace('cdn.', 'other.'),cover.replace('posters','private')]
      .map(url => ({ session: { hero: { enabled: true, items: [{ image: 'source', posterSizes: {384:url,576:cover} }] } } }))
  ]) {
    const result = landing('', { session, ...options })
    await (await result.script.homeRequest).payload
    assert.equal(result.images.length, 0)
  }
})
