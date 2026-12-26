const { chromium } = require(process.env.PLAYWRIGHT_MODULE || 'playwright')
const assert = require('node:assert/strict')
async function main() {
  const browser = await chromium.launch({ channel: 'chrome', headless: true })
  try {
    const page = await browser.newPage({ viewport: { width: 390, height: 844 }, hasTouch: true })
    const errors = []; page.on('pageerror', e => errors.push(e.message))
    const dramas = Array.from({ length: 6 }, (_, i) => ({ id: 149 + i, title: 'Featured story ' + (i + 1), episodes: 60, genre: 'Romance' }))
    await page.route('**/api/**', route => {
      const p = new URL(route.request().url()).pathname
      const data = p === '/api/home' ? { hero: { enabled: true, items: dramas }, sections: [] }
        : p === '/api/auth/me' ? { authenticated: false } : p === '/api/auth/csrf' ? { token: 'fixture' } : []
      return route.fulfill({ json: { code: 0, data } })
    })
    await page.clock.install()
    await page.goto('http://127.0.0.1:4174/')
    const count = page.locator('.spotlight-count')
    await count.waitFor({ state: 'attached' }); assert.match(await count.innerText(), /01\s*\/ 06/)
    await page.clock.runFor(2900); assert.match(await count.innerText(), /01\s*\//)
    await page.clock.runFor(200); assert.match(await count.innerText(), /02\s*\//)
    await page.getByRole('button', { name: 'Next featured story', exact: true }).click()
    assert.match(await count.innerText(), /03\s*\//)
    await page.clock.runFor(2900); assert.match(await count.innerText(), /03\s*\//)
    await page.clock.runFor(200); assert.match(await count.innerText(), /04\s*\//)
    await page.clock.runFor(9000); assert.match(await count.innerText(), /01\s*\//)
    await page.locator('.login-link').click(); await page.clock.runFor(6000)
    assert.match(await count.innerText(), /01\s*\//)
    await page.locator('.login-backdrop .modal-close').click(); await page.clock.runFor(3100)
    assert.match(await count.innerText(), /02\s*\//)
    await page.locator('.spotlight-stage').evaluate(el => { const e = new Event('touchstart'); e.touches = [{ clientX: 200, clientY: 100 }]; el.dispatchEvent(e) })
    await page.clock.runFor(6000); assert.match(await count.innerText(), /02\s*\//)
    await page.locator('.spotlight-stage').evaluate(el => { const e = new Event('touchend'); e.changedTouches = [{ clientX: 100, clientY: 100 }]; el.dispatchEvent(e) })
    assert.match(await count.innerText(), /03\s*\//)
    await page.setViewportSize({ width: 1440, height: 1000 }); await page.waitForTimeout(100); await page.clock.runFor(10000)
    assert.match(await count.innerText(), /03\s*\//)
    await page.locator('.spotlight-thumbnails button').nth(5).click()
    assert.match(await count.innerText(), /06\s*\//)
    await page.setViewportSize({ width: 390, height: 844 }); await page.waitForTimeout(100); await page.clock.runFor(3100)
    assert.match(await count.innerText(), /01\s*\//)
    assert.deepEqual(errors, [])
    console.log('PASS: six stories, 3-second timing, wraparound, manual reset, modal pause, touch pause/swipe, desktop manual and responsive restart; no page errors.')
  } finally { await browser.close() }
}
main().catch(e => { console.error(e); process.exitCode = 1 })
