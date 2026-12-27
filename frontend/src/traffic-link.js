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

const platformNames = {facebook:'Facebook / Meta',google:'Google · GA4',tiktok:'TikTok'}
export function linkIdentity(link) {
  if (!link) return ''
  return [link.name, platformNames[link.platform] || link.platform, link.account || '未填账户',
    '#' + link.id, link.traffic_id ? '…' + link.traffic_id.slice(-6) : ''].filter(Boolean).join(' · ')
}
export function parameterHint(link) {
  const name=platformNames[link.platform] || link.platform
  if(!link.urlParameters)return name+' 暂无参数模板，仅复制网站网址'
  return name+(link.platform==='google'?' 参数用于 GA4 渠道统计':' 参数填入广告平台的 URL 参数栏')
}
// Reuse editable inputs only. The backend must allocate a fresh link and request key.
export function similarLink(link,options) {
  if (!link || link.deleted || !options.products.some(p=>p.id===link.product_id && p.enabled)) return null
  const pixel=options.pixels.find(p=>p.id===link.pixel_id && p.product_id===link.product_id && p.platform===link.platform)
  const drama=options.dramas.find(d=>d.id===link.drama_id && d.published!==false)
  if (!pixel || !drama || (drama.episodeNumbers && !drama.episodeNumbers.includes(link.episode))) return null
  if (link.operator_id && options.operators && !options.operators.some(o=>o.id===link.operator_id && o.enabled))return null
  return { name:'',platform:link.platform,account:link.account||'',operator:link.operator_name||'',
    operatorId:link.operator_id||0,productId:link.product_id,pixelId:link.pixel_id,
    dramaId:link.drama_id,episode:link.episode,remark:link.remark||'',enabled:!!link.enabled }
}
export function linkExport(rows) {
  return [['名称','平台','广告账户','投流 ID','网站网址','广告参数','用途'],...rows.map(link=>[
    link.name,platformNames[link.platform]||link.platform,link.account,link.traffic_id,
    link.landingUrl, link.urlParameters || '',parameterHint(link)
  ])]
}
