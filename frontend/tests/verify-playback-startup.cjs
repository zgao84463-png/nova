// Run against a local Vite server. All API and media traffic uses fixtures.
const assert = require('node:assert/strict')
const { chromium, webkit } = require(process.env.PLAYWRIGHT_MODULE || 'playwright')

const origin = process.env.TEST_ORIGIN || 'http://127.0.0.1:4179'
const visitId = 'a'.repeat(32)
const standardFirst = 'https://cdn.novadramasshort.com/nova/imports/test/886/hls/1/startup-1p5-v1/' + 'b'.repeat(24) + '/index.m3u8'
const drama = { id: 886, title: 'Playback fixture', en: 'Playback fixture', genre: 'Romance', description: 'Fixture',
  image: '', likeCount: 0, favoriteCount: 0, episodes: 1, episodeList: [{ number: 1, title: 'Episode 1' }],
  pricing: { freeEpisodes: 1, coinPrice: 10 } }

async function verify(browser, { rejectedAttempts, viewStatus, outcome, earlyEvent,
  inline = false, pending = false, hidden = false, action = 'tap', facebook = true }) {
  const warm = ['prepared', 'nativePause', 'localPrepared'].includes(action)
  const publicFirst = action === 'localPrepared'
    ? standardFirst.replace('/imports/test/886/', '/imports/local/20260101-demo-1/fixture-video/')
    : standardFirst
  const context = await browser.newContext({ viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true,
    userAgent: inline ? 'Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) Mobile/15E148 ' + (facebook ? '[FBAN/FBIOS;FBAV/500.0;]' : 'Instagram 300.0')
      : 'Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Mobile Safari/537.36 [FBAN/FB4A]' })
  try {
    await context.addInitScript(({ count, inline, pending, hidden, action, warm, publicFirst }) => {
      if (hidden) Object.defineProperty(document, 'hidden', { configurable: true, value: true })
      if (inline) {
        Object.defineProperty(window, 'sessionStorage', { get() { throw new DOMException('Denied', 'SecurityError') } })
        if (!warm) Object.defineProperty(AbortSignal, 'timeout', { value: undefined })
        Object.defineProperty(crypto, 'randomUUID', { value: undefined })
        Object.defineProperty(Array.prototype, 'at', { value: undefined })
      }
      window.playAttempts = []
      if (action === 'shortViewport') {
        Object.defineProperty(window.visualViewport, 'height', { configurable: true, value: 170 })
        const mounted = new MutationObserver(() => {
          const action = document.querySelector('.facebook-start .start-action')
          if (!action) return
          window.placedOnMount = action.classList.contains('compact') && !!action.style.top
          mounted.disconnect()
        })
        mounted.observe(document, { childList: true, subtree: true })
      }
      if (['obscured', 'hiddenCover'].includes(action)) document.addEventListener('DOMContentLoaded', () => {
        const cover = document.createElement('div')
        cover.className = 'fixture-cover'
        cover.style.cssText = 'position:fixed;inset:0;z-index:5000;background:black'
        document.body.appendChild(cover)
      })
      window.fullscreenRequests = 0
      if (action === 'active') {
        Object.defineProperty(navigator, 'userActivation', { configurable: true, value: { isActive: true } })
        Element.prototype.requestFullscreen = async () => {
          window.fullscreenRequests++
          navigator.userActivation.isActive = false
        }
      }
      if (action === 'prerender') Object.defineProperty(document, 'prerendering', { configurable: true, value: true })
      // WebKit's media process can request a URL outside of Playwright route interception.
      // The fixture dispatches metadata and playing itself, so no media request is needed.
      const nativeSrc = Object.getOwnPropertyDescriptor(HTMLMediaElement.prototype, 'src')
      if (warm) {
        window.sourceCount = 0
        HTMLMediaElement.prototype.canPlayType = () => 'maybe'
        const attr = HTMLVideoElement.prototype.getAttribute
        HTMLVideoElement.prototype.getAttribute = function (name) {
          return name === 'src' && this.fixtureSource ? this.fixtureSource : attr.call(this, name)
        }
      }
      Object.defineProperty(HTMLMediaElement.prototype, 'src', {
        ...nativeSrc,
        get() { return this.fixtureSource || nativeSrc.get.call(this) },
        set(src) {
          if (src !== '/startup-fixture.mp4' && src !== publicFirst) return nativeSrc.set.call(this, src)
          if (src === publicFirst) {
            window.sourceCount++
            this.fixtureSource = src
            window.preparedVideo = this
            window.beforeAttach = [this.isConnected, this.autoplay, this.muted, this.playsInline]
            Object.defineProperty(this, 'readyState', { configurable: true, value: 3 })
            this.dispatchEvent(new Event('loadedmetadata'))
          }
          window.inlineFlags = [this.muted, this.defaultMuted, this.playsInline]
          window.sourceFlags = [this.hasAttribute('webkit-playsinline'), this.autoplay, this.hasAttribute('muted')]
          window.inMount = true
          queueMicrotask(() => { window.inMount = false })
          if (action === 'nativePause') {
            const observe = new MutationObserver(() => {
              if (!this.isConnected) return
              observe.disconnect()
              Object.defineProperty(this, 'paused', { configurable: true, value: false })
              this.dispatchEvent(new Event('play'))
              setTimeout(() => {
                Object.defineProperty(this, 'paused', { configurable: true, value: true })
                this.dispatchEvent(new Event('pause'))
              }, 20)
            })
            observe.observe(document, { childList: true, subtree: true })
          }
          if (action === 'native') {
            setTimeout(() => {
              if (!this.autoplay || !this.muted || !this.playsInline) return
              Object.defineProperty(this, 'paused', { configurable: true, value: false })
              this.dispatchEvent(new Event('play'))
              this.dispatchEvent(new Event('playing'))
            }, 25)
          }
          if (action === 'slowReady' || action === 'stuckNetwork') {
            Object.defineProperty(this, 'networkState', { configurable: true, value: this.NETWORK_LOADING })
          }
          if (action === 'ready' || action === 'slowReady') {
            setTimeout(() => {
              window.mediaReady = true
              Object.defineProperty(this, 'readyState', { configurable: true, value: 3 })
              this.dispatchEvent(new Event('loadedmetadata'))
              this.dispatchEvent(new Event('canplay'))
            }, action === 'slowReady' ? 390 : 35)
          }
          if (action === 'lateLayout' || action === 'viewport') this.style.visibility = 'hidden'
          if (action === 'offscreen') this.style.transform = 'translateX(-200vw)'
          if (action === 'earlySound' || action === 'comments') {
            setTimeout(() => {
              const label = action === 'earlySound' ? 'Enable sound' : 'Open comments'
              document.querySelector('button[aria-label="' + label + '"]')?.click()
            }, 15)
          }
          if (action === 'suspend') {
            setTimeout(() => window.dispatchEvent(new Event('pagehide')), 15)
          }
        }
      })
      HTMLMediaElement.prototype.play = function () {
        window.playAttempts.push(this.muted)
        if (window.playAttempts.length === 2 && action === 'manualPause') {
          setTimeout(() => this.dispatchEvent(new Event('pause')), 40)
          return new Promise(() => {})
        }
        window.playedInMount ??= !!window.inMount
        if ((['ready', 'slowReady'].includes(action) && !window.mediaReady) ||
            (action === 'active' && !navigator.userActivation.isActive)) {
          return Promise.reject(new DOMException('Premature or lost activation', 'NotAllowedError'))
        }
        if ((pending && window.playAttempts.length === 1) ||
            (action === 'stalled' && window.playAttempts.length === 2)) return new Promise(() => {})
        if (window.playAttempts.length <= count) return Promise.reject(new DOMException('Fixture rejection', 'NotAllowedError'))
        setTimeout(() => this.dispatchEvent(new Event('playing')), 0)
        return Promise.resolve()
      }
    }, { count: rejectedAttempts, inline, pending, hidden, action, warm, publicFirst })
    const page = await context.newPage(), requests = [], diagnostics = [], errors = []
    page.on('pageerror', error => errors.push(error.message))
    const deferred = []
    page.on('request', request => {
      const path = new URL(request.url()).pathname
      if (/\/(?:CatalogShowcase|PlaybackComments|PlaybackShareSheet|mobile-catalog|desktop-home|showcase)(?:-|\.)/.test(path)) deferred.push(path)
    })
    const shareModule = /\/PlaybackShareSheet(?:-[^/]+\.js|\.vue)(?:\?.*)?$/
    let releaseShare
    if (action === 'lateShare') {
      const gate = new Promise(resolve => { releaseShare = resolve })
      await page.route(shareModule, async route => {
        await gate
        await route.continue()
      })
    }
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
        '/api/auth/me': { authenticated: false, ...(warm ? { firstStream: { dramaId: 886, url: publicFirst } } : {}) },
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
    if (action !== 'comments') assert.deepEqual(deferred, [], 'the viewer must not wait for catalogue or social panels')
    if (hidden) {
      await page.waitForFunction(() => window.inlineFlags)
      assert.equal(await page.evaluate(() => window.playAttempts.length), 0)
      assert.equal(await page.locator('video').evaluate(v => v.autoplay), false)
      if (action === 'focusOnly') {
        await page.evaluate(() => window.dispatchEvent(new Event('focus')))
        await page.waitForTimeout(320)
        assert.equal(await page.evaluate(() => window.playAttempts.length), 0, 'focus cannot start a hidden video')
      }
      await page.evaluate(action => {
        delete document.hidden
        if (action === 'focusOnly') {
          window.dispatchEvent(new Event('focus'))
          window.dispatchEvent(new Event('focus'))
          return
        }
        document.dispatchEvent(new Event('visibilitychange'))
        document.dispatchEvent(new Event('visibilitychange'))
      }, action)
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
      await page.waitForFunction(() => window.inlineFlags, null, { timeout: 5000 })
      assert.deepEqual(await page.evaluate(() => window.inlineFlags), [true, true, true])
      if (action === 'lateLayout' || action === 'viewport') {
        await page.waitForTimeout(340)
        assert.equal(await page.evaluate(() => window.playAttempts.length), 0)
        await page.evaluate(action => {
          const video = document.querySelector('video')
          if (action === 'lateLayout') {
            window.dispatchEvent(new Event('focus'))
            setTimeout(() => { video.style.visibility = 'visible' }, 70)
          } else {
            video.style.visibility = 'visible'
            window.visualViewport.dispatchEvent(new Event('resize'))
          }
        }, action)
      }
      if (['offscreen', 'suspend', 'prerender'].includes(action)) {
        await page.waitForTimeout(320)
        assert.equal(await page.evaluate(() => window.playAttempts.length), 0, action)
        assert.equal(await page.locator('video').evaluate(el => el.autoplay), false, action)
        assert.equal(requests.includes('/api/traffic/view'), false)
        await page.evaluate(action => {
          if (action === 'prerender') {
            delete document.prerendering
            document.dispatchEvent(new Event('prerenderingchange'))
          }
          if (action === 'offscreen') document.querySelector('video').style.transform = ''
          else window.dispatchEvent(new Event('pageshow'))
        }, action)
      }
      if (action === 'comments') {
        await page.locator('.comments-sheet').waitFor({ timeout: 4000 })
        await page.waitForTimeout(330)
        assert.equal(await page.evaluate(() => window.playAttempts.length), 0)
        await page.keyboard.press('Escape')
        await page.locator('.comments-sheet').waitFor({ state: 'hidden' })
      } else if (action === 'native' || action === 'nativePause') {
        await page.waitForTimeout(340)
        assert.deepEqual(await page.evaluate(() => window.playAttempts), [], 'native playback must not be started a second time')
      } else {
        await page.waitForFunction(() => window.playAttempts.length > 0, null, { timeout: 5000 })
      }
      const [legacyInline, autoAtSource, mutedAtSource] = await page.evaluate(() => window.sourceFlags)
      if (warm) {
        await page.locator('.player-screen video').waitFor()
        assert.deepEqual(await page.evaluate(() => window.beforeAttach), [false, false, true, true])
        assert.equal(await page.locator('.player-screen video').evaluate(v => v === window.preparedVideo && v.controls), true)
        assert.equal(await page.evaluate(() => window.sourceCount), 1)
        assert.ok(!requests.includes('/api/dramas/886/episodes/1/stream'))
      }
      assert.equal(legacyInline, facebook)
      assert.equal(mutedAtSource, true)
      if (hidden || action === 'prerender') assert.equal(autoAtSource, false)
      if (action === 'active') assert.equal(await page.evaluate(() => window.fullscreenRequests), 0)
      if (!facebook || action === 'active') assert.equal(await page.evaluate(() => window.playedInMount), true)
      if (action === 'ready' || action === 'slowReady') assert.equal(await page.evaluate(() => window.mediaReady), true)
    } else await page.locator('video').dispatchEvent('loadedmetadata', {}, { timeout: 10000 }).catch(error => {
      throw new Error(`Fixture player did not load. Requests: ${requests.join(', ')}. Errors: ${errors.join(', ')}.`, { cause: error })
    })
    const tap = page.getByRole('button', { name: 'Play Episode 1', exact: true })
    const needsTap = inline ? rejectedAttempts >= 1 || pending || ['comments', 'nativePause'].includes(action) : rejectedAttempts === 2
    if (needsTap) {
      await tap.waitFor({ state: 'visible', timeout: 5000 })
      assert.ok(!requests.includes('/api/traffic/view'), 'blocked autoplay cannot count as playback')
      const box = await tap.boundingBox()
      assert.ok(box.width >= 380 && box.height >= 800, 'the fallback covers the mobile picture')
      await page.waitForFunction(() => !document.querySelector('.start-poster'))
      assert.ok(posters.length > 0, 'show the drama poster after denial')
      assert.equal(await tap.evaluate(el => el.classList.contains('facebook-start')), inline && facebook)
      if (action === 'lateShare') {
        assert.deepEqual(deferred, [])
        const share = page.getByRole('button', { name: 'Share this episode', exact: true })
        const loading = page.locator('.sheet-loading')
        try {
          await Promise.all([page.waitForRequest(shareModule, { timeout: 10000 }), share.tap()])
          await loading.waitFor({ timeout: 5000 })
          await page.keyboard.press('Escape')
          await loading.waitFor({ state: 'hidden' })
        } finally { releaseShare() }
        await share.tap()
        await page.locator('.playback-share-sheet').waitFor()
        await page.keyboard.press('Escape')
        await page.locator('.playback-share-sheet').waitFor({ state: 'hidden' })
        assert.equal(requests.includes('/api/traffic/view'), false)
      }
      if (action === 'touchOnly') {
        await page.emulateMedia({ reducedMotion: 'reduce' })
        for (const [width, height] of [[320, 450], [320, 568], [568, 262], [844, 390], [390, 844]]) {
          await page.setViewportSize({ width, height })
          await page.evaluate(() => new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve))))
          const hit = await tap.evaluate(el => {
            const icon = el.querySelector('.start-main svg')
            const size = icon.getBoundingClientRect().width
            const ring = getComputedStyle(el.querySelector('.start-main'), '::after').animationName
            const unobstructed = [...el.querySelectorAll('.start-main svg, .start-main [aria-live], .start-hint')].every(child => {
              const b = child.getBoundingClientRect()
              if (!b.width) return true
              return [.1, .5, .9].every(y => [.1, .5, .9].every(x =>
                el.contains(document.elementFromPoint(b.left + b.width * x, b.top + b.height * y))))
            })
            return { size, ring, unobstructed }
          })
          assert.ok(hit.size >= (height > 550 ? 86 : 52), JSON.stringify({ width, height, ...hit }))
          assert.equal(hit.ring, 'none')
          assert.ok(hit.unobstructed, JSON.stringify({ width, height, ...hit }))
        }
      }
      if (action === 'stuckNetwork') {
        await page.locator('video').dispatchEvent('canplay')
        await page.evaluate(() => {
          document.dispatchEvent(new Event('visibilitychange'))
          window.dispatchEvent(new Event('focus'))
          window.visualViewport.dispatchEvent(new Event('resize'))
          window.dispatchEvent(new Event('pageshow'))
        })
        await page.waitForTimeout(710)
        assert.deepEqual(await page.evaluate(() => window.playAttempts), [true], 'a policy rejection requires user action')
      }
      if (inline && facebook) {
        if (['obscured', 'hiddenCover'].includes(action)) {
          await page.waitForTimeout(720)
          assert.ok(diagnostics.some(x => x.prompt?.OBSCURED >= x.prompt?.OCCLUDED))
          assert.ok(!diagnostics.some(x => x.prompt?.VISIBLE != null))
          await page.evaluate(background => {
            if (background) window.dispatchEvent(new Event('pagehide'))
            document.querySelector('.fixture-cover').remove()
          }, action === 'hiddenCover')
          // No focus, resize or scrolling when a cover silently disappears.
          if (action === 'hiddenCover') {
            await page.waitForTimeout(500)
            assert.ok(!diagnostics.some(x => x.prompt?.VISIBLE != null))
            await page.evaluate(() => window.dispatchEvent(new Event('pageshow')))
          }
        }
        const deadline = Date.now() + 3000
        while (!diagnostics.some(x => x.prompt?.VISIBLE != null) && Date.now() < deadline) await page.waitForTimeout(25)
        const visible = diagnostics.find(x => x.prompt?.VISIBLE != null)
        assert.ok(visible && visible.prompt.VISIBLE >= visible.prompt.MOUNT, action)
        assert.ok(!('MANUAL_PLAY' in visible.stages))
        assert.ok(!('PLAYING' in visible.stages))
        if (action === 'hiddenCover') {
          assert.ok(visible.prompt.BACKGROUND <= visible.prompt.RESUMED && visible.prompt.RESUMED <= visible.prompt.VISIBLE)
        }
        if (action === 'shortViewport') {
          assert.ok(await page.evaluate(() => window.placedOnMount), 'place controls before the first animation frame')
          assert.ok(visible.prompt.REPOSITIONED <= visible.prompt.VISIBLE)
          const button = tap.locator('.start-main')
          const clipped = await button.boundingBox()
          assert.ok(clipped.y > 64 && clipped.y + clipped.height <= 170)
          for (const height of [360, 260, 190, 160]) {
            const accessible = await page.evaluate(async height => {
              Object.defineProperty(window.visualViewport, 'height', { configurable: true, value: height })
              window.visualViewport.dispatchEvent(new Event('resize'))
              await new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve)))
              const bottom = document.querySelector('.player-stage .watch-navigation').getBoundingClientRect().bottom
              return [...document.querySelectorAll('.start-main svg, .start-main [aria-live]')].every(node => {
                const b = node.getBoundingClientRect()
                return b.top > bottom && b.bottom <= height && b.height >= 32 &&
                  node.contains(document.elementFromPoint(b.x + b.width / 2, b.y + b.height / 2))
              })
            }, height)
            assert.ok(accessible, 'navigation covers clipped play control at ' + height)
          }
          await page.evaluate(() => {
            delete window.visualViewport.height
            window.visualViewport.dispatchEvent(new Event('resize'))
          })
          await page.waitForFunction(() => document.querySelector('.start-main').getBoundingClientRect().y > 360)
          assert.equal(diagnostics.filter(x => x.outcome === 'PROMPT').length, 1)
        }
      }
      if (['bounce', 'cancelTouch', 'lostEnd'].includes(action)) {
        await tap.evaluate((el, mode) => {
          const dispatch = (target, type, y) => {
            const touch = { clientX: 125, clientY: y, identifier: 1 }
            target.dispatchEvent(Object.assign(new Event(type, { bubbles: true, cancelable: false }), {
              touches: type === 'touchstart' || type === 'touchmove' ? [touch] : [], changedTouches: [touch]
            }))
          }
          dispatch(el, 'touchstart', 230)
          if (mode === 'bounce') {
            dispatch(el, 'touchmove', 300)
            dispatch(el, 'touchend', 300)
            const icon = el.querySelector('svg')
            dispatch(icon, 'touchstart', 470)
            dispatch(icon, 'touchend', 474)
          } else if (mode === 'cancelTouch') dispatch(el, 'touchcancel', 230)
        }, action)
        if (action !== 'bounce') {
          await page.waitForTimeout(1120)
          assert.deepEqual(await page.evaluate(() => window.playAttempts), [true])
          const missed = diagnostics.filter(x => x.outcome === 'PROMPT' && x.prompt?.TOUCH != null)
          assert.equal(missed.length, 1)
          assert.equal(missed[0].prompt.TAP, undefined)
          assert.equal(missed[0].prompt.RELEASE, undefined)
          assert.equal(missed[0].prompt.CANCELLED != null, action === 'cancelTouch')
          assert.equal(missed[0].stages.MANUAL_PLAY, undefined)
          assert.equal(requests.includes('/api/traffic/view'), false)
          await tap.tap({ position: { x: 36, y: 225 } })
        }
      } else if (action === 'drift') {
        const box = await tap.locator('.start-main svg').boundingBox()
        const x = Math.round(box.x + box.width / 2), y = Math.round(box.y + box.height / 2)
        assert.ok(await page.evaluate(([x, y]) => [y, y + 18].every(v =>
          document.elementFromPoint(x, v)?.closest('[data-inline-play]')), [x, y]))
        if (browser.browserType() === chromium) {
          const session = await context.newCDPSession(page)
          for (const [type, dy] of [['touchStart', 0], ['touchMove', 18], ['touchEnd', 18]]) {
            await session.send('Input.dispatchTouchEvent', {
              type, touchPoints: type === 'touchEnd' ? [] : [{ x, y: y + dy, id: 1 }]
            })
          }
          await session.detach()
        } else {
          // Playwright's WebKit driver has tap but no continuous touch input.
          await page.evaluate(([x, y]) => {
            const node = document.elementFromPoint(x, y)
            for (const type of ['touchstart', 'touchmove', 'touchend']) {
              const touch = { clientX: x, clientY: type === 'touchstart' ? y : y + 18, identifier: 1 }
              const event = new Event(type, { bubbles: true, cancelable: true })
              node.dispatchEvent(Object.assign(event, { touches: type === 'touchend' ? [] : [touch], changedTouches: [touch] }))
            }
          }, [x, y])
        }
        await page.waitForFunction(() => window.playAttempts.length === 2, null, { timeout: 2000 })
      } else if (action === 'sound') {
        await page.getByRole('button', { name: 'Enable sound', exact: true }).tap()
      } else if (action === 'keyboard') {
        await page.locator('button.facebook-start:focus').waitFor()
        await page.keyboard.press('Enter')
      } else {
        // Some embedded browsers don't synthesize a click after touchend.
        if (['passiveTap', 'passiveRetry'].includes(action)) await page.evaluate(() => {
          document.addEventListener('touchend', e => {
            Object.defineProperty(e, 'cancelable', { value: false })
          }, true)
        })
        if (['touchOnly', 'passiveTap'].includes(action)) await page.evaluate(() => {
          document.addEventListener('click', e => {
            if (e.target.closest('.start-surface')) e.stopImmediatePropagation()
          }, true)
        })
        if (['passiveTap', 'passiveRetry', 'manualPause'].includes(action)) {
          const icon = await tap.locator('.start-main svg').boundingBox()
          await page.touchscreen.tap(icon.x + icon.width / 2, icon.y + icon.height / 2)
        } else await tap.tap({ position: { x: 36, y: 225 } })
        if (['touchOnly', 'passiveTap'].includes(action)) await page.waitForFunction(() => window.playAttempts.length === 2, null, { timeout: 1800 })
      }
      if (action === 'stalled') {
        await page.touchscreen.tap(115, 210)
        assert.equal(await page.evaluate(() => window.playAttempts.length), 2, 'a busy surface must not launch a duplicate play')
        await page.locator('.start-surface.retry').waitFor({ timeout: 5500 })
        assert.equal(await page.evaluate(() => window.playAttempts.length), 2, 'timeout may expose a retry but not press it')
      }
      if (inline && (rejectedAttempts === 2 || ['stalled', 'manualPause'].includes(action))) {
        const retry = page.locator('.start-surface.retry')
        await retry.waitFor({ timeout: 1300 })
        if (action === 'passiveRetry') {
          await page.waitForTimeout(350)
          assert.equal(await page.evaluate(() => window.playAttempts.length), 2, 'one gesture cannot launch its own retry')
        }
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
    if (warm) assert.ok(snapshot.stages.METADATA <= snapshot.stages.AUTOPLAY)
    for (const stage of ['VISIT_ACK', 'STREAM_REQUESTED', 'STREAM_READY', 'AUTOPLAY', 'PLAYING']) {
      assert.ok(Number.isInteger(snapshot.stages[stage]), stage)
    }
    if (inline) await page.locator('video').dispatchEvent('loadedmetadata')
    else assert.ok(Number.isInteger(snapshot.stages.METADATA))
    if (needsTap) {
      assert.ok(Number.isInteger(snapshot.stages.MANUAL_PLAY))
      if (inline && facebook) {
        const { prompt } = snapshot
        const key = action === 'sound' ? 'SOUND' : 'TAP'
        assert.ok(prompt.VISIBLE <= prompt[key] && prompt[key] <= snapshot.stages.MANUAL_PLAY)
        assert.ok(!('SOUND' in prompt && 'TAP' in prompt))
        if (!['keyboard','sound'].includes(action)) assert.ok(prompt.TOUCH <= prompt.RELEASE && prompt.RELEASE <= prompt.TAP)
        else assert.equal(prompt.TOUCH, undefined)
        if (action === 'bounce') assert.ok(prompt.POSTER <= prompt.DRAG && prompt.DRAG <= prompt.PLAY_CONTROL)
        if (['passiveTap', 'drift'].includes(action)) assert.ok(prompt.PLAY_CONTROL <= prompt.RELEASE)
        if (action === 'manualPause') assert.ok(prompt.INTERRUPTED <= prompt.RETRY)
        if (action === 'stalled') assert.ok(prompt.TIMEOUT <= prompt.RETRY)
        if (rejectedAttempts === 2) assert.ok(prompt.REJECTED <= prompt.RETRY)
        assert.ok(diagnostics.filter(x => x.outcome === 'PROMPT').length <= 3)
      } else assert.equal(snapshot.prompt, undefined)
      assert.equal(diagnostics.some(entry => entry.outcome === 'AUTOPLAY_BLOCKED'), !pending && !['comments', 'nativePause'].includes(action))
    } else {
      assert.ok(!diagnostics.some(entry => entry.outcome === 'AUTOPLAY_BLOCKED'))
    }
    assert.equal(requests.filter(path => path === '/api/traffic/view').length, 1)
    assert.ok(requests.includes('/api/me/playback'))
    const expected = ['native', 'comments', 'nativePause'].includes(action) ? [] : action === 'earlySound' ? [false] : inline ? [true] : [false, true]
    if (needsTap) expected.push(action !== 'sound')
    if (inline && (rejectedAttempts === 2 || ['stalled', 'manualPause'].includes(action))) expected.push(true)
    assert.deepEqual(await page.evaluate(() => window.playAttempts), expected)
    if (action === 'earlySound') {
      assert.ok(Number.isInteger(snapshot.stages.MANUAL_PLAY))
      await page.waitForTimeout(260)
      assert.deepEqual(await page.evaluate(() => window.playAttempts), [false])
    } else if (inline && !needsTap) {
      await page.getByRole('button', { name: 'Enable sound', exact: true }).click()
      await page.getByRole('button', { name: 'Mute sound', exact: true }).waitFor()
      assert.equal(await page.locator('video').evaluate(v => v.muted), false)
      await page.waitForTimeout(100)
      assert.equal(requests.filter(path => path === '/api/traffic/view').length, 1)
    }
    assert.deepEqual(errors, [])
  } finally { await context.close() }
}

