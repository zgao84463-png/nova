import test from 'node:test'
import assert from 'node:assert/strict'
import { createEpisodeSwipe } from '../src/player-gestures.js'
import { playbackShare, channelShareUrl, shareWithDevice, isAppleDevice } from '../src/playback-share.js'

function fixture(options = {}) {
  const changes = [], offsets = []
  const state = { enabled: true, blocked: false }
  const swipe = createEpisodeSwipe({ enabled: () => state.enabled, blocked: () => state.blocked,
    onSwipe: direction => changes.push(direction), onOffset: value => offsets.push(value), settleDuration: () => 0, ...options })
  const target = { closest: () => null }
  const touch = (x, y, id = 1) => ({ identifier: id, clientX: x, clientY: y })
  const event = (x, y, timeStamp = 0, options = {}) => ({ touches: [touch(x, y)], changedTouches: [touch(x, y)],
    timeStamp, target, currentTarget: { getBoundingClientRect: () => ({ bottom: 800, height: 800 }) },
    cancelable: true, preventDefault() { this.prevented = true }, ...options })
  return { swipe, state, changes, offsets, event, touch }
}

test('vertical gestures select exactly one adjacent episode and reset drag feedback', () => {
  const { swipe, changes, offsets, event } = fixture()
  swipe.start(event(150, 450)); const move = event(155, 300, 150); swipe.move(move); swipe.end(event(155, 300, 250))
  assert.equal(move.prevented, true); assert.deepEqual(changes, ['next']); assert.equal(offsets.at(-1), 0)
  swipe.end(event(155, 300, 300)); assert.equal(changes.length, 1)
  swipe.start(event(150, 300, 400)); swipe.end(event(145, 450, 650)); assert.deepEqual(changes, ['next', 'previous'])
})

test('taps, short drags and horizontal seeking do not switch episodes', () => {
  for (const [x, y, time] of [[151, 450, 100], [151, 410, 200], [330, 420, 200]]) {
    const { swipe, changes, event } = fixture()
    swipe.start(event(150, 450)); swipe.move(event(x, y, time)); swipe.end(event(x, y, time)); assert.deepEqual(changes, [])
  }
})

test('drag follows the finger and changes episode only after the full-screen settle', () => {
  let finish
  const phases = []
  const { swipe, changes, offsets, event } = fixture({ settleDuration: () => 260,
    schedule: callback => { finish = callback; return 1 }, onPhase: phase => phases.push(phase) })
  swipe.start(event(150, 500)); swipe.move(event(150, 260, 200))
  assert.equal(offsets.at(-1), -240); assert.equal(phases.at(-1), 'dragging')
  swipe.end(event(150, 260, 220))
  assert.equal(offsets.at(-1), -800); assert.equal(phases.at(-1), 'settling'); assert.deepEqual(changes, [])
  swipe.start(event(150, 500, 230)); swipe.end(event(150, 260, 240))
  finish(); assert.deepEqual(changes, ['next']); assert.equal(offsets.at(-1), 0); assert.equal(swipe.isBusy, false)
})

test('quick flicks and slow deliberate drags commit, while short slow drags snap back', () => {
  for (const [distance, duration, expected] of [[65, 60, ['next']], [240, 1600, ['next']], [65, 1000, []]]) {
    const { swipe, changes, event } = fixture()
    swipe.start(event(150, 500)); swipe.move(event(150, 500 - distance, duration)); swipe.end(event(150, 500 - distance, duration + 10))
    assert.deepEqual(changes, expected)
  }
})

test('first/last episode edges resist dragging and never request a missing episode', () => {
  const { swipe, changes, offsets, event } = fixture({ canSwipe: () => false })
  swipe.start(event(150, 500)); swipe.move(event(150, 200, 200)); assert.equal(offsets.at(-1), -54)
  swipe.end(event(150, 200, 250)); assert.deepEqual(changes, []); assert.equal(offsets.at(-1), 0)
})

test('closing or opening an overlay during settlement prevents stale navigation', () => {
  for (const cancel of [true, false]) {
    let finish, removed
    const { swipe, state, changes, event } = fixture({ settleDuration: () => 260,
      schedule: callback => { finish = callback; return 7 }, unschedule: id => { removed = id } })
    swipe.start(event(150, 500)); swipe.move(event(150, 200, 200)); swipe.end(event(150, 200, 250))
    if (cancel) { swipe.cancel(); assert.equal(removed, 7) }
    else { state.blocked = true; finish() }
    assert.deepEqual(changes, [])
  }
})

