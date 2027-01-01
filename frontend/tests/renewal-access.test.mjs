import test from 'node:test'
import assert from 'node:assert/strict'
import { createServer } from 'vite'
import { createSSRApp, ref } from 'vue'
import { renderToString } from '@vue/server-renderer'

const server = await createServer({ server: { middlewareMode: true, ws: false }, optimizeDeps: { noDiscovery: true }, appType: 'custom' })
const components = {}
try {
  for (const name of ['AdminOrders', 'AdminUserConsumption', 'MarketingAnalytics', 'MarketingInsights']) {
    components[name] = (await server.ssrLoadModule('/src/' + name + '.vue')).default
  }
} finally {
  await server.close()
}

async function render(name, role, props, run) {
  const component = components[name]
  const app = createSSRApp({
    ...component,
    async setup(input, context) {
      const state = component.setup(input, context)
      await run(state)
      return state
    }
  }, props)
  app.provide('operatorPermission', () => true)
  app.provide('isAdmin', ref(role === 'ADMIN'))
  app.provide('adminPreferenceScope', ref(role.toLowerCase() + '-test'))
  return renderToString(app)
}

const restricted = /续订|续购|续费|总充 ROI|持续扣款|订阅情况|下次重试|auto-only|renewal-only|sub-private/
const page = items => ({ items, page: 1, size: 20, total: items.length })
const order = { id: 'upfront', status: 'PAID', title: '月卡', purchase_type: 'SUBSCRIPTION', currency: 'USD', price_minor: 1250 }

test('staff can inspect and export first purchases without renewal rows or filters even with every grant', async t => {
  let file
  t.mock.method(URL, 'createObjectURL', blob => { file = blob; return 'blob:orders' })
  globalThis.document = { createElement: () => ({ click() {} }) }
  t.after(() => { delete globalThis.document })
  const api = async path => {
    if (path.endsWith('/options')) return { operators: [] }
    if (path.includes('/report?')) return { summary: { renewalOrders: 1, renewalRevenueMinor: 32198 } }
    return page([order, { ...order, id: 'renewal-only', purchase_type: 'RENEWAL' }, { ...order, id: 'auto-only', auto_renewal: 1 }])
  }
  const orders = role => render('AdminOrders', role, { api }, async state => {
    await state.query()
    state.exportPage()
  })
  const staff = await orders('STAFF')
  assert.match(staff, /upfront/)
  assert.match(staff, /首订/)
  assert.match(staff, /导出当前页/)
  assert.doesNotMatch(staff, restricted)
  const csv = await file.text()
  assert.match(csv, /upfront/)
  assert.doesNotMatch(csv, restricted)
  const admin = await orders('ADMIN')
  assert.match(admin, /renewal-only/)
  assert.match(await file.text(), /auto-only/)
  assert.match(admin, /自动续订/)
  assert.match(admin, /\$321\.98/)
})

test('customer consumption keeps the initial purchase and restricts billing metadata to administrators', async () => {
  const initial = { record_id: 'one', order_id: 'upfront', charge_type: 'INITIAL', subscription_id: 'sub-private',
    subscription_status: 'active', next_retry_at: '2026-12-30T08:00:00Z', amount_minor: 1250, currency: 'USD' }
  const api = async () => page([initial, { record_id: 'two', order_id: 'renewal-only', charge_type: 'RENEWAL' }])
  const consumption = role => render('AdminUserConsumption', role, { api, user: { subject: 'test' } }, state => state.load())
  const staff = await consumption('STAFF')
  assert.match(staff, /upfront/)
  assert.match(staff, /\$12\.50/)
  assert.doesNotMatch(staff, restricted)
  const admin = await consumption('ADMIN')
  assert.match(admin, /sub-private/)
  assert.match(admin, /续订订单/)
})

