import { computed, onScopeDispose, toRef } from 'vue'
import { createSystemRead, emptyPage } from './system-query.js'

// Reuse the workspace's cancellable reader and its last successful query.
// A newly selected dimension only describes the rows after a successful read.
export function useReportPage(api, endpoint) {
  const read = createSystemRead(async (url, options) => {
    const page = await api(url, options)
    if (!Array.isArray(page?.items)) throw new Error('返回的数据不完整')
    return page
  }, query => endpoint + '?' + new URLSearchParams(query), emptyPage())
  onScopeDispose(read.clear)
  function load(params, clear = false) {
    if (clear) read.clear()
    return read.run(Object.fromEntries(params))
  }
  return {
    result: toRef(read, 'data'), error: toRef(read, 'error'), busy: toRef(read, 'busy'),
    blocked: computed(() => read.busy || !!read.error || !read.applied),
    get query() { return read.applied },
    get canRetry() { return !!read.failed && !read.busy },
    load, retry: read.retry
  }
}
