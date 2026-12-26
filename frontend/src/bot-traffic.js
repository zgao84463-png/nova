// Meta 机器人拦截记录的中文标签与汇总辅助函数（后台「机器人拦截」页面）。
export const BOT_KINDS = {
  AI_AGENT: { label: 'AI 抓取（meta-externalagent）', action: 'BLOCKED' },
  CRAWLER_FAKE: { label: '冒充 Meta 爬虫', action: 'BLOCKED' },
  CRAWLER_VERIFIED: { label: '真 Meta 爬虫（已验证 IP）', action: 'ALLOWED' },
  CRAWLER_UNVERIFIED: { label: 'Meta 爬虫（网段表不可用，未验证）', action: 'ALLOWED' },
}
export const BOT_ACTIONS = { BLOCKED: '已拦截（403）', ALLOWED: '已放行，不计统计' }
export const botKindLabel = kind => BOT_KINDS[kind]?.label || (kind ? `未知类型（${kind}）` : '—')
export const botActionLabel = action => BOT_ACTIONS[action] || action || '—'
const counts = new Intl.NumberFormat('zh-CN')
export const formatCount = value => counts.format(Number(value) || 0)
export function botCard(counts = {}) {
  counts = counts || {}
  return {
    total: Number(counts.total) || 0,
    blocked: Number(counts.blocked) || 0,
    allowed: Number(counts.allowed) || 0,
    agent: Number(counts.AI_AGENT) || 0,
    fake: Number(counts.CRAWLER_FAKE) || 0,
    verified: Number(counts.CRAWLER_VERIFIED) || 0,
    unverified: Number(counts.CRAWLER_UNVERIFIED) || 0,
  }
}
export function botQuery(filters, page = 1, size = 20, snapshot) {
  const params = { from: filters.from, to: filters.to, page, size }
  for (const key of ['kind', 'ip', 'q', 'path', 'throughId']) {
    const raw = String(filters[key] ?? '')
    const value = key === filters.exact ? raw : raw.trim()
    if (value) params[key] = value
  }
  if (['ip','path','q'].includes(filters.exact) && params[filters.exact]) params.exact = filters.exact
  if (snapshot) params.snapshot = snapshot
  return new URLSearchParams(params).toString()
}

export function botPercent(count, total) {
  if (!Number(total)) return '—'
  const percent = Number(count || 0) * 100 / Number(total)
  if (percent > 0 && percent < .1) return '<0.1%'
  if (percent > 99.9 && percent < 100) return '>99.9%'
  return percent.toFixed(1) + '%'
}

// A ranking click must match the original full value, including case, spaces
// and the entire 512-character path/UA. Typing into the search form stays fuzzy.
export function botDrill(key, value, period) {
  if (!value || !['ip','path','q','kind','day'].includes(key)) return null
  if (key === 'day') return { ...period, from: value, to: value }
  return { ...period, [key]: value, exact: key === 'kind' ? '' : key }
}
