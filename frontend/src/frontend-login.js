// Each frontend keeps its own session. Only a short-lived PKCE handoff crosses domains.
const verifierKey = 'nova-frontend-login-verifier'
let pendingCode = ''
if (typeof location !== 'undefined') {
  const url = new URL(location.href)
  pendingCode = url.searchParams.get('login_code') || ''
  if (url.searchParams.has('login_code')) {
    url.searchParams.delete('login_code')
    history.replaceState({}, '', url)
  }
}
const base64url = bytes => btoa(String.fromCharCode(...new Uint8Array(bytes))).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '')
export async function googleLoginUrl(apiBase = '') {
  const central = (import.meta.env?.VITE_AUTH_ORIGIN || '').replace(/\/$/, '')
  if (!central || central === location.origin) return `${apiBase}/oauth2/authorization/google`
  const verifier = base64url(crypto.getRandomValues(new Uint8Array(32)))
  const challenge = base64url(await crypto.subtle.digest('SHA-256', new TextEncoder().encode(verifier)))
  sessionStorage.setItem(verifierKey, verifier)
  return `${central}/oauth2/authorization/google?` + new URLSearchParams({ frontend: location.origin, challenge })
}
export async function completeFrontendLogin(api) {
  if (!pendingCode) return false
  const code = pendingCode; pendingCode = ''
  const verifier = sessionStorage.getItem(verifierKey)
  sessionStorage.removeItem(verifierKey)
  if (!verifier) throw new Error('Login has expired. Please sign in again.')
  await api('/api/auth/frontend-login', { method: 'POST', body: JSON.stringify({ code, verifier }) })
  const url = new URL(location.href); url.searchParams.set('login', 'success'); history.replaceState({}, '', url)
  return true
}
