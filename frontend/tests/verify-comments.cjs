// Fixture browser tests; no production requests or writes.
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || 'playwright')
const assert = require('node:assert/strict')
const fs = require('node:fs'), path = require('node:path')
async function main() {
  const output = path.resolve(__dirname, process.env.TEST_OUTPUT || '../../deploy/player-comments-swipe-update')
  fs.mkdirSync(output, { recursive: true })
  const browser = await chromium.launch({ channel: 'chrome', headless: true })
  try {
    const context = await browser.newContext({ viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true })
    await context.addInitScript(() => {
      window.fixturePlayCalls = 0
      Object.defineProperty(HTMLMediaElement.prototype, 'paused', { configurable: true, get() { return this.dataset.fixturePaused !== 'false' } })
      HTMLMediaElement.prototype.play = function () { window.fixturePlayCalls++; this.dataset.fixturePaused = 'false'; this.dispatchEvent(new Event('playing')); return Promise.resolve() }
      HTMLMediaElement.prototype.pause = function () { this.dataset.fixturePaused = 'true'; this.dispatchEvent(new Event('pause')) }
    })
    const page = await context.newPage(), errors = [], submissions = []
    page.on('pageerror', e => errors.push(e.message))
    let loggedIn = false, rejectNext = false, rejectList = false
    const drama = { id: 25, title: 'The Last Light', en: 'The Last Light', genre: 'Romance', description: 'A second chance and a hidden promise.', image: 'data:image/svg+xml,' + encodeURIComponent('<svg xmlns="http://www.w3.org/2000/svg" width="450" height="800"><path fill="#16273f" d="M0 0h450v800H0z"/></svg>'), episodes: 4, episodeList: [1,2,3,4].map(number => ({ number, title: `Episode ${number}` })), pricing: { freeEpisodes: 3, coinPrice: 30 } }
    const comments = Array.from({ length: 21 }, (_, n) => ({ id: 'approved' + n, content: n === 20 ? '<script>window.commentXss=true</script> Such a great story!' : 'A lovely story. I cannot wait to see what happens next!', status: 'APPROVED', author: 'Viewer ' + n, email: 'viewer@example.test', subject: 'viewer', dramaId: 25, dramaTitle: drama.title, episode: 1, createdAt: new Date().toISOString() }))
    comments.push({ id: 'secret', content: 'SECRET PENDING COMMENT', status: 'PENDING', author: 'Reader', email: 'reader@example.test', subject: 'reader', dramaId: 25, dramaTitle: drama.title, episode: 1, createdAt: new Date().toISOString() })
    const paginate = (items, url) => { const size = +(url.searchParams.get('size') || 20), page = Math.min(+(url.searchParams.get('page') || 1), Math.max(1, Math.ceil(items.length / size))); return { items: items.slice((page - 1) * size, page * size), total: items.length, page, size } }
    await context.route('**/api/**', async route => {
      const request = route.request(), url = new URL(request.url()), p = url.pathname
      let data = {}
      if (p === '/api/auth/csrf') data = { token: 'fixture' }
      else if (p === '/api/auth/me') data = { authenticated: loggedIn, googleEnabled: false, user: loggedIn ? { name: 'Reader', email: 'reader@example.test' } : null }
      else if (p === '/api/home') data = { hero: { items: [drama] }, sections: [] }
      else if (p === '/api/dramas/genres') data = []
      else if (p === '/api/dramas/25') data = drama
      else if (p.endsWith('/engagement')) data = { liked: false, likeCount: 121, favoriteCount: 63 }
      else if (/\/episodes\/\d+\/stream$/.test(p)) data = { url: '/fixture-video.mp4' }
      else if (p === '/api/dramas/25/comments') {
        if (request.method() === 'POST') {
          if (rejectNext) { rejectNext = false; return route.fulfill({ status: 429, json: { message: 'Too many comments. Please try again later.' } }) }
          const value = request.postDataJSON(); submissions.push(value)
          assert.equal(request.headers()['x-xsrf-token'], 'fixture')
          const item = { ...comments.at(-1), id: 'submitted' + submissions.length, subject: 'signed-in-reader', content: value.content, episode: value.episode, status: 'PENDING' }; comments.push(item)
          data = { ...item, own: true, visibility: 'SELF' }
        } else {
          if (rejectList) { rejectList = false; return route.fulfill({ status: 503, json: { message: 'Temporarily unavailable.' } }) }
          data = paginate(comments.filter(c => c.status === 'APPROVED' || (loggedIn && c.subject === 'signed-in-reader')).slice().reverse().map(c => ({ id: c.id, content: c.content, author: c.author, episode: c.episode, createdAt: c.createdAt, own: loggedIn && c.subject === 'signed-in-reader', visibility: c.status === 'APPROVED' ? 'PUBLIC' : 'SELF' })), url)
        }
      } else if (p === '/api/me/favorites' || p === '/api/me/progress') data = []
      else if (p === '/api/billing/account') data = { coins: 0, subscribed: false, unlocks: [] }
      else if (p === '/api/admin/me') data = { admin: true }
      else if (p === '/api/admin/sites') data = { enabled: false, items: [] }
      else if (p === '/api/admin/catalog-titles') data = {}
      else if (p === '/api/admin/playback-quality/alerts') data = { active: {}, stale: false }
      else if (p === '/api/admin/dramas') data = [{ ...drama, episodes: drama.episodeList }]
      else if (p === '/api/admin/tags') data = { genres: [], tags: [] }
      else if (p === '/api/admin/taxonomy' || p === '/api/admin/jobs') data = []
      else if (p === '/api/admin/overview') data = { dramaCount: 1, episodeCount: 4, activeJobs: 0 }
      else if (p === '/api/admin/comments') {
        let items = comments.slice().reverse()
        if (url.searchParams.get('status')) items = items.filter(c => c.status === url.searchParams.get('status'))
        if (url.searchParams.get('q')) items = items.filter(c => c.content.includes(url.searchParams.get('q')))
        data = paginate(items, url)
      } else if (/\/api\/admin\/comments\/[^/]+\/review/.test(p)) {
        const item = comments.find(c => c.id === p.split('/')[4]), value = request.postDataJSON()
        assert.equal(item.status, value.expectedStatus); item.status = value.status; item.reviewReason = value.reason; item.reviewedBy = 'admin'; item.reviewedAt = new Date().toISOString()
        data = { id: item.id, status: item.status }
      }
      return route.fulfill({ json: { code: 0, data } })
    })
    await context.route('**/fixture-video.mp4', route => route.fulfill({ status: 204, body: '' }))
    await page.goto('http://127.0.0.1:4174/?drama=25&episode=1', { waitUntil: 'networkidle' })
    assert.equal(await page.getByRole('button', { name: 'Open comments', exact: true }).textContent(), '21')
    await page.getByRole('button', { name: 'Open comments', exact: true }).click()
    await page.locator('.comment-item').first().waitFor()
    assert.equal(await page.locator('.comment-item').count(), 20)
    assert.equal(await page.getByText('SECRET PENDING COMMENT').count(), 0)
    assert.equal(await page.evaluate(() => window.commentXss), undefined)
    await page.getByRole('button', { name: 'Next', exact: true }).click()
    await page.waitForFunction(() => document.querySelectorAll('.comment-item').length === 1)
    assert.equal(await page.evaluate(() => window.commentXss), undefined)
    await page.getByRole('button', { name: 'Sign in to comment' }).click()
    await page.locator('.login-modal').waitFor()
    assert.equal(await page.locator('.comments-sheet').count(), 0)
    assert.match(await page.locator('.login-intro').textContent(), /comment/)
    loggedIn = true
    await page.reload({ waitUntil: 'networkidle' })
    await page.locator('.player-screen video').evaluate(el => el.play())
    await page.getByRole('button', { name: 'Open comments', exact: true }).click()
    assert.equal(await page.locator('video').evaluate(el => el.paused), true)
    // Also cover autoplay completing after the sheet has opened.
    await page.locator('video').evaluate(el => el.play())
    assert.equal(await page.locator('video').evaluate(el => el.paused), true)
    await page.locator('#comment-draft').fill('你好，剧情很好看！\nMy new comment awaiting approval 😀')
    rejectList = true // A failed follow-up query must preserve the server-confirmed comment.
    await page.getByRole('button', { name: 'Post', exact: true }).click()
    await page.locator('.comments-notice').waitFor()
    assert.equal(await page.locator('.comments-notice').textContent(), 'Comment posted.')
    await page.locator('.comments-error').waitFor()
    const submittedText = '你好，剧情很好看！\nMy new comment awaiting approval 😀'
    assert.equal(await page.locator('.comment-item p').filter({ hasText: 'My new comment awaiting approval' }).count(), 1)
    assert.equal(await page.locator('.comment-self').count(), 0)
    assert.doesNotMatch(await page.locator('.comments-sheet').textContent(), /Only visible to you|after review|after approval|visible to you/i)
    assert.deepEqual(submissions[0], { content: submittedText, episode: 1 })
    assert.equal(await page.getByRole('button', { name: 'Open comments', exact: true }).textContent(), '22')
    await page.getByRole('button', { name: 'Refresh', exact: true }).click()
    await page.waitForFunction(() => !document.querySelector('.comments-list[aria-busy="true"]'))
    assert.equal(await page.locator('.comment-item p').filter({ hasText: 'My new comment awaiting approval' }).count(), 1)
    assert.equal(await page.getByText('SECRET PENDING COMMENT').count(), 0)
    await page.locator('#comment-draft').fill('x'.repeat(1001))
    assert.equal(await page.getByRole('button', { name: 'Post', exact: true }).isDisabled(), true)
    rejectNext = true; await page.locator('#comment-draft').fill('Keep my draft on failure')
    await page.getByRole('button', { name: 'Post', exact: true }).click()
    await page.locator('.comments-error').waitFor(); assert.equal(await page.locator('#comment-draft').inputValue(), 'Keep my draft on failure')
    await page.locator('#comment-draft').fill('')
    await page.getByRole('button', { name: 'Refresh', exact: true }).click()
    await page.locator('.comment-item').first().waitFor()
    await page.screenshot({ path: path.join(output, 'mobile-comments.png') })
    for (const size of [{ width: 320, height: 740 }, { width: 390, height: 450 }, { width: 844, height: 390 }]) {
      await page.setViewportSize(size)
      assert.equal(await page.locator('.comments-sheet').evaluate(el => el.scrollWidth <= el.clientWidth), true)
      const bounds = await page.getByRole('button', { name: 'Post', exact: true }).boundingBox()
      assert.ok(bounds.y >= 0 && bounds.y + bounds.height <= size.height + 1)
      assert.equal(await page.evaluate(() => document.documentElement.scrollWidth <= innerWidth), true)
    }
    await page.setViewportSize({ width: 390, height: 844 })
    // Sheet scroll/swipe and ended events must not select another episode.
    await page.locator('.player-screen').evaluate(el => {
      for (const [type,y] of [['touchstart',500],['touchmove',280],['touchend',280]]) {
        const touch = new Touch({ identifier: 2, target: el, clientX: 100, clientY: y })
        el.dispatchEvent(new TouchEvent(type, { touches: type === 'touchend' ? [] : [touch], changedTouches: [touch], bubbles: true, cancelable: true }))
      }
      el.querySelector('video')?.dispatchEvent(new Event('ended'))
    })
    assert.match(await page.locator('.watch-mobile-title').textContent(), /EP\.1/)
    await page.keyboard.press('Escape')
    assert.equal(await page.locator('.comments-sheet').count(), 0)
    assert.equal(await page.locator('.player-modal').count(), 1)
    assert.equal(await page.locator('video').evaluate(el => el.paused), false)
    await page.locator('video').evaluate(el => el.pause())
    rejectList = true
    await page.getByRole('button', { name: 'Open comments', exact: true }).click()
    await page.locator('.comments-error').waitFor()
    await page.getByRole('button', { name: 'Refresh', exact: true }).click()
    await page.locator('.comment-item').first().waitFor()
    await page.getByRole('button', { name: 'Close comments' }).click()
    assert.equal(await page.locator('video').evaluate(el => el.paused), true)
    await page.getByRole('button', { name: 'Open comments', exact: true }).click()
    await page.locator('.comment-item p').filter({ hasText: 'My new comment awaiting approval' }).waitFor()
    await page.getByRole('button', { name: 'Close comments' }).click()

    const admin = await context.newPage(); admin.on('pageerror', e => errors.push(e.message))
    await admin.setViewportSize({ width: 1600, height: 1000 })
    await admin.goto('http://127.0.0.1:4174/admin/comments', { waitUntil: 'networkidle' })
    await admin.getByRole('heading', { name: '评论审核', level: 2, exact: true }).waitFor()
    const row = admin.locator('tbody tr').filter({ hasText: 'My new comment awaiting approval' })
    assert.equal(await row.locator('.admin-comment-text').textContent(), submittedText)
    assert.equal(await row.locator('.comment-id').evaluate(el => el.open), false)
    assert.equal(await row.locator('.admin-comment-text').evaluate(el => getComputedStyle(el).whiteSpace), 'pre-wrap')
    await admin.screenshot({ path: path.join(output, 'admin-comment-content.png') })
    await row.getByRole('button', { name: '通过', exact: true }).click()
    await admin.locator('.comment-review-box textarea').fill('适合公开展示')
    await admin.getByRole('button', { name: '确认通过', exact: true }).click()
    await admin.getByRole('status').filter({ hasText: '现已公开展示' }).waitFor()
    await page.getByRole('button', { name: 'Open comments', exact: true }).click()
    await page.locator('.comment-item p').filter({ hasText: 'My new comment awaiting approval' }).waitFor()
    assert.equal(await page.locator('.comment-self').count(), 0)
    await page.getByRole('button', { name: 'Close comments' }).click()
    loggedIn = false
    await page.reload({ waitUntil: 'networkidle' })
    await page.getByRole('button', { name: 'Open comments', exact: true }).click()
    await page.locator('.comment-item p').filter({ hasText: 'My new comment awaiting approval' }).waitFor()
    await page.getByRole('button', { name: 'Close comments' }).click()
    await admin.locator('.admin-filter-grid select').first().selectOption('APPROVED')
    await admin.locator('.admin-filter-grid input[maxlength="255"]').fill('My new comment')
    await admin.getByRole('button', { name: '查询', exact: true }).click()
    await admin.locator('tbody tr').filter({ hasText: 'My new comment awaiting approval' }).getByRole('button', { name: '隐藏', exact: true }).click()
    await admin.getByRole('button', { name: '确认隐藏', exact: true }).click()
    await admin.getByRole('status').filter({ hasText: '仅评论作者自己可见' }).waitFor()
    await page.getByRole('button', { name: 'Open comments', exact: true }).click()
    await page.locator('.comments-pages button').last().click()
    await page.waitForFunction(() => document.querySelector('.comments-pages')?.textContent.includes('2 / 2'))
    assert.equal(await page.locator('.comment-item').getByText('My new comment awaiting approval', { exact: true }).count(), 0)
    await page.getByRole('button', { name: 'Close comments' }).click()
    loggedIn = true
    await page.reload({ waitUntil: 'networkidle' })
    await page.getByRole('button', { name: 'Open comments', exact: true }).click()
    await page.locator('.comment-item p').filter({ hasText: 'My new comment awaiting approval' }).waitFor()
    assert.equal(await page.locator('.comment-self').count(), 0)
    assert.doesNotMatch(await page.locator('.comments-sheet').textContent(), /Only visible to you|after review|after approval|visible to you/i)
    await page.getByRole('button', { name: 'Close comments' }).click()
    await admin.locator('.admin-filter-grid select').first().selectOption('PENDING')
    await admin.locator('.admin-filter-grid input[maxlength="255"]').fill('')
    await admin.getByRole('button', { name: '查询', exact: true }).click()
    assert.equal(await admin.locator('.admin-error').count(), 0)
    await admin.screenshot({ path: path.join(output, 'admin-comments.png') })
    assert.deepEqual(errors, [])
    const report = { verifiedAt: new Date().toISOString(), pageErrors: errors, checks: ['guest reading and login entry', 'other authors pending comments stay private', 'text rendering prevents script execution', 'public pagination', 'CSRF on submission', 'author sees saved pending comment immediately', 'failed follow-up query preserves submitted comment', 'reopening retains own pending comment', '1000 character limit', 'failed submission retains draft', '320px/390px/landscape and reduced-height layout', 'sheet blocks episode swipe and ended auto-next', 'playing video pauses and resumes on close', 'delayed autoplay pauses behind sheet', 'already paused video remains paused', 'Escape closes only sheet', 'public query error retry', 'admin route and pending default filter', 'admin shows Chinese multiline emoji body with ID collapsed', 'approval makes comment public', 'hide removes from guest list', 'hidden comment remains visible to author', 'no viewer-facing moderation or self-only hints', 'comment button count loads before opening and updates immediately after post'] }
    fs.writeFileSync(path.join(output, 'browser-verification.json'), JSON.stringify(report, null, 2)); console.log(JSON.stringify(report, null, 2))
  } finally { await browser.close() }
}
main().catch(e => { console.error(e); process.exitCode = 1 })
