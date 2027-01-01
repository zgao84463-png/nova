import { inject, ref } from 'vue'
import { changePermission } from './operator-permissions.js'

export function usePaymentAccess() {
  const isAdmin = inject('isAdmin', ref(false))
  const canViewPayment = row => isAdmin.value ||
    (!Number(row.auto_renewal) && row.purchase_type !== 'RENEWAL' && row.charge_type !== 'RENEWAL')
  return { isAdmin, canViewPayment }
}

export const roleTemplates = [
  { name: '客服专员', keys: ['users.view', 'users.activity', 'orders.view'] },
  { name: '财务对账', keys: ['orders.view', 'orders.export', 'marketing.view', 'marketing.returns', 'marketing.export'] },
  { name: '内容运营', keys: ['library.view', 'library.preview', 'library.publish', 'home.view', 'home.edit', 'taxonomy.view'] },
  { name: '评论审核员', keys: ['comments.view', 'comments.review'] },
  { name: '投放主管', keys: ['traffic.view', 'traffic.groups', 'marketing.view', 'marketing.returns', 'watch.view', 'quality.view'] },
  { name: '数据分析师', keys: ['traffic.view', 'traffic.groups', 'marketing.view', 'watch.view', 'quality.view', 'bot-traffic.view'] },
]

export function toggleFunction(granted, menu, key, checked) {
  const next = new Set(changePermission(granted, menu, key, checked))
  if (checked && key === 'watch.export') next.add('watch.details')
  if (checked && key === 'traffic.export' && !next.has('traffic.details')) next.add('traffic.groups')
  if (!next.has('watch.details')) next.delete('watch.export')
  if (!next.has('traffic.details') && !next.has('traffic.groups')) next.delete('traffic.export')
  return [...next]
}

export function assignedRoles(roles, assignments, site) {
  return roles.filter(role => assignments[site]?.includes(role.id))
}

// Mirror the server's shared-catalogue intersection for preview only.
export function previewAccess({ roles, sites, shared }, assignments) {
  const grants = Object.fromEntries(sites.map(site => [site, new Set(
    assignedRoles(roles, assignments, site).filter(r => r.enabled).flatMap(r => r.permissions)
  )]))
  const blocked = shared.filter(key => sites.some(site => grants[site].has(key)) && !sites.every(site => grants[site].has(key)))
  for (const set of Object.values(grants)) for (const key of blocked) set.delete(key)
  return { grants, blocked }
}

export const siteName = site => ({ 'novadramasshort.com': 'NOVA', 'glowsshort.com': 'GLOWS' })[site] || site

export function allowedPanels(panels, keys) {
  return panels.filter(panel => keys.includes(panel.id + '.view'))
    .map(panel => panel.id === 'traffic' ? { ...panel, name: '投流分析' } : panel)
}
