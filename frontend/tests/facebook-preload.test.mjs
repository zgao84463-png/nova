import test from 'node:test'
import assert from 'node:assert/strict'
import vm from 'node:vm'
import { startLanding } from '../landing-start.js'
import { isFirstEpisodeLanding, isPublicFirstManifest, preferAndroidMse } from '../src/hls-loader.js'
import { firstVodSegment, readLimited } from '../src/episode-preload.js'
import { posterCandidates } from '../src/poster-sizes.js'
import { isFacebookBrowser } from '../src/facebook-inline.js'

const source = 'https://cdn.novadramasshort.com/nova/imports/d/886/hls/1/startup-1p5-v1/' + 'b'.repeat(24) + '/index.m3u8'
const agent = 'Mozilla/5.0 (iPhone) Mobile [FBAN/FBIOS;FBAV/591.0;]'
const search = '?drama=886&episode=1&traffic_id=fixture'

async function landing(overrides = {}) {
  const doc = new EventTarget(), win = new EventTarget()
  const requests = [], loads = [], plays = []
  const timers = new Set()
  const location = { pathname: '/', search }
  const script = {}
  const firstStream = { dramaId: 886, url: source }
  const nav = { userAgent: agent, ...overrides.device }
  const session = { authenticated: false, firstStream, ...overrides.session }
  const video = Object.assign(new EventTarget(), {
    canPlayType: () => overrides.noHls ? '' : 'maybe', paused: true, autoplay: false, isConnected: false,
    getAttribute(name) { return this[name] },
    setAttribute(name, value) { this[name] = value },
    removeAttribute() { this.url = null },
    load() { this.reset = true },
    play() { plays.push('play') }
  })
  Object.defineProperty(video, 'src', {
    get: () => video.url,
    set(url) {
      loads.push({ url, muted: video.muted, defaultMuted: video.defaultMuted, inline: video.playsInline,
        autoplay: video.autoplay, preload: video.preload, legacy: video['webkit-playsinline'] })
      video.url = url
    }
  })
  Object.assign(doc, { currentScript: script, hidden: false, visibilityState: 'visible',
    ...overrides.page, documentElement: { setAttribute() {} }, head: { appendChild() {} },
    createElement: tag => tag === 'video' ? video : {} })
  location.search = overrides.search ?? search
  const env = {
    window: win, document: doc, location, URLSearchParams, AbortSignal, performance, navigator: nav,
    fetch: async url => {
      requests.push(url)
      return { ok: true, json: async () => ({ code: 0, data: session }) }
    },
    setTimeout(cb) { timers.add(cb); return cb },
    clearTimeout(cb) { timers.delete(cb) }
  }
  const files = { js: ['app.js'], css: [], sameOriginApi: true, admin: { js: [], css: [] } }
  vm.runInNewContext('(' + startLanding + ')(' +
    [isFirstEpisodeLanding, JSON.stringify(files), isPublicFirstManifest, posterCandidates, preferAndroidMse,
      firstVodSegment, readLimited, isFacebookBrowser].join(',') + ')', env)
  await script.sessionRequest
  return { script, requests, loads, plays, timers, video, doc, win, location, nav }
}

test('authorized Facebook iOS landing prepares a single muted inline source without playback or traffic writes', async () => {
  const a = await landing()
  assert.deepEqual(a.requests, ['/api/auth/me?firstDrama=886'])
  assert.deepEqual(a.loads, [{ url: source, muted: true, defaultMuted: true, inline: true,
    autoplay: false, preload: 'auto', legacy: '' }])
  assert.equal(a.plays.length, 0)
  const prep = a.script.firstStream.prepared
  a.video.dispatchEvent(new Event('loadedmetadata'))
  const v = prep.take(source)
  assert.equal(v.video, a.video)
  assert.ok(Number.isInteger(v.metadataAt))
  assert.equal(a.timers.size, 0)
  assert.ok(!prep.take(source))
  a.doc.hidden = true
  a.doc.dispatchEvent(new Event('visibilitychange'))
  a.win.dispatchEvent(new Event('pagehide'))
  assert.equal(a.video.src, source, 'the player now owns the resource')
  assert.equal(a.loads.length, 1)
})

