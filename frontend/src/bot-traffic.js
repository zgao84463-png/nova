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
export const formatCount = value => new Intl.NumberFormat('zh-CN').format(Number(value) || 0)
export function botCard(counts = {}) {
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
export function botQuery(filters, page = 1, size = 20) {
  const params = { from: filters.from, to: filters.to, page, size }
  for (const key of ['kind', 'ip', 'q', 'path']) {
    const value = String(filters[key] ?? '').trim()
    if (value) params[key] = value
  }
  return new URLSearchParams(params).toString()
}
