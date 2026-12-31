// 默认记录本站浏览与播放；来源参数由后端校验，注册和成交只由服务端业务产生。
const API=(import.meta.env.VITE_API_BASE||'').replace(/\/$/,'')
const url=new URL(location.href),trafficId=url.searchParams.get('traffic_id')||''
const keys=['campaign_id','campaign_name','adset_id','adset_name','ad_id','ad_name','utm_source','utm_medium','utm_campaign','utm_content','utm_term','fbclid','ttclid','gclid']
const campaign=Object.fromEntries(keys.filter(k=>url.searchParams.has(k)).map(k=>[k,url.searchParams.get(k)]))
// Capture at entry, before in-app navigation can rewrite the address.
export const shareAttribution = Object.freeze({ trafficId, source: campaign.utm_source || '' })
let started=false,csrf,ready=Promise.resolve(),active=false
const viewed=new Set()
const initialDrama = Number(url.searchParams.get('drama'))
const initialEpisode = Number(url.searchParams.get('episode') || 1)
export const qualityDrama = initialDrama
export const qualityLanding = !!trafficId && initialDrama > 0 && initialEpisode === 1
  && !['login','login_code','payment_order'].some(key => url.searchParams.has(key))
const startupStages = {}, startupReports = new Set()
const promptTimes = {}
let startupVisit = ''
async function boundedFetch(path,options){
  const abort=new AbortController(),timer=setTimeout(()=>abort.abort(),3000)
  try{return await fetch(path,{...options,signal:abort.signal})}finally{clearTimeout(timer)}
}
async function post(path,data={},retry=true,keepalive=false){
  if(!csrf){const r=await boundedFetch(API+'/api/auth/csrf',{credentials:'include'});csrf=(await r.json()).data?.token;if(!csrf)throw new Error('Tracking unavailable')}
  const r=await boundedFetch(API+path,{method:'POST',credentials:'include',keepalive:keepalive||path==='/api/traffic/checkout'||path==='/api/traffic/playback-startup',headers:{'Content-Type':'application/json','X-XSRF-TOKEN':csrf},body:JSON.stringify(data)})
  if(r.status===403&&retry){csrf=null;return post(path,data,false,keepalive)}
  if(!r.ok)throw new Error('Tracking unavailable')
  return(await r.json()).data
}
function start(){
  if(started)return ready
  started=true
  ready=post('/api/traffic/visit',{trafficId,params:campaign,...(qualityLanding ? {quality:true,landingDrama:initialDrama} : {})}).then(result=>{
    active=true
    if (trafficId && result?.attributed && result.visitId && initialDrama > 0 && initialEpisode > 0 && !startupVisit) {
      startupVisit = result.visitId
      notePlaybackStartup(initialDrama, initialEpisode, 'VISIT_ACK')
      setTimeout(() => {
        if (startupStages.PLAYING === undefined) reportPlaybackStartup(initialDrama, initialEpisode, 'SLOW')
      }, Math.max(0, 12000 - performance.now()))
    }
  }).catch(()=>{started=false;active=false})
  return ready
}
export function initializeTraffic(){return start()}

export function notePlaybackStartup(dramaId, episode, stage, at) {
  if (!trafficId || Number(dramaId) !== initialDrama || Number(episode) !== initialEpisode) return
  startupStages[stage] ??= at ?? Math.round(performance.now())
  if (stage === 'BLOCKED') reportPlaybackStartup(dramaId, episode, 'AUTOPLAY_BLOCKED')
}

