import {test} from 'node:test'
import assert from 'node:assert/strict'
import {price, label, guidance, isOpen} from '../src/dispute-review.js'
test('case review: amount displays units, not cents and never invents a refund',()=>{
  assert.match(price(2990,'usd'),/29\.90/)
  assert.match(price(400,'jpy'),/400$/)
  assert.match(price(1000,'kwd'),/1\.000/)
  assert.equal(price(null,'usd'),'—')
})
test('case review: prevented and inquiry states are distinct',()=>{
  assert.ok(isOpen('warning_needs_response') && isOpen('appeal_needs_response'))
  assert.ok(!isOpen('warning_closed') && !isOpen('prevented'))
  assert.equal(label('prevented'),'Prevented')
  assert.notEqual(label('resolution'),label('chargeback'))
  assert.match(guidance('subscription_canceled'),/cancellation/)
  assert.match(guidance('product_not_received'),/delivery/)
})
