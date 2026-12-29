import test from 'node:test'
import assert from 'node:assert/strict'
import { restoreStudioTheme, saveStudioTheme, setStudioTheme } from '../src/admin-theme.js'

test('studio starts in dim mode, persists only its theme, and resets the document on exit', () => {
  const data = new Map([['studio.compact','1']])
  globalThis.localStorage = {getItem:k=>data.get(k), setItem:(k,v)=>data.set(k,v)}
  globalThis.document = {documentElement:{dataset:{other:'keep'}}}
  try {
    assert.equal(restoreStudioTheme(), 'dim')
    assert.equal(document.documentElement.dataset.studioTheme, 'dim')
    assert.equal(data.has('studio.theme'),false)
    saveStudioTheme('night')
    assert.equal(document.documentElement.dataset.studioTheme, 'night')
    setStudioTheme('day')
    assert.deepEqual(document.documentElement.dataset, {other:'keep'})
    assert.equal(restoreStudioTheme(), 'night')
    saveStudioTheme('day')
    assert.equal(restoreStudioTheme(), 'day')
    assert.equal(data.get('studio.compact'), '1')
  } finally { delete globalThis.document; delete globalThis.localStorage }
})
test('storage denied still allows in-tab theme changes', () => {
  globalThis.document = {documentElement:{dataset:{}}}
  globalThis.localStorage = {getItem(){throw Error()},setItem(){throw Error()}}
  try {
    assert.equal(restoreStudioTheme(),'dim')
    saveStudioTheme('night')
    assert.equal(document.documentElement.dataset.studioTheme,'night')
    saveStudioTheme('day')
    assert.deepEqual(document.documentElement.dataset,{})
  } finally {delete globalThis.document;delete globalThis.localStorage}
})

test('honours existing choices, repairs invalid state in memory and ignores deselection', () => {
  let value
  globalThis.localStorage = {getItem:()=>value, setItem:(key,next)=>{value=next}}
  globalThis.document = {documentElement:{dataset:{}}}
  try {
    for (const choice of ['day','night','dim']) {
      value = choice
      assert.equal(restoreStudioTheme(), choice)
      saveStudioTheme(null)
      assert.equal(value, choice)
      assert.equal(document.documentElement.dataset.studioTheme, choice === 'day' ? undefined : choice)
    }
    value = 'bad'
    assert.equal(restoreStudioTheme(), 'dim')
    saveStudioTheme('dim')
    assert.equal(value,'dim')
  } finally { delete globalThis.document; delete globalThis.localStorage }
})
