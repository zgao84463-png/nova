// A short press can move slightly within the visible play button. Keep the
// normal poster threshold everywhere else, below even the shortest flick.
const controlTolerance = 22
const tapTolerance = 12

// Only the explicitly marked play surface handles taps. Episode access stays in the player.
export function createEpisodeSwipe({ enabled, blocked, onSwipe, onInlineSwipe, onPlayTap, inlineTap = false, onPlayStep = () => {}, onOffset = () => {},
  onPhase = () => {}, canSwipe = () => true, settleDuration = () => 260,
  schedule = setTimeout, unschedule = clearTimeout }) {
  let gesture = null, timer = null, settling = null
  // Keep listening for the release even if a move already ruled out a tap.
  let trackRelease = false
  function reset() {
    if (timer !== null) unschedule(timer)
    timer = null; gesture = null; settling = null; onPhase('idle'); onOffset(0)
  }
  function cancel(event) {
    const systemCancel = event?.type === 'touchcancel'
    if (systemCancel && trackRelease && gesture) onPlayStep('CANCELLED')
    trackRelease = false
    // A second finger cannot cancel a previously committed episode change.
    if (!systemCancel || !settling) reset()
  }
  function reject(reason) {
    if (trackRelease) onPlayStep(reason)
    if (!settling) reset()
  }
  function settle(offset, direction = null) {
    gesture = null; settling = direction || 'return'; onPhase('settling'); onOffset(offset)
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
    // The full-frame play surface accepts taps but still belongs to the episode viewport.
    const playTarget = onPlayTap && event.target.closest?.('button[data-episode-swipe]')
    const control = inlineTap && playTarget && event.target.closest?.('[data-inline-play]')
    const single = event.touches.length === 1
    if (single || !trackRelease) {
      trackRelease = !!(inlineTap && playTarget)
      if (trackRelease) {
        onPlayStep('TOUCH')
        onPlayStep(control ? 'PLAY_CONTROL' : 'POSTER')
      }
    }
    if (!single) return reject('MULTI')
    // A fresh inline press may interrupt a bounce, never a committed switch.
    if (settling && (!trackRelease || settling !== 'return')) return reject('BUSY')
    if (blocked() || event.target.closest?.('button:not([data-episode-swipe]),a,input,select,textarea,[role="slider"],[contenteditable="true"]')) return reject('INACTIVE')
    reset()
    // On a wide iPad use the same play gesture without enabling phone navigation.
    const tapOnly = !enabled()
    if (tapOnly && !(inlineTap && playTarget)) return
    const touch = event.touches[0], bounds = event.currentTarget.getBoundingClientRect()
    // Native controls have a closed shadow tree; reserve their bottom strip.
    if (event.target.closest?.('video') && touch.clientY >= bounds.bottom - 76) return
    gesture = { playTarget, control, tapOnly, started: event.timeStamp, id: touch.identifier, x: touch.clientX, y: touch.clientY,
      height: bounds.height, sampleY: touch.clientY, sampleTime: event.timeStamp, velocity: 0, vertical: false }
  }
  function move(event) {
    if (!gesture) return
    if (event.touches.length !== 1) return reject('MULTI')
    if (blocked() || (!gesture.tapOnly && !enabled())) return reject('INACTIVE')
    const touch = [...event.touches].find(t => t.identifier === gesture.id)
    if (!touch) return reject('INACTIVE')
    const dx = touch.clientX - gesture.x, dy = touch.clientY - gesture.y
    if (trackRelease && gesture.playTarget) {
      // Use the same inclusive radius as end(), including a 12px vertical tap.
      if (Math.hypot(dx, dy) <= (gesture.control ? controlTolerance : tapTolerance)) return
      // Once a drag leaves the tolerance, coming back cannot turn it into play.
      gesture.control = gesture.playTarget = null
    }
    if (gesture.tapOnly) {
      if (Math.hypot(dx, dy) > tapTolerance) reject('MOVED')
      return
    }
    if (!gesture.vertical) {
      if (Math.abs(dx) > tapTolerance && Math.abs(dx) >= Math.abs(dy)) return reject('MOVED')
      if (Math.abs(dy) < tapTolerance || Math.abs(dy) < Math.abs(dx) * 1.5) return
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
    const report = trackRelease ? onPlayStep : null
    trackRelease = false
    report?.('RELEASE')
    const active = gesture
    if (!active) return
    const touch = [...event.changedTouches].find(t => t.identifier === active.id)
    if (!touch || (!active.tapOnly && !enabled()) || blocked()) { reset(); return report?.('INACTIVE') }
    const single = !event.touches.length && event.changedTouches.length === 1
    if (report && !single) { reset(); return report('MULTI') }
    const dx = touch.clientX - active.x, dy = touch.clientY - active.y
    const direction = dy < 0 ? 'next' : 'previous'
    const threshold = Math.max(72, Math.min(180, active.height * 0.18))
    const velocity = event.timeStamp - active.sampleTime < 100 ? active.velocity : 0
    const flick = Math.abs(dy) >= 44 && Math.abs(velocity) >= 0.5 && Math.sign(velocity) === Math.sign(dy)
    const commit = !active.tapOnly && (Math.abs(dy) >= threshold || flick) && Math.abs(dy) >= Math.abs(dx) * 1.5 && canSwipe(direction)
    if (!active.vertical && !commit) {
      reset()
      if (!active.playTarget) return report?.('MOVED')
      if (active.playTarget !== event.target.closest?.('button[data-episode-swipe]')) return report?.('INACTIVE')
      if (!single || (!event.cancelable && !inlineTap)) return
      // A non-cancelable touchend may still be the only gesture WebKit delivers.
      // Only prevent a synthesized click if the browser allows it.
      const distance = Math.hypot(dx, dy)
      const within = distance <= tapTolerance || (active.control && distance <= controlTolerance &&
        active.control.contains(active.control.ownerDocument.elementFromPoint(touch.clientX, touch.clientY)))
      if (!within) return report?.('MOVED')
      if (event.timeStamp - active.started >= 500) return report?.('HOLD')
      if (!onPlayTap(active.playTarget, event)) return report?.('INACTIVE')
      if (event.cancelable) event.preventDefault()
      return
    }
    report?.(commit ? 'SWIPE' : 'DRAG')
    // Only a committed, single-finger upward swipe from the inline play
    // surface can use the same touchend to start the next episode.
    if (report && commit && direction === 'next' && onInlineSwipe?.(direction, event) === true) {
      reset()
      if (event.cancelable) event.preventDefault()
      return
    }
    settle(commit ? (dy < 0 ? -active.height : active.height) : 0, commit ? direction : null)
  }
  return { start, move, end, cancel, get isBusy() { return !!settling || !!gesture?.vertical } }
}
