<script setup>
import StudioDialog from './StudioDialog.vue'
import { CreditCard, Coins, Repeat2, Wallet, Info } from '@lucide/vue'
import { useAdminConfirm } from './admin-confirm.js'
const askAdmin = useAdminConfirm()
import { isDemoAdmin } from './admin-routing.js'
import { adminDate } from './admin-time.js'
import AdminPagination from './AdminPagination.vue'
import AdminStripeAccounts from './AdminStripeAccounts.vue'
import { usePagination } from './use-pagination.js'
import SearchableSelect from './SearchableSelect.vue'
import { computed, onMounted, ref, watch } from 'vue'
import { money } from './billing-text.js'
import { displayPrice, phasedRenewal } from './billing-price.js'
import { planPriceDisplay } from './plan-price-display.js'
import { billingPlacement } from './billing-flow.js'
import { coinBonus } from './public-text.js'
const props = defineProps({ api: Function, dramas: Array, workspaceSite: {type:String,default:''} })
const tab = ref('products'), products = ref([])
const sites=ref([]),productSite=ref(props.workspaceSite||'novadramasshort.com')
const productUrl = (id, suffix='') => '/api/admin/billing/products' + (id ? '/' + encodeURIComponent(id) : '') + suffix + '?site=' + encodeURIComponent(productSite.value)
const productQuery=ref(''),productKind=ref(''),productEnabled=ref('')
const planStage = ref('PRIMARY')
const placements = [{value:'PRIMARY',label:'常规充值'},{value:'GIFT',label:'第一次挽回 · 礼包与订阅'},{value:'BONUS',label:'第二次挽回 · 小额加赠'}]
const placementLabel = p => placements.find(item => item.value === billingPlacement(p))?.label || '未设置'
const filteredProducts=computed(()=>products.value.filter(p=>billingPlacement(p)===planStage.value&&(!productQuery.value||[p.id,p.title].join(' ').toLowerCase().includes(productQuery.value.trim().toLowerCase()))&&(!productKind.value||p.kind===productKind.value)&&(!productEnabled.value||Boolean(p.enabled)===(productEnabled.value==='yes'))))
const productPager=usePagination(filteredProducts)
watch([planStage,productQuery,productKind,productEnabled],()=>productPager.page.value=1)
function resetProducts(){productQuery.value='';productKind.value='';productEnabled.value=''}
const busy = ref(false), error = ref(''), message = ref(''), selectedDrama = ref('')
const policy = ref(null), readingPrice = ref(false), pricingError = ref('')
const pricingReady = computed(() => !!selectedDrama.value && policy.value?.dramaId === Number(selectedDrama.value) && !readingPrice.value)
const form = ref(null), mode = ref('unavailable')
const stripeSettings = ref({ default_checkout_type: 'SUBSCRIPTION', enabled: false, configured: false, environment: 'test' })
const subQuery = ref(''), subStatus = ref(''), subscriptions = ref({ items: [], total: 0, page: 1, size: 20 })
async function loadSubscriptions(page = 1) { subscriptions.value = await props.api(`/api/admin/billing/subscriptions?page=${page}&size=${subscriptions.value.size}&q=${encodeURIComponent(subQuery.value)}&status=${encodeURIComponent(subStatus.value)}`) }
async function saveStripe() { await run(async () => { await props.api('/api/admin/billing/stripe', request('PUT', { defaultType: stripeSettings.value.default_checkout_type, enabled: stripeSettings.value.enabled })); stripeSettings.value = await props.api('/api/admin/billing/stripe') }, '付款生成方式已保存；既有订单和订阅不变') }
async function stopRenewal(item) { if (!(await askAdmin('确认取消此订阅自动续费？已经购买的 VIP 时长保留至权益到期。', '取消自动续费', true))) return; await run(async () => { await props.api(`/api/admin/billing/subscriptions/${encodeURIComponent(item.id)}/cancel`, { method: 'POST' }); await loadSubscriptions(subscriptions.value.page) }, '已取消自动续费，已经购买的权益不受影响') }
const previewBonus = computed(() => coinBonus({ coins: form.value?.coins, bonus_coins: form.value?.bonusCoins }))
const request = (method, body) => ({ method, headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) })
async function run(work, success = '') {
  if (busy.value) return
  busy.value = true; error.value = ''; message.value = ''
  try { await work(); message.value = success } catch(e) { error.value = e.message } finally { busy.value = false }
}
async function loadProducts() {
  const site=productSite.value
  const rows=await props.api(productUrl())
  if(site===productSite.value)products.value=rows
}
async function changeSite(event) {
  if(busy.value)return
  productSite.value=event.target.value;form.value=null;products.value=[];resetProducts();productPager.page.value=1
  await run(()=>loadProducts())
}
const editing = ref(false)
function edit(product) {
  editing.value=true
  error.value=''; message.value='' 
  form.value = product ? { id: product.id, title: product.title, priceDisplayMode: product.price_display_mode || 'AUTO', priceDisplayStyle: product.price_display_style || 'STANDARD', displayPriceMinor: product.display_price_minor ?? null, displayPriceUnit: product.display_price_unit || '', kind: product.kind, price: (product.price_minor / 100).toFixed(2), initialPrice: ((product.initial_price_minor ?? product.price_minor) / 100).toFixed(2), coins: product.coins, bonusCoins: product.bonus_coins || 0, durationHours: product.duration_hours, enabled: !!product.enabled, offerOnly: !!product.offer_only, displayStage: billingPlacement(product), sortOrder: product.sort_order, phased: phasedRenewal(product), firstRenewalDays: product.first_renewal_days || 3, secondRenewalDays: product.second_renewal_days || 7, existing: true, checkoutType: product.checkout_type || 'DEFAULT', billingInterval: product.billing_interval || 'week', intervalCount: product.interval_count || '' } :
    { id: '', title: '', priceDisplayMode: 'FULL', priceDisplayStyle: 'STANDARD', displayPriceMinor: null, displayPriceUnit: '', kind: 'COINS', price: '4.99', initialPrice: '4.99', coins: 500, bonusCoins: 0, durationHours: 0, enabled: true, offerOnly: false, displayStage: planStage.value, sortOrder: 10, phased: true, firstRenewalDays: 3, secondRenewalDays: 7, checkoutType: 'DEFAULT', billingInterval: 'day', intervalCount: '' }
}
async function save() {
  if (!form.value || (form.value.checkoutType !== 'ONE_TIME' && !/^\d{1,5}(\.\d{1,2})?$/.test(String(form.value.price)))) { error.value = '价格最多两位小数'; return }
  const value = form.value
  const once = value.checkoutType === 'ONE_TIME'
  const duplicate = !value.existing && products.value.find(p => p.id === value.id)
  if (duplicate) { error.value = '编号 ' + value.id + ' 已用于「' + duplicate.title + '」，请更换编号，原套餐未改动。'; return }
  if (!/^\d{1,5}(\.\d{1,2})?$/.test(String(value.initialPrice)) || Number(value.initialPrice) <= 0) { error.value = (once ? '本次实付' : '首次订阅金额') + '须大于 0，最多两位小数'; return }
  if (value.phased && value.checkoutType !== 'ONE_TIME' && [value.firstRenewalDays, value.secondRenewalDays].some(n => !Number.isInteger(Number(n)) || Number(n) < 1 || Number(n) > 365)) { error.value = '前两段续费间隔须为 1–365 天'; return }
  if (!once && (!Number.isInteger(Number(value.intervalCount)) || Number(value.intervalCount) < 1)) { error.value = '请设置扣款周期，每 N 天／周／月／年'; return }
  if (value.kind === 'COINS' && (!Number.isInteger(Number(value.bonusCoins)) || Number(value.bonusCoins) < 0 || Number(value.bonusCoins) >= Number(value.coins))) { error.value = '赠送金币必须为非负整数，并且小于到账总金币'; return }
  await run(async () => {
    await props.api(productUrl(value.id) + (value.existing ? '&edit=true' : ''), request('PUT', {
      title: value.title, kind: value.kind, priceMinor: Math.round(Number(once ? value.initialPrice : value.price) * 100), coins: value.kind === 'COINS' ? Number(value.coins) : 0,
      initialPriceMinor: Math.round(Number(value.initialPrice) * 100),
      priceDisplayMode: value.kind === 'TIME' ? value.priceDisplayMode : 'FULL', priceDisplayStyle: value.priceDisplayStyle, displayPriceMinor: value.displayPriceMinor, displayPriceUnit: value.displayPriceUnit,
      checkoutType: value.checkoutType, billingInterval: value.phased && value.checkoutType !== 'ONE_TIME' ? 'day' : value.billingInterval, firstRenewalDays: value.phased && value.checkoutType !== 'ONE_TIME' ? Number(value.firstRenewalDays) : null, secondRenewalDays: value.phased && value.checkoutType !== 'ONE_TIME' ? Number(value.secondRenewalDays) : null, intervalCount: once ? 0 : Number(value.intervalCount),
      bonusCoins: value.kind === 'COINS' ? Number(value.bonusCoins) : 0, durationHours: value.kind === 'TIME' ? Number(value.durationHours) : 0, enabled: value.enabled, offerOnly: value.kind === 'TIME' && value.offerOnly, displayStage: value.displayStage, sortOrder: Number(value.sortOrder)
    }))
    form.value = null; await loadProducts()
  }, '套餐已保存；已创建订单保持原价格与权益')
}
async function toggle(product) {
  if (busy.value) return
  await run(async () => {
    await props.api(productUrl(product.id,'/enabled'), request('PUT', { enabled: !product.enabled }))
    await loadProducts()
  }, product.enabled ? '套餐已下架' : '套餐已上架')
}
async function remove(product) {
  if (!(await askAdmin(`确认删除套餐“${product.title}”？已有订单、已购权益和订阅续费保持不变。`, '删除套餐', true))) return
  await run(async () => {
    await props.api(productUrl(product.id), { method: 'DELETE' })
    if (form.value?.id === product.id) form.value = null
    await loadProducts()
  }, '套餐已删除；已有订单、权益和订阅保持不变')
}
let pricingRequest = 0
watch(selectedDrama, loadPricing, { flush:'sync' })
async function loadPricing() {
  const version = ++pricingRequest, id = Number(selectedDrama.value)
  policy.value = null; pricingError.value = ''; error.value = ''; message.value = ''
  readingPrice.value = !!id
  if (!id) return
  try {
    const data = await props.api('/api/admin/billing/pricing/' + id)
    if (version !== pricingRequest) return
    if (data?.dramaId !== id || !Number.isInteger(data.freeEpisodes) || !Number.isInteger(data.coinPrice)) {
      throw new Error('本剧的定价信息不完整')
    }
    policy.value = { dramaId:id, freeEpisodes:data.freeEpisodes, coinPrice:data.coinPrice }
  } catch (e) {
    if (version === pricingRequest) pricingError.value = e.message || '无法读取本剧的定价'
  } finally {
    if (version === pricingRequest) readingPrice.value = false
  }
}
async function savePricing() {
  if (!pricingReady.value) return
  const rule = policy.value
  await run(() => props.api('/api/admin/billing/pricing/' + rule.dramaId, request('PUT',rule)), '短剧定价已更新，已经解锁的剧集仍可观看')
}
function changeTab(value) { tab.value = value; error.value = ''; message.value = ''; if(value === 'subscriptions') void run(() => loadSubscriptions()) }
onMounted(() => run(async () => { if (isDemoAdmin()) mode.value = 'stripe'; else { const data = await props.api('/api/billing/products'); mode.value = data.mode;sites.value=await props.api('/api/admin/billing/sites') } if(!sites.value.length)sites.value=[{key:'novadramasshort.com',name:'NOVA'}]; await loadProducts(); stripeSettings.value = await props.api('/api/admin/billing/stripe') }))
</script>

