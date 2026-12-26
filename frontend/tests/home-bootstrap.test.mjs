import {test} from 'node:test'
import assert from 'node:assert/strict'
import { startHomeRequest, takeHomeRequest } from '../src/home-bootstrap.js'
import { legalKeys, legalHref, legalKeyForPath } from '../src/legal-routes.js'

test('only a plain home visit may overlap the public feed with JS loading', async () => {
  const calls = []
  const fetcher = async (url,options) => {calls.push([url,options]);return 'home'}
  const home = {pathname:'/',search:''}
  for (const path of ['/ranking','/discover','/admin','/favorites','/disputes','/terms']) {
    startHomeRequest({...home,pathname:path},'',fetcher)
  }
  for(const search of ['?drama=23&episode=1','?payment_order=1','?login_code=fixture']) {
    startHomeRequest({...home,search},'',fetcher)
  }
  startHomeRequest(home,'https://api.example.test',fetcher)
  assert.equal(takeHomeRequest(),undefined)
  startHomeRequest(home,'',fetcher)
  startHomeRequest(home,'',fetcher)
  assert.equal((await takeHomeRequest()).response,'home')
  assert.equal(takeHomeRequest(),undefined)
  assert.equal(calls.length,1)
  assert.equal(calls[0][0],'/api/home')
  assert.equal(calls[0][1].credentials,'include')
})
test('early connection failure allows the normal viewer request',async () => {
  startHomeRequest({pathname:'/',search:''},'',async()=>{throw Error('offline')})
  assert.equal(await takeHomeRequest(),null)
  assert.equal(takeHomeRequest(),undefined)
})
test('standalone policy links resolve without eager document content',()=>{
  assert.equal(legalKeys.length,6)
  for(const key of legalKeys) assert.equal(legalKeyForPath(legalHref(key)+'/'),key)
  assert.equal(legalKeyForPath('/admin'),undefined)
})

test('the viewer takes the inline feed once without another fetch', async t => {
  const response = Promise.resolve({ response: { ok: true }, payload: Promise.resolve({ code: 0 }) })
  const script = { homeRequest: response }
  globalThis.document = { getElementById: id => id === 'first-episode-start' && script }
  t.after(() => { delete globalThis.document })
  startHomeRequest({pathname:'/', search:''}, '', () => assert.fail('duplicate fetch'))
  assert.equal(takeHomeRequest(), response)
  assert.equal(script.homeRequest, undefined)
  assert.equal(takeHomeRequest(), undefined)
})
