// 上传图片保存稳定站内路径；独立域名部署时统一指向配置的后端。
const apiBase = (import.meta.env.VITE_API_BASE || '').replace(/\/$/, '')
export function imageUrl(value) {
  if (typeof value === 'string' && value.startsWith('/api/images/') && /^\/admin(?:[/?]|$)/.test(globalThis.location?.pathname || '')) {
    const site = globalThis.sessionStorage?.getItem('nova-admin-site')
    if (site && site !== globalThis.location.hostname.replace(/^www\./, '')) return 'https://' + site + value
  }
  return typeof value === 'string' && value.startsWith('/api/images/') ? apiBase + value : value
}