test('only administrators receive renewal controls, retention and gross receipts in the marketing report', async () => {
  const api = async () => ({
    ...page([]), currency: 'USD', dimension: 'OPERATOR', thresholds: { profitRoi: 1 },
    overview: { totalRecoveryMinor: 1250, totalRechargeMinor: 32198, monthRechargeMinor: 30000 },
    summary: { retainedCustomers: 5, totalRoi: 2, return365Minor: 1500 },
    roiDaily: { items: [], days: [] }
  })
  const report = role => render('MarketingAnalytics', role, { api, operator: role === 'OPERATOR' }, state => state.load())
  for (const role of ['STAFF', 'OPERATOR']) {
    const html = await report(role)
    assert.match(html, /365 天批次热力表/)
    assert.match(html, /\$12\.50/)
    assert.doesNotMatch(html, /\$321\.98|totalRoi/)
    assert.doesNotMatch(html, restricted)
    assert.equal(html.includes('全部投手'), role === 'STAFF')
  }
  const admin = await report('ADMIN')
  assert.match(admin, /\$321\.98/)
  assert.match(admin, /总充 ROI/)
  assert.match(admin, /持续扣款留存客户/)
  assert.match(admin, /管理员续订分析/)
})

test('saved staff filters cannot restore admin sorting or columns', async t => {
  const saved = { operatorId: '12', sort: 'totalRoi', currency: 'USD' }
  globalThis.sessionStorage = {
    getItem: key => key === 'nova-marketing-state-staff-test' && JSON.stringify({ applied: saved, filter: saved }),
    setItem() {}
  }
  globalThis.localStorage = { getItem: () => JSON.stringify([{ key: 'totalRoi' }, { key: 'retainedCustomers' }]) }
  t.after(() => { delete globalThis.sessionStorage; delete globalThis.localStorage })
  const requests = []
  const api = async path => {
    requests.push(new URL(path, 'https://test.invalid'))
    return { ...page([]), thresholds: { profitRoi: 1 }, roiDaily: { items: [], days: [] } }
  }
  const html = await render('MarketingAnalytics', 'STAFF', { api }, async state => {
    state.restoreState()
    await state.load(1, false)
  })
  assert.equal(requests[0].searchParams.get('operatorId'), '12')
  assert.equal(requests[0].searchParams.get('sort'), 'day')
  assert.doesNotMatch(html, restricted)
})

test('staff heatmap opens active payments, administrators retain the full split and operators get no drilldown', async () => {
  const batch = { day: '2026-12-01', cells: [], paidCustomers: 1 }
  for (const role of ['STAFF', 'OPERATOR', 'ADMIN']) {
    const requests = []
    const api = async path => {
      if (path.includes('/heatmap?')) return { ...page([batch]), windows: [] }
      requests.push(new URL(path, 'https://test.invalid'))
      return {
        ...page([order, { id: 'renewal-only', charge_type: 'RENEWAL' }]),
        summary: { initialMinor: 1250, renewalMinor: 10000, revenueMinor: 11250 }
      }
    }
    const html = await render('MarketingInsights', role, { api, operator: role === 'OPERATOR', query: { operatorId: 7 } },
      async state => {
        state.openPanel('batch')
        await Promise.resolve()
        state.openDetail(batch, { from: 0, to: 364 })
      })
    if (role === 'OPERATOR') {
      assert.deepEqual(requests, [])
      assert.doesNotMatch(html, /upfront|付款客户明细/)
    } else {
      assert.equal(requests[0].searchParams.get('operatorId'), '7')
      assert.equal(requests[0].searchParams.get('receiptType'), role === 'STAFF' ? 'INITIAL' : 'ALL')
      assert.match(html, /upfront/)
      if (role === 'STAFF') {
        assert.doesNotMatch(html, restricted)
        assert.match(html, /\$12\.50/)
        assert.doesNotMatch(html, /\$112\.50/)
      } else {
        assert.match(html, /renewal-only/)
        assert.match(html, /\$112\.50/)
      }
    }
  }
})

test('opening renewal analysis sends a request only for the administrator role', async () => {
  for (const role of ['STAFF', 'OPERATOR', 'ADMIN']) {
    const requests = []
    const api = async path => { requests.push(path); return { summary: {}, statuses: [], rounds: [] } }
    const html = await render('MarketingInsights', role, { api, operator: role === 'OPERATOR', query: {} },
      state => state.openPanel('renewals'))
    if (role === 'ADMIN') {
      assert.match(requests[0], /\/marketing\/renewal-insights\?/)
      assert.match(html, /订阅状态/)
    } else {
      assert.deepEqual(requests, [])
      assert.doesNotMatch(html, restricted)
    }
  }
})