test('horizontal intent cannot turn into an accidental vertical episode swipe', () => {
  const { swipe, changes, event } = fixture()
  swipe.start(event(150, 450)); swipe.move(event(200, 455, 50)); swipe.end(event(155, 250, 200)); assert.deepEqual(changes, [])
})

test('the play surface allows episode swipes without making a tap select another episode', () => {
  const { swipe, changes, event } = fixture()
  const target = { closest: selector => selector.includes('button') && !selector.includes(':not([data-episode-swipe])') ? {} : null }
  swipe.start(event(150, 500, 0, { target }))
  swipe.end(event(150, 501, 10))
  assert.deepEqual(changes, [])
  swipe.start(event(150, 500, 20, { target }))
  const move = event(150, 220, 230)
  swipe.move(move)
  assert.equal(move.prevented, true)
  swipe.end(event(150, 220, 260))
  assert.deepEqual(changes, ['next'])
})

test('a deliberate play tap starts synchronously on release without a second click', () => {
  const target = { closest: selector => selector === 'button[data-episode-swipe]' ? target : null }
  let plays = 0
  const { swipe, event, changes } = fixture({ onPlayTap: () => { plays++; return true } })
  swipe.start(event(54, 300, 50, { target }))
  const end = event(60, 296, 205, { target, touches: [] })
  swipe.end(end)
  assert.equal(plays, 1)
  assert.equal(end.prevented, true)
  assert.deepEqual(changes, [])
  swipe.end(end)
  assert.equal(plays, 1)
})

test('Facebook inline taps work without a cancelable release or synthesized click, including wide iPads', () => {
  const target = { closest: selector => selector === 'button[data-episode-swipe]' ? target : null }
  for (const wide of [false, true]) {
    for (const inlineTap of [false, true]) {
      let plays = 0
      const { swipe, event, changes, state } = fixture({
        inlineTap, onPlayTap: () => { plays++; return true }
      })
      state.enabled = !wide
      swipe.start(event(50, 300, 0, { target }))
      const end = event(53, 305, 140, { target, cancelable: false, touches: [] })
      swipe.end(end)
      assert.equal(plays, inlineTap ? 1 : 0)
      assert.equal(end.prevented, undefined)
      swipe.start(event(50, 300, 300, { target }))
      swipe.move(event(50, 236, 350, { target }))
      swipe.end(event(50, 300, 405, { target, cancelable: false, touches: [] }))
      assert.equal(plays, inlineTap ? 1 : 0)
      assert.deepEqual(changes, [])
    }
  }
})

test('extra travel only counts for a short press beginning and ending on the inline play control', () => {
  for (const mode of ['slight', 'diagonal', 'edge', 'outside', 'return', 'hold', 'poster', 'cancel', 'pinch', 'swipe']) {
    const { swipe, event, changes, touch } = fixture({
      inlineTap: true, onPlayTap: () => { plays++; return true }
    })
    let plays = 0
    const control = {
      contains: node => node === control,
      ownerDocument: { elementFromPoint: () => mode === 'outside' ? null : control }
    }
    const target = { closest: selector => selector === 'button[data-episode-swipe]' ? target
      : selector === '[data-inline-play]' && mode !== 'poster' ? control : null }
    const x = mode === 'diagonal' ? 114 : 100
    const y = mode === 'swipe' ? 160 : mode === 'edge' ? 323 : mode === 'diagonal' ? 314 : 318
    swipe.start(event(100, 300, 10, { target }))
    swipe.move(event(x, y, 90, { target }))
    if (mode === 'return') swipe.move(event(100, 336, 105, { target }))
    if (mode === 'cancel') swipe.cancel()
    if (mode === 'pinch') swipe.move(event(x, y, 104, { target, touches: [touch(x,y), touch(230,170,2)] }))
    swipe.end(event(x, y, mode === 'hold' ? 670 : 150, { target, touches: [] }))
    assert.equal(plays, ['slight', 'diagonal'].includes(mode) ? 1 : 0, mode)
    assert.deepEqual(changes, mode === 'swipe' ? ['next'] : [], mode)
  }
})

function inlineFixture(options = {}) {
  const steps = []
  const poster = { closest: selector => selector === 'button[data-episode-swipe]' ? poster : null }
  const control = { closest: selector => selector === '[data-inline-play]' ? control : poster.closest(selector),
    contains: node => node === control, ownerDocument: { elementFromPoint: () => control } }
  const context = fixture({ inlineTap: true, onPlayStep: step => steps.push(step),
    onPlayTap: () => { steps.push('play'); return true }, ...options })
  const press = (target, time = 0) => context.swipe.start(context.event(100, 400, time, { target }))
  const release = (target, y = 400, time = 150, extra = {}) =>
    context.swipe.end(context.event(100, y, time, { target, touches: [], cancelable: false, ...extra }))
  return { ...context, steps, poster, control, press, release }
}

