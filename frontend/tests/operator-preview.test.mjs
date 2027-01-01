import test from 'node:test'
import assert from 'node:assert/strict'
import { createServer } from 'vite'
import { createRenderer, createSSRApp, effectScope, ref, ssrContextKey } from 'vue'
import { useReportPage } from '../src/report-page.js'
import { createSystemRead } from '../src/system-query.js'
import { renderToString } from '@vue/server-renderer'
import { readFile } from 'node:fs/promises'
import vm from 'node:vm'

const server = await createServer({ server: { middlewareMode: true, ws: false }, optimizeDeps: { noDiscovery: true }, appType: 'custom' })
globalThis.window = { addEventListener() {}, removeEventListener() {} }
try {
  const { default: Analytics } = await server.ssrLoadModule('/src/AdminTrafficAnalytics.vue')
  const render = (props, admin = true) => {
    const app = createSSRApp(Analytics, { dramas: [], products: [], api: async () => ({}), ...props })
    app.provide('isAdmin', ref(admin))
    app.provide('operatorPermission', () => true)
    return renderToString(app)
  }
  test('staff retains site-wide traffic tools without the renewal dashboard', async () => {
    const html = await render({ staff: true }, false)
    assert.doesNotMatch(html, /续费|续订|全站扣款分析|当前投手|回本测算/)
    assert.match(html, /<label[^>]*>投手/)
    for (const label of ['首单充值成功率', '全站', '行为与订单明细', '导出当前页']) assert.ok(html.includes(label), label)
  })
  test('operator preview hides renewal rates without losing administrator drilldown or export', async () => {
    const html = await render({ fixedFilters: { operatorId: '12', initialPaymentsOnly: 'true' }, operatorName: 'Preview' })
    assert.match(html, /首单充值成功率/)
    assert.doesNotMatch(html, /全站扣款分析|本期发起的续订成功率|续订成交对账|续订成交/)
    for (const label of ['分维度表现', '行为与订单明细', '导出当前页']) assert.ok(html.includes(label), label)
  })
  // Run the SFC setup and its actual query handlers before rendering the resulting controls.
  function prepared(Component, props, run) {
    return renderToString(createSSRApp({ ...Component, async setup(input, context) {
      const state = Component.setup(input, context)
      await run(state)
      return state
    } }, props))
  }

  const { default: Watch } = await server.ssrLoadModule('/src/AdminWatchAnalytics.vue')
  test('watch drilldown waits for matching filters and keeps the applied episode on drama groups', async () => {
    for (const [episode, rowEpisode, expected] of [[3, undefined, 3], ['', 8, 8], ['', undefined, '']]) {
      const row = { dramaId: 17, dramaTitle: 'Sample', episode: rowEpisode }
      const api = async path => path.includes('/report?') ? { summary: {} } : { items: [row], page: 1, size: 20, total: 1 }
      let drill
      await prepared(Watch, { api }, async state => {
        state.filters.episode = episode
        state.dimension.value = rowEpisode ? 'episode' : 'drama'
        await state.query()
        state.filters.episode = 99
        state.drill(state.groups.value.items[0])
        assert.equal(state.drilldown.value, null)
        state.filters.episode = episode
        state.drill(state.groups.value.items[0])
        drill = state.drilldown.value
        state.drilldown.value = null // Render the nested report separately with the captured scope.
      })
      assert.equal(drill.scope.episode, expected)
      assert.equal(drill.title, expected ? 'Sample · 第 ' + expected + ' 集' : 'Sample')
      const sent = []
      await prepared(Watch, { drillScope: drill.scope, api(path) {
        sent.push(new URL(path, 'https://site.invalid').searchParams)
        return api(path)
      } }, state => state.query())
      assert.equal(sent.length, 3)
      for (const params of sent) {
        assert.equal(params.get('dramaId'), '17')
        assert.equal(params.get('episode'), String(expected))
      }
    }
  })

  test('pixel delivery filters offer only statuses accepted by the delivery endpoint', async () => {
    const api = async () => ({ items: [], page: 1, size: 20, total: 0 })
    const html = await prepared(Analytics, { api }, state => state.typeChanged({ target: { value: 'deliveries' } }))
    const options = html.split('全部结果')[1].split('</select>')[0]
    assert.deepEqual([...options.matchAll(/<option value="([^"]+)"/g)].map(match => match[1]),
      ['PENDING', 'SENDING', 'READY', 'RETRY', 'FAILED', 'SKIPPED', 'SENT'])
  })

  test('event rows distinguish login popups from visits without offering unsupported filters', async () => {
    const api = async () => ({ items: [{ id: 'e', event_name: 'LoginPopupView' }], page: 1, size: 20, total: 1 })
    const html = await prepared(Analytics, { api }, state => state.loadDetails())
    assert.match(html, /<td[^>]*>登录\/注册弹窗/)
    assert.doesNotMatch(html, /<option value="LoginPopupView"/)
  })

  const { default: Attribution } = await server.ssrLoadModule('/src/AdminAttribution.vue')
  test('manual attribution records format UTC timestamps on the previous business day when appropriate', async () => {
    const user = { attribution: 'manual', assigned_by: 'operator', assigned_at: '2026-12-28T05:42:00Z' }
    const html = await renderToString(createSSRApp(Attribution, { user, dramas: [] }))
    assert.match(html, /2026-12-27 22:42:00 UTC−7/)
  })

  // Exercise real mount/unmount hooks without a DOM or network calls.
  function pendingOptions(t) {
    let resolve, reject, state, closed = false
    const requests = []
    const api = (url, init) => {
      requests.push({ url, signal: init?.signal })
      if (url.endsWith('/options')) return new Promise((ok, fail) => { resolve = ok; reject = fail })
      return Promise.resolve(url.includes('/report?') ? { summary: {} } : { items: [], page: 1, size: 20, total: 0 })
    }
    const renderer = createRenderer({ createComment: () => ({}), insert() {}, remove() {} })
    const app = renderer.createApp({ ...Analytics, setup(props, context) {
      state = Analytics.setup(props, context)
      return () => null
    } }, { api })
    app.provide(ssrContextKey, {})
    const close = () => { if (!closed) { app.unmount(); closed = true } }
    const previous = globalThis.document
    globalThis.document = { addEventListener() {}, removeEventListener() {} }
    t.after(() => {
      close()
      if (previous === undefined) delete globalThis.document
      else globalThis.document = previous
    })
    app.mount({})
    return { state, requests, close, fail: async () => {
      reject(new TypeError('offline'))
      await new Promise(done => setImmediate(done))
    }, finish: async () => {
      resolve({ links: [{ id: 42 }] })
      await new Promise(done => setImmediate(done))
    } }
  }
  test('late traffic options still populate choices but do not submit draft changes', async t => {
    const { state, requests, finish } = pendingOptions(t)
    state.filters.platform = 'tiktok'
    await state.query()
    state.filters.platform = 'google'
    await finish()
    assert.equal(state.options.value.links[0].id, 42)
    assert.equal(state.applied.value.platform, 'tiktok')
    assert.equal(state.filters.platform, 'google')
    assert.equal(requests.length, 4)
  })
  test('initial traffic read uses the original filters until the user applies their draft', async t => {
    const { state, requests, finish } = pendingOptions(t)
    state.filters.platform = 'google'
    await finish()
    assert.equal(requests.length, 4)
    assert.equal(state.applied.value.platform, '')
    assert.equal(state.filters.platform, 'google')
  })
  test('closing the traffic page cancels options and prevents a late response from starting reports', async t => {
    const { requests, close, finish } = pendingOptions(t)
    close()
    await finish()
    assert.equal(requests.length, 1)
    assert.ok(requests[0].signal.aborted)
  })

  test('retrying failed traffic options restores choices without submitting an edited filter', async t => {
    const { state, requests, fail, finish } = pendingOptions(t)
    await fail()
    assert.ok(state.optionRead.error)
    state.filters.platform = 'google'
    const retry = state.loadOptions()
    await finish()
    await retry
    assert.equal(state.optionRead.error, '')
    assert.equal(state.options.value.links[0].id, 42)
    assert.equal(requests.length, 5)
    assert.equal(state.applied.value.platform, '')
  })

  const { default: Overview } = await server.ssrLoadModule('/src/AdminTrafficSummary.vue')
  const overview = (summary, overrides = {}) => renderToString(createSSRApp(Overview, {
    summary, currency: 'USD', periodLabel: '当日', canInspect: true, ...overrides
  }))
  test('traffic overview keeps the filtered order split distinct from site-wide arrivals', async () => {
    const result = await overview({
      paidRenewalOrders: 58, revenueMinor: 240307, paidOrders: 90,
      renewalBreakdown: {selectedPrior: 9, selectedCurrent: 49, priorPaid: 12}
    })
    assert.match(result, /\$2,403\.07/)
    assert.match(result, /\$26\.70/)
    assert.match(result, /按到账日查看成交订单/)
    assert.match(result, /按下单日查看提交订单/)
    const text = result.replace(/<[^>]+>/g,'')
    assert.match(text, /58续订成交/)
    assert.match(text, /当日发起、当日到账49 笔/)
    assert.match(text, /往期发起、当日到账9 笔/)
    assert.doesNotMatch(text, /12 笔/)
  })
  test('period chart labels its own deduplicated bill total and handles zero safely', async () => {
    const renderPeriod = selectedPrior => overview({
      paidRenewalOrders: 5, renewalBreakdown: {selectedCurrent:0, selectedPrior}
    }, { periodLabel:'本期' })
    const text = (await renderPeriod(3)).replace(/<[^>]+>/g,'')
    assert.match(text, /3去重账单/)
    assert.match(text, /往期发起、本期到账3 笔/)
    assert.doesNotMatch(await renderPeriod(0), /NaN|Infinity|undefined/)
  })
  test('restricted overview hides renewal details even if sent, and respects order permissions', async () => {
    const result = await overview({
      paidRenewalOrders: 58, renewalBreakdown: {selectedCurrent:49, selectedPrior:9}
    }, {initialPaymentsOnly:true, canInspect:false})
    assert.doesNotMatch(result, /续订|往期发起|按到账日查看|按下单日查看|<button/)
    assert.match(result, /成交订单/)
  })
  const { default: Breakdown } = await server.ssrLoadModule('/src/AdminRenewalBreakdown.vue')
  const breakdown = (overrides = {}) => renderToString(createSSRApp(Breakdown, { summary: {
    paidRenewalOrders: 58, renewalOrders: { attempts: 140, paid: 49 },
    renewalBreakdown: { priorPaid: 9, selectedPrior: 9, selectedCurrent: 49, repeatPaid: 0, unlinkedPaid: 0 },
    renewalSuccess: Array.from({length: 7}, (_, i) => ({ cycle: i+1, paid: i ? 0 : 49 })),
    ...overrides
  } })).then(html => html.replace(/<[^>]+>/g,''))
  test('administrator separates prior recoveries from renewals initiated this period', async () => {
    assert.match(await render({}), /全站扣款分析/)
    const html = await breakdown()
    assert.match(html, /成交 58 笔，[^。]+本期发起 49 笔、往期发起 9 笔/)
    assert.match(html, /未到账 91 笔/)
    assert.match(html, /至少 1 次35.00%49 单/)
    assert.match(html, /至少 7 次0.00%0 单/)
    assert.doesNotMatch(html, /未匹配上方筛选/)
  })
  test('distinguishes extra orders, out-of-scope invoices and repeated renewals', async () => {
    const html = await breakdown({
      paidRenewalOrders: 3, renewalOrders: { attempts: 4, paid: 3 },
      renewalBreakdown: { priorPaid: 1, selectedPrior: 1, selectedCurrent: 1, repeatPaid: 1, unlinkedPaid: 1 },
      renewalSuccess: [{ cycle: 1, paid: 1 }, { cycle: 2, paid: 1 }]
    })
    assert.match(html, /另有 1 笔订单/)
    assert.match(html, /2 笔到账账单未匹配上方筛选/)
    assert.match(html, /1 笔无法关联原单，共计 1 个不同原单/)
    assert.match(html, /至少 2 次25.00%1 单/)
  })
  test('carry-in alone never produces a zero-denominator rate', async () => {
    const html = await breakdown({
      paidRenewalOrders: 1, renewalOrders: { attempts: 0, paid: 0 },
      renewalBreakdown: { priorPaid: 1, selectedPrior: 1, selectedCurrent: 0, repeatPaid: 0, unlinkedPaid: 0 }
    })
    assert.match(html, /往期发起 1 笔/)
    assert.match(html, /暂无数据/)
    assert.doesNotMatch(html, /NaN|Infinity|0.00%/)
  })
  test('actual operator analytics continues hiding renewal rates', async () => {
    const html = await render({ restricted: true }, false)
    assert.doesNotMatch(html, /全站扣款分析|本期发起的续订成功率|续订成交对账|续订成交/)
  })
  const source = await readFile(new URL('../src/AdminTrafficAnalytics.vue', import.meta.url), 'utf8')
  const setup = source.match(/<script setup>([\s\S]*?)<\/script>/)[1].replace(/^import .*$/gm, '')
  test('fixed initial-only and owner filters survive every request override', () => {
    const fixedFilters = { operatorId: '12', initialPaymentsOnly: 'true' }
    const context = vm.createContext({
      useReportPage, createSystemRead, defineProps: () => ({ fixedFilters }), useDramaTitle: () => () => '',
      usePaymentAccess: () => ({ isAdmin: ref(true) }), useOperatorPermission: () => () => true, adminDay: () => '2026-11-16',
      adminDate: () => '', ref: value => ({ value }), reactive: x => x,
      computed: get => ({ get value() { return get() } }), inject: (_, fallback) => fallback,
      onMounted: () => {}, onBeforeUnmount:()=>{}, URLSearchParams
    })
    effectScope().run(() => vm.runInContext(setup + '\nglobalThis.requestParams=params;', context))
    for (const extra of [{}, { type: 'orders' }, { dimension: 'drama' }, { initialPaymentsOnly: 'false', operatorId: '99' }]) {
      const params = context.requestParams(extra)
      assert.equal(params.get('initialPaymentsOnly'), 'true')
      assert.equal(params.get('operatorId'), '12')
    }
  })
} finally {
  await server.close()
  delete globalThis.window
}
