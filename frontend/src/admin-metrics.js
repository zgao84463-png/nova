// Assign colours to the raw field, never to a translated header or a formatted string.
function numeric(value) {
  return (typeof value === 'number' || (typeof value === 'string' && value.trim() !== ''))
    && Number.isFinite(Number(value))
}

export function metricTone(tone, value) {
  if (!tone) return undefined
  if (!numeric(value) || Number(value) === 0) return 'muted'
  const amount = Number(value)
  if (tone === 'income' && amount < 0) return 'danger'
  return tone
}

// Keys are API fields, not column positions, localized labels or formatted values.
const categories = {
  visitors:'people', viewers:'people', registrations:'people', paidUsers:'people',
  customers:'people', retainedCustomers:'people',
  visits:'volume', views:'volume', sessions:'volume', paywalls:'volume', loginPopupViews:'volume',
  completed:'volume', exits:'volume', frames:'volume',
  orders:'orders', paidOrders:'orders',
  watchedSeconds:'duration', averageSeconds:'duration', median:'duration', p90:'duration',
  spendMinor:'spend', cumulativeSpendMinor:'spend',
  revenueMinor:'income', firstRevenueMinor:'income', return365Minor:'income',
  firstRoi:'rate', totalRoi:'rate', spendChange:'rate', plays:'rate',
  stalled:'rate', failed:'rate', blocked:'rate', hits:'rate',
}

export function metricCategory(key) {
  return Object.hasOwn(categories, key) ? categories[key] : undefined
}

export function fieldTone(key, value) {
  return metricTone(metricCategory(key), value)
}

// Only the first-recharge ROI has a server verdict. Monthly and lifetime ROI
// are descriptive ratios, not verdicts against the first-recharge threshold.
const roiTones = { PROFIT: 'income', WATCH: 'warning', LOSS: 'danger' }
export function roiTone(value, health) {
  if (!numeric(value)) return 'muted'
  if (health === 'NO_SPEND' || health === 'NOT_APPLICABLE') return 'muted'
  return Object.hasOwn(roiTones, health) ? roiTones[health] : 'rate'
}

// Balance lines may be in different currencies: never add them together for colour.
export function amountTone(tone, section, rows, field = 'amount') {
  if (!section || section.error || !Array.isArray(rows)) return 'muted'
  const valid = rows.filter(r => /^[A-Z]{3}$/i.test(r.currency || '') && numeric(r[field]))
  if (valid.some(r => Number(r[field]) < 0)) return 'danger'
  return valid.some(r => Number(r[field]) > 0) ? tone : 'muted'
}

const deliveryTones = {
  SENT:'income', SUCCESS:'income', PAID:'income',
  FAILED:'danger', RETRY:'warning', PENDING:'warning', SENDING:'volume',
}
export function deliveryTone(status, count) {
  return metricTone(Object.hasOwn(deliveryTones, status) ? deliveryTones[status] : 'muted', count)
}

export function reportTone(column, row) {
  if (!column.metric) return undefined
  if (column.key === 'spendMinor' && !row.spendRecorded) return 'muted'
  return metricTone(column.metric, row[column.key])
}

// Match PlaybackQualityServiceImpl. The selected range is a visual reference
// only; actual alerts still come from the service's consecutive checks.
const qualityRules = {
  plays:    { samples:'visits',   min:85 },
  median:   { samples:'frames',   max:2500 },
  p90:      { samples:'frames',   max:5000 },
  stalled:  { samples:'observed', max:5 },
  failed:   { samples:'visits',   max:2,    above:'danger' },
  blocked:  { samples:'visits',   max:5 },
  hits:     { samples:'cached',   min:90 },
}

export function qualityReference(key, row) {
  const rule = qualityRules[key]
  const samples = row[rule.samples]
  const value = row[key]
  if (!numeric(value) || !numeric(samples) || Number(samples) <= 0) return {tone:'muted'}
  const normal = {tone:fieldTone(key,value)}
  if (!numeric(row.visits) || row.visits < 30 || samples < 30) return normal
  const scaled = rule.samples === 'frames' ? Number(value) : Number(value) * 100
  const base = rule.samples === 'frames' ? 1 : samples
  if (rule.min != null && scaled < rule.min * base) return {tone:'warning', flag:'偏低'}
  if (rule.max != null && scaled > rule.max * base) return {tone:rule.above || 'warning', flag:'偏高'}
  return normal
}
