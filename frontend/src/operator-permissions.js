import { inject } from 'vue'
export function useOperatorPermission() { return inject('operatorPermission', () => true) }

export const readOnlyPermissions = Object.freeze(['my-traffic.view', 'marketing.view'])
export const dailyPermissions = Object.freeze([
  ...readOnlyPermissions, 'library.view', 'library.preview', 'traffic.view', 'traffic.links.manage', 'marketing.entry'
])

export function changePermission(granted, menu, key, checked) {
  const next = new Set(granted)
  const parent = menu.id + '.view'
  if (checked) {
    next.add(parent)
    next.add(key)
  } else {
    next.delete(key)
    if (key === parent) for (const item of menu.functions) next.delete(item.key)
  }
  return [...next]
}

export function permissionSummary(menus, granted) {
  const selected = new Set(granted)
  const scopes = menus.filter(menu => selected.has(menu.id + '.view')).map(menu => {
    const functions = menu.functions.filter(item => selected.has(item.key)).map(item => item.name)
    return menu.name + '（' + functions.join('、') + '）'
  })
  if (!scopes.length) return '没有可用菜单。启用后仍需单独分配权限。'
  const notes = []
  if (selected.has('watch.view')) notes.push('观看报表覆盖所选站点全部观众。')
  if (selected.has('traffic.view')) notes.push('仅管理已授权的本人资源，共享产品和像素只读。')
  if (selected.has('marketing.entry')) notes.push('可录入和修改本人历史消耗。')
  if (selected.has('marketing.view') || selected.has('my-traffic.view')) notes.push('投流和 ROI 数据按本人归属展示。')
  return [...scopes, ...notes].join('\n')
}