<template>
  <div class="admin-billing">
    <div class="studio-mode" :class="{live:mode==='stripe'}"><span>收款环境</span><b>STRIPE · {{ mode === 'stripe' ? '正式收款' : mode === 'stripe_test' ? '沙盒测试' : mode === 'mock' ? '模拟模式' : '支付未开放' }}</b></div>
    <p class="admin-billing-notice"><Info :size="16" /><span>Stripe 自定义支付表单；首次订阅金额、后续续费金额、自定义扣款频率和发放权益由本站后台控制，Stripe 负责扣款与续费。沙盒订单不计入实际收入，不发送真实购买像素。修改套餐只影响新订单和新订阅，原订阅沿用原快照；取消续费后保留本期已付费权益。</span></p>
    <nav class="admin-billing-tabs" aria-label="计费管理"><button v-for="item in [{id:'products',name:'充值与订阅套餐'},{id:'pricing',name:'短剧付费规则'},{id:'stripe',name:'付款生成设置'},{id:'subscriptions',name:'订阅管理'}]" :key="item.id" :class="{active:tab === item.id}" :aria-current="tab===item.id?'page':undefined" :disabled="busy" @click="changeTab(item.id)">{{ item.name }}</button></nav>
    <p v-if="error && !(form && editing)" class="admin-billing-error" role="alert">{{ error }}</p><p v-if="message" class="admin-billing-success" role="status">{{ message }}</p>
    <section v-if="tab === 'products'" class="admin-card">
      <label v-if="!workspaceSite" class="admin-billing-site">套餐所属网站<select :value="productSite" :disabled="busy" aria-label="套餐所属网站" @change="changeSite"><option v-for="site in sites" :key="site.key" :value="site.key">{{ site.name }} · {{ site.key }}</option></select></label>
      <p class="billing-context"><strong>{{ productSite }}</strong>常规充值、两次挽回及价格展示仅对当前网站生效。</p>
      <div class="section-head"><div><h2><CreditCard :size="18"/>套餐管理</h2><p class="admin-hint">价格以 USD 计价。下架后不能创建新订单，已有订单保持原快照。</p></div><button class="admin-primary" :disabled="busy" aria-haspopup="dialog" @click="edit(null)">＋ 新建套餐</button></div>
      <p class="admin-hint">每个套餐只属于一个弹窗。关闭常规充值后依次进入两次挽回，跳过没有上架套餐的弹窗。</p><nav class="admin-billing-tabs" aria-label="独立弹窗套餐"><button v-for="item in placements" :key="item.value" :class="{active:planStage === item.value}" :aria-pressed="planStage===item.value" :disabled="busy" @click="planStage=item.value;form=null;resetProducts()">{{ item.label }}（{{ products.filter(p => billingPlacement(p) === item.value).length }}）</button></nav>
      <div class="admin-filter-grid"><label>套餐名称 / 编号<input v-model="productQuery" placeholder="搜索套餐" /></label><label>权益类型<select v-model="productKind"><option value="">全部类型</option><option value="COINS">金币充值</option><option value="TIME">时间订阅</option></select></label><label>状态<select v-model="productEnabled"><option value="">全部状态</option><option value="yes">上架中</option><option value="no">已下架</option></select></label><button class="admin-secondary" @click="resetProducts">重置</button></div>
      <StudioDialog v-if="form && editing" :title="form.existing?'编辑套餐':'新建套餐'" size="wide" stable
        :subtitle="(form.existing ? form.id+' · ' : '')+'仅影响新订单，已有订单保留原快照'" :error="error"
        :locked="busy" @close="form=null;error=''">
        <form class="admin-billing-form" @submit.prevent="save">
        <label>套餐编号<input v-model="form.id" :disabled="form.existing || busy" required pattern="[a-z0-9-]{3,40}" placeholder="例如 coins-500" /></label>
        <label>展示名称<input v-model="form.title" required maxlength="80" /></label>
        <label>权益类型<select v-model="form.kind" @change="form.durationHours=form.kind === 'TIME' ? (form.durationHours || 168) : 0"><option value="COINS">充值金币</option><option value="TIME">时间订阅</option></select></label>
        <label>所属独立弹窗<select v-model="form.displayStage"><option v-for="item in placements" :key="item.value" :value="item.value">{{ item.label }}</option></select></label>
        <label>付款生成方式<select v-model="form.checkoutType"><option value="DEFAULT">沿用后台默认</option><option value="SUBSCRIPTION">自定义订阅（自动续费）</option><option value="ONE_TIME">一次性付款</option></select></label>
        <label v-if="form.checkoutType !== 'ONE_TIME'" class="admin-billing-check"><input v-model="form.phased" type="checkbox" @change="form.phased && (form.billingInterval = 'day')" />启用分阶段续费</label>
        <template v-if="form.phased &amp;&amp; form.checkoutType !== 'ONE_TIME'">
          <label>首次续费间隔（天）<input aria-label="首次续费间隔（天）" v-model.number="form.firstRenewalDays" type="number" min="1" max="365" required /><small>当天扣首款，默认 3 天后第一次续费。</small></label>
          <label>第二次续费间隔（天）<input aria-label="第二次续费间隔（天）" v-model.number="form.secondRenewalDays" type="number" min="1" max="365" required /><small>从第一次续费起计算，默认再过 7 天第二次续费，即订阅第 10 天。</small></label>
        </template>
        <label v-if="form.checkoutType !== 'ONE_TIME'">{{ form.phased &amp;&amp; form.checkoutType !== 'ONE_TIME' ? '后续固定续费周期（天）' : '自定义扣款周期' }}<input v-model.number="form.intervalCount" type="number" min="1" max="365" required placeholder="每 N 个单位扣款一次" /><select v-if="!form.phased || form.checkoutType === 'ONE_TIME'" v-model="form.billingInterval"><option value="day">天</option><option value="week">周</option><option value="month">月</option><option value="year">年</option></select><small v-if="form.phased &amp;&amp; form.checkoutType !== 'ONE_TIME'">当天扣首款 → {{ form.firstRenewalDays }} 天后续费 → 再过 {{ form.secondRenewalDays }} 天续费 → 此后每 {{ form.intervalCount || 'N' }} 天续费。各次续费按后续每期续费金额扣款；每次付款发放套餐金币或单独配置的 VIP 时长，权益时长不决定扣款间隔。</small><small v-else>每 N 天／周／月／年，周期最长一年。后续按续费金额扣款，首次按首次订阅金额扣款。VIP 权益时长单独设置，与扣款周期无关。</small></label>
        <label>{{ form.checkoutType === 'ONE_TIME' ? '本次实付金额（USD）' : '首次订阅金额（USD）' }}<input :aria-label="form.checkoutType === 'ONE_TIME' ? '本次实付金额（USD）' : '首次订阅金额（USD）'"  v-model="form.initialPrice" type="number" required min="0.50" max="10000" step="0.01" /><small v-if="form.checkoutType === 'ONE_TIME'">只收取这笔金额，不自动续费。</small><small v-else>确认页显示本次全额，年卡可按此金额折算日均价。</small></label>
        <label v-if="form.checkoutType !== 'ONE_TIME'">后续每期续费金额（USD）<input aria-label="后续每期续费金额（USD）" v-model="form.price" type="number" required min="0.50" max="10000" step="0.01" /><small>首期结束后，按自定义频率自动扣款；已有订阅仍沿用创建时的金额和周期。</small></label>
        <label v-if="form.kind === 'COINS'">到账金币（含赠送）<input v-model.number="form.coins" type="number" required min="1" max="1000000" step="1" /></label>
        <label v-else>每次付款增加的 VIP 时长<select aria-label="VIP 权益期限" :value="Number(form.durationHours)" @change="form.durationHours=Number($event.target.value)"><option :value="8760">年卡 · 365 天</option><option :value="720">月卡 · 30 天</option><option :value="2160">季卡 · 90 天</option><option :value="168">周卡 · 7 天</option><option v-if="![8760,720,2160,168].includes(Number(form.durationHours))" :value="Number(form.durationHours)">自定义 · {{ form.durationHours }} 小时</option></select><input aria-label="VIP 权益时长（小时）" v-model.number="form.durationHours" type="number" required min="1" max="8760" /><small>每次成功付款累加此时长；年／月／周名称按此期限展示，扣款间隔由上方独立设置。已有订阅保留原快照。</small></label>
        <label v-if="form.kind === 'TIME'">卡片价格展示<select aria-label="卡片价格展示" v-model="form.priceDisplayMode"><option value="FULL">全部金额</option><option value="DAILY">按天折算</option><option value="AUTO">沿用原展示</option></select><small>按天折算 = 首次订阅金额 ÷ VIP 权益天数；只改变套餐卡片，本次付款仍收取全部金额。</small><small>预览：{{ planPriceDisplay({ kind: 'TIME', price_display_mode: form.priceDisplayMode, price_minor: Math.round(Number(form.price) * 100), initial_price_minor: Math.round(Number(form.initialPrice) * 100), duration_hours: Number(form.durationHours), currency: 'USD', checkout_type: form.checkoutType, vip_entitlement_mode: 'FIXED_DURATION' }) }}</small></label>
        <label v-if="form.kind === 'TIME'">价格展示样式<select aria-label="价格展示样式" v-model="form.priceDisplayStyle"><option value="STANDARD">原订阅样式</option><option value="COIN">与金币一致</option></select><small>与金币一致时，金额采用金币套餐的字号与粗细。</small></label>
        <label>展示顺序<input v-model.number="form.sortOrder" type="number" min="0" max="10000" required /></label>
        <label v-if="form.kind === 'COINS'">其中赠送金币<input v-model.number="form.bonusCoins" type="number" required min="0" :max="Math.max(0, form.coins - 1)" step="1" /><small>赠送已包含在总量中，设置为 0 不展示赠送标签。</small></label>
        <p v-if="form.kind === 'COINS'" class="admin-billing-wide admin-hint">基础金币 {{ previewBonus.base }} + 赠送 {{ previewBonus.bonus }} = 到账 {{ previewBonus.total }} 金币；赠送比例 {{ previewBonus.percent }}%。付款时仅按总量入账一次。</p>
        <label class="admin-billing-check"><input v-model="form.enabled" type="checkbox" />上架</label><label v-if="form.kind === 'TIME'" class="admin-billing-check"><input v-model="form.offerOnly" type="checkbox" />关闭金币弹窗后的专属推荐</label>
        <p v-if="form.kind === 'TIME'" class="admin-hint">时间订阅按所选弹窗位置展示；是否自动续费由付款生成方式决定。专属推荐勾选保留兼容旧数据，实际展示以弹窗位置为准。</p>
        <div class="admin-billing-form-actions"><button class="admin-primary" :disabled="busy">保存套餐</button><button type="button" class="admin-secondary" :disabled="busy" @click="form=null;error=''">取消</button></div>
        </form>
      </StudioDialog>
      <div class="table-wrap"><table><thead><tr><th>套餐</th><th>实付与续费</th><th>到账权益</th><th>展示位置</th><th>状态</th><th>操作</th></tr></thead><tbody><tr v-for="p in productPager.items.value" :key="p.id"><td><strong>{{ p.title }}</strong><small class="admin-billing-id">{{ p.id }}</small></td><td>本次 {{ displayPrice(p) }}<small v-if="p.checkout_type !== 'ONE_TIME'" class="admin-billing-id">续费 {{ money(p.price_minor,p.currency) }}</small><small v-if="p.kind === 'TIME' && p.checkout_type !== 'ONE_TIME'"  class="admin-billing-id">卡片：{{ planPriceDisplay(p) }} · {{ ({FULL:'全部金额',DAILY:'按天折算',AUTO:'沿用原展示'}[p.price_display_mode || 'AUTO']) }}</small></td><td>{{ p.kind === 'COINS' ? p.coins + ' 金币' : p.duration_hours + ' 小时 / 每次付款' }}<small class="admin-billing-id">{{ p.checkout_type === 'ONE_TIME' ? '一次性' : p.checkout_type === 'SUBSCRIPTION' ? '自动续费' : '沿用默认' }}<template v-if="p.checkout_type !== 'ONE_TIME'"> · {{ p.interval_count > 0 ? (phasedRenewal(p) ? '先 ' + p.first_renewal_days + ' 天，再 ' + p.second_renewal_days + ' 天，此后' : '') + '每 ' + p.interval_count + ' ' + ({day:'天',week:'周',month:'月',year:'年'}[p.billing_interval]) : '待设置周期' }}</template></small><small v-if="p.kind === 'COINS' &amp;&amp; coinBonus(p).bonus" class="admin-billing-id">基础 {{ coinBonus(p).base }} + 赠送 {{ coinBonus(p).bonus }}（+{{ coinBonus(p).percent }}%）</small></td><td>{{ placementLabel(p) }}</td><td><span :class="['admin-billing-pill',p.enabled ? 'on' : 'off']">{{ p.enabled ? '上架中' : '已下架' }}</span></td><td><button :disabled="busy" aria-haspopup="dialog" @click="edit(p)">编辑</button><button :disabled="busy" @click="toggle(p)">{{ p.enabled ? '下架' : '上架' }}</button><button :disabled="busy" @click="remove(p)">删除</button></td></tr><tr v-if="!filteredProducts.length"><td colspan="6" class="admin-hint">没有符合筛选条件的套餐</td></tr></tbody></table></div><AdminPagination v-model:page="productPager.page.value" v-model:size="productPager.size.value" :total="filteredProducts.length" />
    </section>
    <section v-else-if="tab === 'pricing'" class="admin-card">
      <div class="section-head"><div><h2><Coins :size="18"/>短剧金币消费规则</h2><p class="admin-hint">默认前三集免费，后续每集 350 金币。按集数判断免费范围，金币价格设为 0 可整部免费。</p></div></div>
      <form class="admin-billing-form" @submit.prevent="savePricing"><label class="admin-billing-wide">所属短剧<SearchableSelect drama v-model="selectedDrama" :disabled="busy" required :options="(dramas || []).map(d => ({ value: d.id, label: d.title, keywords: d.en }))" placeholder="选择短剧" search-placeholder="搜索短剧名称或编号…" aria-label="所属短剧" /></label>
        <p v-if="readingPrice" role="status">正在读取本剧定价…</p>
        <div v-else-if="pricingError" class="admin-billing-wide admin-billing-error" role="alert">{{ pricingError }}。定价未载入，无法保存。<button type="button" :disabled="busy" @click="loadPricing">重新读取</button></div>
        <template v-if="pricingReady"><label>免费集数<input v-model.number="policy.freeEpisodes" :disabled="!selectedDrama || busy" type="number" required min="0" max="10000" /></label><label>每集金币<input v-model.number="policy.coinPrice" :disabled="!selectedDrama || busy" type="number" required min="0" max="100000" /></label></template><div class="admin-billing-wide admin-hint">金币解锁单集后不重复扣费；时间订阅在有效期内可观看所有付费剧集，到期后仍保留之前用金币解锁的剧集。</div><div class="admin-billing-form-actions"><button class="admin-primary" :disabled="!pricingReady || busy">保存付费规则</button></div></form>
    </section>
    <section v-else-if="tab === 'stripe'" class="admin-card"><h2><Wallet :size="18"/>付款生成设置</h2><p class="admin-hint">默认采用自定义订阅；套餐可单独覆盖成一次性付款。密钥仅保存在服务器，不会回显到此页面。</p><p>环境：{{ stripeSettings.environment === 'test' ? 'Stripe 沙盒（不产生真实扣款）' : '正式收款' }} · 凭据：{{ stripeSettings.configured ? '已配置' : '未完成配置，无法收款' }}</p><form class="admin-billing-form" @submit.prevent="saveStripe"><label>默认付款生成方式<select v-model="stripeSettings.default_checkout_type"><option value="SUBSCRIPTION">自定义订阅（自动续费）</option><option value="ONE_TIME">一次性付款</option></select></label><label class="admin-billing-check"><input v-model="stripeSettings.enabled" type="checkbox" />允许创建新的 Stripe 结账</label><div class="admin-billing-form-actions"><button class="admin-primary" :disabled="busy">保存设置</button></div></form><AdminStripeAccounts v-if="!isDemoAdmin()" :api="api" /></section>
    <section v-else-if="tab === 'subscriptions'" class="admin-card"><h2><Repeat2 :size="18"/>订阅管理</h2><form class="admin-filter-grid" @submit.prevent="run(() => loadSubscriptions())"><label>订阅编号 / 用户 / 套餐<input v-model="subQuery" maxlength="255" /></label><label>状态<select v-model="subStatus"><option value="">全部状态</option><option v-for="s in ['active','past_due','canceled','incomplete','incomplete_expired','trialing','unpaid','paused']" :key="s">{{ s }}</option></select></label><button class="admin-primary" :disabled="busy">查询</button></form><div class="table-wrap"><table><thead><tr><th>订阅 / 用户</th><th>套餐与计费</th><th>状态</th><th>已付费至</th><th>操作</th></tr></thead><tbody><tr v-for="item in subscriptions.items" :key="item.id"><td>{{ item.id }}<small class="admin-billing-id">{{ item.subject }}</small></td><td>{{ item.title }}<small class="admin-billing-id">{{ money(item.price_minor,item.currency) }} · {{ phasedRenewal(item) ? '先 ' + item.first_renewal_days + ' 天，再 ' + item.second_renewal_days + ' 天，此后' : '' }}每 {{ item.interval_count }} {{ item.billing_interval }}</small></td><td>{{ item.status }}{{ item.cancel_at_period_end ? ' · 已取消续费' : '' }}</td><td>{{ (item.kind === 'TIME' ? item.access_until : item.period_end) ? adminDate(item.kind === 'TIME' ? item.access_until : item.period_end) : '未付款' }}</td><td><button :disabled="busy || item.cancel_at_period_end || ['canceled','incomplete_expired'].includes(item.status)" @click="stopRenewal(item)">取消自动续费</button></td></tr><tr v-if="!subscriptions.items.length"><td colspan="5">暂无订阅</td></tr></tbody></table></div><AdminPagination :page="subscriptions.page" :size="subscriptions.size" :total="subscriptions.total" @update:page="p => run(() => loadSubscriptions(p))" @update:size="s => { subscriptions.size=s; run(() => loadSubscriptions()) }" /></section>


  </div>