test('the inline poster accepts exactly 12px with or without touchmove, never a larger excursion', () => {
  for (const dy of [-13, -12, 12, 13]) for (const moved of [true, false]) {
    const { swipe, event, steps, poster, press, release, changes } = inlineFixture()
    press(poster)
    if (moved) swipe.move(event(100, 400 + dy, 90, { target: poster }))
    assert.deepEqual(steps, ['TOUCH', 'POSTER'])
    release(poster, 400 + dy)
    assert.deepEqual(steps, ['TOUCH', 'POSTER', 'RELEASE', Math.abs(dy) === 12 ? 'play' : moved ? 'DRAG' : 'MOVED'])
    assert.deepEqual(changes, [])
  }
  const { swipe, event, steps, poster, press, release } = inlineFixture()
  press(poster)
  swipe.move(event(110, 410, 80, { target: poster }))
  release(poster)
  assert.deepEqual(steps, ['TOUCH', 'POSTER', 'RELEASE', 'MOVED'])
})

test('only a fresh inline play press can interrupt a snapback, never a committed episode switch', () => {
  for (const mode of ['play', 'other', 'blocked', 'switch', 'cancel', 'ordinary']) {
    let finish, cleared
    const { swipe, event, steps, state, poster, control, press, release, changes, offsets } = inlineFixture({
      inlineTap: mode !== 'ordinary', canSwipe: direction => direction === 'next',
      settleDuration: () => 260, schedule: callback => { finish = callback; return 42 },
      unschedule: timer => { cleared = timer }
    })
    const commit = mode === 'switch' || mode === 'cancel'
    const y = commit ? 200 : 470
    press(poster)
    swipe.move(event(100, y, 70, { target: poster }))
    release(poster, y, 90)
    assert.equal(swipe.isBusy, true)
    assert.deepEqual(steps, mode === 'ordinary' ? [] : ['TOUCH', 'POSTER', 'RELEASE', commit ? 'SWIPE' : 'DRAG'])
    steps.length = 0
    state.blocked = mode === 'blocked'
    const target = mode === 'other' ? { closest: () => null } : control
    press(target, 140)
    if (mode === 'cancel') swipe.cancel({ type: 'touchcancel' })
    else release(target, 404, 210)
    if (mode === 'play') {
      assert.deepEqual(steps, ['TOUCH', 'PLAY_CONTROL', 'RELEASE', 'play'])
      assert.equal(cleared, 42)
      assert.equal(offsets.at(-1), 0)
    } else {
      assert.equal(cleared, undefined)
      assert.equal(swipe.isBusy, true)
      if (mode === 'ordinary' || mode === 'other') assert.deepEqual(steps, [])
      else assert.deepEqual(steps, ['TOUCH', 'PLAY_CONTROL', commit ? 'BUSY' : 'INACTIVE', ...(mode === 'cancel' ? [] : ['RELEASE'])])
      finish()
    }
    assert.equal(swipe.isBusy, false)
    assert.deepEqual(changes, commit ? ['next'] : [])
  }
})

test('inline gestures distinguish a cancelled touch from an ignored or refused release', () => {
  for (const [mode, expected] of [
    ['cancel', ['CANCELLED']], ['program', []], ['multi', ['MULTI', 'RELEASE']],
    ['multiEnd', ['RELEASE', 'MULTI']], ['hold', ['RELEASE', 'HOLD']], ['horizontal', ['MOVED', 'RELEASE']],
    ['overlay', ['RELEASE', 'INACTIVE']], ['mismatch', ['RELEASE', 'INACTIVE']], ['refused', ['RELEASE', 'INACTIVE']]
  ]) {
    const { swipe, state, event, touch, steps, control, press, release, changes } = inlineFixture(
      mode === 'refused' ? { onPlayTap: () => false } : {})
    press(control)
    if (mode === 'cancel') swipe.cancel({ type: 'touchcancel' })
    if (mode === 'program') swipe.cancel()
    if (mode === 'multi') swipe.start(event(100, 400, 15, { target: control, touches: [touch(100, 400), touch(150, 410, 2)] }))
    if (mode === 'horizontal') swipe.move(event(130, 400, 90, { target: control }))
    if (mode === 'overlay') state.blocked = true
    release(mode === 'mismatch' ? { closest: () => null } : control, mode === 'multiEnd' ? 200 : 400,
      mode === 'hold' ? 500 : 150, mode === 'multiEnd' ? { touches: [touch(150, 410, 2)] } : {})
    assert.deepEqual(steps, ['TOUCH', 'PLAY_CONTROL', ...expected], mode)
    assert.deepEqual(changes, [], mode)
  }
})

