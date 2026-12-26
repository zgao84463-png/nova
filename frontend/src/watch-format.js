import { adminDate } from './admin-time.js'

export const watchStates = {
  PLAYING: '播放中', PAUSED: '已暂停', INTERRUPTED: '未收到退出信号', CLOSE: '关闭播放器', EPISODE_CHANGE: '切换分集',
  DRAMA_CHANGE: '切换短剧', ENDED: '播放结束', PAGE_LEAVE: '离开页面', BACKGROUND: '切到后台', LOGOUT: '退出登录',
  IDENTITY_CHANGE: '登录切换账户', RELOAD: '重新加载片源', ERROR: '播放错误',
}
export function watchTime(value) {
  const seconds = Math.max(0, Math.round(Number(value) || 0)), hours = Math.floor(seconds / 3600)
  return (hours ? hours + ':' : '') + String(Math.floor(seconds / 60) % 60).padStart(2, '0') + ':' + String(seconds % 60).padStart(2, '0')
}
export const watchDate = adminDate
export const watchPercent = (value, total) => Number(total) > 0 ? (Number(value || 0) / Number(total) * 100).toFixed(1) + '%' : '—'
