import { isDemoAdmin } from './admin-routing.js'
import { reportClientError,installClientErrorHandlers } from './client-errors.js'
import { createApp } from 'vue'
import { legalKeyForPath } from './legal-routes.js'
import { isFirstEpisodeLanding, warmHls } from './hls-loader.js'
import './style.css'
import { startHomeRequest } from './home-bootstrap.js'

const disputePortal = location.pathname === '/disputes'
document.body.classList.toggle('public-site', !(disputePortal || isDemoAdmin() || location.pathname.startsWith('/admin')))

// 每种入口只下载所需页面，前台不再加载管理员工作台。
if (!disputePortal) installClientErrorHandlers()
async function mountSite() {
  const admin = isDemoAdmin() || location.pathname.startsWith('/admin')
  const legal = legalKeyForPath(location.pathname)
  // Keep each lazy entry as a separate import expression. Vite's preload map
  // otherwise associates the admin entry with the public App CSS, leaving the
  // admin workspace unstyled in production.
  let pageRequest
  if (disputePortal) {
    document.title = 'Dispute review'
    const robots=document.createElement('meta')
    robots.name='robots';robots.content='noindex,nofollow,noarchive'
    document.head.appendChild(robots)
    document.documentElement.lang = 'en'
    pageRequest = import('./DisputeReview.vue')
  } else if (admin) pageRequest = import('./AdminApp.vue')
  else if (legal) pageRequest = import('./LegalPage.vue')
  else {
    if (!document.prerendering) startHomeRequest(location, import.meta.env.VITE_API_BASE)
    pageRequest = import('./App.vue')
  }
  // 直达首集时让解码库与前台组件并行加载。原生 HLS 仅预连接 CDN。
  if (!admin && !disputePortal && !legal && isFirstEpisodeLanding(new URLSearchParams(location.search))) warmHls()
  const page = await pageRequest
  const app=createApp(page.default)
  app.config.errorHandler=(error,instance,info)=>{void reportClientError(error,'Vue '+info)}
  app.mount('#app')
}
mountSite().catch(error => {
  void reportClientError(error,'Page loading')
  document.getElementById('app').innerHTML = '<p style="padding:24px">Unable to load the page. Please refresh and try again.</p>'
})
