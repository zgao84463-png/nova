// Fixed UTC-7 throughout the admin and operator workspaces, including summer dates.
export const ADMIN_TIME_ZONE = 'Etc/GMT+7'
export const ADMIN_TIME_LABEL = 'UTC−7'
export function adminInstant(value) {
  if (value == null || value === '') return null
  if (value instanceof Date) return value
  if (typeof value === 'number') return new Date(value)
  const text = String(value).trim().replace(' ', 'T')
  return new Date(/[zZ]$|[+-]\d{2}:?\d{2}$/.test(text) ? text : text + 'Z')
}
export function adminDay(value = Date.now()) {
  const instant = adminInstant(value)
  return instant && !Number.isNaN(instant.getTime()) ? new Date(instant.getTime() - 7 * 3600000).toISOString().slice(0, 10) : ''
}
export function adminRange(days = 1, daysAgo = 0, now = Date.now()) {
  const end = adminDay(now - daysAgo * 86400000)
  const start = new Date(Date.parse(end + 'T00:00:00Z') - (days - 1) * 86400000).toISOString().slice(0, 10)
  return { from: start, to: end }
}
let adminClock
export function adminDate(value) {
  const instant = adminInstant(value)
  if (!instant || Number.isNaN(instant.getTime())) return '—'
  adminClock ??= new Intl.DateTimeFormat('en-GB', {
    timeZone: ADMIN_TIME_ZONE, year: 'numeric', month: '2-digit', day: '2-digit',
    hour: '2-digit', minute: '2-digit', second: '2-digit', hourCycle: 'h23',
  })
  const parts = Object.fromEntries(adminClock.formatToParts(instant).map(part => [part.type, part.value]))
  return `${parts.year}-${parts.month}-${parts.day} ${parts.hour}:${parts.minute}:${parts.second}`
}
export const adminExportValue = (key, value) => /(?:_at|At|last_login)$/.test(key) && value != null && value !== '' ? adminDate(value) : value
