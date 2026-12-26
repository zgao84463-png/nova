// Serialize wallet changes and share in-flight attempts for the same account/episode.
// Queued requests are checked again before spending, so skipped episodes are not bought.
export function createEpisodeUnlocker({ currentUser, isActive, request, refreshAccount, applyAccount, onBusy }) {
  const pending = new Map()
  let queue = Promise.resolve()
  return function unlock(user, dramaId, episode) {
    const key = `${dramaId}:${episode}`
    const previous = pending.get(key)
    if (previous?.user === user) return previous.promise
    const entry = { user }
    entry.promise = queue.catch(() => {}).then(async () => {
      if (!user || currentUser() !== user || !isActive(dramaId, episode)) return false
      try {
        const account = await request(dramaId, episode)
        if (currentUser() === user) applyAccount(account)
        return true
      } catch (error) {
        if (error.status === 402 && currentUser() === user) {
          try {
            const account = await refreshAccount()
            if (currentUser() === user) applyAccount(account)
          } catch { /* Preserve the original insufficient-balance error. */ }
        }
        throw error
      }
    }).finally(() => {
      if (pending.get(key) === entry) pending.delete(key)
      onBusy(pending.size > 0)
    })
    pending.set(key, entry)
    onBusy(true)
    queue = entry.promise.catch(() => {})
    return entry.promise
  }
}
