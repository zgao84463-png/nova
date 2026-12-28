// Keep the same deadlines in WebViews without AbortSignal.timeout. Use the
// native signal whenever available, including explicit caller cancellation.
export function viewerSignal(ms) {
  if (typeof globalThis.AbortSignal?.timeout === 'function') return AbortSignal.timeout(ms)
  const controller = new AbortController()
  setTimeout(() => controller.abort(), ms)
  return controller.signal
}

// A direct link does not require storage. Authentication and payment recovery
// still use their own verified handoffs.
export function takeViewerReturn(key) {
  try {
    const value = sessionStorage.getItem(key)
    sessionStorage.removeItem(key)
    return value
  } catch { return null }
}
