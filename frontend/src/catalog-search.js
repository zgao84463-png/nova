// 同一套 NFKC、多词和编号规则用于选剧、片库与预览。
export const normalizeSearch = value => String(value ?? '').normalize('NFKC').toLocaleLowerCase()
export const searchWords = value => normalizeSearch(value).trim().split(/\s+/).filter(Boolean)
export function matchesCatalog(text, words, id) {
  return words.every(word => /^#\d+$/.test(word) && id != null ? Number(word.slice(1)) === Number(id) : text.includes(word))
}
export function matchesEpisode(episode, query) {
  const q = normalizeSearch(query).trim()
  const numbered = q.match(/^(?:第\s*(\d+)\s*集|#?(\d+))$/)
  if (numbered) return Number(numbered[1] || numbered[2]) === Number(episode.number)
  return matchesCatalog(normalizeSearch(episode.number + ' ' + episode.title),searchWords(q),episode.number)
}