// Exercise the source switch on the same call stack as touchend. No native
// media URL is assigned: even WebKit's out-of-process loader stays offline.
async function verifyNextSwipe(browser, mode) {
  const paid = mode === 'paid', wait = mode === 'waiting', retry = mode === 'rejected'
  const streamPath = '/api/dramas/886/episodes/2/stream'
  const second = 'https://cdn.novadramasshort.com/nova/imports/test/886/hls/2/' + 'c'.repeat(24) + '/index.m3u8'
  const detail = { ...drama, episodes: 2, episodeList: [...drama.episodeList, { number: 2, title: 'Episode 2' }],
    pricing: { ...drama.pricing, freeEpisodes: paid ? 1 : 2 } }
  const context = await browser.newContext({ viewport: { width: 390, height: 844 }, isMobile: true, hasTouch: true,
    userAgent: 'Mozilla/5.0 (iPhone; CPU iPhone OS 18_0 like Mac OS X) Mobile/15E148 [FBAN/FBIOS;FBAV/500.0;]' })
  let grant
  const pending = new Promise(resolve => { grant = resolve })
  try {
    await context.addInitScript(({ first, second, retry }) => {
      const state = window.swipeFixture = { attempts: [], assigned: 0, releasing: false }
      const read = Response.prototype.json
      Response.prototype.json = async function () {
        const body = await read.call(this)
        if (body?.data?.url === second) state.authorized = true
        return body
      }
      const media = HTMLMediaElement.prototype, attr = media.getAttribute
      media.canPlayType = () => 'maybe'
      media.getAttribute = function (key) {
        return key === 'src' && this.fixtureURL ? this.fixtureURL : attr.call(this, key)
      }
      let original
      Object.defineProperty(media, 'src', {
        configurable: true,
        get() { return this.fixtureURL || '' },
        set(value) {
          this.fixtureURL = value
          if (value === second) state.assigned++
        }
      })
      media.play = function () {
        if (this.src === first) original = this
        state.attempts.push({ src: this.src, synchronous: state.releasing, same: this === original,
          connected: this.isConnected, muted: this.muted })
        if (this.src === first || (retry && state.attempts.length === 2)) {
          return Promise.reject(new DOMException('Fixture policy', 'NotAllowedError'))
        }
        // Resolving play() alone must never count as playing.
        return Promise.resolve()
      }
    }, { first: standardFirst, second, retry })
    const page = await context.newPage(), errors = [], requests = [], diagnostics = [], views = [], watches = []
    page.setDefaultTimeout(8000)
    page.on('pageerror', error => errors.push(error.message))
    await page.route('**/*', async route => {
      const request = route.request(), url = new URL(request.url()), path = url.pathname
      if (url.origin !== new URL(origin).origin) {
        if (/\.(m3u8|ts|mp4)$/.test(path)) errors.push('Unexpected media fetch ' + path)
        return route.abort()
      }
      if (!path.startsWith('/api/')) return route.continue()
      requests.push(path)
      if (path === streamPath && wait) await pending
      if (path === '/api/traffic/playback-startup') diagnostics.push(request.postDataJSON())
      if (path === '/api/traffic/view') views.push(request.postDataJSON())
      if (path === '/api/me/playback') watches.push(request.postDataJSON())
      if (path === '/api/client-errors') errors.push(request.postDataJSON().message)
      const data = {
        '/api/auth/me': { authenticated: false, firstStream: { dramaId: 886, url: standardFirst } },
        '/api/auth/csrf': { token: 'fixture' },
        '/api/home': { hero: { items: [detail] }, sections: [] },
        '/api/dramas/genres': [],
        '/api/dramas/886': detail,
        '/api/dramas/886/engagement': { liked: false, likeCount: 0, favoriteCount: 0 },
        '/api/dramas/886/comments': { items: [], total: 0 },
        '/api/dramas/886/episodes/1/stream': { url: standardFirst },
        [streamPath]: { url: second },
        '/api/traffic/visit': { attributed: true, visitId },
        '/api/traffic/view': 'episode-two-view'
      }
      await route.fulfill({ status: 200, json: { code: 0, data: data[path] } })
    })
    const until = async (condition, message) => {
      const deadline = Date.now() + 6000
      while (!condition() && Date.now() < deadline) await page.waitForTimeout(25)
      assert.ok(condition(), mode + ': ' + message + ' ' + errors.join(', '))
    }
    const snapshot = key => diagnostics.find(row => row.outcome === 'PROMPT' && row.prompt?.[key] != null)
    const streams = () => requests.filter(path => path === streamPath).length
    const attempts = () => page.evaluate(() => window.swipeFixture.attempts)
    await page.goto(origin + '/?traffic_id=fixture&drama=886&episode=1', { waitUntil: 'domcontentloaded' })
    const surface = page.locator('.start-surface')
    await surface.waitFor({ state: 'visible' })
    await page.locator('.watch-episode-navigation button:last-child:enabled').waitFor({ state: 'attached' })
    await until(() => snapshot('VISIBLE') && (paid || streams()), 'missing blocked prompt or authorization')
    if (!paid && !wait) await page.waitForFunction(() => window.swipeFixture.authorized)
    assert.equal(streams(), paid ? 0 : 1)
    assert.equal(await page.evaluate(() => window.swipeFixture.assigned), 0, 'only JSON may be prefetched')
    assert.deepEqual((await attempts()).map(a => a.src), [standardFirst])
    await surface.evaluate(el => {
      // The same sequence runs under Chromium and WebKit without CDP.
      for (const [type, y] of [['touchstart', 560], ['touchmove', 330], ['touchend', 275]]) {
        const touch = { identifier: 5, clientX: 95, clientY: y }
        const event = Object.assign(new Event(type, { bubbles: true, cancelable: true }), {
          touches: type === 'touchend' ? [] : [touch], changedTouches: [touch]
        })
        window.swipeFixture.releasing = type === 'touchend'
        try { el.dispatchEvent(event) } finally { window.swipeFixture.releasing = false }
      }
    })
    if (paid) {
      await page.locator('.billing-locked-prompt').waitFor({ state: 'attached' })
      assert.equal(streams(), 0)
      assert.equal((await attempts()).length, 1)
      assert.equal(await page.evaluate(() => window.swipeFixture.assigned), 0)
      assert.ok(!snapshot('NEXT_SELECTED'))
    } else {
      await until(() => snapshot(wait ? 'NEXT_WAIT' : 'NEXT_DIRECT'), 'missing swipe decision')
      if (wait) {
        assert.equal((await attempts()).length, 1)
        assert.equal(streams(), 1)
        grant()
      }
      await page.waitForFunction(() => window.swipeFixture.attempts.length >= 2)
      const attempt = (await attempts())[1]
      assert.equal(attempt.src, second)
      assert.equal(attempt.synchronous, !wait)
      assert.ok(attempt.connected && attempt.muted)
      if (!wait) assert.ok(attempt.same, 'the connected first video must be reused')
      if (retry) {
        await page.getByRole('button', { name: 'Play Episode 2', exact: true }).waitFor()
        assert.equal((await attempts()).length, 2)
        await surface.tap({ position: { x: 36, y: 225 } })
        await until(() => snapshot('NEXT_TAP'), 'missing episode two tap')
      }
      const video = page.locator('.player-screen video')
      await video.dispatchEvent('loadedmetadata')
      assert.equal((await attempts()).length, retry ? 3 : 2, 'metadata cannot trigger a duplicate play')
      assert.equal(await page.evaluate(() => window.swipeFixture.assigned), 1)
    }
    assert.deepEqual(views, [])
    assert.deepEqual(watches, [])
    assert.ok(!snapshot('NEXT_PLAYING'))
    if (!paid) {
      await page.locator('.player-screen video').evaluate(video => {
        Object.defineProperty(video, 'paused', { configurable: true, value: false })
        video.dispatchEvent(new Event('playing'))
      })
      await until(() => snapshot('NEXT_VIEW_OK') && watches.length, 'missing episode two view or watch')
      const { prompt } = snapshot('NEXT_VIEW_OK')
      assert.ok(prompt.SWIPE <= prompt.NEXT_SELECTED && prompt.NEXT_SELECTED <= prompt.NEXT_READY)
      assert.ok(prompt.NEXT_READY <= prompt.NEXT_PLAYING && prompt.NEXT_PLAYING <= prompt.NEXT_VIEW_OK)
      assert.equal(prompt.NEXT_WAIT != null, wait)
      assert.equal(prompt.NEXT_DIRECT != null, !wait)
      if (retry) assert.ok(prompt.NEXT_BLOCKED <= prompt.NEXT_TAP && prompt.NEXT_TAP <= prompt.NEXT_PLAYING)
      assert.equal(streams(), 1)
      assert.deepEqual(views, [{ dramaId: 886, episode: 2 }])
      assert.deepEqual(watches.map(w => [w.dramaId, w.episode, w.event]), [[886, 2, 'START']])
      await surface.waitFor({ state: 'hidden' })
    }
    assert.ok(diagnostics.every(d => d.visitId === visitId && d.episode === 1 &&
      d.stages.MANUAL_PLAY == null && d.stages.PLAYING == null && d.outcome !== 'VIEW_RECORDED'))
    assert.ok(!requests.some(path => path.endsWith('/unlock')))
    assert.deepEqual(errors, [])
  } finally {
    grant()
    await context.close()
  }
}

