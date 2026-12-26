// Observe the first ten seconds in the foreground, including buffering.
// Exits, pauses and seeks without a confirmed stall are censored, never counted as smooth.
export function qualityWindow(note, flush, clock = () => performance.now(), timers = globalThis) {
  let started = false, finished = false, deadline, waiting, endTimer, stallTimer
  function cancelWait() {
    timers.clearTimeout(stallTimer)
    waiting = undefined
  }
  function confirmStall() {
    if (waiting !== undefined && Math.min(clock(), deadline) - waiting >= 400) {
      note('STALL')
      cancelWait()
    }
  }
  function finish() {
    if (!started || finished) return
    finished = true
    confirmStall()
    cancelWait()
    timers.clearTimeout(endTimer)
    if (clock() >= deadline) note('OBSERVED')
    flush()
  }
  function complete() {
    if (clock() < deadline) endTimer = timers.setTimeout(complete, Math.ceil(deadline - clock()))
    else finish()
  }
  return {
    playing() {
      if (finished) return
      if (!started) {
        started = true
        deadline = clock() + 10000
        endTimer = timers.setTimeout(complete, 10000)
      }
      confirmStall()
      cancelWait()
    },
    waiting() {
      if (!started || finished || waiting !== undefined || clock() >= deadline) return
      waiting = clock()
      stallTimer = timers.setTimeout(confirmStall, 401)
    },
    finish
  }
}
