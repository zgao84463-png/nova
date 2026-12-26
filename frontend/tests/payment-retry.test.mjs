import assert from 'node:assert/strict'
import { test } from 'node:test'
import { cardFailurePrompt } from '../src/payment-retry.js'

test('definitive card declines suggest another card without claiming virtual-card detection', () => {
  for (const code of ['card_declined', 'insufficient_funds', 'expired_card', 'incorrect_cvc', 'fraudulent', 'card_not_supported']) {
    const prompt = cardFailurePrompt({ code })
    assert.match(prompt.message, /another card/)
    assert.match(prompt.virtualCardNote, /^If you are using a virtual card/)
  }
})
test('specific decline overrides generic card_declined, including unknown declines', () => {
  assert.ok(cardFailurePrompt({ code: 'card_declined', decline_code: 'INSUFFICIENT_FUNDS' }))
  for (const decline_code of ['authentication_required', 'issuer_not_available', 'duplicate_transaction', 'unknown_decline']) {
    assert.equal(cardFailurePrompt({ code: 'card_declined', decline_code }), null)
  }
})
test('validation, authentication, transport and pending errors never suggest another charge', () => {
  for (const code of ['incomplete_number', 'invalid_cvc', 'invalid_email', 'authentication_required',
    'payment_intent_authentication_failure', 'api_connection_error', 'api_timeout', 'processing_error',
    'duplicate_transaction', 'form_load_error', 'payment_intent_unexpected_state', '']) {
    assert.equal(cardFailurePrompt({ code }), null)
  }
  assert.equal(cardFailurePrompt(new Error('card declined (untrusted message only)')), null)
  assert.equal(cardFailurePrompt(null), null)
})
