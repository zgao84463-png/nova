import { inject, ref, unref } from 'vue'

export const catalogTitles = ref({})
export function setCatalogTitles(value) { catalogTitles.value = value || {} }
const originalTitle = drama => drama?.title || drama?.label || drama?.name || ''
export function dramaTitle(drama, chineseFirst = false) {
  const title = originalTitle(drama)
  const chinese = drama?.chineseTitle || catalogTitles.value[drama?.id ?? drama?.value] || ''
  if (chineseFirst && chinese) return chinese
  return chinese && chinese !== title && !title.includes(chinese) ? `${title}（${chinese}）` : title
}
export function useDramaTitle(annotate = false) {
  const chineseFirst = inject('catalogChineseFirst', ref(false))
  return drama => unref(chineseFirst) || annotate ? dramaTitle(drama, unref(chineseFirst)) : originalTitle(drama)
}
export function dramaOption(option, format = dramaTitle) {
  return { ...option, label: format(option), keywords: `${option.keywords || ''} ${originalTitle(option)} ${option.en || ''} ${catalogTitles.value[option.value] || ''}` }
}
