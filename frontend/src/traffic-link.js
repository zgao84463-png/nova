export function episodeUrl(site, dramaId, episode) {
  if (!/^[a-z0-9.-]+$/i.test(site || '') || !(dramaId > 0 && episode > 0)) return ''
  return 'https://' + site + '/?' + new URLSearchParams({ drama: dramaId, episode })
}

export function needsNewLink(link, form) {
  return !!link && (link.platform !== form.platform ||
    Number(link.drama_id) !== Number(form.dramaId) || Number(link.episode) !== Number(form.episode))
}

// Mirror the activation gates without promising delivery to the external platform.
export function deliveryStatus(link, products, pixels, deliveryEnabled) {
  if (!link.enabled) return '已暂停，本次点击不会归因'
  const product = products.find(p => p.id === link.product_id)
  if (!product?.enabled) return '产品不可用，仅站内统计'
  const targets = pixels.filter(p => p.product_id === link.product_id && p.platform === link.platform &&
    (!link.pixel_id || p.id === link.pixel_id))
  if (!targets.length) return '无匹配像素，仅站内统计'
  if (!targets.some(p => p.enabled)) return '像素已停用，仅站内统计'
  if (!targets.some(p => p.enabled && p.hasSecret)) return '像素缺少密钥，仅站内统计'
  return deliveryEnabled ? '回传配置已启用' : '平台回传已暂停'
}
