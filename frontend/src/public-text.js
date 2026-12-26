const sampleDescriptions = {
  '她以为那场意外带走了所有答案，却不知道他一直在月光尽头等她。': 'She thought the accident had taken every answer with it. She never knew he was still waiting for her beneath the moonlight.',
  '同一张脸，两个身份，一场不能输的心动博弈。': 'One face, two identities, and a game of hearts neither can afford to lose.',
  '当全世界都看出他的偏爱，只有她还在装作不懂。': 'Everyone can see that she is his favorite. She is the only one still pretending not to notice.',
  '一纸婚书，两座城池，乱世里最难守住的是初心。': 'A marriage contract, two cities, and a world at war. The hardest promise to keep is the one made to the heart.',
  '这一世，她要把失去的名字、爱和掌声全部赢回来。': 'Given another chance at life, she is determined to reclaim her name, her love, and the applause she lost.',
  '她是他最锋利的玫瑰，也是唯一能让他低头的人。': 'She is his sharpest rose, and the only person who can make him lower his guard.',
  '每一封来自深海的信，都在指向一桩被掩埋的真相。': 'Every letter from the deep leads closer to a truth that someone tried to bury.',
  '清醒克制的成年人，只在她面前失去分寸。': 'He has always been calm and in control. Around her, every rule falls apart.'
}
export const publicDescription = value => sampleDescriptions[value] || value
// Total coins already include the bonus. Historical orders without a bonus snapshot remain standard packs.
export function coinBonus(product) {
  const total = Number(product?.coins) || 0, value = Number(product?.bonus_coins) || 0
  const bonus = Number.isInteger(value) && value > 0 && value < total ? value : 0
  const base = total - bonus
  return { total, base, bonus, percent: bonus ? Math.floor(bonus / base * 1000) / 10 : 0 }
}
const hasChinese = value => /[\u3400-\u9fff]/.test(String(value || ''))
const errors = {
  '账户已被管理员禁用': 'Your account has been disabled. Please contact support.',
  '金币不足，请充值或选择时间订阅': 'Not enough coins. Please top up to unlock this episode.',
  '请先确认批量购买报价': 'Please review the total before unlocking episodes.',
  '批量购买报价已变化，请重新确认': 'Your total has changed. Please review the updated quote and confirm again.',
  '批量购买集数无效': 'Please select valid episodes from this drama.',
  '批量购买包含不存在的剧集': 'Some selected episodes are no longer available. Please refresh this drama.',
  '该集需要金币解锁或开通时间订阅': 'This episode requires coins or an active time pass.',
  '真实 PayPal 尚未接入，支付暂不可用': 'Payments are currently unavailable.',
  '模拟支付已关闭': 'Test payments are currently disabled.',
  '套餐不存在或已下架': 'This pack is no longer available.',
  '订单不存在': 'Order not found.',
  '订单已取消或过期，请重新购买': 'This order was cancelled or expired. Please start a new order.',
  '已支付订单不能取消': 'A paid order cannot be cancelled.',
  '订单已支付': 'This order has already been paid.',
  '剧集不存在': 'Episode not found.',
  '短剧不存在': 'Drama not found.',
  '请先登录': 'Please sign in to continue.',
  '请先使用 Google 账户登录': 'Please sign in with Google to continue.',
  '请求验证失败，请刷新页面后重试': 'Request verification failed. Please refresh and try again.'
}
export function publicError(message, status) {
  if (errors[message]) return errors[message]
  if (message && !hasChinese(message)) return message
  return ({ 400: 'Invalid request. Please check your selection.', 401: 'Please sign in to continue.', 402: 'This episode requires payment.', 403: 'Access denied. Please refresh and try again.', 404: 'The requested content was not found.', 409: 'This request conflicts with the current order. Please refresh and try again.', 503: 'This service is temporarily unavailable.' })[status] || `Request failed (${status}). Please try again.`
}
