import test from 'node:test'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import { webcrypto } from 'node:crypto'
import vm from 'node:vm'
import { computed, createSSRApp, h, nextTick, ref, watch } from 'vue'
import { renderToString } from '@vue/server-renderer'
import { adminDate, adminDay } from '../src/admin-time.js'
import { assignmentMessage } from '../src/operator-assignment.js'
import { usePagination } from '../src/use-pagination.js'
import { provideTrafficDraft, useTrafficDraft } from '../src/traffic-draft.js'
import { deliveryStatus, episodeUrl, needsNewLink, linkIdentity, similarLink, linkExport } from '../src/traffic-link.js'

const link = {
  id: 18, name: 'sample', account: 'fixture', operator_id: 3, traffic_id: 'tsample',
  platform: 'facebook', product_id: 8, pixel_id: 4, drama_id: 105, episode: 4,
  landingUrl: 'https://second.invalid/?traffic_id=tsample', urlParameters: 'ad_id=sample', enabled: true
}
const products = [{ id: 8, enabled: true }]
const pixels = [{ id: 4, product_id: 8, platform: 'facebook', enabled: true, hasSecret: true }]

test('preview and draft keep the selected workspace, title ID and exact episode only once', async () => {
  assert.equal(episodeUrl('second.invalid', 105, 4), 'https://second.invalid/?drama=105&episode=4')
  assert.equal(episodeUrl('invalid#site', 105, 4), '')
  const site = ref('second.invalid'), user = ref({ name: 'fixture' })
  let selected, draft, allowed = true
  await renderToString(createSSRApp({ setup() {
    provideTrafficDraft(site, () => allowed, id => { selected = id }, user)
    return () => h({ setup() { draft = useTrafficDraft(); return () => null } })
  }}))
  draft.start(105, 4)
  assert.equal(selected, 'traffic')
  assert.deepEqual(draft.take(), { dramaId: 105, episode: 4 })
  assert.equal(draft.take(), undefined)
  draft.start(105, 4)
  site.value = 'first.invalid'
  assert.equal(draft.take(), undefined)
  draft.start(105, 4)
  user.value = { name: 'fixture' }
  assert.equal(draft.take(), undefined)
  draft.start(105, 4)
  allowed = false
  assert.equal(draft.take(), undefined)
  selected = 'library'
  draft.start(105, 4)
  assert.equal(selected, 'library')
})

test('delivery and attribution are different for paused links, products, pixels and global delivery', () => {
  const status = (row, options = pixels) => deliveryStatus(row, products, options, true)
  assert.match(status(link), /配置已启用/)
  assert.match(status({ ...link, enabled: false }), /本次点击不会归因/)
  assert.match(status(link, [{ ...pixels[0], enabled: false }]), /像素已停用，仅站内统计/)
  assert.match(status(link, [{ ...pixels[0], platform: 'google' }]), /无匹配像素/)
  assert.match(status(link, [{ ...pixels[0], hasSecret: false }]), /缺少密钥/)
  assert.match(deliveryStatus(link, [{ id: 8, enabled: false }], pixels, true), /产品不可用/)
  assert.match(deliveryStatus(link, products, pixels, false), /回传已暂停/)
  assert.match(status({ ...link, pixel_id: null }), /配置已启用/)
})

// Use the same setup fixture as admin-dialogs.test.mjs. All writes stay in memory.
async function setup({ operator = true, draft, answer = true } = {}) {
  const state = { writes: [], reads: [], copied: [], questions: [], answer }
  const props = {
    operator, dramas: [{ id: 105, title: 'sample' }],
    async api(url, options) {
      if (options) {
        state.writes.push({ url, method: options.method, body: JSON.parse(options.body) })
        if (state.writeTimeout) throw new Error('response lost')
        return link
      }
      state.reads.push(url)
      if (url.endsWith('/options')) {
        if (state.failRead) throw new Error('503')
        return { products, pixels, deliveryEnabled: true, dramas: props.dramas }
      }
      return { items: [], total: 0, page: 1, size: 20 }
    }
  }
  const source = await readFile(new URL('../src/AdminTraffic.vue', import.meta.url), 'utf8')
  const script = source.match(/<script setup>([\s\S]*?)<\/script>/)[1].replace(/^import .*$/gm, '')
  const scope = vm.createContext({
    defineProps: () => props, inject: () => ref('second.invalid'), ref, computed, watch, nextTick,
    useAdminConfirm: () => async text => { state.questions.push(text); return state.answer },
    useTrafficDraft: () => ({ take: () => draft }), useOperatorPermission: () => () => true,
    useDramaTitle: () => row => row.title, onMounted() {}, usePagination, assignmentMessage,
    adminDate, adminDay, needsNewLink, deliveryStatus, linkIdentity, similarLink, URLSearchParams, crypto: webcrypto,
    navigator: { clipboard: { writeText: async value => state.copied.push(value) } }
  })
  vm.runInContext(script + '\nglobalThis.subject={form,edit,save,load,created,copyLink,reloadFailure,createInstead,refresh,usePrevious,query,changedFilters,closeForm}', scope)
  Object.assign(state, scope.subject)
  await state.refresh()
  return state
}

