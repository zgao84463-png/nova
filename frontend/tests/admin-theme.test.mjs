import test from 'node:test'
import assert from 'node:assert/strict'
import { restoreStudioTheme, saveStudioTheme, setStudioTheme } from '../src/admin-theme.js'

test('studio starts in day mode, persists only its theme, and resets the document on exit', () => {
  const data = new Map([['studio.compact','1']])
  globalThis.localStorage = {getItem:k=>data.get(k), setItem:(k,v)=>data.set(k,v)}
  globalThis.document = {documentElement:{dataset:{other:'keep'}}}
  try {
    assert.equal(restoreStudioTheme(), false)
    saveStudioTheme(true)
    assert.equal(document.documentElement.dataset.studioTheme, 'night')
    setStudioTheme(false)
    assert.deepEqual(document.documentElement.dataset, {other:'keep'})
    assert.equal(restoreStudioTheme(), true)
    saveStudioTheme(false)
    assert.equal(restoreStudioTheme(), false)
    assert.equal(data.get('studio.compact'), '1')
  } finally { delete globalThis.document; delete globalThis.localStorage }
})
test('storage denied still allows in-tab theme changes', () => {
  globalThis.document = {documentElement:{dataset:{}}}
  globalThis.localStorage = {getItem(){throw Error()},setItem(){throw Error()}}
  try {
    assert.equal(restoreStudioTheme(),false)
    saveStudioTheme(true)
    assert.equal(document.documentElement.dataset.studioTheme,'night')
    saveStudioTheme(false)
    assert.deepEqual(document.documentElement.dataset,{})
  } finally {delete globalThis.document;delete globalThis.localStorage}
})
