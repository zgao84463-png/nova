// Fixture browser tests; no production requests or writes.
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || 'playwright')
const assert = require('node:assert/strict')
const fs = require('node:fs'), path = require('node:path')
async function main() {
  const output = path.resolve(__dirname, process.env.TEST_OUTPUT || '../../deploy/comment-thread-update/browser')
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
    let loggedIn = true, rejectNext = false, rejectList = false, rejectLike = false, rejectReplies = false, delayReplies = false, releaseReply; const likes = new Set(), likeRequests = []
    const drama = { id: 25, title: 'The Last Light', en: 'The Last Light', genre: 'Romance', description: 'A second chance and a hidden promise.', image: 'data:image/svg+xml,' + encodeURIComponent('<svg xmlns="http://www.w3.org/2000/svg" width="450" height="800"><path fill="#16273f" d="M0 0h450v800H0z"/></svg>'), episodes: 4, episodeList: [1,2,3,4].map(number => ({ number, title: `Episode ${number}` })), pricing: { freeEpisodes: 3, coinPrice: 30 } }
    const comments = Array.from({ length: 21 }, (_, n) => ({ id: 'approved' + n, content: n === 20 ? '<script>window.commentXss=true</script> Such a great story!' : 'A lovely story. I cannot wait to see what happens next!', status: 'APPROVED', author: 'Viewer ' + n, email: 'viewer@example.test', subject: 'viewer', dramaId: 25, dramaTitle: drama.title, episode: 1, createdAt: new Date().toISOString() }))
    comments.push({ id: 'secret', content: 'SECRET PENDING COMMENT', status: 'PENDING', author: 'Reader', email: 'reader@example.test', subject: 'reader', dramaId: 25, dramaTitle: drama.title, episode: 1, createdAt: new Date().toISOString() })
    const replies = Array.from({ length: 12 }, (_, n) => ({ id: 'reply' + n, parentId: 'approved20', replyToId: 'approved20', replyToAuthor: 'Viewer 20', content: 'Thread reply ' + n, author: 'Reader ' + n, status: 'APPROVED', subject: 'other', createdAt: new Date().toISOString() }))
    const visibleReplies = () => replies.filter(c => c.status === 'APPROVED' || loggedIn && c.subject === 'signed-in-reader')
    const publicItem = c => ({ ...c, liked: likes.has(c.id), likeCount: likes.has(c.id) ? 1 : 0, own: loggedIn && c.subject === 'signed-in-reader', replyCount: c.id === 'approved20' ? visibleReplies().length : 0 })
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
      else if (p.endsWith('/like')) {
        likeRequests.push(request.postDataJSON()); assert.equal(request.headers()['x-xsrf-token'], 'fixture')
        if (rejectLike) { rejectLike = false; return route.fulfill({ status: 503, json: { message: 'Try again.' } }) }
        const id = p.split('/').at(-2), liked = request.postDataJSON().liked
        if (liked) likes.add(id); else likes.delete(id)
        data = { id, liked, likeCount: liked ? 1 : 0 }
      } else if (p.endsWith('/replies')) {
        if (delayReplies) { delayReplies = false; await new Promise(resolve => { releaseReply = resolve }) }
        if (rejectReplies) { rejectReplies = false; return route.fulfill({ status: 503, json: { message: 'Replies unavailable.' } }) }
        data = { ...paginate(visibleReplies().slice().reverse().map(publicItem), url), commentTotal: 21 + visibleReplies().length }
      } else if (p === '/api/dramas/25/comments') {
        if (request.method() === 'POST') {
          if (rejectNext) { rejectNext = false; return route.fulfill({ status: 429, json: { message: 'Too many comments. Please try again later.' } }) }
          const value = request.postDataJSON(); submissions.push(value)
          assert.equal(request.headers()['x-xsrf-token'], 'fixture')
          if (value.replyToId) { const item = { id: 'sentReply' + submissions.length, parentId: 'approved20', replyToId: value.replyToId, replyToAuthor: 'Reader', subject: 'signed-in-reader', content: value.content, episode: value.episode, status: 'PENDING', author: 'Reader', createdAt: new Date().toISOString(), own: true }; replies.push(item); return route.fulfill({ json: { code: 0, data: publicItem(item) } }) }
          const item = { ...comments.at(-1), id: 'submitted' + submissions.length, subject: 'signed-in-reader', content: value.content, episode: value.episode, status: 'PENDING' }; comments.push(item)
          data = { ...item, own: true, visibility: 'SELF' }
        } else {
          if (rejectList) { rejectList = false; return route.fulfill({ status: 503, json: { message: 'Temporarily unavailable.' } }) }
          data = paginate(comments.filter(c => c.status === 'APPROVED' || (loggedIn && c.subject === 'signed-in-reader')).slice().reverse().map(c => ({ id: c.id, content: c.content, author: c.author, episode: c.episode, createdAt: c.createdAt, own: loggedIn && c.subject === 'signed-in-reader', visibility: c.status === 'APPROVED' ? 'PUBLIC' : 'SELF' })), url)
          data.items = data.items.map(publicItem); data.commentTotal = data.total + visibleReplies().length
        }
      } else if (p === '/api/me/favorites' || p === '/api/me/progress') data = []
      else if (p === '/api/billing/account') data = { coins: 0, subscribed: false, unlocks: [] }
      else if (p === '/api/admin/me') data = { admin: true }
      else if (p === '/api/admin/dramas') data = [{ ...drama, episodes: drama.episodeList }]
      else if (p === '/api/admin/tags') data = { genres: [], tags: [] }
      else if (p === '/api/admin/taxonomy' || p === '/api/admin/jobs') data = []
      else if (p === '/api/admin/overview') data = { dramaCount: 1, episodeCount: 4, activeJobs: 0 }
      else if (p === '/api/admin/comments') {
        let items = [...comments, ...replies].slice().reverse().map(c => ({ ...c, replyToContent: c.parentId ? 'Original root text' : null, likeCount: 2 }))
        if (url.searchParams.get('type')) items = items.filter(c => url.searchParams.get('type') === 'REPLY' ? c.parentId : !c.parentId)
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
    const button = page.getByRole('button', { name: 'Open comments', exact: true })
    assert.equal(await button.textContent(), '33')
    await button.click(); await page.locator('.comment-thread').first().waitFor()
    const root = page.locator('.comment-thread').first(), rootEntry = root.locator('.comment-item').first()
    await root.getByRole('button', { name: 'View replies (12)', exact: true }).click()
    await root.locator('.comment-replies .comment-item').first().waitFor()
    assert.equal(await root.locator('.comment-replies .comment-item').count(), 10)
    await root.getByRole('button', { name: 'More replies', exact: true }).click()
    await page.waitForFunction(() => document.querySelectorAll('.comment-replies .comment-item').length === 12)
    await rootEntry.getByRole('button', { name: 'Like comment', exact: true }).click()
    await page.waitForFunction(() => document.querySelector('.comment-like').getAttribute('aria-pressed') === 'true')
    assert.equal(await rootEntry.locator('.comment-like span').textContent(), '1')
    rejectLike = true; await rootEntry.getByRole('button', { name: 'Like comment', exact: true }).click()
    await page.locator('.comments-error').waitFor()
    assert.equal(await rootEntry.getByRole('button', { name: 'Like comment', exact: true }).getAttribute('aria-pressed'), 'true')
    await rootEntry.getByRole('button', { name: 'Like comment', exact: true }).click()
    await page.waitForFunction(() => document.querySelector('.comment-like').getAttribute('aria-pressed') === 'false')
    assert.deepEqual(likeRequests, [{ liked: true }, { liked: false }, { liked: false }])
    const entry = root.locator('.comment-replies .comment-item').first()
    const targetId = await entry.getAttribute('data-comment-id')
    await entry.getByRole('button', { name: 'Reply', exact: true }).click()
    assert.equal(await page.locator('#comment-draft').evaluate(el => el === document.activeElement), true)
    rejectNext = true; await page.locator('#comment-draft').fill('Keep reply draft')
    await page.getByRole('button', { name: 'Post', exact: true }).click(); await page.locator('.comments-error').waitFor()
    assert.equal(await page.locator('#comment-draft').inputValue(), 'Keep reply draft')
    assert.match(await page.locator('.comment-replying').textContent(), /Replying to/)
    rejectReplies = true
    await page.locator('#comment-draft').fill('Reply <script>window.threadXss=true</script> 😀')
    await page.getByRole('button', { name: 'Post', exact: true }).click()
    await page.getByText('Comment posted.', { exact: true }).waitFor()
    await page.getByRole('button', { name: 'Retry', exact: true }).waitFor()
    assert.equal(await root.getByText('Reply <script>window.threadXss=true</script> 😀', { exact: true }).count(), 1)
    assert.equal(await page.evaluate(() => window.threadXss), undefined)
    assert.equal(await page.locator('.comment-replying').count(), 0)
    assert.equal(await button.textContent(), '34')
    assert.deepEqual(submissions.at(-1), { content: 'Reply <script>window.threadXss=true</script> 😀', episode: 1, replyToId: targetId })
    await page.getByRole('button', { name: 'Retry', exact: true }).click()
    await root.locator('.comment-replies [data-comment-id="sentReply1"]').waitFor()
    await root.locator('.comment-replies .comment-item').first().getByRole('button', { name: 'Like comment', exact: true }).click()
    await page.waitForFunction(() => document.querySelector('.comment-replies .comment-like').getAttribute('aria-pressed') === 'true')
    assert.doesNotMatch(await page.locator('.comments-sheet').textContent(), /Only visible to you|after review|after approval|visible to you/i)
    for (const width of [320, 390, 844]) {
      await page.setViewportSize({ width, height: width === 844 ? 390 : 740 })
      assert.equal(await page.locator('.comments-sheet').evaluate(el => el.scrollWidth <= el.clientWidth), true)
      const bounds = await page.getByRole('button', { name: 'Post', exact: true }).boundingBox()
      assert.ok(bounds.y >= 0 && bounds.y + bounds.height <= (width === 844 ? 390 : 740) + 1)
    }
    await page.setViewportSize({ width: 390, height: 844 })
    await page.screenshot({ path: path.join(output, 'mobile-replies.png') })
    await rootEntry.getByRole('button', { name: 'Reply', exact: true }).click()
    await page.getByRole('button', { name: 'Cancel reply', exact: true }).click()
    assert.equal(await page.locator('.comment-replying').count(), 0)
    await root.getByRole('button', { name: 'Hide replies', exact: true }).click()
    delayReplies = true
    await root.getByRole('button', { name: 'View replies (13)', exact: true }).click()
    await page.waitForTimeout(100)
    await page.getByRole('button', { name: 'Next', exact: true }).click()
    await page.waitForFunction(() => document.querySelector('.comments-pages')?.textContent.includes('2 / 2'))
    releaseReply(); await page.waitForTimeout(100)
    assert.equal(await page.locator('.comment-replies').count(), 0)
    await page.getByRole('button', { name: 'Close comments', exact: true }).click()
    loggedIn = false; await page.reload({ waitUntil: 'networkidle' }); await button.click()
    const guestRoot = page.locator('.comment-thread').first()
    await guestRoot.getByRole('button', { name: 'View replies (12)', exact: true }).click()
    await guestRoot.locator('.comment-replies .comment-item').first().waitFor()
    assert.equal(await page.getByText('Reply <script>window.threadXss=true</script> 😀', { exact: true }).count(), 0)
    await guestRoot.locator('.comment-item').first().getByRole('button', { name: 'Like comment', exact: true }).click()
    await page.locator('.login-modal').waitFor(); assert.equal(await page.locator('.comments-sheet').count(), 0)
    const admin = await context.newPage(); admin.on('pageerror', e => errors.push(e.message))
    await admin.setViewportSize({ width: 1600, height: 1000 }); await admin.goto('http://127.0.0.1:4174/admin/comments', { waitUntil: 'networkidle' })
    await admin.getByRole('combobox').first().selectOption('')
    await admin.locator('label').filter({ hasText: '评论类型' }).locator('select').selectOption('REPLY')
    await admin.getByRole('button', { name: '查询', exact: true }).click()
    await admin.locator('.admin-comment-reference').first().waitFor()
    assert.ok((await admin.locator('tbody').textContent()).includes('Original root text'))
    assert.ok((await admin.locator('tbody').textContent()).includes('点赞 2'))
    await admin.screenshot({ path: path.join(output, 'admin-replies.png') })
    assert.deepEqual(errors, [])
    const report = { checks: ['root and reply total', 'reply pagination', 'idempotent like payload', 'failed like preserves state and retry', 'nested reply target and focus', 'failed post retains draft', 'post immediately visible despite failed follow-up', 'reply text XSS safety', 'reply count updates', 'reply likes', 'no moderation hints', '320px and landscape composer', 'cancel reply', 'stale reply response ignored after root pagination', 'guest cannot see pending reply', 'guest like opens login', 'admin reply filter and original text'], pageErrors: errors }
    fs.writeFileSync(path.join(output, 'browser-verification.json'), JSON.stringify(report, null, 2)); console.log(JSON.stringify(report, null, 2))
  } finally { await browser.close() }
}
main().catch(e => { console.error(e); process.exitCode = 1 })
