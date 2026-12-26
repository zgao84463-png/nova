// Display placement changes presentation only. Prices and entitlements always come from the API.
// Legacy AUTO entries belong to one screen only; never borrow another screen's plan.
export const billingPlacement = product => !product.display_stage || product.display_stage === 'AUTO'
  ? product.kind === 'TIME' ? 'GIFT' : 'PRIMARY' : product.display_stage
const ordered = items => [...items].sort((a, b) => Number(a.sort_order || 0) - Number(b.sort_order || 0) || String(a.id).localeCompare(String(b.id)))
export function billingScreens(products = []) {
  const enabled = products.filter(p => p.enabled !== false && p.enabled !== 0)
  const coins = enabled.filter(p => p.kind === 'COINS')
  const explicit = name => ordered(coins.filter(p => billingPlacement(p) === name))
  const passes = name => ordered(enabled.filter(p => p.kind === 'TIME' && billingPlacement(p) === name)).sort((a, b) => b.duration_hours - a.duration_hours)
  return [
    { id: 'primary', coins: explicit('PRIMARY'), passes: passes('PRIMARY') },
    { id: 'gift', coins: explicit('GIFT'), passes: passes('GIFT') },
    { id: 'bonus', coins: explicit('BONUS'), passes: passes('BONUS') }
  ]
}
export function nextBillingStep(step, screens) {
  for (let next = step + 1; next < screens.length; next++) {
    if (screens[next].coins.length || screens[next].passes.length) return next
  }
  return -1
}
