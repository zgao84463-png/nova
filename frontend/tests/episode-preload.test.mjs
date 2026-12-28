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