test('no speculative reads outside a visible, authorized public Facebook iOS promotion', async () => {
  for (const opts of [
    { device:{userAgent:'iPhone Instagram 300 [FBAV/530]'} }, { device:{userAgent:'iPhone Safari'} },
    { device:{userAgent:'Android [FBAV/591.0;]'} }, { noHls:true },
    { device:{connection:{saveData:true}} }, { device:{connection:{effectiveType:'2g'}} },
    { page:{hidden:true} }, { page:{prerendering:true} }, { session:{authenticated:true} },
    { session:{checkoutGuest:{}} }, { session:{firstStream:{dramaId:887,url:source}} },
    { search:'?drama=886&episode=1' }, { search:search+'&login=success' },
    { search:search+'&payment_order=test' }, { search:search.replace('episode=1','episode=2') },
    ...[source+'?private=1', source.replace('/hls/1/', '/hls/2/'), '/api/media/1/private.m3u8',
      source.replace('cdn.novadramasshort.com','other.invalid')].map(url=>({session:{firstStream:{dramaId:886,url}}}))
  ]) {
    const a = await landing(opts)
    assert.equal(a.loads.length, 0, JSON.stringify(opts))
    assert.equal(a.timers.size, 0)
  }
})

test('abandoned, expired, failed or mismatched preparations cannot reach the player', async () => {
  for (const reason of ['hidden','exit','deadline','wrong','changed','failed','pause','saveData']) {
    const a=await landing()
    const prep=a.script.firstStream.prepared
    if (reason==='hidden') {
      a.doc.hidden = true
      a.doc.dispatchEvent(new Event('visibilitychange'))
      a.doc.hidden = false
    }
    if (reason==='exit') a.win.dispatchEvent(new Event('pagehide'))
    if (reason==='deadline') for (const cb of [...a.timers]) cb()
    if (reason==='changed') a.location.search='?drama=2'
    if (reason==='failed') a.video.error={code:4}
    if (reason==='pause') a.video.paused=false
    if (reason==='saveData') a.nav.connection={saveData:true}
    assert.ok(!prep.take(reason==='wrong' ? source+'?other' : source), reason)
    assert.equal(a.timers.size,0)
    assert.equal(a.video.reset,true)
    assert.equal(a.plays.length,0)
  }
})

test('native Facebook iOS also prepares short first segments in the local import layout', async () => {
  const base = source.replace('/imports/d/886/', '/imports/local/20260101-release-a1/show-token/')
  for (const url of [base,base.replace('show-token','b'.repeat(24))]) {
    const session = { firstStream:{dramaId:886,url} }
    const a = await landing({session})
    assert.equal(a.loads.length, 1)
    assert.equal(a.script.firstStream.prepared.take(url).video, a.video)
    assert.equal(isPublicFirstManifest(url), false, 'a native preload must not widen the MSE decoder allowlist')
    assert.equal((await landing({session,device:{userAgent:'Android FBAV/591'}})).loads.length,0)
    assert.equal((await landing({session,device:{userAgent:'iPhone Safari'}})).loads.length,0)
  }
  for (const bad of [
    base + '?token=x', base + '#t=1', base.replace('/hls/1/', '/hls/2/'), base.replace('/local/', '/external/'),
    base.replace('show-token', '../show-token'), base.replace('show-token','%2e%2e'), base.replace('show-token','show/file'),
    base.replace('20260101-', ''), base.replace('/startup-1p5-v1/', '/'), base.replace('/index.m3u8','/index.mp4'),
    base.replace('https:', 'http:'), base.replace('.com/', '.com.other.invalid/'), base.replace('b'.repeat(24), 'short')
  ]) {
    const a=await landing({session:{firstStream:{dramaId:886,url:bad}}})
    assert.equal(a.loads.length, 0, bad)
  }
})
