// Only the explicitly marked play surface handles taps. Episode access stays in the player.
export function createEpisodeSwipe({ enabled, blocked, onSwipe, onPlayTap, onOffset = () => {},
  onPhase = () => {}, canSwipe = () => true, settleDuration = () => 260,
  schedule = setTimeout, unschedule = clearTimeout }) {
  let gesture = null, timer = null, settling = false
  function reset() { gesture = null; settling = false; onPhase('idle'); onOffset(0) }
  function cancel() { if (timer !== null) unschedule(timer); timer = null; reset() }
  function settle(offset, direction = null) {
    gesture = null; settling = true; onPhase('settling'); onOffset(offset)
    const finish = () => {
      timer = null
      try { if (direction && enabled() && !blocked() && canSwipe(direction)) onSwipe(direction) }
      finally { reset() }
    }
    const duration = settleDuration()
    if (duration > 0) timer = schedule(finish, duration)
    else finish()
  }
  function start(event) {
    if (settling) return
    cancel()
    if (!enabled() || blocked() || event.touches.length !== 1) return
    // The full-frame play surface accepts taps but still belongs to the episode viewport.
    if (event.target.closest?.('button:not([data-episode-swipe]),a,input,select,textarea,[role="slider"],[contenteditable="true"]')) return
    const touch = event.touches[0], bounds = event.currentTarget.getBoundingClientRect()
    // Native controls have a closed shadow tree; reserve their bottom strip.
    if (event.target.closest?.('video') && touch.clientY >= bounds.bottom - 76) return
    const playTarget = onPlayTap && event.target.closest?.('button[data-episode-swipe]')
    gesture = { playTarget, started: event.timeStamp, id: touch.identifier, x: touch.clientX, y: touch.clientY,
      height: bounds.height, sampleY: touch.clientY, sampleTime: event.timeStamp, velocity: 0, vertical: false }
  }
  function move(event) {
    if (!gesture) return
    if (event.touches.length !== 1 || blocked() || !enabled()) { cancel(); return }
    const touch = [...event.touches].find(t => t.identifier === gesture.id)
    if (!touch) { cancel(); return }
    const dx = touch.clientX - gesture.x, dy = touch.clientY - gesture.y
    if (!gesture.vertical) {
      if (Math.abs(dx) > 12 && Math.abs(dx) >= Math.abs(dy)) { cancel(); return }
      if (Math.abs(dy) < 12 || Math.abs(dy) < Math.abs(dx) * 1.5) return
      gesture.vertical = true; onPhase('dragging')
    }
    if (event.cancelable) event.preventDefault()
    const elapsed = event.timeStamp - gesture.sampleTime
    if (elapsed >= 16) {
      gesture.velocity = (touch.clientY - gesture.sampleY) / elapsed
      gesture.sampleY = touch.clientY; gesture.sampleTime = event.timeStamp
    }
    const available = canSwipe(dy < 0 ? 'next' : 'previous')
    onOffset(available ? Math.max(-gesture.height, Math.min(gesture.height, dy)) : dy * 0.18)
  }
  function end(event) {
    const active = gesture
    const touch = active && [...event.changedTouches].find(t => t.identifier === active.id)
    if (!touch || !enabled() || blocked()) { if (active) cancel(); return }
    const dx = touch.clientX - active.x, dy = touch.clientY - active.y
    const direction = dy < 0 ? 'next' : 'previous'
    const threshold = Math.max(72, Math.min(180, active.height * 0.18))
    const velocity = event.timeStamp - active.sampleTime < 100 ? active.velocity : 0
    const flick = Math.abs(dy) >= 44 && Math.abs(velocity) >= 0.5 && Math.sign(velocity) === Math.sign(dy)
    const commit = (Math.abs(dy) >= threshold || flick) && Math.abs(dy) >= Math.abs(dx) * 1.5 && canSwipe(direction)
    if (!active.vertical && !commit) {
      cancel()
      // WebKit recognizes touchend as a user gesture. Only consume a single,
      // short tap that actually starts a request. Keep keyboard and mouse clicks.
      if (active.playTarget && active.playTarget === event.target.closest?.('button[data-episode-swipe]') &&
          event.cancelable && !event.touches.length && event.changedTouches.length === 1 &&
          event.timeStamp - active.started < 500 && Math.hypot(dx, dy) <= 12 &&
          onPlayTap(active.playTarget)) event.preventDefault()
      return
    }
    settle(commit ? (dy < 0 ? -active.height : active.height) : 0, commit ? direction : null)
  }
  return { start, move, end, cancel, get isBusy() { return settling || !!gesture?.vertical } }
}
