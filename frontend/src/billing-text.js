const en = {
  wallet: 'Get coins', coins: 'Coins', coinUnit: 'coins', pass: 'Time pass', history: 'Transactions', close: 'Close',
  mock: 'Test payment · no real charge', heading: 'Stay for the next chapter.', intro: 'Top up your coins and unlock the episodes you want to watch.',
  balance: 'Coin balance', valid: 'Pass expires', noPass: 'No active pass', buy: 'Continue',
  permanent: 'Unlock episodes permanently with coins', timeBenefit: 'Watch all paid episodes during the selected period',
  bonus: 'BONUS', bonusCoins: 'bonus coins', totalCoins: 'Total coins', baseCoins: 'base coins', standardPack: 'STANDARD PACK', bestValue: 'BEST VALUE', bonusNote: 'Bonus coins are included in the total. Bonus % is calculated from base coins.',
  days: 'days', hours: 'hours', noRenew: 'One payment. No automatic renewal. Access ends when the pass expires.',
  coinNote: 'Coins do not expire. Unlocked episodes remain available while the content is on this site.',
  popular: 'MORE TO WATCH', offerTitle: 'A little time. A lot of stories.', offerIntro: 'Choose a week, a month, or a year of unlimited stories.',
  offerBenefit: 'Watch all episodes for this period without spending coins.', offerCompared: 'One payment. Every story.',
  weekly: 'Weekly', monthly: 'Monthly', yearly: 'Yearly', access: 'of access', save: 'Save', flexible: 'Start with a week', savingsNote: 'Savings compare the daily price with the weekly pass. Month: 30 days. Year: 365 days.',
  offerButton: 'Continue with this pass', noThanks: 'No thanks, return to watching',
  checkout: 'Order summary', total: 'Total', mockPay: 'Simulate successful payment', cancel: 'Cancel order',
  processing: 'Processing…', success: 'Payment simulated. Your account has been updated.',
  unavailable: 'Payment is currently unavailable.', login: 'Sign in to purchase',
  unlock: 'Unlock episode', unlockFor: 'Unlock for', locked: 'This episode is locked', unlockNote: 'Coins unlock this episode permanently. Time passes do not spend coins.',
  recharge: 'Get more coins', subscribe: 'Get a time pass', empty: 'No transactions yet',
  expires: 'Order expires', paid: 'Paid', pending: 'Pending', cancelled: 'Cancelled', expired: 'Expired',
  topup: 'Coin top-up', spent: 'Episode unlock', next: 'Get coins', refund: 'Test orders only; no money is collected. Real PayPal payments will be enabled after integration.'
}
const zh = {
  wallet: '金币充值', coins: '金币充值', coinUnit: '金币', pass: '时间订阅', history: '交易记录', close: '关闭',
  mock: '模拟支付 · 不会真实扣款', heading: '下一集，精彩继续。', intro: '充值金币，按集解锁，让每一段想看的故事继续。',
  balance: '可用金币', valid: '订阅有效至', noPass: '暂未开通时间订阅', buy: '继续付款',
  permanent: '金币解锁单集，解锁后持续观看', timeBenefit: '所选时段内畅看全站付费剧集',
  bonus: '赠送', bonusCoins: '赠送金币', totalCoins: '到账总金币', baseCoins: '基础金币', standardPack: '基础套餐', bestValue: '最超值', bonusNote: '赠送金币已包含在总量中，赠送比例以基础金币为分母计算。',
  days: '天', hours: '小时', noRenew: '一次购买，按时长开通，不自动续费；到期后订阅观看权限结束。',
  coinNote: '金币不过期；已解锁剧集在内容持续提供期间可重复观看，无需重复扣币。',
  popular: '追剧之选', offerTitle: '少一点花费，多一点精彩。', offerIntro: '选择周、月或年套餐，畅看全站短剧。',
  offerBenefit: '有效期内全站畅看，不消耗金币。', offerCompared: '一次购买，全站畅看。',
  weekly: '周套餐', monthly: '月套餐', yearly: '年套餐', access: '观看权限', save: '节省', flexible: '先看一周', savingsNote: '优惠比例按周套餐的日均价格计算，月套餐为 30 天，年套餐为 365 天。',
  offerButton: '继续开通此套餐', noThanks: '暂时不用，返回观看',
  checkout: '确认订单', total: '本次付款', mockPay: '模拟支付成功', cancel: '取消订单',
  processing: '正在处理…', success: '模拟付款成功，权益已到账。',
  unavailable: '支付暂未开放。', login: '登录后购买',
  unlock: '解锁剧集', unlockFor: '解锁需', locked: '本集需要解锁', unlockNote: '确认后扣除金币并解锁本集；有效时间订阅内无需扣币。',
  recharge: '充值金币', subscribe: '开通时间订阅', empty: '还没有交易记录',
  expires: '订单有效至', paid: '已支付', pending: '待支付', cancelled: '已取消', expired: '已过期',
  topup: '金币充值', spent: '剧集解锁', next: '充值金币', refund: '当前仅供模拟测试，不收取真实款项；PayPal 正式收款将在接入后开启。'
}
export const billingText = locale => key => (locale.startsWith('zh') ? zh : en)[key] || key
export const money = (minor, currency = 'USD') => new Intl.NumberFormat('en-US', { style: 'currency', currency }).format(Number(minor) / 100)