test('a committed inline swipe can start the next episode once in the actual release handler', () => {
  for (const cancelable of [true, false]) for (const handled of [true, false]) {
    let finish
    const { swipe, event, steps, control, press, changes, offsets } = inlineFixture({
      settleDuration: () => 260, schedule: callback => { finish = callback; return 1 },
      onInlineSwipe(direction, release) {
        assert.equal(release, end)
        steps.push(direction)
        return handled
      }
    })
    const end = event(100, 340, 95, { target: control, touches: [], cancelable })
    press(control)
    swipe.move(event(100, 340, 75, { target: control }))
    assert.deepEqual(steps, ['TOUCH', 'PLAY_CONTROL'])
    swipe.end(end)
    swipe.end(end)
    assert.deepEqual(steps, ['TOUCH', 'PLAY_CONTROL', 'RELEASE', 'SWIPE', 'next'])
    assert.equal(end.prevented, handled && cancelable ? true : undefined)
    assert.deepEqual(changes, [])
    assert.equal(swipe.isBusy, !handled)
    if (handled) assert.equal(finish, undefined)
    else finish()
    assert.equal(offsets.at(-1), 0)
    assert.deepEqual(changes, handled ? [] : ['next'])
  }
})

test('the inline swipe shortcut excludes taps, snapbacks, invalid touches and ordinary navigation', () => {
  for (const mode of ['tap', 'snap', 'previous', 'unavailable', 'cancel', 'blocked', 'multi', 'busy', 'ordinary', 'video']) {
    const { swipe, event, touch, state, poster, press, release, changes } = inlineFixture({
      inlineTap: mode !== 'ordinary', onInlineSwipe: () => assert.fail(mode),
      canSwipe: () => mode !== 'unavailable'
    })
    const target = mode === 'video' ? { closest: () => null } : poster
    const y = mode === 'tap' ? 400 : mode === 'snap' ? 375 : mode === 'previous' ? 600 : 200
    press(target)
    swipe.move(event(100, y, 85, { target }))
    if (mode === 'cancel') swipe.cancel({ type: 'touchcancel' })
    if (mode === 'blocked') state.blocked = true
    if (mode === 'multi') swipe.start(event(100, y, 100, { target, touches: [touch(100, y), touch(140, y, 2)] }))
    release(target, y, 130, mode === 'busy' ? { touches: [touch(145, y, 2)] } : {})
    assert.deepEqual(changes, ['ordinary', 'video'].includes(mode) ? ['next'] : mode === 'previous' ? ['previous'] : [], mode)
  }
})

test('release must belong to the same play surface and cannot be a swipe, pinch or cancelled gesture', () => {
  const target = { closest: selector => selector === 'button[data-episode-swipe]' ? target : null }
  const other = { closest: () => null }
  let plays = 0
  const { swipe, event, touch, state } = fixture({ onPlayTap: () => { plays++; return true } })
  for (const mode of ['pinch', 'far', 'newTarget', 'hold', 'cancel', 'busy', 'blocked', 'dragBack', 'ordinary', 'scroll']) {
    state.blocked = false
    swipe.start(event(40, 300, 10, { target: mode === 'ordinary' ? other : target }))
    if (mode === 'pinch') swipe.move(event(40, 301, 20, { touches: [touch(40,301),touch(55,309,2)] }))
    if (mode === 'dragBack') swipe.move(event(40, 345, 20))
    if (mode === 'scroll') swipe.move(event(120, 300, 20))
    if (mode === 'cancel') swipe.cancel()
    if (mode === 'blocked') state.blocked = true
    const end = event(mode === 'far' ? 87 : 40, 300, mode === 'hold' ? 900 : 120, {
      target: mode === 'newTarget' ? other : target, touches: mode === 'busy' ? [touch(58,300,2)] : [] })
    swipe.end(end)
    assert.equal(plays, 0, mode)
  }
})

test('when release does not start playback the regular accessible click is retained', () => {
  const target = { closest: selector => selector === 'button[data-episode-swipe]' ? target : null }
  const { swipe, event } = fixture({ onPlayTap: () => false })
  swipe.start(event(45, 190, 1, { target }))
  const end = event(45, 190, 150, { target, touches: [] })
  swipe.end(end)
  assert.equal(end.prevented, undefined)
})

