import test from 'node:test'
import assert from 'node:assert/strict'
import { createServer } from 'vite'
import { createSSRApp, effectScope } from 'vue'
import { useReportPage } from '../src/report-page.js'
import { renderToString } from '@vue/server-renderer'
import { readFile } from 'node:fs/promises'
import vm from 'node:vm'

const server = await createServer({ server: { middlewareMode: true }, appType: 'custom' })
globalThis.window = { addEventListener() {}, removeEventListener() {} }
try {
  const { default: Analytics } = await server.ssrLoadModule('/src/AdminTrafficAnalytics.vue')
  const render = props => renderToString(createSSRApp(Analytics, { dramas: [], products: [], api: async () => ({}), ...props }))
  test('operator preview hides renewal rates without losing administrator drilldown or export', async () => {
    const html = await render({ fixedFilters: { operatorId: '12', initialPaymentsOnly: 'true' }, operatorName: 'Preview' })
    assert.match(html, /首单充值成功率/)
    assert.doesNotMatch(html, /全站扣款分析|本期发起的续订成功率|续订成交对账|续订成交/)
    for (const label of ['分维度表现', '行为与订单明细', '导出当前页']) assert.ok(html.includes(label), label)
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
    const html = await render({ restricted: true })
    assert.doesNotMatch(html, /全站扣款分析|本期发起的续订成功率|续订成交对账|续订成交/)
  })
  const source = await readFile(new URL('../src/AdminTrafficAnalytics.vue', import.meta.url), 'utf8')
  const setup = source.match(/<script setup>([\s\S]*?)<\/script>/)[1].replace(/^import .*$/gm, '')
  test('fixed initial-only and owner filters survive every request override', () => {
    const fixedFilters = { operatorId: '12', initialPaymentsOnly: 'true' }
    const context = vm.createContext({
      useReportPage, defineProps: () => ({ fixedFilters }), useDramaTitle: () => () => '',
      useOperatorPermission: () => () => true, adminDay: () => '2026-11-16',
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
