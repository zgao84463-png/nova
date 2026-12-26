<script setup>
import { RefreshCw, ShieldCheck } from '@lucide/vue'
import { useAdminConfirm } from './admin-confirm.js'
const askAdmin = useAdminConfirm()
import { ref, computed, onMounted, onBeforeUnmount } from 'vue'
import { label, price, isOpen, guidance } from './dispute-review.js'
import DisputeGuide from './DisputeGuide.vue'
import AdminDateRange from './AdminDateRange.vue'

const props=defineProps({admin:Boolean,api:Function})
const zh=props.admin, t=(en,cn)=>zh?cn:en
const brand=location.hostname.includes('glowsshort')?'GLOWS':'NOVA'
const base=props.admin?'/api/admin/disputes':'/api/disputes'
const ready=ref(props.admin), checking=ref(!props.admin), busy=ref(false), error=ref('')
const username=ref(''), password=ref(''), report=ref(null), account=ref({}), selected=ref(null), dialog=ref(null)
const page=ref(1), blank=()=>({q:'',status:'',brand:'',site:'',case_type:'',reason:'',from:'',to:''}), filters=ref(blank())
const pages=computed(()=>Math.max(1,Math.ceil((report.value?.summary?.total||0)/20)))
const fmt=x=>label(x,zh)
const when=x=>x?new Date((Number(x)-25200)*1000).toISOString().slice(0,16).replace('T',' '):'—'
const metricLabels=[['total','Disputes','争议总数'],['actionCount','Needs response','待回应'],['pendingCount','Under review','审核中'],['preventedCount','Prevented','已阻止拒付']]
const timeline=computed(()=>{
  const d=selected.value
  if(!d)return []
  const events=[
    [d.facts.paymentAt,t('Charge created','创建扣款')],
    [d.service?.paid,t('Payment recorded','站内付款入账')],
    [d.service?.activity?.first_view,t('First recorded playback after payment','付款后首次观看')],
    [d.created,t('Dispute opened','发起争议')],
    ...(d.facts.movements||[]).map(x=>[x.at,x.kind==='withdrawn'?t('Dispute funds withdrawn','争议款项扣除'):t('Dispute funds reinstated','争议款项返还')]),
    ...d.history.map(x=>[x.observed,t('Observed','同步记录')+' · '+fmt(x.status)+' · '+x.submissions+' '+t('submissions','次提交')])
  ]
  return events.filter(e=>e[0]).sort((a,b)=>a[0]-b[0])
})
const pending = computed(()=>selected.value&&isOpen(selected.value.status))
let generation=0, timer, expiryTimer, alive=true
function clear(){
  ++generation;dialog.value?.close();selected.value=null;report.value=null;password.value='';filters.value=blank();ready.value=false;page.value=1
  clearTimeout(timer);clearTimeout(expiryTimer)
}
async function request(path,body){
  if (props.admin) return props.api(base+path,body?{method:'POST',headers:{'Content-Type':'application/json'},body:JSON.stringify(body)}:{})
  const opts={cache:'no-store',credentials:'same-origin'}
  if(body){
    const token=(await (await fetch('/api/auth/csrf',opts)).json()).data?.token
    if (!token) throw new Error('Please reload this page.')
    Object.assign(opts,{method:'POST',headers:{'X-XSRF-TOKEN':token,'Content-Type':'application/json'},body:JSON.stringify(body)})
  }
  const res=await fetch(base+path,opts)
  if(res.status===401||res.status===403){
    clear()
    throw new Error(path==='/login'?'Incorrect or expired sign-in details.':'Sign in to review cases.')
  }
  if(res.status===429)throw new Error('Too many requests. Please wait before retrying.')
  if(!res.ok)throw new Error('The review service is unavailable. Please try again.')
  const result=await res.json()
  if(result.code!==0)throw new Error('Unable to retrieve this record.')
  return result.data
}
async function load(n=1,quiet=false){
  const id=++generation;busy.value=true;error.value='';clearTimeout(timer)
  try{
    const query=new URLSearchParams({page:n})
    for(const [key,val] of Object.entries(filters.value))if(val)query.set(key,val.trim())
    const result=await request('/cases?'+query)
    if(!alive||id!==generation)return
    report.value=result;page.value=n;ready.value=true
    if(result.syncing&&props.admin)timer=setTimeout(()=>load(n),5000)
  }catch(e){if(!quiet||ready.value)error.value=e.message}
  finally{checking.value=false;busy.value=false}
}
async function login(){
  if(busy.value)return
  error.value='';busy.value=true
  try{await request('/login',{username:username.value.trim(),password:password.value});await load();armExpiry()}
  catch(e){error.value=e.message}finally{busy.value=false;password.value=''}
}
function armExpiry(){clearTimeout(expiryTimer);expiryTimer=setTimeout(clear,3600000)}
async function logout(){
  try{await request('/logout',{})}catch(e){error.value=e.message}finally{clear()}
}
async function show(row){
  busy.value=true;error.value=''
  const id=generation
  try{
    const record=await request('/cases/'+row.case_key)
    if(alive&&id===generation){selected.value=record;dialog.value.showModal()}
  }catch(e){error.value=e.message}finally{busy.value=false}
}
async function adminAction(action){
  if(!props.admin||busy.value)return
  if(action!=='sync'&&!(await askAdmin(action==='rotate'?'生成一个有效期 30 天的只读审核密码？旧密码和旧会话将立即失效。':'停用审核账号并注销全部审核会话？', action === 'rotate' ? '生成新密码' : '停用账号', true)))return
  busy.value=true;error.value=''
  try{
    if(action==='sync'){
      const result=await request('/sync',{});await load()
      if(!result.started&&!report.value?.syncing)error.value='同步未启动，请检查正式环境配置或等待一分钟后重试。'
    }else account.value=await request('/access/'+action,{})
  }catch(e){error.value=e.message}finally{busy.value=false}
}
const portal=location.origin+'/disputes'
function onHide(){if(!props.admin)clear()}
onMounted(async()=>{
  if(!props.admin){window.addEventListener('pagehide',onHide);armExpiry()}
  await load(1,!props.admin)
  if(props.admin)try{account.value=await request('/access')}catch(e){error.value=e.message}
})
onBeforeUnmount(()=>{alive=false;clearTimeout(timer);clearTimeout(expiryTimer);window.removeEventListener('pagehide',onHide)})
</script>
<template>
<div class="dr" :class="{portal:!admin}">
  <div v-if="checking" class="dr-center">Checking access…</div>
  <div v-else-if="!ready" class="dr-center">
    <form class="dr-login" @submit.prevent="login">
      <div class="dr-logo"><span>✓</span>{{ brand }} <i></i> Payments</div>
      <h1>Dispute review</h1>
      <p>Sign in to review dispute handling procedures and evidence requirements.</p>
      <label>Username<input v-model="username" autocomplete="username" required maxlength="80" autocapitalize="none" spellcheck="false"></label>
      <label>Password<input v-model="password" type="password" autocomplete="current-password" required maxlength="72"></label>
      <p v-if="error" role="alert" class="dr-error">{{ error }}</p>
      <button class="dr-main" :disabled="busy">{{ busy?'Signing in…':'Sign in' }}</button>
      <small>Restricted access · Read only</small>
    </form>
  </div>
  <div v-else class="dr-body">
    <div v-if="!admin" class="dr-bar"><div class="dr-logo"><span>✓</span>{{ brand }} <i></i> Payments</div><div class="dr-row"><small>Read only</small><button @click="logout">Sign out</button></div></div>
    <section v-if="admin" class="dr-box dr-access">
      <div class="dr-row"><b>只读审核账号</b><span class="tag" :class="{good:account.enabled}">{{ account.enabled?'已启用':'未启用' }}</span>
        <a :href="portal" target="_blank" rel="noopener noreferrer">{{ portal }} ↗</a>
      </div>
      <p>{{ report?.informationOnly ? '当前仅展示处理流程、卡组织预处理和证据要求。未导入真实案件。' : '审核员仅可查看两个站点所有正式收款账户的脱敏争议及相关履约记录。' }}没有其他业务数据、证据提交或资金操作权限。</p>
      <div class="dr-row"><span>用户名 <b>{{ account.username }}</b></span><span v-if="account.enabled">到期 {{ when(account.expires) }}（UTC−7）</span>
        <button :disabled="busy" @click="adminAction('rotate')">{{ account.enabled?'重置密码':'开通专用账号' }}</button>
        <button v-if="account.enabled" :disabled="busy" @click="adminAction('disable')">停用</button></div>
      <div class="dr-secret" v-if="account.password">密码仅本次显示 <code>{{ account.password }}</code> <button @click="account.password=''">已保存，隐藏</button></div>
    </section>
    <template v-if="report?.informationOnly">
      <p v-if="error" role="alert" class="dr-error">{{ error }}</p>
      <DisputeGuide :admin="admin" :brand="brand" />
    </template>
    <template v-else>
    <div class="dr-header">
      <div><h1><ShieldCheck v-if="admin" :size="20" />{{ t('Dispute review','争议查询') }}</h1><p>{{ t('All live accounts · UTC−7','全部正式账户 · UTC−7') }} · {{ t('Oldest account refresh','各账户最近刷新中最早时间') }} {{ when(report?.synced) }}</p></div>
      <div class="dr-row"><button :disabled="busy" @click="load(page)"><RefreshCw v-if="admin" :size="14"/>{{ t('Refresh','刷新') }}</button>
        <button v-if="admin" class="dr-main" :disabled="busy||report?.syncing" @click="adminAction('sync')">{{ report?.syncing?'同步中…':'同步 Stripe' }}</button>
      </div>
    </div>
    <p v-if="error" role="alert" class="dr-error">{{ error }}</p>
    <div v-if="report">
      <p v-if="report.syncing||!report.complete" class="dr-alert">{{ report.syncing?t('Updating records. Results may be incomplete.','正在同步，结果可能不完整。'):t('Showing saved records. Automatic updates are incomplete. Check the last sync time with the merchant.','显示已保存的记录。部分账户无法自动同步，请检查 Stripe 争议读取权限。') }} {{ admin?report.syncError:'' }}</p>
      <div v-if="admin" class="dr-row dr-sources"><span v-for="(p,i) in report.accounts" :key="i">{{ p.name }} · {{ p.problem||p.records_seen+' 条' }} · {{ when(p.last_success) }}</span></div>
      <div class="dr-stats"><div v-for="m in metricLabels" :key="m[0]" class="dr-box"><span>{{ m[zh?2:1] }}</span><strong>{{ report.summary[m[0]] }}</strong></div></div>
      <div class="dr-box dr-tablebox">
        <form class="dr-filters" @submit.prevent="load(1)">
          <input v-model="filters.q" :placeholder="t('Dispute ID or reason','争议号 / 订单号 / PI / 扣款号 / 发票号')" :aria-label="t('Search disputes','搜索争议')" maxlength="128">
          <select v-model="filters.status" aria-label="Status" @change="load(1)"><option value="">{{ t('All statuses','全部状态') }}</option><option value="action">{{ t('Response required','全部待回应') }}</option><option v-for="s in report.status" :key="s" :value="s">{{ fmt(s) }}</option></select>
          <select v-model="filters.brand" aria-label="Card brand" @change="load(1)"><option value="">{{ t('All brands','全部卡品牌') }}</option><option v-for="s in report.brand" :key="s" :value="s">{{ fmt(s) }}</option></select>
          <select v-model="filters.case_type" aria-label="Case type" @change="load(1)"><option value="">{{ t('All case types','全部案件类型') }}</option><option v-for="s in report.case_type" :key="s" :value="s">{{ fmt(s) }}</option></select>
          <select v-model="filters.reason" aria-label="Reason" @change="load(1)"><option value="">{{ t('All reasons','全部原因') }}</option><option v-for="s in report.reason" :key="s" :value="s">{{ fmt(s) }}</option></select>
          <select v-model="filters.site" aria-label="Site" @change="load(1)"><option value="">{{ t('All sites','全部站点') }}</option><option value="unknown">{{ t('Unmatched','未匹配') }}</option><option v-for="s in report.site" :key="s" :value="s">{{ s }}</option></select>
          <AdminDateRange v-if="admin" v-model:from="filters.from" v-model:to="filters.to" optional label="争议创建时间" @change="load(1)"/>
          <button class="dr-main" :disabled="busy">{{ t('Search','查询') }}</button>
          <button type="button" @click="filters=blank();load(1)">{{ t('Reset','重置') }}</button>
        </form>
        <div class="dr-scroll">
          <table><thead><tr><th>{{ t('Dispute','争议编号') }}</th><th>{{ t('Opened','创建时间') }}</th><th>{{ t('Reason','原因') }}</th><th>{{ t('Amount','争议金额') }}</th><th>{{ t('Status','状态') }}</th><th>{{ t('Response due','回应截止') }}</th><th></th></tr></thead>
            <tbody><tr v-for="row in report.items" :key="row.case_key">
              <td><b>{{ row.reference }}</b><small>{{ row.site||t('Unmatched','未匹配') }}</small></td><td>{{ when(row.created) }}</td>
              <td>{{ fmt(row.reason) }}<small>{{ fmt(row.brand) }} · {{ fmt(row.case_type) }}</small></td><td>{{ price(row.amount,row.currency) }}</td>
              <td><span class="tag" :class="{warn:isOpen(row.status),good:['won','prevented'].includes(row.status)}">{{ fmt(row.status) }}</span></td>
              <td>{{ isOpen(row.status)?when(row.due):'—' }}</td><td><button :disabled="busy" @click="show(row)">{{ t('Review','查看详情') }}</button></td>
            </tr></tbody></table>
        </div>
        <p class="dr-empty" v-if="!report.items.length">{{ report.complete?t('No disputes match these filters.','暂无符合条件的争议。'):t('No records available yet.','尚无可显示的记录。') }}</p>
        <div class="dr-page"><small>{{ report.summary.total }} {{ t('records','条') }}</small><button :disabled="busy||page<=1" @click="load(page-1)">‹ {{ t('Previous','上一页') }}</button><b>{{ page }} / {{ pages }}</b><button :disabled="busy||page>=pages" @click="load(page+1)">{{ t('Next','下一页') }} ›</button></div>
      </div>
    </div>
    <section class="dr-box dr-policy">
      <h2>{{ t('How disputes are handled','争议处理流程') }}</h2>
      <ol>
        <li><b>{{ t('Identify the case','确认案件') }}</b><p>{{ t('Check the payment, reason code, response deadline and current Stripe status. A prevented case is not an open chargeback.','核实原付款、原因码、截止时间与 Stripe 状态。已阻止的争议不用按待处理拒付操作。') }}</p></li>
        <li><b>{{ t('Verify the records','核对资料') }}</b><p>{{ t('Compare the receipt, entitlement, usage, refund history and customer communications. Account activity alone does not prove authorization.','核对收据、权益、使用记录、退款和客服沟通。账户使用记录不能单独证明持卡人授权。') }}</p></li>
        <li><b>{{ t('Respond in Stripe','在 Stripe 处理') }}</b><p>{{ t('An authorized merchant reviews the evidence and decides whether to accept or challenge in Stripe before the deadline. This portal cannot submit evidence or issue refunds.','商户授权人员核对证据后，在截止前通过 Stripe 选择接受或申诉。本页不提交证据或退款。') }}</p></li>
      </ol>
      <small>{{ t('Visa / Verifi and Mastercard / Ethoca can resolve eligible cases before a chargeback. Availability depends on the Stripe account. The program is not inferred from the card brand.','Visa / Verifi 与 Mastercard / Ethoca 可按账户设置预处理符合条件的争议。卡品牌不代表已开通，实际结果以 Stripe 为准。') }}</small>
    </section>
    <dialog ref="dialog" class="dr-detail" aria-labelledby="case-title" @close="selected=null">
      <template v-if="selected">
        <div class="dr-bar"><div><small>{{ t('DISPUTE RECORD','争议记录') }}</small><h2 id="case-title">{{ selected.reference }}</h2></div><button @click="dialog.close()">{{ t('Close','关闭') }} ×</button></div>
        <div class="dr-row"><strong>{{ price(selected.amount,selected.currency) }}</strong><span class="tag" :class="{warn:pending}">{{ fmt(selected.status) }}</span>{{ fmt(selected.reason) }} · {{ fmt(selected.brand) }} · {{ fmt(selected.case_type) }}</div>
        <p v-if="pending" class="dr-alert">{{ t('Response due','回应截止') }} {{ when(selected.due) }} UTC−7 {{ selected.facts.pastDue?t('· Past due','· 已截止'):'' }}</p>
        <dl><dt>{{ t('Last verified','最近核实') }}</dt><dd>{{ when(selected.seen) }}</dd><dt>{{ t('Site','站点') }}</dt><dd>{{ selected.site||t('Unmatched','未匹配') }}</dd>
          <dt>{{ t('Network / reason code','卡组织 / 原因码') }}</dt><dd>{{ fmt(selected.facts.network) }} · {{ selected.facts.networkReason||'—' }}</dd>
          <dt>{{ t('Original charge','原扣款') }}</dt><dd>{{ price(selected.facts.originalAmount,selected.facts.originalCurrency) }}</dd>
          <dt>{{ t('Refunded on charge','原扣款已退款') }}</dt><dd>{{ price(selected.facts.refunded,selected.facts.originalCurrency) }}</dd>
          <dt>3D Secure</dt><dd>{{ fmt(selected.facts.threeDS) }}</dd>
          <dt>{{ t('Evidence on file','已留存证据') }}</dt><dd>{{ selected.facts.hasEvidence?t('Yes','是'):t('No','否') }} · {{ selected.facts.submitted }} {{ t('submissions','次提交') }}</dd>
          <template v-if="selected.facts.documents?.length"><dt>{{ t('Evidence fields present','已有材料项目') }}</dt><dd>{{ selected.facts.documents.map(fmt).join(' · ') }}</dd></template>
          <template v-if="admin"><dt>站内订单</dt><dd>{{ selected.order_id||'未匹配' }}</dd><dt>Stripe 扣款 / 支付 / 发票</dt><dd>{{ [selected.charge_id,selected.payment_intent,selected.invoice_id].filter(Boolean).join(' · ')||'—' }}</dd></template>
        </dl>
        <h3>{{ t('Digital service records','数字服务履约记录') }}</h3>
        <dl v-if="selected.service">
          <dt>{{ t('Product','商品') }}</dt><dd>{{ selected.service.kind==='COINS'?t('Coin package','金币套餐'):t('Time pass','限时会员') }} · {{ fmt(selected.service.charge_type) }}</dd>
          <dt>{{ t('Order status','订单状态') }}</dt><dd>{{ fmt(selected.service.status) }}</dd>
          <dt v-if="selected.service.kind==='COINS'">{{ t('Coins credited','已入账金币') }}</dt><dd v-if="selected.service.kind==='COINS'">{{ selected.service.credited??'—' }}</dd>
          <dt v-else>{{ t('Plan duration','套餐时长') }}</dt><dd v-if="selected.service.kind!=='COINS'">{{ selected.service.duration_hours }} h</dd>
          <template v-if="selected.service.period_end"><dt>{{ t('Invoice period end','发票周期结束') }}</dt><dd>{{ when(selected.service.period_end) }}</dd></template>
          <template v-if="selected.service.activity">
            <dt>{{ t('Playback sessions after payment','付款后观看记录') }}</dt><dd>{{ selected.service.activity.sessions }} · {{ Math.round(selected.service.activity.seconds) }} s</dd>
            <dt>{{ t('Activity checked through','使用记录统计至') }}</dt><dd>{{ when(selected.service.activityThrough) }}</dd>
          </template>
        </dl>
        <p v-else>{{ t('No verified local order match. The dispute remains listed.','暂未匹配到可核实的站内订单，争议仍保留在清单中。') }}</p>
        <h3>{{ t('Case timeline','处理时间线') }} · UTC−7</h3>
        <ol class="dr-timeline">
          <li v-for="(event,i) in timeline" :key="i"><time>{{ when(event[0]) }}</time>{{ event[1] }}</li>
        </ol>
        <small>{{ t('Observed times show when the status was first seen here. Earlier changes may not be available. A dash means no verified record.','同步记录时间为本站首次观察到该状态的时间，早期变更可能缺失。破折号表示没有可核实的记录。') }}</small>
        <h3>{{ t('Evidence to check','资料核对要点') }}</h3><p>{{ guidance(selected.reason,zh) }}</p>
        <p v-if="!pending">{{ t('This status has no open response request. Check Stripe before taking further action.','此状态无待回应请求。进一步处理前先核对 Stripe。') }}</p>
        <a v-if="admin" :href="'https://dashboard.stripe.com/disputes/'+encodeURIComponent(selected.reference)" target="_blank" rel="noopener noreferrer">在 Stripe 查看争议 ↗</a>
      </template>
    </dialog>
    </template>
  </div>
