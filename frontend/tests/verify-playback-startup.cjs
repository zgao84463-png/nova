// Run against a local Vite server. All API and media traffic uses fixtures.
const assert = require('node:assert/strict')
const { chromium, webkit } = require(process.env.PLAYWRIGHT_MODULE || 'playwright')

const origin = process.env.TEST_ORIGIN || 'http://127.0.0.1:4179'
const visitId = 'a'.repeat(32)
const drama = { id: 886, title: 'Playback fixture', en: 'Playback fixture', genre: 'Romance', description: 'Fixture',
  image: '', likeCount: 0, favoriteCount: 0, episodes: 1, episodeList: [{ number: 1, title: 'Episode 1' }],
  pricing: { freeEpisodes: 1, coinPrice: 10 } }

async function verify(browser, { rejectedAttempts, viewStatus, outcome, earlyEvent }) {
  const context = await browser.newContext({ viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true,
    userAgent: 'Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) Mobile/15E148 [FBAN/FBIOS;FBAV/500.0;]' })
  try {
    await context.addInitScript(count => {
      window.playAttempts = []
      // WebKit's media process can request a URL outside of Playwright route interception.
      // The fixture dispatches metadata and playing itself, so no media request is needed.
      const nativeSrc = Object.getOwnPropertyDescriptor(HTMLMediaElement.prototype, 'src')
      Object.defineProperty(HTMLMediaElement.prototype, 'src', {
        ...nativeSrc,
        set(src) { if (src !== '/startup-fixture.mp4') nativeSrc.set.call(this, src) }
      })
      HTMLMediaElement.prototype.play = function () {
        window.playAttempts.push(this.muted)
        if (window.playAttempts.length <= count) return Promise.reject(new DOMException('Fixture rejection', 'NotAllowedError'))
        setTimeout(() => this.dispatchEvent(new Event('playing')), 0)
        return Promise.resolve()
      }
    }, rejectedAttempts)
    const page = await context.newPage(), requests = [], diagnostics = [], errors = []
    page.on('pageerror', error => errors.push(error.message))
    await page.route('**/api/**', async route => {
      const path = new URL(route.request().url()).pathname
      requests.push(path)
      const data = {
        '/api/home': { hero: { items: [drama] }, sections: [] },
        '/api/dramas/genres': [],
        '/api/auth/me': { authenticated: false },
        '/api/auth/csrf': { token: 'fixture' },
        '/api/dramas/886': drama,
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
    await page.goto(`${origin}/?traffic_id=fixture&drama=886&episode=1`, { waitUntil: 'domcontentloaded' })
    await visit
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
    const finished = page.waitForResponse(response => response.url().endsWith('/api/traffic/playback-startup')
      && response.request().postDataJSON().outcome === outcome)
    void finished.catch(() => {})
    await page.locator('video').dispatchEvent('loadedmetadata', {}, { timeout: 10000 }).catch(error => {
      throw new Error(`Fixture player did not load. Requests: ${requests.join(', ')}. Errors: ${errors.join(', ')}.`, { cause: error })
    })
    const tap = page.getByRole('button', { name: 'Tap to play' })
    if (rejectedAttempts === 2) {
      await tap.waitFor({ state: 'visible' })
      assert.ok(!requests.includes('/api/traffic/view'), 'blocked autoplay cannot count as playback')
      await tap.click()
      await tap.waitFor({ state: 'hidden' })
    }
    await finished
    if (earlyEvent) {
      await page.locator('video').dispatchEvent('playing')
      await page.waitForTimeout(150)
      assert.equal(diagnostics.filter(row => row.outcome === outcome).length, 1)
    }
    const snapshot = diagnostics.find(entry => entry.outcome === outcome)
    assert.equal(snapshot.visitId, visitId)
    for (const stage of ['VISIT_ACK', 'STREAM_REQUESTED', 'STREAM_READY', 'METADATA', 'AUTOPLAY', 'PLAYING']) {
      assert.ok(Number.isInteger(snapshot.stages[stage]), stage)
    }
    if (rejectedAttempts === 2) {
      assert.ok(Number.isInteger(snapshot.stages.MANUAL_PLAY))
      assert.ok(diagnostics.some(entry => entry.outcome === 'AUTOPLAY_BLOCKED'))
    } else {
      assert.ok(!diagnostics.some(entry => entry.outcome === 'AUTOPLAY_BLOCKED'))
    }
    assert.equal(requests.filter(path => path === '/api/traffic/view').length, 1)
    assert.deepEqual(await page.evaluate(() => window.playAttempts), rejectedAttempts === 2 ? [false, true, true] : [false, true])
  } finally { await context.close() }
}

async function main() {
  const browser = process.env.PLAYWRIGHT_BROWSER === 'webkit' ? await webkit.launch()
    : await chromium.launch({ channel: 'chrome', headless: true })
  try {
    for (const earlyEvent of ['seeked', 'visibilitychange']) {
      await verify(browser, { rejectedAttempts: 1, viewStatus: 200, outcome: 'VIEW_RECORDED', earlyEvent })
    }
    await verify(browser, { rejectedAttempts: 2, viewStatus: 200, outcome: 'VIEW_RECORDED' })
    await verify(browser, { rejectedAttempts: 1, viewStatus: 200, outcome: 'VIEW_RECORDED' })
    await verify(browser, { rejectedAttempts: 1, viewStatus: 503, outcome: 'VIEW_FAILED' })
    console.log('Verified early seek, visibility, repeated playing, blocked autoplay, muted fallback and failed reporting.')
  } finally { await browser.close() }
}

main().catch(error => { console.error(error); process.exitCode = 1 })