// Keep the real PLAYING and BLOCKED metrics independent of the prompt. Retain
// only the first elapsed time per step, even on retries and visibility changes.
export function notePlaybackPrompt(dramaId, episode, step) {
  if (!qualityLanding || Number(dramaId) !== initialDrama || episode !== 1 ||
      startupStages.PLAYING != null || promptTimes[step] != null) return
  promptTimes[step] = Math.round(performance.now())
  // Keep episode two in the original visit's diagnostic-only envelope.
  // No stage here can establish a first-episode view or playback.
  if (step.startsWith('NEXT_')) {
    const group = ['NEXT_DIRECT', 'NEXT_WAIT'].includes(step) ? 'start'
      : step === 'NEXT_READY' && promptTimes.NEXT_WAIT != null ? 'ready'
      : ['NEXT_ERROR', 'NEXT_BLOCKED', 'NEXT_PAUSED'].includes(step) ? 'issue'
      : step === 'NEXT_LEFT' ? 'left' : step === 'NEXT_TAP' ? 'tap'
      : step === 'NEXT_PLAYING' ? 'playing' : step.startsWith('NEXT_VIEW_') ? 'view' : null
    if (group) Promise.resolve().then(() => reportPlaybackStartup(dramaId, 1, 'PROMPT', 'next-' + group))
    return
  }
  // A release can precede play() within the same handler. Wait until it has
  // returned before deciding whether a separate diagnostic is needed.
  if (step === 'TOUCH' || step === 'RELEASE' || step === 'CANCELLED') {
    const reportGesture = () => {
      if (promptTimes.TAP == null && promptTimes.SOUND == null && startupStages.PLAYING == null && promptTimes.NEXT_SELECTED == null) {
        reportPlaybackStartup(dramaId, episode, 'PROMPT', 'prompt-gesture')
      }
    }
    // Some embedded views deliver neither touchend nor pagehide. Keep this
    // bounded to the first gesture, even if the viewer touches repeatedly.
    if (step === 'TOUCH') setTimeout(reportGesture, 900)
    else Promise.resolve().then(reportGesture)
    return
  }
  // A WebView can close without pagehide. Send at most one snapshot for each
  // milestone and always let the gesture reach video.play() before networking.
  const group = step === 'VISIBLE' ? 'visible' : ['TAP', 'SOUND'].includes(step) ? 'action'
    : ['OBSCURED', 'REJECTED', 'INTERRUPTED', 'TIMEOUT'].includes(step) ? 'issue' : null
  if (group) Promise.resolve().then(() => reportPlaybackStartup(dramaId, episode, 'PROMPT', 'prompt-' + group))
}

export async function reportPlaybackStartup(dramaId, episode, outcome, key = outcome) {
  // 直达首集可能先于到访响应触发播放错误或自动播放拦截。仅诊断等候已有请求。
  if (trafficId && started && !active) await ready
  if (!startupVisit || Number(dramaId) !== initialDrama || Number(episode) !== initialEpisode
      || startupReports.has(key) || (startupReports.has('VIEW_RECORDED') && outcome !== 'QUALITY' && outcome !== 'MEDIA_ERROR')) return
  const elapsedMs = Math.round(performance.now())
  if (elapsedMs > 600000) return
  startupReports.add(key)
  void post('/api/traffic/playback-startup', {
    visitId: startupVisit, dramaId: initialDrama, episode: initialEpisode, outcome, elapsedMs, stages: { ...startupStages },
    ...(promptTimes.MOUNT != null ? { prompt: { ...promptTimes } } : {})
  }).catch(() => startupReports.delete(key))
}

export function flushQuality() {
  if (qualityLanding) void reportPlaybackStartup(initialDrama, initialEpisode, 'QUALITY')
}

export function reportPlaybackPageHidden() {
  reportPlaybackStartup(initialDrama, initialEpisode, 'PAGE_HIDDEN')
}

export async function trackView(dramaId, episode, swiped = false) {
  const key = dramaId + ':' + episode
  if (viewed.has(key)) return
  await start()
  if (!active || viewed.has(key)) return
  viewed.add(key)
  const reportStartup = startupStages.PLAYING !== undefined
  const reportNext = swiped && episode === 2 && promptTimes.NEXT_PLAYING != null
  try {
    const event = await post('/api/traffic/view', { dramaId, episode }, true, reportNext)
    if (reportNext) notePlaybackPrompt(dramaId, 1, event ? 'NEXT_VIEW_OK' : 'NEXT_VIEW_EMPTY')
    if (reportStartup) reportPlaybackStartup(dramaId, episode, event ? 'VIEW_RECORDED' : 'VIEW_EMPTY')
  } catch {
    viewed.delete(key)
    if (reportNext) notePlaybackPrompt(dramaId, 1, 'NEXT_VIEW_FAILED')
    if (reportStartup) reportPlaybackStartup(dramaId, episode, 'VIEW_FAILED')
  }
}

export async function trackLoginPopup() {
  const requestKey = crypto.randomUUID()
  for (let attempt = 0; attempt < 3; attempt++) {
    await start()
    if (!active) continue
    try {
      await post('/api/traffic/login-popup', { requestKey })
      return
    } catch {}
  }
}
// 每次真正展示使用独立编号；有限重试复用编号，后端去重，不阻塞购买界面。
export async function trackPaywall(kind,dramaId=0,episode=0){
  const requestKey=crypto.randomUUID()
  for(let attempt=0;attempt<3;attempt++){
    await start()
    if(!active)continue
    try{return await post('/api/traffic/paywall',{kind,requestKey,dramaId,episode})}catch{}
  }
}

// A purchase click entering checkout creates intent. Network retries reuse its key.
export async function trackCheckout(orderId,requestKey){
  for(let attempt=0;attempt<3;attempt++){
    await start()
    if(!active)continue
    try{await post('/api/traffic/checkout',{orderId,requestKey});return true}catch{}
  }
  return false
}
