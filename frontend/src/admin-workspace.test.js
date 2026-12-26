import test from 'node:test'
import assert from 'node:assert/strict'
import { adminSiteHeaders, adminMediaUrl } from './admin-routing.js'

test('workspace headers and native media preserve selected site without changing public paths', () => {
  globalThis.location={pathname:'/admin',hostname:'novadramasshort.com'}
  globalThis.sessionStorage={getItem:()=> 'glowsshort.com'}
  assert.deepEqual(adminSiteHeaders(), {'X-Nova-Site':'glowsshort.com'})
  assert.equal(adminMediaUrl('/api/admin/storage/preview?key=nova%2Fone.mp4'), '/api/admin/storage/preview?key=nova%2Fone.mp4&workspace_site=glowsshort.com')
  assert.equal(adminMediaUrl('/api/images/example.jpg'), '/api/images/example.jpg')
  assert.equal(adminMediaUrl('https://cdn.example/video.mp4'), 'https://cdn.example/video.mp4')
  globalThis.location.pathname='/adminadmin'
  assert.deepEqual(adminSiteHeaders(), {})
  assert.equal(adminMediaUrl('/api/admin/storage/preview?key=a'),'/api/admin/storage/preview?key=a')
  delete globalThis.location;delete globalThis.sessionStorage
})
