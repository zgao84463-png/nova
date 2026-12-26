// One same-document entry catches Back without blocking a second attempt to leave.
export function createPlayerExitHistory(browser = window) {
  let token = null, armed = false
  function enter() {
    if (armed) return
    token ||= `nova-player-${Date.now()}-${Math.random().toString(36).slice(2)}`
    const current = new URL(browser.location.href), base = new URL(current)
    base.searchParams.delete('drama'); base.searchParams.delete('episode')
    browser.history.replaceState({ ...browser.history.state }, '', base)
    browser.history.pushState({ ...browser.history.state, novaPlayerExit: token }, '', current)
    armed = true
  }
  function popped(event) {
    if (!token || event.state?.novaPlayerExit === token) return false
    armed = false
    return true
  }
  function finish() {
    const back = armed
    armed = false; token = null
    if (back) browser.history.back()
    return back
  }
  return { enter, popped, finish }
}
