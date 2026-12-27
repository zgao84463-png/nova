function ownerName(accounts, id) {
  if (!id) return '未分配（仅管理员可见）'
  const account = accounts.find(item => String(item.id) === String(id))
  if (!account) return '投手 #' + id
  return account.name + '（' + account.username + (account.enabled === false ? '，已停用' : '') + '）'
}

export function assignmentMessage({site, link, accounts = [], ownerId}) {
  const from = ownerName(accounts, link.operator_id)
  const to = ownerName(accounts, ownerId)
  return [
    `${site || '当前站点'} · ${link.name}（${link.traffic_id || '#' + link.id}）`,
    `从 ${from} 改为 ${to}。`,
    '',
    '当日充值按链接当前归属统计，历史日期也会变化。',
    '已录消耗保留在原投手名下。',
    '365 天回款优先沿用与订单访问匹配的获客归属记录。没有匹配记录时按链接当前归属统计。'
  ].join('\n')
}
