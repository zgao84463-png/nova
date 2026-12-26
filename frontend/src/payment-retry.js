// Only definitive card failures should suggest changing cards. Validation,
// authentication and uncertain transport/status errors keep their own guidance.
const cardFailures = new Set([
  'card_declined', 'generic_decline', 'do_not_honor', 'call_issuer',
  'insufficient_funds', 'expired_card', 'incorrect_cvc', 'incorrect_number',
  'fraudulent', 'merchant_blacklist', 'highest_risk_level', 'lost_card',
  'stolen_card', 'pickup_card', 'restricted_card', 'security_violation',
  'card_not_supported', 'transaction_not_allowed', 'service_not_allowed',
  'currency_not_supported', 'card_velocity_exceeded',
  'withdrawal_count_limit_exceeded', 'withdrawal_count_limit',
  'transaction_limit_exceeded', 'invalid_account', 'new_account_information_available',
  'revocation_of_authorization', 'revocation_of_all_authorizations',
  'stop_payment_order', 'testmode_decline'
])
export function cardFailurePrompt(error) {
  const code = String(error?.code || '').toLowerCase()
  const decline = String(error?.decline_code || '').toLowerCase()
  // A more specific decline code takes precedence over the generic wrapper.
  if (!cardFailures.has(decline || code)) return null
  return {
    title: 'Payment failed',
    message: 'Please try another card to complete your payment.',
    virtualCardNote: 'If you are using a virtual card, the payment platform may block it. Please try a different card.'
  }
}
