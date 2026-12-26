import test from 'node:test'
import assert from 'node:assert/strict'
import { isDemoAdmin, adminBaseFor, adminApiPath } from './admin-routing.js'
test('every demo entry keeps its base and only rewrites admin APIs', () => {
  for (const page of ['', '/marketing', '/orders', '/billing', '/home', '/traffic', '/logs', '/storage', '/comments', '/watch', '/operators', '/my-traffic', '/nested/path']) {
    const path = '/adminadmin' + page
    assert.equal(isDemoAdmin(path), true)
    assert.equal(adminBaseFor(path), '/adminadmin')
    assert.equal(adminApiPath('/api/admin/marketing/roi-summary?a=1', path), '/api/adminadmin/marketing/roi-summary?a=1')
    for (const api of ['/api/auth/csrf', '/api/adminadmin/orders', '/api/administrator', '/api/billing/orders']) assert.equal(adminApiPath(api, path), api)
  }
})
test('production and prefix lookalikes retain their existing routing', () => {
  for (const page of ['/admin', '/admin/orders', '/adminadministrator', '/']) {
    assert.equal(isDemoAdmin(page), false)
    assert.equal(adminBaseFor(page), '/admin')
    assert.equal(adminApiPath('/api/admin/orders', page), '/api/admin/orders')
  }
})
