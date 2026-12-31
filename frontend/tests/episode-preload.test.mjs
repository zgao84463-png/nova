import test from 'node:test'
import assert from 'node:assert/strict'
import {createEpisodePreloader,isPreloadedStream} from '../src/episode-preload.js'
import {preferAndroidMse,isPublicFirstManifest} from '../src/hls-loader.js'

const video = {currentTime:15, duration:80, bufferedAhead:12, readyState:4, paused:false}
const url = 'https://cdn.novadramasshort.com/nova/imports/show/123/hls/2/' + 'a'.repeat(24) + '/index.m3u8'
const playlist = '#EXTM3U\n#EXTINF:9,\nsegment-00000.ts\nsegment-00001.ts\n#EXT-X-ENDLIST'
function fixture(source = url, manifest = playlist) {
  const calls = []
  const loader = createEpisodePreloader('',async (path, options) => {
    calls.push({path, options})
    if (path.startsWith('/api/')) return source ? Response.json({code:0,data:{url:source}}) : new Response('',{status:402})
    if (path === source) return new Response(manifest)
    return new Response('test')
  })
  return {calls,loader}
}
const flush = () => new Promise(resolve=>setImmediate(resolve))
test('one low priority stream check, one VOD manifest, only first segment', async () => {
  const {calls,loader} = fixture()
  for(let i=0;i<8;i++) loader.sample(123,2,video)
  await flush()
  assert.deepEqual(calls.map(c=>c.path),['/api/dramas/123/episodes/2/stream',url,url.replace('index.m3u8','segment-00000.ts')])
  assert.equal(isPreloadedStream(url),true)
  assert.equal(isPreloadedStream(url+'?changed'),false)
  const mse = {isTypeSupported: () => true}
  for (const [source, connection, expected] of [
    [url,{},true], [url,{saveData:true},false], [url.replace(/a{24}/,'b'.repeat(24)),{},false]
  ]) {
    assert.equal(preferAndroidMse(source, {userAgent:'Android',connection}, mse, isPublicFirstManifest,
      isPreloadedStream(source)), expected)
  }
  assert.equal(calls[0].options.credentials,'include')
  assert.ok(calls.every(c=>c.options.priority==='low' && !c.options.method && c.options.redirect==='error'))
})
test('avoid competition with startup, stalls, paused video and constrained connections', () => {
  const {calls,loader} = fixture()
  for (const state of [{currentTime:2},{paused:true},{readyState:2},{bufferedAhead:2},{duration:NaN}]) loader.sample(123,2,{...video,...state})
  for (const c of [{saveData:true},{effectiveType:'2g'},{effectiveType:'slow-2g'}]) loader.sample(123,2,video,c)
  assert.equal(calls.length,0)
})
test('give startup and short buffers priority without delaying a fully buffered short clip', async () => {
  const {calls,loader} = fixture()
  for (const change of [{currentTime:6}, {currentTime:9.9}, {bufferedAhead:6}, {bufferedAhead:NaN}]) {
    loader.sample(123,2,{...video,...change})
  }
  loader.sample(123,2,video,{effectiveType:'3g'})
  assert.equal(calls.length,0)
  loader.sample(123,2,{...video,currentTime:4,duration:9,bufferedAhead:5},{effectiveType:'3g'})
  await flush()
  assert.equal(calls.length,3)
})
test('no follow-up for denied, proxy, signed, unrelated and stale sources', async () => {
  for (const src of [null,'/api/media/index.m3u8',url+'?signed=1',url.replace('/2/','/3/'),url.replace('cdn.','other.')]) {
    const {calls,loader} = fixture(src)
    loader.sample(123,2,video)
    await flush()
    assert.equal(calls.length,1)
  }
})
test('skip external segments, encrypted, oversize and live playlists',async () => {
  for (const m of [playlist.replace('segment-00000.ts','https://other.example/file.ts'),
    playlist.replace('segment-00001.ts','../not-local.ts'), playlist.replace('segment-00001.ts','segment-00001.ts?token=test'),
    playlist.replace('#EXTINF','#EXT-X-DEFINE'), playlist.replace('#EXTINF','#EXT-X-KEY'),playlist+'x'.repeat(65536),playlist.replace('#EXT-X-ENDLIST','')]) {
    const {calls,loader} = fixture(url,m)
    loader.sample(123,2,video)
    await flush()
    assert.equal(calls.length,2)
  }
})
test('switching stops a pending read even if transport ignores cancellation',async () => {
  const changed = url.replace(/a{24}/,'b'.repeat(24))
  const {calls,loader} = fixture(changed)
  loader.sample(123,2,video)
  loader.reset()
  await flush()
  assert.ok(calls[0].options.signal.aborted)
  assert.equal(calls.length,1)
  assert.equal(isPreloadedStream(changed),false)
})

