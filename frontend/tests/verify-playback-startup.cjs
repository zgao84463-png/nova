// Run against a local Vite server. All API and media traffic uses fixtures.
const assert = require('node:assert/strict')
const { chromium, webkit } = require(process.env.PLAYWRIGHT_MODULE || 'playwright')

const origin = process.env.TEST_ORIGIN || 'http://127.0.0.1:4179'
const visitId = 'a'.repeat(32)
const drama = { id: 886, title: 'Playback fixture', en: 'Playback fixture', genre: 'Romance', description: 'Fixture',
  image: '', likeCount: 0, favoriteCount: 0, episodes: 1, episodeList: [{ number: 1, title: 'Episode 1' }],
  pricing: { freeEpisodes: 1, coinPrice: 10 } }

async function verify(browser, { rejectedAttempts, viewStatus, outcome, earlyEvent,
  inline = false, pending = false, hidden = false, action = 'tap' }) {
  const context = await browser.newContext({ viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true,
    userAgent: inline ? 'Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) Mobile/15E148 [FBAN/FBIOS;FBAV/500.0;]'
      : 'Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Mobile Safari/537.36 [FBAN/FB4A]' })
  try {
    await context.addInitScript(({ count, inline, pending, hidden, action }) => {
      if (hidden) Object.defineProperty(document, 'hidden', { configurable: true, value: true })
      if (inline) {
        Object.defineProperty(window, 'sessionStorage', { get() { throw new DOMException('Denied', 'SecurityError') } })
        Object.defineProperty(AbortSignal, 'timeout', { value: undefined })
        Object.defineProperty(crypto, 'randomUUID', { value: undefined })
        Object.defineProperty(Array.prototype, 'at', { value: undefined })
      }
      window.playAttempts = []
      // WebKit's media process can request a URL outside of Playwright route interception.
      // The fixture dispatches metadata and playing itself, so no media request is needed.
      const nativeSrc = Object.getOwnPropertyDescriptor(HTMLMediaElement.prototype, 'src')
      Object.defineProperty(HTMLMediaElement.prototype, 'src', {
        ...nativeSrc,
        set(src) {
          if (src !== '/startup-fixture.mp4') nativeSrc.set.call(this, src)
          else window.inlineFlags = [this.muted, this.defaultMuted, this.playsInline]
        }
      })
      HTMLMediaElement.prototype.play = function () {
        window.playAttempts.push(this.muted)
        if ((pending && window.playAttempts.length === 1) ||
            (action === 'stalled' && window.playAttempts.length === 2)) return new Promise(() => {})
        if (window.playAttempts.length <= count) return Promise.reject(new DOMException('Fixture rejection', 'NotAllowedError'))
        setTimeout(() => this.dispatchEvent(new Event('playing')), 0)
        return Promise.resolve()
      }
    }, { count: rejectedAttempts, inline, pending, hidden, action })
    const page = await context.newPage(), requests = [], diagnostics = [], errors = []
    page.on('pageerror', error => errors.push(error.message))
    // The direct opener must not fetch cover art on the successful autoplay path.
    const posters = []
    await page.route('**/fixture-poster.jpg', route => {
      posters.push(route.request().url())
      return route.fulfill({ status: 404, body: '' })
    })
    await page.route('**/api/**', async route => {
      const path = new URL(route.request().url()).pathname
      requests.push(path)
      const data = {
        '/api/home': { hero: { items: [drama] }, sections: [] },
        '/api/dramas/genres': [],
        '/api/auth/me': { authenticated: false },
        '/api/auth/csrf': { token: 'fixture' },
        '/api/dramas/886': { ...drama, image: '/fixture-poster.jpg' },
        '/api/dramas/886/engagement': { liked: false, likeCount: 0, favoriteCount: 0 },
        '/api/dramas/886/comments': { items: [], total: 0 },
        '/api/dramas/886/episodes/1/stream': { url: '/startup-fixture.mp4' },
        '/api/traffic/visit': { attributed: true, visitId },
        '/api/traffic/view': viewStatus === 200 ? 'playback-fixture-event' : undefined
      }
      if (path === '/api/traffic/playback-startup') diagnostics.push(route.request().postDataJSON())
      if (path === '/api/client-errors') errors.push(route.request().postDataJSON().message)
      await route.fulfill({ status: path === '/api/traffic/view' ? viewStatus : 200, json: { code: 0, data: data[path] } })
    })
    const visit = page.waitForResponse(response => response.url().endsWith('/api/traffic/visit'))
    const finished = page.waitForResponse(response => response.url().endsWith('/api/traffic/playback-startup')
      && response.request().postDataJSON().outcome === outcome)
    void finished.catch(() => {})
    await page.goto(`${origin}/?traffic_id=fixture&drama=886&episode=1`, { waitUntil: 'domcontentloaded' })
    await visit
    if (hidden) {
      await page.waitForFunction(() => window.inlineFlags)
      assert.equal(await page.evaluate(() => window.playAttempts.length), 0)
      assert.equal(await page.locator('video').evaluate(v => v.autoplay), false)
      await page.evaluate(() => {
        delete document.hidden
        document.dispatchEvent(new Event('visibilitychange'))
        document.dispatchEvent(new Event('visibilitychange'))
      })
    }
    if (earlyEvent) {
      // hls.js can finish a seek with readyState >= 3 before the first frame starts.
      await page.locator('video').evaluate((video, event) => {
        Object.defineProperties(video, {
          paused: { configurable: true, value: false },
          readyState: { configurable: true, value: 3 }
        })
        if (event === 'seeked') video.dispatchEvent(new Event(event))
        else document.dispatchEvent(new Event('visibilitychange'))
        delete video.paused
        delete video.readyState
      }, earlyEvent)
      await page.waitForTimeout(150)
      assert.ok(!requests.includes('/api/traffic/view'), earlyEvent + ' before playing must not consume a view')
      assert.ok(!requests.includes('/api/me/playback'), earlyEvent + ' before playing must not start watch time')
    }
    if (inline) {
      await page.waitForFunction(() => window.playAttempts.length > 0, null, { timeout: 5000 })
      assert.deepEqual(await page.evaluate(() => window.inlineFlags), [true, true, true])
    } else await page.locator('video').dispatchEvent('loadedmetadata', {}, { timeout: 10000 }).catch(error => {
      throw new Error(`Fixture player did not load. Requests: ${requests.join(', ')}. Errors: ${errors.join(', ')}.`, { cause: error })
    })
    const tap = page.getByRole('button', { name: 'Play Episode 1', exact: true })
    const needsTap = inline ? rejectedAttempts >= 1 || pending : rejectedAttempts === 2
    if (needsTap) {
      await tap.waitFor({ state: 'visible' })
      assert.ok(!requests.includes('/api/traffic/view'), 'blocked autoplay cannot count as playback')
      const box = await tap.boundingBox()
      assert.ok(box.width >= 380 && box.height >= 800, 'the fallback covers the mobile picture')
      await page.waitForFunction(() => !document.querySelector('.start-poster'))
      assert.ok(posters.length > 0, 'show the drama poster after denial')
      if (action === 'sound') {
        await page.getByRole('button', { name: 'Enable sound', exact: true }).tap()
      } else if (action === 'keyboard') {
        await tap.press('Enter')
      } else {
        // Some embedded browsers don't synthesize a click after touchend.
        if (action === 'touchOnly') await page.evaluate(() => {
          document.addEventListener('click', e => {
            if (e.target.closest('.start-surface')) e.stopImmediatePropagation()
          }, true)
        })
        await tap.tap({ position: { x: 36, y: 225 } })
        if (action === 'touchOnly') await page.waitForFunction(() => window.playAttempts.length === 2, null, { timeout: 1800 })
      }
      if (action === 'stalled') {
        await page.touchscreen.tap(115, 210)
        assert.equal(await page.evaluate(() => window.playAttempts.length), 2, 'a busy surface must not launch a duplicate play')
        await page.locator('.start-surface.retry').waitFor({ timeout: 5500 })
        assert.equal(await page.evaluate(() => window.playAttempts.length), 2, 'timeout may expose a retry but not press it')
      }
      if (inline && (rejectedAttempts === 2 || action === 'stalled')) {
        const retry = page.locator('.start-surface.retry')
        await retry.waitFor()
        assert.ok((await retry.boundingBox()).height <= box.height - 76, 'leave room for native controls')
        assert.equal(requests.includes('/api/traffic/view'), false)
        await retry.press('Enter')
      }
      await tap.waitFor({ state: 'hidden' })
    } else {
      assert.equal(await tap.count(), 0)
      assert.equal(posters.length, 0)
    }
    await finished
    if (earlyEvent) {
      await page.locator('video').dispatchEvent('playing')
      await page.waitForTimeout(150)
      assert.equal(diagnostics.filter(row => row.outcome === outcome).length, 1)
    }
    const snapshot = diagnostics.find(entry => entry.outcome === outcome)
    assert.equal(snapshot.visitId, visitId)
    for (const stage of ['VISIT_ACK', 'STREAM_REQUESTED', 'STREAM_READY', 'AUTOPLAY', 'PLAYING']) {
      assert.ok(Number.isInteger(snapshot.stages[stage]), stage)
    }
    if (inline) await page.locator('video').dispatchEvent('loadedmetadata')
    else assert.ok(Number.isInteger(snapshot.stages.METADATA))
    if (needsTap) {
      assert.ok(Number.isInteger(snapshot.stages.MANUAL_PLAY))
      assert.equal(diagnostics.some(entry => entry.outcome === 'AUTOPLAY_BLOCKED'), !pending)
    } else {
      assert.ok(!diagnostics.some(entry => entry.outcome === 'AUTOPLAY_BLOCKED'))
    }
    assert.equal(requests.filter(path => path === '/api/traffic/view').length, 1)
    assert.ok(requests.includes('/api/me/playback'))
    const expected = inline ? [true] : [false, true]
    if (needsTap) expected.push(action !== 'sound')
    if (inline && (rejectedAttempts === 2 || action === 'stalled')) expected.push(true)
    assert.deepEqual(await page.evaluate(() => window.playAttempts), expected)
    if (inline && !needsTap) {
      await page.getByRole('button', { name: 'Enable sound', exact: true }).click()
      await page.getByRole('button', { name: 'Mute sound', exact: true }).waitFor()
      assert.equal(await page.locator('video').evaluate(v => v.muted), false)
      await page.waitForTimeout(100)
      assert.equal(requests.filter(path => path === '/api/traffic/view').length, 1)
    }
    assert.deepEqual(errors, [])
  } finally { await context.close() }
}

