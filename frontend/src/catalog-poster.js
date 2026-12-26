// Let the first visible posters load immediately. Below the fold, limit speculative
// downloads to the next rows instead of letting one long catalog fill the network.
let observer
const waiting = new Map()

export function whenPosterNear(node, reveal) {
  if (typeof IntersectionObserver !== 'function') {
    reveal()
    return () => {}
  }
  if (!observer) {
    const margin = globalThis.navigator?.connection?.saveData ? 96 : 420
    observer = new IntersectionObserver(entries => {
      for (const entry of entries) {
        if (entry.isIntersecting) waiting.get(entry.target)?.()
      }
    }, { rootMargin: margin + 'px 0px' })
  }
  const remove = () => {
    if (!waiting.delete(node)) return
    observer.unobserve(node)
    if (!waiting.size) { observer.disconnect(); observer = undefined }
  }
  waiting.set(node, () => { remove(); reveal() })
  observer.observe(node)
  return remove
}

const compact = new Intl.NumberFormat('en', { notation: 'compact', maximumFractionDigits: 1 })
export const compactViews = views => compact.format(Number(views) || 0)


