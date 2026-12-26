// Browser integration check against `npm run preview -- --port 4174`.
// Uses fixtures only: no real user, order, tracking or media writes.
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || 'playwright')
const assert = require('node:assert/strict')
const path = require('node:path')
const fs = require('node:fs')

async function main() {
  const output = path.resolve(__dirname, process.env.TEST_OUTPUT || '../../deploy/player-comments-swipe-update/mobile')
  fs.mkdirSync(output, { recursive: true })
  const browser = await chromium.launch({ channel: 'chrome', headless: true })
  try {
    const context = await browser.newContext({ viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true,
      userAgent: 'Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) AppleWebKit/605.1.15 Version/18.0 Mobile/15E148 Safari/604.1' })
    await context.addInitScript(() => {
      window.sharedPayloads = []
      Object.defineProperty(navigator, 'share', { configurable: true, value: async data => { window.sharedPayloads.push(data) } })
      Object.defineProperty(navigator, 'canShare', { configurable: true, value: () => true })
    })
    const page = await context.newPage(), errors = [], streams = []
    page.on('pageerror', error => errors.push(error.message))
    const drama = { id: 25, title: 'The Last Light', en: 'The Last Light', genre: 'Romance',
      description: 'A second chance, a hidden promise, and a love worth fighting for.',
      image: 'data:image/svg+xml,' + encodeURIComponent('<svg xmlns="http://www.w3.org/2000/svg" width="450" height="800"><defs><linearGradient id="g" x2="1" y2="1"><stop stop-color="#1c3956"/><stop offset="1" stop-color="#070b16"/></linearGradient></defs><path fill="url(#g)" d="M0 0h450v800H0z"/></svg>'),
      episodes: 4, likeCount: 12300, favoriteCount: 2500 }
    await page.route('**/api/**', route => {
      const url = new URL(route.request().url()), pathname = url.pathname
      let data = {}
      if (pathname === '/api/home') data = { hero: { items: [drama] }, sections: [] }
      else if (pathname === '/api/dramas/genres') data = []
      else if (pathname === '/api/auth/me') data = { authenticated: false, googleEnabled: false }
      else if (pathname === '/api/auth/csrf') data = { token: 'fixture', headerName: 'X-XSRF-TOKEN' }
      else if (pathname === '/api/dramas/25') data = { ...drama, episodeList: [1, 2, 3, 4].map(number => ({ number, title: `Episode ${number}` })), pricing: { freeEpisodes: 3, coinPrice: 30 } }
      else if (/\/episodes\/\d+\/stream$/.test(pathname)) { streams.push(pathname); data = { url: '/fixture-video.mp4' } }
      else if (pathname.endsWith('/engagement')) data = { liked: false, likeCount: 12300, favoriteCount: 2500 }
      return route.fulfill({ json: { code: 0, msg: 'success', data } })
    })
    await page.route('**/fixture-video.mp4', route => route.fulfill({ status: 204, body: '' }))
    await page.goto('http://127.0.0.1:4174/?drama=25&episode=1&traffic_id=sender', { waitUntil: 'networkidle' })
    const title = page.locator('.watch-mobile-title')
    await page.waitForFunction(() => document.querySelector('.watch-mobile-title')?.textContent.includes('EP.1'))
    const cdp = await context.newCDPSession(page)
    async function swipe(fromY, toY, fromX = 100, toX = 100) {
      await cdp.send('Input.dispatchTouchEvent', { type: 'touchStart', touchPoints: [{ x: fromX, y: fromY }] })
      for (let step = 1; step <= 6; step++) await cdp.send('Input.dispatchTouchEvent', { type: 'touchMove', touchPoints: [{ x: fromX + (toX - fromX) * step / 6, y: fromY + (toY - fromY) * step / 6 }] })
      await cdp.send('Input.dispatchTouchEvent', { type: 'touchEnd', touchPoints: [] })
    }
    await cdp.send('Input.dispatchTouchEvent', { type: 'touchStart', touchPoints: [{ x: 100, y: 500 }] })
    for (const y of [470, 420, 360, 280]) await cdp.send('Input.dispatchTouchEvent', { type: 'touchMove', touchPoints: [{ x: 100, y }] })
    const dragged = await page.locator('.episode-track').evaluate(el => ({ y: new DOMMatrixReadOnly(getComputedStyle(el).transform).m42, transition: getComputedStyle(el).transitionDuration }))
    assert.ok(dragged.y < -150, 'screen follows the finger instead of capping at 100px')
    assert.equal(dragged.transition, '0s')
    assert.match(await title.textContent(), /EP\.1/)
    assert.equal(streams.length, 1, 'drag preview does not request another stream')
    await page.screenshot({ path: path.join(output, 'mobile-mid-swipe.png') })
    await cdp.send('Input.dispatchTouchEvent', { type: 'touchEnd', touchPoints: [] })
    assert.match(await title.textContent(), /EP\.1/, 'episode waits for the settlement animation')
    await page.waitForFunction(() => document.querySelector('.watch-mobile-title')?.textContent.includes('EP.2'))
    await page.waitForFunction(() => !document.querySelector('.player-prompt')?.textContent.includes('Loading'))
    await swipe(280, 500)
    await page.waitForFunction(() => document.querySelector('.watch-mobile-title')?.textContent.includes('EP.1'))
    // Dispatch this one in-page: Chromium CDP otherwise interprets a horizontal
    // emulated swipe as browser Back, outside the player's gesture recognizer.
    await page.locator('.player-screen').evaluate(el => {
      for (const [type, x, y] of [['touchstart', 100, 450], ['touchmove', 270, 460], ['touchend', 270, 460]]) {
        const touch = new Touch({ identifier: 1, target: el, clientX: x, clientY: y })
        el.dispatchEvent(new TouchEvent(type, { touches: type === 'touchend' ? [] : [touch], changedTouches: [touch], bubbles: true, cancelable: true }))
      }
    })
    assert.match(await title.textContent(), /EP\.1/)
    await page.getByRole('button', { name: 'Share this episode', exact: true }).click()
    await page.getByRole('heading', { name: 'Share this episode' }).waitFor()
    assert.equal(await page.getByRole('link', { name: 'Share via iMessage' }).getAttribute('href'), 'sms:&body=' + encodeURIComponent('The Last Light · EP.1\nhttp://127.0.0.1:4174/?drama=25&episode=1'))
    for (const label of ['Share via WhatsApp', 'Share via Telegram']) assert.ok(await page.getByRole('link', { name: label }).getAttribute('href'))
    for (const name of ['Facebook Messenger', 'Snapchat']) await page.getByRole('button', { name: `Share via ${name}` }).click()
    const shared = await page.evaluate(() => window.sharedPayloads)
    assert.equal(shared.length, 2); assert.ok(shared.every(data => data.url.endsWith('?drama=25&episode=1') && !data.url.includes('traffic_id')))
    await page.screenshot({ path: path.join(output, 'mobile-share.png') })
    for (const size of [{ width: 320, height: 740 }, { width: 844, height: 390 }]) {
      await page.setViewportSize(size)
      assert.equal(await page.locator('.playback-share-sheet').evaluate(el => el.scrollWidth <= el.clientWidth), true)
      assert.equal(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth), true)
    }
    await page.setViewportSize({ width: 390, height: 844 })
    await page.getByRole('button', { name: 'Close sharing' }).click()
    await page.getByRole('button', { name: 'Choose episodes' }).click()
    await page.getByRole('button', { name: 'Episode 3', exact: true }).click()
    await page.waitForFunction(() => document.querySelector('.watch-mobile-title')?.textContent.includes('EP.3'))
    await page.screenshot({ path: path.join(output, 'mobile-player.png') })
    await swipe(500, 280)
    await page.locator('.login-modal').waitFor()
    assert.match(await title.textContent(), /EP\.4/)
    assert.ok(!streams.some(url => url.includes('/episodes/4/')))
    await page.locator('.login-modal').getByRole('button', { name: 'Close', exact: true }).click()
    await swipe(280, 500)
    await page.waitForFunction(() => document.querySelector('.watch-mobile-title')?.textContent.includes('EP.3'))
    await page.getByRole('button', { name: 'Share this episode', exact: true }).click()
    await page.keyboard.press('Escape')
    assert.equal(await page.locator('.playback-share-sheet').count(), 0)
    assert.equal(await page.locator('.player-modal').count(), 1)
    await page.setViewportSize({ width: 1440, height: 900 })
    assert.equal(await page.locator('.mobile-watch-controls').isVisible(), false)
    await page.getByRole('button', { name: 'Share', exact: true }).click()
    await page.getByRole('heading', { name: 'Share this episode' }).waitFor()
    await page.screenshot({ path: path.join(output, 'desktop-share.png') })
    await page.getByRole('button', { name: 'Close sharing' }).click()
    await page.evaluate(() => {
      Object.defineProperty(navigator, 'share', { configurable: true, value: undefined })
      Object.defineProperty(navigator, 'userAgent', { configurable: true, value: 'Android Chrome' })
      Object.defineProperty(navigator, 'clipboard', { configurable: true, value: undefined })
    })
    await page.getByRole('button', { name: 'Share', exact: true }).click()
    await page.getByRole('button', { name: 'Share via iMessage', exact: true }).click()
    assert.match(await page.locator('.playback-share-status').textContent(), /Apple devices/)
    await page.getByRole('button', { name: 'Share via Facebook Messenger' }).click()
    await page.waitForFunction(() => document.querySelector('.playback-share-status')?.textContent.includes('Copy the link'))
    await page.getByRole('button', { name: 'Copy link', exact: true }).click()
    assert.match(await page.locator('.playback-share-status').textContent(), /Select and copy/)
    assert.equal(await page.getByRole('textbox', { name: 'Episode link' }).evaluate(el => el.selectionEnd - el.selectionStart === el.value.length), true)
    assert.deepEqual(errors, [])
    const report = { verifiedAt: new Date().toISOString(), pageErrors: errors, streams, checks: ['real touch up/down', 'full-screen follow with no drag transition', 'adjacent cover preview without premature stream request', 'navigation waits until 260ms settlement', 'horizontal drag ignored', 'paid episode login enforced', 'no paid stream request', 'swipe back from locked episode', 'five share channels', 'clean current-episode links', 'Messenger/Snapchat native share calls', '320px/390px/landscape layout', 'Escape closes sheet only', 'desktop share entry', 'non-Apple iMessage fallback', 'native share unavailable fallback', 'manual copy without Clipboard API'] }
    fs.writeFileSync(path.join(output, 'browser-verification.json'), JSON.stringify(report, null, 2))
    console.log(JSON.stringify(report, null, 2))
  } finally { await browser.close() }
}
main().catch(error => { console.error(error); process.exitCode = 1 })