async function main() {
  const engine = process.env.PLAYWRIGHT_BROWSER === 'webkit' ? webkit : chromium
  const exe = process.env.PLAYWRIGHT_EXECUTABLE_PATH
  const browser = await engine.launch(exe ? { executablePath: exe, headless: true }
    : engine === chromium ? { channel: 'chrome', headless: true } : {})
  try {
    for (const options of [{rejectedAttempts:0}, {rejectedAttempts:0,hidden:true}, {rejectedAttempts:1},
      {rejectedAttempts:2}, {rejectedAttempts:0,pending:true}, {rejectedAttempts:1,action:'sound'},
      {rejectedAttempts:1,action:'touchOnly'}, {rejectedAttempts:1,action:'keyboard'}, {rejectedAttempts:1,action:'stalled'}]) {
      await verify(browser, { ...options, inline: true, viewStatus: 200, outcome: 'VIEW_RECORDED' })
    }
    for (const earlyEvent of ['seeked', 'visibilitychange']) {
      await verify(browser, { rejectedAttempts: 1, viewStatus: 200, outcome: 'VIEW_RECORDED', earlyEvent })
    }
    await verify(browser, { rejectedAttempts: 2, viewStatus: 200, outcome: 'VIEW_RECORDED' })
    await verify(browser, { rejectedAttempts: 1, viewStatus: 200, outcome: 'VIEW_RECORDED' })
    await verify(browser, { rejectedAttempts: 1, viewStatus: 503, outcome: 'VIEW_FAILED' })
    console.log('Verified inline startup, visibility, touch release, keyboard, sound, stalled retry, muted fallback and reporting.')
  } finally { await browser.close() }
}

main().catch(error => { console.error(error); process.exitCode = 1 })