test('the inline swipe reads only one authorized stream and offers it synchronously to one matching selection', async () => {
  const source = url.replace('/show/123/', '/show/456/')
  const { calls, loader } = fixture(source)
  for (const id of [0, -1, '123', NaN]) loader.prepareSwipe(id, 2)
  loader.prepareSwipe(123, 0)
  loader.prepareSwipe(123, 2)
  loader.prepareSwipe(123, 2)
  await flush()
  loader.prepareSwipe(123, 2)
  assert.deepEqual(calls.map(c => c.path), ['/api/dramas/123/episodes/2/stream'])
  const { credentials, priority, redirect, cache, method } = calls[0].options
  assert.deepEqual([credentials, priority, redirect, cache, method], ['include', 'low', 'error', 'no-store', undefined])
  assert.equal(isPreloadedStream(source), false)
  assert.equal(loader.takeSwipe(124, 2), null)
  assert.equal(loader.takeSwipe(123, 3), null)
  const taken = loader.takeSwipe(123, 2)
  assert.deepEqual(taken.stream, { url: source })
  assert.equal(await taken.pending, taken.stream)
  assert.equal(loader.takeSwipe(123, 2), null)
})

test('selection owns an in-flight swipe request even when the previous player resets', async () => {
  for (const denied of [true, false]) {
    const { calls, loader } = fixture(denied ? null : url)
    loader.prepareSwipe(123, 2)
    const taken = loader.takeSwipe(123, 2)
    assert.equal(taken.stream, null)
    loader.reset()
    assert.equal(loader.takeSwipe(123, 2), null)
    assert.equal(calls[0].options.signal.aborted, false)
    assert.deepEqual(await taken.pending, denied ? null : { url })
    assert.equal(calls.length, 1)
  }
})

test('a failed swipe check never retries or admits untrusted, protected or wrong-episode URLs', async () => {
  for (const reply of [
    () => { throw new Error('offline') }, () => new Response('bad JSON'),
    () => Response.json({ code: 402, data: { url } }),
    ...[null, [url], '/api/media/index.m3u8', url + '?signature=1', url.replace('/2/', '/3/'),
      url.replace('cdn.', 'other.')].map(source => () => Response.json({ code: 0, data: { url: source } }))
  ]) {
    let count = 0
    const loader = createEpisodePreloader('', async () => { count++; return reply() })
    loader.prepareSwipe(123, 2)
    await flush()
    loader.prepareSwipe(123, 2)
    assert.equal(loader.takeSwipe(123, 2), null)
    assert.equal(count, 1)
  }
})

test('a swipe URL expires five minutes from request, including delayed responses after claiming', async () => {
  for (const elapsed of [-1, 300000, 300001]) for (const inFlight of [true, false]) {
    let now = 100
    const loader = createEpisodePreloader('', async () => Response.json({ code: 0, data: { url } }), () => now)
    loader.prepareSwipe(123, 2)
    const taken = inFlight && loader.takeSwipe(123, 2)
    if (!inFlight) await flush()
    now += elapsed
    const stream = taken ? await taken.pending : loader.takeSwipe(123, 2)?.stream
    assert.equal(stream?.url, elapsed === 300000 ? url : undefined)
  }
})

test('unclaimed swipe requests cannot survive cancellation or overwrite a newer drama', async () => {
  for (const action of ['cancel', 'reset', 'replace']) {
    const { calls, loader } = fixture()
    loader.prepareSwipe(123, 2)
    if (action === 'replace') loader.prepareSwipe(124, 2)
    else loader[action]()
    await flush()
    assert.equal(calls[0].options.signal.aborted, true)
    assert.equal(loader.takeSwipe(123, 2), null)
    if (action === 'replace') assert.equal(loader.takeSwipe(124, 2).stream.url, url)
  }
  const { calls, loader } = fixture()
  loader.prepareSwipe(123, 2)
  loader.sample(123, 2, video)
  await flush()
  assert.equal(loader.takeSwipe(123, 2).stream.url, url)
  assert.equal(calls.filter(c => c.path.endsWith('.ts')).length, 1)
})
