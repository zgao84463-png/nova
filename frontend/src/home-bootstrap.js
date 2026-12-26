// Only overlap public homepage JSON with the entry chunk. Direct episodes, login,
// payment returns and alternate API origins retain the normal startup sequence.
let pendingHome
export function startHomeRequest(location, apiBase, fetcher = fetch) {
  if (pendingHome || apiBase || location.pathname !== '/' || location.search ||
      typeof globalThis.AbortSignal?.timeout !== 'function') return
  const script = globalThis.document?.getElementById('first-episode-start')
  if (script?.homeRequest) {
    pendingHome = script.homeRequest
    delete script.homeRequest
    return
  }
  pendingHome = fetcher('/api/home', {
    credentials: 'include', signal: AbortSignal.timeout(12000)
  }).then(response => ({ response })).catch(() => null)
}

export function takeHomeRequest() {
  const request = pendingHome
  pendingHome = undefined
  return request
}