test('response loss reuses a request key and failed reload never reopens the completed write', async () => {
  const s = await setup({ draft: { dramaId: 105, episode: 4 } })
  assert.equal(s.form.value.episode, 4)
  assert.equal(s.form.value.dramaId, 105)
  Object.assign(s.form.value, { name: 'sample', pixelId: 4 })
  s.writeTimeout = true
  await s.save()
  assert.ok(s.form.value)
  s.writeTimeout = false
  s.failRead = true
  await s.save()
  assert.equal(s.form.value, null)
  assert.match(s.reloadFailure.value, /已创建/)
  assert.equal(s.created.value.traffic_id, link.traffic_id)
  assert.ok(s.writes[0].body.requestKey)
  assert.equal(s.writes[0].body.requestKey, s.writes[1].body.requestKey)
  await s.copyLink(s.created.value)
  await s.copyLink(s.created.value, true)
  assert.deepEqual(s.copied, [link.landingUrl, link.urlParameters])
  s.failRead = false
  await s.load()
  await s.load()
  await s.save()
  assert.equal(s.writes.length, 2)
  assert.equal(s.reloadFailure.value, '')
  s.edit('link')
  Object.assign(s.form.value, { name: 'sample', pixelId: 4 })
  await s.save()
  assert.notEqual(s.writes[2].body.requestKey, s.writes[0].body.requestKey)
})

test('changed targets fork only after confirmation, while notes keep the same ID', async () => {
  const s = await setup({ answer: false })
  for (const target of [{ dramaId: 109 }, { episode: 5 }, { platform: 'google' }]) {
    s.edit('link', link)
    Object.assign(s.form.value, target)
    assert.equal(s.createInstead.value, true)
    await s.save()
  }
  assert.equal(s.writes.length, 0)
  s.answer = true
  await s.save()
  assert.equal(s.writes[0].method, 'POST')
  assert.equal(s.writes[0].body.id, undefined)
  s.edit('link', link)
  s.form.value.remark = 'notes'
  await s.save()
  assert.equal(s.writes[1].method, 'PUT')
  assert.equal(s.writes[1].body.id, link.id)
  assert.equal(s.writes[1].body.expectedOperatorId, link.operator_id)
})

test('paused copy and administrator reassignment both require confirmation', async () => {
  const s = await setup({ operator: false, answer: false })
  await s.copyLink({ ...link, enabled: false })
  assert.equal(s.copied.length, 0)
  assert.match(s.questions[0], /不会归因/)
  s.edit('link', link)
  s.form.value.operatorId = 5
  await s.save()
  assert.equal(s.writes.length, 0)
  assert.match(s.questions[1], /365 天/)
  s.answer = true
  await s.save()
  assert.equal(s.writes.length, 1)
  assert.equal(s.writes[0].body.operatorId, 5)
})

test('new draft reuses available fields only and resets identity, stale queries suspend actions',async()=>{
  const s=await setup()
  s.edit('link')
  Object.assign(s.form.value,{name:'sample',pixelId:4})
  await s.save()
  await s.usePrevious()
  assert.equal(s.form.value.id,undefined)
  assert.equal(s.form.value.name,'')
  assert.equal(s.form.value.account,'fixture')
  assert.equal(s.form.value.episode,4)
  s.form.value.name='second'
  s.answer=false
  await s.closeForm()
  assert.equal(s.form.value.name,'second')
  await s.save()
  assert.notEqual(s.writes[0].body.requestKey,s.writes[1].body.requestKey)
  s.query.value='next group'
  assert.ok(s.changedFilters.value)
  s.edit('link',link)
  assert.equal(s.form.value,null)
  await s.refresh()
  assert.equal(s.changedFilters.value,false)
  assert.ok(s.reads.at(-2).includes('page=1'))
})
test('copy and link export retain platform, account and identity without substituting missing templates',async()=>{
  const {csvText}=await import('../src/admin-csv.js')
  assert.match(linkIdentity(link),/Meta.*fixture.*#18/)
  assert.equal(similarLink(link,{products,pixels:[],dramas:[]}),null)
  assert.equal(similarLink(link,{products,pixels,dramas:[{id:105,published:false}]}),null)
  const rows=linkExport([link,{...link,name:'=test',platform:'tiktok',urlParameters:''}])
  assert.equal(rows[1][5],'ad_id=sample')
  assert.equal(rows[2][5],'')
  assert.match(rows[2][6],/暂无参数模板/)
  assert.match(csvText(rows),/"'=test"/)
})
