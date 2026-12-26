export const isDemoAdmin = (path = globalThis.location?.pathname || '') => path === '/adminadmin' || path.startsWith('/adminadmin/')
export const adminBaseFor = path => isDemoAdmin(path) ? '/adminadmin' : '/admin'
export const adminBase = adminBaseFor(globalThis.location?.pathname || '')
export function adminApiPath(path, page = globalThis.location?.pathname || '') {
  return isDemoAdmin(page) && /^\/api\/admin(?:[/?#]|$)/.test(path)
    ? '/api/adminadmin' + path.slice('/api/admin'.length) : path
}

export function adminSiteHeaders() {
  if (isDemoAdmin()) return {}
  const site = globalThis.sessionStorage?.getItem('nova-admin-site') || globalThis.location?.hostname?.replace(/^www\./, '')
  return site ? { 'X-Nova-Site': site } : {}
}
export function adminMediaUrl(value) {
  if (!value || isDemoAdmin() || !value.startsWith('/api/admin/')) return value
  const site = adminSiteHeaders()['X-Nova-Site']
  if (!site) return value
  return value + (value.includes('?') ? '&' : '?') + 'workspace_site=' + encodeURIComponent(site)
}
