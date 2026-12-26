// Fixture browser tests; no production requests or writes.
const { chromium } = require(process.env.PLAYWRIGHT_MODULE || 'playwright')
const assert = require('node:assert/strict')
const fs = require('node:fs'), path = require('node:path')
async function main() {
  const output = path.resolve(__dirname, process.env.TEST_OUTPUT || '../../deploy/watch-analytics-update/browser')
  fs.mkdirSync(output, { recursive: true })
  const browser = await chromium.launch({ channel: 'chrome', headless: true })
  try {
    const context = await browser.newContext({ viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true })
    await context.addInitScript(() => {
      window.fixturePlayCalls = 0
      Object.defineProperty(HTMLMediaElement.prototype, 'currentTime', { configurable: true, get() { return +(this.dataset.fixtureTime || 0) }, set(value) { this.dataset.fixtureTime = value } })
      Object.defineProperty(HTMLMediaElement.prototype, 'duration', { configurable: true, get() { return 120 } })
      Object.defineProperty(HTMLMediaElement.prototype, 'readyState', { configurable: true, get() { return 4 } })
      Object.defineProperty(HTMLMediaElement.prototype, 'paused', { configurable: true, get() { return this.dataset.fixturePaused !== 'false' } })
      HTMLMediaElement.prototype.play = function () { window.fixturePlayCalls++; this.dataset.fixturePaused = 'false'; this.dispatchEvent(new Event('playing')); return Promise.resolve() }
      HTMLMediaElement.prototype.pause = function () { this.dataset.fixturePaused = 'true'; this.dispatchEvent(new Event('pause')) }
    })
    const page = await context.newPage(), errors = [], submissions = []
    page.on('pageerror', e => errors.push(e.message))
    let loggedIn = true, rejectNext = false, rejectList = false; const watchWrites = [], watchQueries = []
    const drama = { id: 25, title: 'The Last Light', en: 'The Last Light', genre: 'Romance', description: 'A second chance and a hidden promise.', image: 'data:image/svg+xml,' + encodeURIComponent('<svg xmlns="http://www.w3.org/2000/svg" width="450" height="800"><path fill="#16273f" d="M0 0h450v800H0z"/></svg>'), episodes: 4, episodeList: [1,2,3,4].map(number => ({ number, title: `Episode ${number}` })), pricing: { freeEpisodes: 3, coinPrice: 30 } }
    const comments = Array.from({ length: 21 }, (_, n) => ({ id: 'approved' + n, content: n === 20 ? '<script>window.commentXss=true</script> Such a great story!' : 'A lovely story. I cannot wait to see what happens next!', status: 'APPROVED', author: 'Viewer ' + n, email: 'viewer@example.test', subject: 'viewer', dramaId: 25, dramaTitle: drama.title, episode: 1, createdAt: new Date().toISOString() }))
    comments.push({ id: 'secret', content: 'SECRET PENDING COMMENT', status: 'PENDING', author: 'Reader', email: 'reader@example.test', subject: 'reader', dramaId: 25, dramaTitle: drama.title, episode: 1, createdAt: new Date().toISOString() })
    const paginate = (items, url) => { const size = +(url.searchParams.get('size') || 20), page = Math.min(+(url.searchParams.get('page') || 1), Math.max(1, Math.ceil(items.length / size))); return { items: items.slice((page - 1) * size, page * size), total: items.length, page, size } }
    await context.route('**/api/**', async route => {
      const request = route.request(), url = new URL(request.url()), p = url.pathname
      let data = {}
      if (p === '/api/auth/csrf') data = { token: 'fixture' }
      else if (p === '/api/auth/me') data = { authenticated: loggedIn, googleEnabled: false, user: loggedIn ? { name: 'Reader', email: 'reader@example.test' } : null }
      else if (p === '/api/home') data = { hero: { items: [drama] }, sections: [{ id: 'popular', title: 'Popular', layout: 'posters', items: [drama] }] }
      else if (p === '/api/dramas/genres') data = []
      else if (p === '/api/dramas/25') data = drama
      else if (p.endsWith('/engagement')) data = { liked: false, likeCount: 121, favoriteCount: 63 }
      else if (/\/episodes\/\d+\/stream$/.test(p)) data = { url: '/fixture-video.mp4' }
      else if (p === '/api/me/playback') {
        assert.equal(request.headers()['x-xsrf-token'], 'fixture'); watchWrites.push({ value: request.postDataJSON(), headers: request.headers() }); data = { views: 12345 }
      } else if (p.startsWith('/api/admin/watch/')) {
        watchQueries.push(Object.fromEntries(url.searchParams))
        const summary = { sessions: 31, viewers: 20, watchedSeconds: 12500, averageSeconds: 403, completed: 8, exits: 12, reached95: 10, averageExitPercent: 45 }
        if (p.endsWith('/report')) data = { summary, trend: [{ day: new Date().toISOString().slice(0,10), ...summary }], states: [{ state: 'CLOSE', total: 12 }, { state: 'INTERRUPTED', total: 4 }], exitPositions: [{ bucket: '0-25', total: 4 }, { bucket: '50-75', total: 8 }], collectedSince: '2026-10-31T10:00:00' }
        else if (p.endsWith('/groups')) data = paginate(Array.from({length: 23}, (_, n) => ({ ...summary, dramaId: 25 + n, dramaTitle: 'Watch series ' + n, ...(url.searchParams.get('dimension') === 'episode' ? { episode: n + 1 } : {}) })), url)
        else data = paginate(Array.from({length: 24}, (_, n) => ({ id: 'watch-' + n, subject: 'reader' + n, name: 'Viewer ' + n, email: 'viewer'+n+'@example.test', accountKind: 'EMAIL', dramaId: 25, dramaTitle: 'The Last Light', episode: n % 4 + 1, position: 42, duration: 120, watchedSeconds: 30, startedAt: '2026-10-31T10:00:00', exitedAt: n === 0 ? null : '2026-10-31T10:00:30', lastSeenAt: '2026-10-31T10:00:30', state: n === 0 ? 'INTERRUPTED' : 'CLOSE' })), url)
      } else if (p === '/api/dramas/25/comments') {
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
      else if (p === '/api/admin/search/users') data = { items: [{subject: 'reader',display_name:'Reader',email:'reader@example.test',status:'ACTIVE',account_kind:'EMAIL'}],total:1,page:1,size:20,pageSize:20 }
      else if (p.includes('/api/admin/users/') && p.endsWith('/activity-page')) data = { items: [{ id: 1, event_name: 'WATCH_EXIT', content_id: '25:1', drama_title: 'The Last Light', episode_number: 1, position_seconds: 42, duration_seconds: 120, watched_seconds: 30, exit_reason: 'CLOSE', created_at: '2026-10-31T10:00:30' }],total:1,page:1,size:20,pageSize:20 }
      else if (p === '/api/admin/me') data = { admin: true }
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
    await page.locator('video').evaluate(el => el.play())
    await page.waitForFunction(() => document.querySelector('video'))
    await page.locator('video').evaluate(el => { el.currentTime = 42; el.dispatchEvent(new Event('timeupdate')) })
    await page.keyboard.press('Escape')
    await page.waitForTimeout(100)
    assert.equal(await page.locator('.player-modal').count(), 0)
    assert.match(await page.locator('.poster-views').textContent(), /12\.3K/)
    assert.ok(watchWrites.some(row => row.value.event === 'START'))
    const exit = watchWrites.find(row => row.value.event === 'CLOSE').value
    assert.equal(exit.dramaId, 25); assert.equal(exit.episode, 1); assert.equal(exit.position, 42); assert.equal(exit.duration, 120)
    assert.equal('subject' in exit, false)
    await page.goto('http://127.0.0.1:4174/?drama=25&episode=1', { waitUntil: 'networkidle' })
    await page.locator('video').evaluate(el => el.play())
    await page.locator('video').evaluate(el => { el.currentTime = 23; el.dispatchEvent(new Event('timeupdate')) })
    await page.evaluate(() => window.dispatchEvent(new PageTransitionEvent('pagehide', { persisted: true })))
    await page.waitForTimeout(100)
    assert.ok(watchWrites.some(row => row.value.event === 'PAGE_LEAVE' && row.value.position === 23))
    await page.evaluate(() => window.dispatchEvent(new PageTransitionEvent('pageshow', { persisted: true })))
    await page.waitForTimeout(100)
    assert.ok(watchWrites.filter(row => row.value.event === 'START').length >= 3)
    await page.locator('video').evaluate(el => el.dispatchEvent(new Event('ended')))
    await page.waitForTimeout(100)
    assert.ok(watchWrites.some(row => row.value.event === 'ENDED' && row.value.episode === 1))
    const admin = await context.newPage(); admin.on('pageerror', e => errors.push(e.message)); await admin.setViewportSize({width:1600,height:1100})
    await admin.goto('http://127.0.0.1:4174/admin/watch', {waitUntil:'networkidle'})
    await admin.getByRole('heading',{name:'剧集用户观看分析',exact:true}).waitFor()
    assert.equal(await admin.locator('.watch-kpis article').count(),6)
    assert.ok((await admin.locator('.watch-kpis').textContent()).includes('31'))
    assert.ok((await admin.locator('.watch-analytics').textContent()).includes('首次采集'))
    const performance = admin.locator('.admin-card').filter({has:admin.getByRole('heading',{name:'剧集 / 分集表现',exact:true})})
    const detail = admin.locator('.admin-card').filter({has:admin.getByRole('heading',{name:'用户观看明细',exact:true})})
    assert.equal(await performance.locator('tbody tr').count(),20); assert.equal(await detail.locator('tbody tr').count(),20)
    assert.equal(await detail.locator('tbody tr').first().locator('td').nth(3).textContent(),'—')
    assert.match(await detail.locator('tbody tr').nth(1).textContent(),/00:42 \/ 02:00/)
    await detail.getByRole('button',{name:'下一页',exact:true}).click()
    await admin.waitForFunction(()=>[...document.querySelectorAll('.watch-analytics table')].at(-1)?.querySelectorAll('tbody tr').length===4)
    await performance.getByRole('button',{name:'下一页',exact:true}).click()
    await admin.waitForFunction(()=>document.querySelector('.watch-analytics table')?.querySelectorAll('tbody tr').length===3)
    await admin.getByLabel('观看分组',{exact:true}).selectOption('episode')
    await admin.waitForTimeout(100)
    assert.equal(watchQueries.filter(q=>q.dimension).at(-1).dimension,'episode')
    await admin.locator('label').filter({hasText:'账户类型'}).locator('select').selectOption('EMAIL')
    await admin.locator('label').filter({hasText:'离开方式 / 状态'}).locator('select').selectOption('CLOSE')
    await admin.locator('input[maxlength="255"]').fill('Viewer')
    await admin.getByRole('button',{name:'查询',exact:true}).click(); await admin.waitForTimeout(150)
    assert.equal(watchQueries.at(-1).accountKind,'EMAIL');assert.equal(watchQueries.at(-1).state,'CLOSE');assert.equal(watchQueries.at(-1).q,'Viewer')
    await admin.getByRole('button',{name:'查看',exact:true}).first().click(); await admin.waitForTimeout(100)
    assert.equal(watchQueries.at(-1).dramaId,'25');assert.equal(watchQueries.at(-1).episode,'1')
    const downloadPromise = admin.waitForEvent('download');await admin.getByRole('button',{name:'导出当前页',exact:true}).click(); const download=await downloadPromise
    assert.ok(download.suggestedFilename().endsWith('.csv'))
    await admin.screenshot({path:path.join(output,'admin-watch-analytics.png'),fullPage:true})
    await admin.getByRole('button',{name:'用户管理',exact:true}).click();await admin.getByRole('button',{name:'行为',exact:true}).waitFor();await admin.getByRole('button',{name:'行为',exact:true}).click()
    await admin.locator('.account-activity-panel').waitFor()
    await admin.waitForFunction(() => document.querySelector('.account-activity-panel')?.textContent.includes('00:42 / 02:00'))
    assert.match(await admin.locator('.account-activity-panel').textContent(),/00:42 \/ 02:00/)
    assert.match(await admin.locator('.account-activity-panel').textContent(),/关闭播放器/)
    await admin.screenshot({path:path.join(output,'admin-user-exit.png'),fullPage:true})
    assert.deepEqual(errors,[])
    const report={pageErrors:errors,checks:['actual playing starts session','close captures original episode and position','CSRF and server-only identity','pagehide captures final position','bfcache restore starts new session','ended event captured before auto-next','watch admin route and KPI cards','unknown exit has no invented exit time','video position separate from watch duration','independent group pagination','independent session pagination','episode grouping','account and exit type and keyword filters','drill into episode','current page CSV export','user activity shows exit timepoint and reason']}
    fs.writeFileSync(path.join(output,'browser-verification.json'),JSON.stringify(report,null,2));console.log(JSON.stringify(report,null,2))
  }finally{await browser.close()}
}
main().catch(e=>{console.error(e);process.exitCode=1})
