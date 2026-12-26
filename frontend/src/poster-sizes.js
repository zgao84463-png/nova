export function posterCandidates(variants, thumbnail = false) {
  const widths = [128, 384, 576, 864].filter(width => typeof variants?.[width] === 'string'
    && /^https:\/\/[^\s,]+$/.test(variants[width]))
  // A thumbnail by itself is never large enough to replace a card or hero.
  if (!widths.length || (!thumbnail && Math.max(...widths) < 384)) return undefined
  const selected = thumbnail && widths.includes(128) ? [128] : widths
  return selected.map(width => variants[width] + ' ' + width + 'w').join(', ')
}

// Used by both the responsive preload and the mounted hero.
export const heroSizes = '(max-width: 640px) 49vw, (max-width: 1000px) 42vw, 410px'
