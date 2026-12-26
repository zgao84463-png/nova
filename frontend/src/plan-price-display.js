import { displayPrice, initialPrice, vipDisplayPrice } from './billing-price.js'
import { money } from './billing-text.js'

// This preference only affects plan cards. Orders and confirmations use actual amounts.
export function planPriceDisplay(product) {
  if (product.kind !== 'TIME' || product.price_display_mode === 'FULL') return displayPrice(product)
  if (product.price_display_mode !== 'DAILY') return vipDisplayPrice(product)
  const days = Number(product.duration_hours) / 24
  if (!Number.isFinite(days) || days <= 0) return displayPrice(product)
  return money(Math.round(initialPrice(product) / days), product.currency) + '/day'
}
