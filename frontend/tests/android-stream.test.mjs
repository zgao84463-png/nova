import test from 'node:test'
import assert from 'node:assert/strict'
import { androidRendition } from '../src/android-stream.js'

for (const [id, prefix] of [[1032, 'f5b2cf6ffa'], [1054, '1a76162059']]) {
  test('Android first episode rendition for ' + id, () => {
    const base = 'https://cdn.novadramasshort.com/nova/imports/fixture/123/hls/1/' + prefix.padEnd(24, '0') + '/'
    const url = base + 'index.m3u8'
    const choose = (src, agent = 'Android 15', site = 'NOVA', drama = id, episode = 1) =>
      androidRendition(site, agent, drama, episode, src)
    assert.equal(choose(url), base + 'android-2s-20261219/index.m3u8')
    for (const src of [url + '?sig=test', url.replace(prefix, '0000000000'), url.replace('cdn.', 'other.'), '/api/media/1/hls/index.m3u8']) {
      assert.equal(choose(src), '')
    }
    assert.equal(choose(url, 'iPhone'), '')
    assert.equal(choose(url, 'Android', 'GLOWS'), '')
    assert.equal(choose(url, 'Android', 'NOVA', 886), '')
    assert.equal(choose(url, 'Android', 'NOVA', id, 2), '')
  })
}
