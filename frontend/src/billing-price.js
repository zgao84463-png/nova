import { money } from './billing-text.js'

// Card amount is the amount actually charged on the initial order.
export const initialPrice = product => Number(product.initial_price_minor ?? product.price_minor)
export const renewalPrice = order => Number(order.renewal_price_minor ?? order.price_minor)
export function displayPrice(product) {
  return money(initialPrice(product), product.currency)
}

// Access duration and charge frequency are independent. Legacy orders keep period-based access.
export const fixedVipDuration = p => p.kind === 'TIME' && (p.vip_entitlement_mode === 'FIXED_DURATION' || p.checkout_type !== 'SUBSCRIPTION')
export function vipLabel(p) {
  if (fixedVipDuration(p)) return ({168:'Weekly',720:'Monthly',8760:'Yearly'})[Number(p.duration_hours)] || `${Number(p.duration_hours) / 24} days`
  return Number(p.interval_count) === 1 ? ({day:'Daily',week:'Weekly',month:'Monthly',year:'Yearly'})[p.billing_interval] || billingCycle(p) : billingCycle(p)
}

// Display the daily equivalent of the initial VIP price for its access duration.
export function vipDisplayPrice(product) {
  const days = fixedVipDuration(product) ? ({168:7,720:30,8760:365})[Number(product.duration_hours)] : product.kind === 'TIME' && Number(product.interval_count) === 1 && !phasedRenewal(product) ? ({week:7,month:30,year:365})[product.billing_interval] : 0
  if (!days) return displayPrice(product)
  return money(Math.round(initialPrice(product) / days), product.currency) + '/day'
}

export const phasedRenewal = p => Number(p.first_renewal_days) > 0 && Number(p.second_renewal_days) > 0
export const billingCycle = p => Number(p.interval_count) > 0 ? `${p.interval_count} ${p.billing_interval}${Number(p.interval_count) > 1 ? 's' : ''}` : 'cycle not configured'
export function renewalSchedule(p, amount = p.price_minor) {
  const price = money(amount, p.currency)
  return phasedRenewal(p) ? `${price} after ${p.first_renewal_days} days, again ${p.second_renewal_days} days later, then every ${billingCycle(p)}` : `${price} every ${billingCycle(p)}`
}
