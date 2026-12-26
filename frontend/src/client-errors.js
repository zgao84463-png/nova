import { isDemoAdmin } from './admin-routing.js'
// 捕获 Vue、异步加载及浏览器未处理异常。只传错误文本，不采集请求体、Cookie 或完整 URL。
let sent=0,reporting=false
export async function reportClientError(error,context='Browser') {
  if(isDemoAdmin()||reporting||sent>=10)return
  reporting=true;sent++
  try {
    const csrf=await fetch('/api/auth/csrf',{credentials:'include'}).then(r=>r.json())
    await fetch('/api/client-errors',{method:'POST',credentials:'include',headers:{'Content-Type':'application/json','X-XSRF-TOKEN':csrf.data?.token||''},body:JSON.stringify({message:(context+': '+String(error?.message||error||'Unknown runtime error')).slice(0,1900),stack:String(error?.stack||'').slice(0,7900)})})
  } catch { /* 日志上报失败不触发重复上报，也不影响用户操作。 */ }
  finally {reporting=false}
}
export function installClientErrorHandlers(){window.addEventListener('error',e=>{if(e.error)void reportClientError(e.error)});window.addEventListener('unhandledrejection',e=>void reportClientError(e.reason,'Unhandled promise'))}
