import assert from 'node:assert/strict'
import test from 'node:test'
import { posterCandidates } from '../src/poster-sizes.js'

const short = 'https://cdn.example.com/128.jpg'
const card = 'https://cdn.example.com/384.jpg'
const large = 'https://cdn.example.com/576.jpg'
test('small previews never replace full artwork', () => {
  assert.equal(posterCandidates(), undefined)
  assert.equal(posterCandidates({128:short}), undefined)
  assert.equal(posterCandidates({128:short,384:card},true), short + ' 128w')
})
test('responsive sources use only published dimensions in ascending order', () => {
  assert.equal(posterCandidates({576:large,128:short,384:card}),short+' 128w, '+card+' 384w, '+large+' 576w')
  assert.equal(posterCandidates({128:short,384:'https://cdn.example.com/foo,bar',740:large}),undefined)
  assert.equal(posterCandidates({384:'http://other.example/384.jpg'}),undefined)
})