async function main() {
  const engine = process.env.PLAYWRIGHT_BROWSER === 'webkit' ? webkit : chromium
  const exe = process.env.PLAYWRIGHT_EXECUTABLE_PATH
  const browser = await engine.launch(exe ? { executablePath: exe, headless: true }
    : engine === chromium ? { channel: 'chrome', headless: true } : {})
  try {
    for (const mode of ['direct', 'rejected', 'waiting', 'paid']) await verifyNextSwipe(browser, mode)
    console.log('Verified episode two swipe, rejection recovery, pending authorization and paid access isolation.')
    if (process.env.PLAYBACK_SWIPE_ONLY === '1') return
    for (const options of [{rejectedAttempts:0,action:'focusOnly',hidden:true},
      {rejectedAttempts:0,action:'lateLayout'}, {rejectedAttempts:0,action:'viewport'},
      {rejectedAttempts:0,action:'prepared'}, {rejectedAttempts:1,action:'prepared'},
      {rejectedAttempts:0,action:'localPrepared'}, {rejectedAttempts:1,action:'localPrepared'},
      {rejectedAttempts:0,action:'nativePause'}, {rejectedAttempts:0,action:'native'}, {rejectedAttempts:0,action:'ready'},
      {rejectedAttempts:0,action:'active'}, {rejectedAttempts:0,action:'offscreen'},
      {rejectedAttempts:0,action:'prerender'}, {rejectedAttempts:0,action:'suspend'},
      {rejectedAttempts:0,action:'slowReady'}, {rejectedAttempts:1,action:'stuckNetwork'},
      {rejectedAttempts:0,action:'comments'}, {rejectedAttempts:0,action:'earlySound'},
      {rejectedAttempts:1,action:'lateShare'}, {rejectedAttempts:1,facebook:false},
      {rejectedAttempts:0,facebook:false}, {rejectedAttempts:0}, {rejectedAttempts:0,hidden:true}, {rejectedAttempts:1},
      {rejectedAttempts:2}, {rejectedAttempts:0,pending:true}, {rejectedAttempts:1,action:'sound'},
      {rejectedAttempts:1,action:'passiveTap'}, {rejectedAttempts:2,action:'passiveRetry'}, {rejectedAttempts:1,action:'drift'},
      {rejectedAttempts:1,action:'manualPause'}, {rejectedAttempts:1,action:'obscured'}, {rejectedAttempts:1,action:'shortViewport'},
      {rejectedAttempts:1,action:'hiddenCover'}, {rejectedAttempts:1,action:'bounce'},
      {rejectedAttempts:1,action:'lostEnd'}, {rejectedAttempts:1,action:'cancelTouch'},
      {rejectedAttempts:1,action:'touchOnly'}, {rejectedAttempts:1,action:'keyboard'}, {rejectedAttempts:1,action:'stalled'}]) {
      await verify(browser, { ...options, inline: true, viewStatus: 200, outcome: 'VIEW_RECORDED' })
    }
    for (const earlyEvent of ['seeked', 'visibilitychange']) {
      await verify(browser, { rejectedAttempts: 1, viewStatus: 200, outcome: 'VIEW_RECORDED', earlyEvent })
    }
    await verify(browser, { rejectedAttempts: 2, viewStatus: 200, outcome: 'VIEW_RECORDED' })
    await verify(browser, { rejectedAttempts: 1, viewStatus: 200, outcome: 'VIEW_RECORDED' })
    await verify(browser, { rejectedAttempts: 1, viewStatus: 503, outcome: 'VIEW_FAILED' })
    console.log('Verified inline startup, large play target, deferred panels, focus and viewport return, prepared source reuse, interrupted startup, native autoplay, activation, visibility, touch release, keyboard, stalled retry and reporting.')
  } finally { await browser.close() }
}

main().catch(error => { console.error(error); process.exitCode = 1 })