</template>

<style scoped>

.admin-billing{min-width:0;color:var(--ui-ink);display:grid;gap:16px;grid-template-columns:minmax(0,1fr);container:billing / inline-size}
.admin-billing .studio-mode{display:flex;flex-wrap:wrap;gap:10px;align-items:center;font-size:14px;color:var(--ui-muted);margin:0}
.admin-billing .studio-mode b{display:inline-flex;gap:7px;align-items:center;border-radius:7px;background:var(--night-warning-soft,#fff6e5);color:var(--night-warning,#87540e)}
.admin-billing .studio-mode.live b,.admin-billing-pill.on{color:var(--night-success,#08684e);background:var(--night-success-soft,#e5f8f1)}
.studio-mode b::before{content:'';width:7px;height:7px;background:currentColor;border-radius:50%}
.admin-billing-notice,.billing-context{font-size:13px;line-height:1.65;color:var(--ui-muted);display:flex;align-items:baseline;gap:10px;margin:0}
.admin-billing-notice{align-items:flex-start;margin-top:-6px}
.admin-billing-notice svg{margin-top:3px;flex-shrink:0}
.billing-context{margin-bottom:16px;flex-wrap:wrap;row-gap:4px}
.billing-context strong{color:var(--ui-ink);overflow-wrap:anywhere}
.admin-billing-site{display:flex;align-items:center;flex-wrap:wrap;gap:10px;margin-bottom:16px;font-weight:600}
.admin-billing-site select{max-width:100%;padding:9px 12px;border:1px solid var(--ui-line);border-radius:9px;background:var(--ui-paper);color:var(--ui-ink);font-size:14px}
.admin-billing-tabs{max-width:100%;min-width:0}
.admin-billing>.admin-billing-tabs{display:flex;flex-wrap:wrap;width:100%;gap:10px 20px;padding:0;background:none;border-radius:0;border:0;border-bottom:1px solid var(--ui-line)}
.admin-billing>.admin-billing-tabs>button,.admin-billing>.admin-billing-tabs>button.active{position:relative;padding:3px 2px 11px;font-size:14px;font-weight:500;background:transparent;border:0;border-radius:0;box-shadow:none;color:var(--ui-muted);white-space:nowrap}
.admin-billing>.admin-billing-tabs>button.active,.admin-billing>.admin-billing-tabs>button:hover:not(:disabled){background:transparent;color:var(--ui-accent)}
.admin-billing>.admin-billing-tabs>button.active:after{content:'';position:absolute;inset:auto 0 0;height:3px;background:var(--indigo-9);border-radius:3px 3px 0 0}
.admin-card .admin-billing-tabs{margin-block:12px}
.admin-billing .admin-card{padding:clamp(16px,2cqi,24px);min-width:0}
.admin-billing h2{display:flex;align-items:center;gap:8px;font-size:17px}
.admin-billing h2 svg{color:var(--ui-accent)}
.admin-billing .section-head{flex-wrap:wrap;gap:12px}
.admin-billing .section-head .admin-hint{margin:5px 0 0}
.admin-billing-form{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:16px 20px;background:var(--ui-wash);border:1px solid var(--ui-line);border-radius:12px;padding:20px;margin:16px 0}
.admin-billing-form label{min-width:0;display:flex;flex-direction:column;gap:7px;font-size:14px;color:var(--ui-ink)}
.admin-billing-form input,.admin-billing-form select{padding:9px 11px;border:1px solid var(--ui-line);background:var(--ui-paper);border-radius:9px;color:var(--ui-ink);width:100%;min-width:0;margin:0}
.admin-billing-form small,.admin-billing-id{font-size:13px;color:var(--ui-muted);line-height:1.55}
.admin-billing-form .admin-billing-check{display:flex;flex-direction:row;align-items:center;gap:8px}
.admin-billing-check input{width:17px;height:17px;accent-color:var(--indigo-9)}
.admin-billing-form-actions,.admin-billing-wide{grid-column:1/-1}
.admin-billing-form-actions{display:flex;gap:10px;flex-wrap:wrap}
.admin-billing-id{display:block;overflow-wrap:anywhere;max-width:270px}
.admin-billing-pill{font-size:13px;color:var(--night-warning,#915913);background:var(--night-warning-soft,#fff5dd);border-radius:6px;padding:4px 8px;white-space:nowrap}
.admin-billing-pill.off{color:var(--ui-muted);background:var(--ui-wash)}
.admin-billing-error,.admin-billing-success{padding:12px 15px;font-size:14px;border-radius:9px;margin:0}
.admin-billing-error{background:var(--night-danger-soft,#fff0f1);color:var(--night-danger,#aa3548)}
.admin-billing-success{background:var(--night-success-soft,#eff9f4);color:var(--night-success,#107450)}
.admin-billing table strong{font-size:14px}
@container billing (max-width:675px){
 .admin-billing>.admin-billing-tabs{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:3px 12px}
 .admin-billing>.admin-billing-tabs>button,.admin-billing>.admin-billing-tabs>button.active{padding:8px 4px;font-size:13px}
 .admin-billing-form{grid-template-columns:minmax(0,1fr);padding:14px}
 .admin-billing-notice{font-size:12px}
 .admin-billing .admin-card .admin-billing-tabs>button{flex:1;min-width:95px;white-space:normal}
}

.studio-dialog .admin-billing-form{background:none;border:0;margin:0;padding:0}
.studio-dialog .admin-billing-form-actions{display:flex;justify-content:flex-end;border-top:1px solid var(--ui-line);padding-top:16px}
</style>
