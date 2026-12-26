import { shallowReactive } from 'vue'

const counts = new Intl.NumberFormat('zh-CN')
export const systemCount = value => counts.format(Number(value) || 0)
export const emptyPage = () => ({ items: [], total: 0, page: 1, size: 20 })
export const changedFilters = (filters, applied) => !!applied && Object.entries(filters).some(
  ([key, value]) => String(value ?? '') !== String(applied[key] ?? '')
)
export function queryUrl(path, args) {
  const search = new URLSearchParams(Object.entries(args).filter(([, v]) => v !== '' && v != null))
  const text = search.toString()
  return text ? path + '?' + text : path
}

// Each list/dialog owns its request. Keep applied filters and the failed page
// separate from the editable draft, and never retry a write through this helper.
export function createSystemRead(api, build, initial = null) {
  let controller, active, revision = 0
  const state = shallowReactive({
    data: initial, applied: null, busy: false, error: '', failed: null, updated: null,
    run, clear, retry: () => state.failed && run(state.failed),
  })
  function clear() {
    revision++
    controller?.abort()
    active = undefined
    Object.assign(state, { data: initial, applied: null, busy: false, error: '', failed: null, updated: null })
  }
  function run(args = {}) {
    const snapshot = { ...args }
    const url = build(snapshot)
    if (state.busy && active?.url === url) return active.promise
    const current = ++revision
    controller?.abort()
    controller = new AbortController()
    state.busy = true
    state.error = ''
    const request = { url }
    active = request
    request.promise = read(snapshot, url, current, controller.signal)
    return request.promise
  }
  async function read(snapshot, url, current, signal) {
    try {
      const result = await api(url, { signal })
      if (current !== revision) return false
      if (!result?.snapshot || result.snapshot !== state.data?.snapshot) state.updated = Date.now()
      state.data = result
      state.applied = snapshot
      state.failed = null
      return true
    } catch (e) {
      if (current !== revision) return false
      if (e.status === 401 || e.status === 403) {
        state.data = initial
        state.applied = state.updated = state.failed = null
        state.error = '会话或访问权限已变化，请重新登录或确认权限。'
      } else {
        state.failed = snapshot
        state.error = e.name === 'TimeoutError' ? '查询超时，请缩短日期范围或重试。'
          : e.status ? e.message : '网络连接失败，请检查网络后重试。'
      }
      return false
    } finally {
      if (current === revision) {
        state.busy = false
        active = undefined
      }
    }
  }
  return state
}

export const categoryNames = { ACCESS: '接口访问', EXCEPTION: '接口异常', HTTP: '请求异常', APPLICATION: '应用与任务', FRONTEND: '前端异常', PLAYBACK: '首播诊断' }

export function pageSnapshot(read, filters) {
  if (!read.applied || changedFilters(filters, read.applied)) return undefined
  return read.data?.snapshot
}
