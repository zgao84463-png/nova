// Bound only read-only bootstrap and report requests. Never replay a request,
// and leave writes, transfers and unrelated modules on their existing policies.
export function adminReadTimeout(path, method) {
  if (method !== 'GET') return 0
  const endpoint = path.split('?')[0]
  if (['/api/admin/me', '/api/admin/sites', '/api/admin/operator/permissions',
    '/api/admin/catalog-titles', '/api/admin/marketing/options', '/api/admin/marketing/exports',
    '/api/admin/orders/options', '/api/admin/operator/watch-catalog'].includes(endpoint)) {
    return 20000
  }
  if (endpoint.startsWith('/api/admin/logs/archives/')) return 90000
  if (endpoint.startsWith('/api/admin/stripe-monitor/')) return 20000
  if (['/api/admin/orders', '/api/admin/orders/report', '/api/admin/search/users', '/api/admin/search/jobs',
    '/api/admin/operators', '/api/admin/operators/links', '/api/admin/comments', '/api/admin/playback-quality', '/api/admin/playback-quality/funnel'].includes(endpoint)) return 45000
  if (endpoint === '/api/admin/logs' || endpoint.startsWith('/api/admin/logs/') ||
      endpoint === '/api/admin/bot-traffic' || endpoint.startsWith('/api/admin/bot-traffic/')) return 45000
  return /^\/api\/admin\/(?:marketing|watch|(?:operator|traffic)\/analytics)\//.test(endpoint) ? 45000 : 0
}

async function read(url, init, fetcher) {
  const response = await fetcher(url, init)
  const payload = await response.json().catch(error => {
    // Keep a known denial even when the server never finished the error body.
    if (response.ok && init.signal?.aborted) throw error
    return {}
  })
  return { response, payload }
}

export async function fetchAdminJson(url, init, timeout, fetcher = fetch) {
  if (!timeout) return read(url, init, fetcher)
  const owner = init.signal
  const controller = new AbortController()
  const cancel = () => controller.abort()
  if (owner?.aborted) cancel()
  else owner?.addEventListener('abort', cancel, { once: true })
  let expired = false
  const timer = setTimeout(() => {
    expired = true
    cancel()
  }, timeout)
  try {
    return await read(url, { ...init, signal: controller.signal }, fetcher)
  } catch (error) {
    if (!expired || owner?.aborted) throw error
    const failure = new Error('读取超时，请稍后重试。')
    failure.name = 'TimeoutError'
    throw failure
  } finally {
    clearTimeout(timer)
    owner?.removeEventListener('abort', cancel)
  }
}
