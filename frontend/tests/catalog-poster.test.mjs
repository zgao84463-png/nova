import test from 'node:test'
import assert from 'node:assert/strict'
import { whenPosterNear, compactViews } from '../src/catalog-poster.js'

test('posters share an observer, release offscreen cards, and only load once', () => {
  const images = [], targets = new Set()
  let handler, disconnected = 0
  const original = globalThis.IntersectionObserver
  globalThis.IntersectionObserver = class {
    constructor(onChange) { handler = onChange }
    observe(el) { targets.add(el) }
    unobserve(el) { targets.delete(el) }
    disconnect() { disconnected++ }
  }
  try {
    const stop = whenPosterNear('one', () => images.push(1))
    const release = whenPosterNear('two', () => images.push(2))
    assert.equal(targets.size, 2)
    handler([{ target:'one', isIntersecting:false }])
    assert.deepEqual(images, [])
    stop()
    handler([{target:'one',isIntersecting:true},{target:'two',isIntersecting:true}])
    handler([{target:'two',isIntersecting:true}])
    release()
    assert.deepEqual(images, [2])
    assert.equal(targets.size, 0)
    assert.equal(disconnected, 1)
  } finally {
    if (original) globalThis.IntersectionObserver=original
    else delete globalThis.IntersectionObserver
  }
})
test('browsers without an observer load normally and preserve view formatting', () => {
  let shown=false
  const stop=whenPosterNear(null,()=>{shown=true})
  stop()
  assert.equal(shown,true)
  assert.equal(compactViews(12345),'12.3K')
  assert.equal(compactViews(undefined),'0')
})
