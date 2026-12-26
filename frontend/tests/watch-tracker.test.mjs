import test from 'node:test'
import assert from 'node:assert/strict'
import { createWatchTracker, createWatchTransport } from '../src/watch-tracker.js'

const settle = () => new Promise(resolve => setImmediate(resolve))
function fixture(sendOverride) {
  let clock = 100000, visible = true, count = 0
  const media = { currentTime: 0, duration: 200 }, sent = []
  const send = (payload, leaving) => { sent.push({ payload: { ...payload }, leaving }); return sendOverride?.(payload, leaving) }
  const tracker = createWatchTracker({ read: () => media, send, now: () => clock, visible: () => visible, uuid: () => String(++count).padStart(32, '0') })
  const advance = (seconds, movement = seconds) => { for (let i = 0; i < seconds; i++) { clock += 1000; media.currentTime += movement / seconds; tracker.tick() } }
  return { tracker, media, sent, advance, hide() { visible = false }, show() { visible = true }, context: { dramaId: 25, episode: 1 } }
}

test('records real play and exit position separately from paused time and seeking', async () => {
  const f = fixture(); f.tracker.tick(); assert.equal(f.sent.length, 0)
  f.tracker.playing(f.context); await settle(); f.advance(5); f.tracker.pause(); await settle()
  f.advance(10, 0); f.media.currentTime = 90; f.tracker.playing(f.context); f.advance(3)
  f.tracker.end('CLOSE'); await settle()
  const last = f.sent.at(-1)
  assert.equal(last.payload.position, 93); assert.equal(last.payload.watchedSeconds, 8)
  assert.equal(last.payload.duration, 200); assert.equal(last.payload.event, 'CLOSE'); assert.equal(last.leaving, true)
  f.tracker.end('PAGE_LEAVE'); assert.equal(f.sent.at(-1), last)
})

test('heartbeat counts do not include stalls, seek jumps or buffering', async () => {
  const f = fixture(); f.tracker.playing(f.context); await settle()
  f.advance(5); f.advance(4, 0); f.media.currentTime = 180; f.tracker.sample()
  f.tracker.waiting(); f.advance(4, 0); f.tracker.playing(f.context); f.advance(2)
  await settle(); const heartbeat = f.sent.find(row => row.payload.event === 'HEARTBEAT')
  assert.ok(heartbeat); assert.equal(heartbeat.payload.watchedSeconds, 7)
  assert.equal(heartbeat.leaving, false)
})

test('terminal keepalive sends immediately while an earlier start is still in flight', async () => {
  let release
  const f = fixture(payload => payload.event === 'START' ? new Promise(resolve => { release = resolve }) : Promise.resolve())
  f.tracker.playing(f.context); f.advance(3); f.tracker.end('PAGE_LEAVE')
  assert.equal(f.sent.length, 2); assert.equal(f.sent[1].payload.sequence, 2); assert.equal(f.sent[1].leaving, true)
  release(); await settle(); f.tracker.tick(); await settle(); assert.equal(f.sent.length, 2)
})

test('failed final is retried with the same session and sequence without blocking playback', async () => {
  let failed = false
  const f = fixture(payload => { if (payload.event === 'CLOSE' && !failed) { failed = true; return Promise.reject(new Error('offline')) } })
  f.tracker.playing(f.context); await settle(); f.advance(2); f.tracker.end('CLOSE'); await settle()
  f.advance(14, 0); assert.equal(f.sent.filter(row => row.payload.event === 'CLOSE').length, 1)
  f.advance(1, 0); await settle()
  const finals = f.sent.filter(row => row.payload.event === 'CLOSE'); assert.equal(finals.length, 2); assert.deepEqual(finals[0], finals[1])
})

test('background ends a segment and foreground play creates a fresh session', async () => {
  const f = fixture(); f.tracker.playing(f.context); await settle(); f.advance(3); f.hide(); f.tracker.end('BACKGROUND'); await settle()
  f.advance(20, 0); f.tracker.playing(f.context); assert.equal(f.sent.length, 2)
  f.show(); f.tracker.playing(f.context); await settle(); f.advance(2); f.tracker.end('ENDED'); await settle()
  assert.equal(f.sent.at(-1).payload.watchedSeconds, 2); assert.notEqual(f.sent[0].payload.sessionId, f.sent.at(-1).payload.sessionId)
})

test('pause sends a checkpoint and switching episodes cannot reuse a watch session', async () => {
  const f = fixture(); f.tracker.playing(f.context); await settle(); f.advance(2); f.tracker.pause(); await settle(); f.advance(16, 0); await settle()
  assert.equal(f.sent.at(-1).payload.event, 'PAUSE')
  f.tracker.playing({ dramaId: 25, episode: 2 }); await settle()
  assert.equal(f.sent.at(-2).payload.event, 'EPISODE_CHANGE'); assert.equal(f.sent.at(-1).payload.episode, 2)
  assert.notEqual(f.sent.at(-2).payload.sessionId, f.sent.at(-1).payload.sessionId)
})

test('identity reset discards unsent old-account retries', async () => {
  const f = fixture(() => Promise.reject(new Error('offline')))
  f.tracker.playing(f.context); await settle(); f.tracker.end('LOGOUT'); await settle(); const count = f.sent.length
  f.tracker.reset(); f.advance(30, 0); await settle(); assert.equal(f.sent.length, count)
})

test('transport uses credentialed CSRF POST and keepalive, never beacons without CSRF', async () => {
  const original = globalThis.fetch, calls = []
  try {
    globalThis.fetch = async (url, options) => { calls.push({ url, options }); return { ok: true, status: 200, json: async () => ({ data: url.endsWith('/csrf') ? { token: 'test-csrf' } : { views: 12345 } }) } }
    const transport = createWatchTransport('https://example.test'); await transport.prepare()
    assert.deepEqual(await transport.send({ event: 'CLOSE', subject: undefined }, true), { views: 12345 })
    assert.equal(calls[1].url, 'https://example.test/api/me/playback'); assert.equal(calls[1].options.keepalive, true)
    assert.equal(calls[1].options.credentials, 'include'); assert.equal(calls[1].options.headers['X-XSRF-TOKEN'], 'test-csrf')
    assert.equal(calls[1].options.method, 'POST'); assert.equal(calls[1].options.body.includes('subject'), false)
    transport.reset(); await transport.prepare(); assert.equal(calls.length, 3)
  } finally { globalThis.fetch = original }
})
