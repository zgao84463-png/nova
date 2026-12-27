import test from 'node:test'
import assert from 'node:assert/strict'
import { normalizeSearch, searchWords, matchesCatalog, matchesEpisode } from '../src/catalog-search.js'
import { appendFiles, renumberFiles, uploadConflictNote, sendVideoFile } from '../src/upload-pool.js'

test('catalog and episode queries match IDs, full-width text and multiple words',()=>{
  for(const term of ['105','#105','１０５','夏日 105','＃１０５ 夏日']) {
    assert.ok(matchesCatalog(normalizeSearch('105 夏日来信'),searchWords(term),105))
  }
  assert.equal(matchesCatalog('1055',searchWords('#105'),1055),false)
  for(const term of ['第 8 集','第８集','#8','８']) {
    assert.ok(matchesEpisode({number:8,title:'回家'},term))
    assert.ok(!matchesEpisode({number:18,title:'第 8 集'},term))
  }
})
test('append and manual reorder preserve work, replacement warning includes exact targets',()=>{
  const files=appendFiles([],[{name:'01.mp4'},{name:'02.mp4'}],8)
  Object.assign(files[0],{title:'首集',manualTitle:true,status:'failed',manualNumber:true})
  const extended=appendFiles(files,[{name:'03.mp4'}],1)
  assert.equal(extended[2].number,10)
  assert.equal(extended[0],files[0])
  extended.reverse()
  assert.equal(extended[2].number,8)
  renumberFiles(extended,11)
  assert.equal(extended[2].title,'首集')
  assert.equal(extended[2].number,13)
  assert.equal(extended[1].title,'第 12 集')
  assert.match(uploadConflictNote({id:25,title:'甲'},extended),/甲.*25.*第 13 集.*01.mp4/)
})
test('sending an upload to a different workspace is blocked before a network call',async()=>{
  await assert.rejects(sendVideoFile('/api/admin/videos',{},null,'',new Set(),'original.invalid'),/站点已变化/)
})
