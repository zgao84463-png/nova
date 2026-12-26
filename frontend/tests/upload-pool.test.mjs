import test from 'node:test'
import assert from 'node:assert/strict'
import { runUploadPool, sendVideoFile, uploadProgress } from '../src/upload-pool.js'

test('bounded workers start three files together and preserve every item exactly once', async () => {
  const items = Array.from({ length: 9 }, (_, i) => ({ number: i + 1 }))
  let active = 0, peak = 0, started = 0
  const gates = [], completed = []
  const run = runUploadPool(items, 3, async item => {
    active++; peak = Math.max(peak, active); started++
    await new Promise(resolve => gates.push(resolve))
    completed.push(item.number); active--
  })
  assert.equal(started, 3)
  while (completed.length < items.length) {
    const release = gates.splice(0)
    release.forEach(resolve => resolve())
    await new Promise(resolve => setImmediate(resolve))
  }
  await run
  assert.equal(peak, 3)
  assert.deepEqual(completed.slice().sort((a, b) => a - b), items.map(item => item.number))
})

test('stop schedules no more files and manual retry excludes completed items', async () => {
  const items = Array.from({ length: 7 }, (_, i) => ({ number: i + 1, status: 'ready' }))
  let stopped = false
  await runUploadPool(items, 1, async item => { item.status = 'done'; stopped = true }, () => stopped)
  assert.equal(items.filter(item => item.status === 'done').length, 1)
  items[2].status = 'failed'
  const sent = []
  await runUploadPool(items.filter(item => item.status !== 'done'), 3, async item => { sent.push(item.number); item.status = 'done' })
  assert.ok(!sent.includes(1)); assert.equal(sent.length, 6)
})

test('weighted progress never rounds to 100 while even a tiny file is unfinished', () => {
  const items = [{ file: { size: 33 * 1024 * 1024 }, progress: 100, status: 'done' }, { file: { size: 10 }, progress: 0, status: 'failed' }]
  assert.equal(uploadProgress(items), 99)
  items[1].status = 'done'; items[1].progress = 100
  assert.equal(uploadProgress(items), 100)
})

test('sending all bytes waits at 95% for server acknowledgement; abort releases request', async () => {
  const original = globalThis.XMLHttpRequest
  let xhr
  globalThis.XMLHttpRequest = class {
    constructor() { xhr = this; this.upload = {} }
    open(method, url) { this.method = method; this.url = url }
    setRequestHeader() {}
    send() {}
    abort() { this.onabort(); this.onloadend() }
  }
  try {
    const item = { progress: 0, status: 'uploading' }, active = new Set()
    const result = sendVideoFile('/api/test', {}, item, 'csrf', active)
    xhr.upload.onprogress({ lengthComputable: true, loaded: 100, total: 100 })
    assert.equal(item.progress, 95); assert.equal(item.status, 'saving'); assert.equal(active.size, 1)
    xhr.status = 200; xhr.responseText = '{"code":0,"data":{"uploadStatus":"READY"}}'; xhr.onload(); xhr.onloadend()
    assert.equal((await result).uploadStatus, 'READY'); assert.equal(active.size, 0)
    const aborted = sendVideoFile('/api/test', {}, item, 'csrf', active)
    xhr.abort(); await assert.rejects(aborted, /上传已中断/); assert.equal(active.size, 0)
  } finally { globalThis.XMLHttpRequest = original }
})
