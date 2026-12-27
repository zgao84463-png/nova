import { adminApiPath, isDemoAdmin, adminSiteHeaders } from './admin-routing.js'
// 文件顺序与分配集数保持不变，只控制同时进行的请求数。
export async function runUploadPool(items, concurrency, work, stopped = () => false) {
  const requested = Number(concurrency)
  const limit = Number.isFinite(requested) ? Math.max(1, Math.min(4, Math.floor(requested))) : 3
  let next = 0
  async function worker() {
    while (!stopped() && next < items.length) {
      const item = items[next++]
      await work(item)
    }
  }
  await Promise.all(Array.from({ length: Math.min(limit, items.length) }, worker))
}

// 0～95% 表示浏览器发送文件，只有服务端确认 R2 保存成功后才显示 100%。
export function uploadProgress(items) {
  if (!items.length) return 0
  const size = items.reduce((sum, item) => sum + item.file.size, 0)
  if (!size) return 0
  const percent = Math.round(items.reduce((sum, item) => sum + item.file.size * item.progress, 0) / size)
  return Math.min(items.every(item => item.status === 'done') ? 100 : 99, percent)
}

export function sendVideoFile(endpoint, form, item, token, activeRequests, expectedSite = '') {
  const headers = adminSiteHeaders()
  if (expectedSite && headers['X-Nova-Site'] !== expectedSite)
    return Promise.reject(new Error('站点已变化，已阻止上传。请回到原站点核对本批次。'))
  if (isDemoAdmin()) return Promise.reject(new Error('演示后台不支持上传视频'))
  const apiBase = (import.meta.env?.VITE_API_BASE || '').replace(/\/$/, '')
  return new Promise((resolve, reject) => {
    const xhr = new XMLHttpRequest(); activeRequests.add(xhr)
    const fail = (message, status) => { const error = new Error(message); error.status = status; reject(error) }
    xhr.open('POST', apiBase + adminApiPath(endpoint))
    xhr.withCredentials = true; xhr.timeout = 30 * 60 * 1000
    xhr.setRequestHeader('X-XSRF-TOKEN', token)
    for (const [name, value] of Object.entries(headers)) xhr.setRequestHeader(name, value)
    xhr.upload.onprogress = event => {
      if (!event.lengthComputable) return
      item.progress = Math.min(95, Math.floor(event.loaded / event.total * 95))
      item.status = event.loaded >= event.total ? 'saving' : 'uploading'
    }
    xhr.onload = () => {
      let body = {}; try { body = JSON.parse(xhr.responseText) } catch { }
      if (xhr.status >= 200 && xhr.status < 300 && body.code === 0) resolve(body.data)
      else fail(body.msg || body.message || `上传失败 (${xhr.status})`, xhr.status)
    }
    xhr.onerror = () => fail('网络连接失败，可重新提交未完成文件')
    xhr.ontimeout = () => fail('上传超时，请刷新列表确认保存状态后重试')
    xhr.onabort = () => fail('上传已中断')
    xhr.onloadend = () => activeRequests.delete(xhr)
    try { xhr.send(form) } catch (e) { activeRequests.delete(xhr); reject(e) }
  })
}

export function renumberFiles(items, start) {
  items.forEach((item, i) => {
    item.number = Number(start) + i
    item.manualNumber = false
    if (!item.manualTitle) item.title = '第 ' + item.number + ' 集'
  })
}
export function appendFiles(current, incoming, start) {
  const next = current.reduce((n,item) => Math.max(n, Number(item.number) + 1 || n), Number(start) || 1)
  const added = incoming.map(file => ({ file, progress:0, status:'ready', failure:'', manualTitle:false }))
  renumberFiles(added, next)
  return current.concat(added)
}
export function uploadConflictNote(drama, files) {
  return '确认替换《' + drama.title + '》(#' + drama.id + ') 的以下片源？' +
    files.map(item => '第 ' + item.number + ' 集（' + item.file.name + '）').join('、') +
    '。新 HLS 全部处理成功后才切换片源。'
}