</div>
</template>
<style scoped>
.dr{--ink:var(--night-ink,#18243c);--muted:var(--night-text,#536580);--hair:var(--night-line,#dce4ef);--accent:#354bc0;--bg:var(--night-raised,#f5f7fc);font:14px/1.55 "Segoe UI",Arial,"Microsoft YaHei",sans-serif;letter-spacing:0;color:var(--ink);min-width:0;overflow-wrap:anywhere;text-align:left;color-scheme:light}
.dr.portal{min-height:100dvh;background:var(--bg)}
.dr h1,.dr h2,.dr h3,.dr p,.dr ol,.dr dl,.dr dd{margin:0;color:inherit;letter-spacing:normal;font-family:inherit}
.dr h1{font-size:29px;letter-spacing:-.7px;line-height:1.25;font-weight:700}
.dr h2{font-size:19px}.dr h3{margin:21px 0 8px;font-size:15px}
.dr p{font-size:14px;line-height:1.6;color:var(--muted);margin:6px 0}
.dr small{display:block;font-size:12px;color:var(--muted);line-height:1.6}
.dr button,.dr input,.dr select{font:inherit;line-height:1.3;background:var(--night-surface,white);border:1px solid var(--night-edge,#cfd8e6);box-shadow:0 1px 2px #101c3808;color:var(--ink);padding:9px 12px;min-height:39px;min-width:0;border-radius:8px;max-width:100%;width:auto}
.dr input::placeholder{color:var(--night-muted,#73809a)}.dr button{font-weight:600;white-space:nowrap;cursor:pointer}
.dr button:hover{border-color:var(--accent);color:var(--accent)}.dr button:disabled{opacity:.5;cursor:default}
.dr button.dr-main{background:var(--accent);color:white;border-color:var(--accent)}.dr button.dr-main:hover{background:#293d9e}
.dr :focus-visible{outline:3px solid var(--night-info-border,#9bacff);outline-offset:2px}.dr a{color:var(--accent);text-decoration:underline}
.dr-center{min-height:100dvh;display:grid;place-items:center;padding:20px;background:radial-gradient(ellipse at 50% 10%,var(--night-info-soft,#e2e8ff),transparent 68%),var(--night-raised,#f6f8fc)}
.dr-login{display:grid;gap:18px;width:min(422px,100%);border-radius:20px;padding:38px 36px 28px;border:1px solid var(--hair);background:var(--night-surface,white);box-shadow:0 20px 70px #16265a12}
.dr-login .dr-logo{margin-bottom:9px}.dr-login p{margin:-9px 0 4px}.dr-login label{display:grid;gap:7px;font-size:13px;font-weight:600}.dr-login input{width:100%;min-height:45px;font-size:16px}.dr-login button{min-height:46px}.dr-login small{text-align:center}
.dr-logo,.dr-bar,.dr-header,.dr-row,.dr-filters,.dr-page{display:flex;flex-wrap:wrap;align-items:center;gap:10px}
.dr-logo{font-size:16px;font-weight:650}.dr-logo span{display:grid;place-items:center;border-radius:10px;width:34px;height:34px;font-size:21px;background:#354bc0;color:white}.dr-logo i{height:15px;width:1px;background:var(--night-info-soft,#c0cada)}
.dr-body{min-width:0}.portal .dr-body{max-width:1360px;margin:0 auto;padding:0 36px 48px}
.dr-bar,.dr-header{justify-content:space-between}.dr-bar{padding:17px 0;border-bottom:1px solid var(--hair)}.dr-header{padding:24px 0 15px}.dr-row{gap:13px}
.dr-box{border-radius:14px;border:1px solid var(--hair);background:var(--night-surface,#fff);box-shadow:0 3px 6px #12204403}
.dr-stats{display:grid;grid-template-columns:repeat(4,minmax(0,1fr));gap:14px;margin:4px 0 18px}
.dr-stats>div{padding:17px 20px;display:grid;gap:6px;color:var(--muted)}.dr-stats strong{font-size:28px;color:var(--ink);line-height:1.25;font-variant-numeric:tabular-nums}.dr-stats>div:nth-child(2) strong{color:var(--night-warning,#a65212)}.dr-stats>div:last-child strong{color:var(--night-success,#117461)}
.dr-filters{padding:16px}.dr-filters input{flex:2 1 215px}.dr-filters select{flex:1 1 124px;max-width:230px}.dr-scroll{overflow:auto}
.dr table{border-collapse:collapse;text-align:left;width:100%;min-width:840px;font-size:13px;line-height:1.5;table-layout:auto}
.dr th,.dr td{background:var(--night-surface,white);padding:14px 15px;border:0;border-block:1px solid var(--hair);white-space:nowrap;position:static;color:inherit;text-align:left}
.dr th{background:var(--night-raised,#f7f9fc);color:var(--muted);font-size:12px;font-weight:600}.dr td small{margin-top:3px}.dr td button{min-height:32px;padding:6px 10px;color:var(--accent)}
.dr .tag{display:inline-block;font-size:12px;border-radius:6px;color:var(--night-info,#394ea2);background:var(--night-info-soft,#edf1ff);padding:4px 9px;font-weight:600}
.dr .tag.good{color:var(--night-success,#116357);background:var(--night-subtle,#e1f6ee)}.dr .tag.warn{color:var(--night-warning,#91420b);background:var(--night-warning-soft,#ffeed9)}
.dr-page{justify-content:flex-end;padding:14px 16px;font-size:13px}.dr-page small{margin-right:auto}
.dr .dr-empty{text-align:center;padding:35px 12px}.dr-policy,.dr-access{padding:21px;margin-top:18px}.dr-policy ol{display:grid;grid-template-columns:repeat(3,1fr);gap:30px;padding:16px 0 10px 18px}.dr-policy li{padding-left:4px}.dr-policy li::marker{color:var(--accent);font-weight:700}
.dr .dr-error,.dr .dr-alert,.dr-secret{padding:10px 14px;border-radius:8px;background:var(--night-warning-soft,#fff1d9);color:var(--night-warning,#804802);margin:9px 0}
.dr .dr-error{background:var(--night-danger-soft,#ffeded);color:var(--night-danger,#a02424)}.dr-secret code{user-select:all;font-size:15px}.dr-sources{color:var(--muted);font-size:12px;margin:4px 0 12px}
.dr-detail{position:fixed;inset:0;margin:auto;box-sizing:border-box;max-width:95vw;width:690px;max-height:90dvh;overflow:auto;padding:0 24px 26px;border:0;border-radius:16px;color:var(--ink);background:var(--night-surface,white);box-shadow:0 30px 90px #09133236}
.dr-detail::backdrop{background:#0e183877}.dr-detail .dr-bar{position:sticky;top:0;background:var(--night-surface,white);z-index:1;margin-bottom:14px}.dr-detail .dr-row strong{font-size:20px}
.dr-detail dl{display:grid;grid-template-columns:minmax(115px,40%) 1fr;gap:7px 12px;padding:13px 15px;background:var(--night-raised,#f5f8fc);border-radius:10px;margin:12px 0;font-size:13px}.dr-detail dt,.dr-timeline time{color:var(--muted)}.dr-detail dd{font-weight:600}
.dr-timeline{list-style:none;padding:0 0 0 14px;border-left:2px solid var(--night-edge,#bdcaff)}.dr-timeline li{padding:5px 0;position:relative}.dr-timeline li:before{content:'';width:8px;height:8px;background:#556ad7;position:absolute;left:-19px;top:12px;border-radius:50%}.dr-timeline time{padding-right:13px;font-size:13px;font-variant-numeric:tabular-nums}
.dr-detail small{margin:8px 0}.dr-detail a{display:inline-block;margin-top:12px}
@media(max-width:820px){.portal .dr-body{padding:0 14px 26px}.dr-stats{grid-template-columns:1fr 1fr;gap:9px}.dr-stats>div{padding:12px}.dr-policy ol{grid-template-columns:1fr;gap:10px}.dr-filters input{flex-basis:100%}.dr h1{font-size:24px}.dr-login{padding:26px 22px}.dr-detail{padding:0 14px 20px}.dr-bar .dr-row small{display:none}.dr .dr-filters select{max-width:100%}.dr-page{gap:7px}.dr-page small{width:100%}.dr-bar h2{font-size:15px;max-width:63vw}}

.dr:not(.portal){--ink:var(--ui-ink);--muted:var(--ui-muted);--hair:var(--ui-line);--bg:var(--ui-wash);--accent:var(--ui-accent);container:disputes / inline-size}
.dr:not(.portal) .dr-body{font-variant-numeric:tabular-nums}
.dr:not(.portal) .dr-header h1,.dr:not(.portal) .dr-header button{display:inline-flex;align-items:center;gap:8px}
.dr:not(.portal) .dr-header h1{font-size:18px;letter-spacing:0}
.dr:not(.portal) .dr-header h1 svg{color:var(--accent)}
.dr:not(.portal) .dr-header p{font-size:13px}
.dr:not(.portal) .dr-sources{margin:0 0 16px}
.dr:not(.portal) .dr-stats{padding:20px 22px;gap:0;border-radius:16px;background:var(--ui-paper);border:1px solid var(--hair)}
.dr:not(.portal) .dr-stats>.dr-box{padding:0 18px;border-radius:0;box-shadow:none;border:0;min-width:0;overflow-wrap:anywhere}
.dr:not(.portal) .dr-stats>.dr-box:first-child{padding-left:0}
.dr:not(.portal) .dr-stats>.dr-box+.dr-box{border-left:1px solid var(--hair)}
.dr:not(.portal) .dr-stats strong{font-weight:650;font-size:clamp(22px,2cqi,28px);letter-spacing:-.02em}
.dr:not(.portal) .dr-stats>div:last-child strong{color:var(--ui-teal)}
.dr:not(.portal) .dr-box{min-width:0}
.dr:not(.portal) .dr-scroll{scrollbar-width:thin}
.dr:not(.portal) .dr-filters{align-items:flex-end}
.dr:not(.portal) .dr-access{margin-top:0;overflow-wrap:anywhere}
.dr:not(.portal) .dr-page{flex-wrap:wrap}
.dr:not(.portal) .dr-detail{max-height:90dvh}
@container disputes (max-width:680px){
 .dr .dr-stats{grid-template-columns:repeat(2,minmax(0,1fr))}
 .dr:not(.portal) .dr-stats{padding:16px;row-gap:16px}
 .dr:not(.portal) .dr-stats>.dr-box:nth-child(odd){border-left:0;padding-left:0}
 .dr:not(.portal) .dr-stats>.dr-box:nth-child(even){padding-right:0}
 .dr .dr-policy ol{grid-template-columns:1fr}
 .dr .dr-access,.dr .dr-policy{padding:15px}
 .dr .dr-filters input,.dr .dr-filters select{width:100%;max-width:100%}
}
@media print{.dr.portal{background:var(--night-surface,white);min-height:0}.portal .dr-body{padding:0}.dr-bar .dr-row{display:none}}
</style>