test('buttons and the native video controls strip are excluded', () => {
  for (const target of [{ closest: selector => selector.includes('button') ? {} : null },
    { closest: selector => selector === 'video' ? {} : null }]) {
    const { swipe, changes, event } = fixture()
    swipe.start(event(150, 760, 0, { target })); swipe.end(event(150, 450, 200)); assert.deepEqual(changes, [])
  }
})

test('pinch, touchcancel, overlays, loading, and desktop disable episode swipes', () => {
  const { swipe, state, changes, event, touch } = fixture()
  swipe.start(event(150, 450)); swipe.move(event(150, 300, 100, { touches: [touch(150, 300), touch(200, 300, 2)] })); swipe.end(event(150, 200, 200))
  swipe.start(event(150, 450)); swipe.cancel(); swipe.end(event(150, 200, 200))
  swipe.start(event(150, 450)); state.blocked = true; swipe.end(event(150, 200, 200))
  state.blocked = false; state.enabled = false; swipe.start(event(150, 450)); swipe.end(event(150, 200, 200))
  assert.deepEqual(changes, [])
})

test('share links point to the current episode and strip untrusted URL and payment parameters', () => {
  const data = playbackShare({ origin: 'https://novadramasshort.com/?traffic_id=other&payment_order=secret', dramaId: 25, episode: 7, title: 'A & B? 爱' })
  assert.equal(data.url, 'https://novadramasshort.com/?drama=25&episode=7')
  assert.equal(data.text, 'A & B? 爱 · EP.7')
  const wa = new URL(channelShareUrl('whatsapp', data)); assert.equal(wa.searchParams.get('text'), `${data.text}\n${data.url}`)
  const tg = new URL(channelShareUrl('telegram', data)); assert.equal(tg.searchParams.get('url'), data.url); assert.equal(tg.searchParams.get('text'), data.text)
  assert.equal(decodeURIComponent(channelShareUrl('imessage', data).split('body=')[1]), `${data.text}\n${data.url}`)
  assert.equal(channelShareUrl('messenger', data), null); assert.equal(channelShareUrl('snapchat', data), null)
})

test('native share respects cancellation, unavailable browsers and policy errors', async () => {
  const data = { title: 'A', text: 'EP.1', url: 'https://novadramasshort.com/?drama=1&episode=1' }
  let shared
  assert.equal(await shareWithDevice(data, { share: async value => { shared = value } }), 'shared'); assert.equal(shared, data)
  assert.equal(await shareWithDevice(data, { share: async () => { throw Object.assign(new Error(), { name: 'AbortError' }) } }), 'cancelled')
  assert.equal(await shareWithDevice(data, {}), 'unavailable')
  assert.equal(await shareWithDevice(data, { share() { throw new Error('blocked') } }), 'unavailable')
  assert.equal(await shareWithDevice(data, { share() { assert.fail() }, canShare: () => false }), 'unavailable')
})

test('iMessage device check includes iPad desktop mode and excludes Android', () => {
  assert.equal(isAppleDevice({ userAgent: 'iPhone' }), true)
  assert.equal(isAppleDevice({ userAgent: 'Desktop', platform: 'MacIntel', maxTouchPoints: 5 }), true)
  assert.equal(isAppleDevice({ userAgent: 'Android Chrome', platform: 'Linux armv8' }), false)
})

test('promoted playback shares the current episode and public source through every channel', async () => {
  const trafficId='t'+'e'.repeat(32)
  const input={ origin:'https://novadramasshort.com/?episode=1&payment_order=secret&fbclid=private', dramaId:605, episode:4, title:'Test',
    attribution:{trafficId,source:'facebook',fbclid:'secret',code:'secret'} }
  const data=playbackShare(input)
  assert.equal(data.url,'https://novadramasshort.com/?traffic_id='+trafficId+'&drama=605&episode=4&utm_source=facebook')
  for(const channel of ['telegram','whatsapp','imessage']) assert.ok(decodeURIComponent(channelShareUrl(channel,data)).includes(data.url))
  let shared
  await shareWithDevice(data,{share: async payload=>{shared=payload}})
  assert.equal(shared.url,data.url)
  assert.equal(playbackShare({...input,attribution:{source:'facebook'}}).url,'https://novadramasshort.com/?drama=605&episode=4')
  assert.ok(!playbackShare({...input,attribution:{trafficId,source:'secret&code=x'}}).url.includes('utm_source'))
})

