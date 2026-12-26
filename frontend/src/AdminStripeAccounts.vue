<script setup>
import StudioDialog from './StudioDialog.vue'
import { Landmark } from '@lucide/vue'
import { useAdminConfirm } from './admin-confirm.js'
const askAdmin = useAdminConfirm()
import { ref, onMounted } from 'vue'
const props = defineProps({ api: Function })
const accounts = ref([]), busy = ref(false), error = ref(''), message = ref(''), form = ref(null)
const base = '/api/admin/billing/stripe/accounts'
const request = body => ({ headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(body) })
async function load() { accounts.value = await props.api(base) }
async function run(work) {
  if (busy.value) return
  busy.value = true; error.value = ''; message.value = ''
  try { await work() } catch (e) { error.value = e.message } finally { busy.value = false }
}
function edit(account) { error.value='';message.value='';form.value = { id: account?.id || '', name: account?.name || '', secretKey: '', publishableKey: '', webhookSecret: '' } }
async function save() {
  await run(async () => {
    const value = form.value
    await props.api(base + (value.id ? '/' + encodeURIComponent(value.id) : ''), { method: value.id ? 'PUT' : 'POST', ...request({ name: value.name, secretKey: value.secretKey, publishableKey: value.publishableKey, webhookSecret: value.webhookSecret }) })
    form.value = null; await load(); message.value = '配置已保存；尚未切换收款账户'
  })
}
async function activate(account) {
  if (!(await askAdmin(`将新订单切换到“${account.name}”？旧订单与订阅继续使用原账户；请确认公钥、私钥和 Webhook 均来自同一 Stripe 账户。`, '切换收款账户'))) return
  await run(async () => { await props.api(base + '/' + encodeURIComponent(account.id) + '/activate', { method: 'POST' }); await load(); message.value = '已切换新订单的收款账户' })
}
onMounted(() => run(load))
</script>

<template>
  <section class="stripe-accounts">
    <div class="stripe-account-heading"><h3><Landmark :size="17"/>Stripe 收款账户</h3><button type="button" class="admin-primary" :disabled="busy" aria-haspopup="dialog" @click="edit()">添加账户</button></div>
    <p class="admin-hint">切换后仅新订单使用新账户，既有订单、订阅和补扣继续使用所属账户。密钥加密保存，不会回显。</p>
    <p v-if="error && !form" role="alert" class="stripe-account-error">{{ error }}</p><p v-if="message" role="status">{{ message }}</p>
    <div class="stripe-account-list">
      <article v-for="account in accounts" :key="account.id || 'server'" class="stripe-account-item">
        <div><strong>{{ account.name }}</strong><span v-if="account.active" class="stripe-account-active">当前使用</span><p>{{ account.account_id && account.account_id !== 'legacy-config' ? account.account_id : '服务器原有配置' }}</p><p>{{ account.ready ? '配置信息已齐' : '待补全公钥或 Webhook 签名密钥' }}</p></div>
        <div class="stripe-account-actions"><button v-if="!account.active && !account.is_legacy && !account.bound_orders" type="button" :disabled="busy" aria-haspopup="dialog" @click="edit(account)">补充配置</button><button v-if="!account.active" type="button" class="admin-primary" :disabled="busy || !account.ready" @click="activate(account)">切换使用</button></div>
      </article>
    </div>
    <StudioDialog v-if="form" :title="form.id ? '补充账户配置' : '添加账户配置'" :locked="busy" :error="error" @close="form=null;error=''">
      <form class="admin-billing-form stripe-account-form" @submit.prevent="save">
      <label>配置名称<input v-model.trim="form.name" required maxlength="80" placeholder="例如：备用正式收款账户" /></label>
      <label>受限密钥<input v-model.trim="form.secretKey" type="password" :required="!form.id" autocomplete="new-password" spellcheck="false" :placeholder="form.id ? '留空保留已保存密钥' : 'rk_live_… / rk_test_…'" /></label>
      <label>公钥<input v-model.trim="form.publishableKey" autocomplete="off" spellcheck="false" placeholder="pk_live_… / pk_test_…；可稍后补全" /></label>
      <label>Webhook 签名密钥<input v-model.trim="form.webhookSecret" type="password" autocomplete="new-password" spellcheck="false" placeholder="whsec_…；可稍后补全" /></label>
      <p class="admin-hint">Webhook 地址：https://novadramasshort.com/api/billing/stripe/webhook。保存时只读取账户信息；未补全的配置不能切换。修改时留空表示保留已保存值。</p>
      <div class="admin-billing-form-actions"><button class="admin-primary" :disabled="busy">保存账户配置</button><button type="button" :disabled="busy" class="admin-secondary" @click="form=null;error=''">取消</button></div>
      </form>
    </StudioDialog>
  </section>
</template>

<style scoped>

.stripe-accounts{margin-top:24px;padding-top:20px;border-top:1px solid var(--ui-line);color:var(--ui-ink)}
.stripe-account-heading,.stripe-account-item,.stripe-account-actions,.stripe-account-heading h3,.stripe-account-form .admin-billing-form-actions{display:flex;align-items:center;gap:10px;flex-wrap:wrap}
.stripe-account-heading,.stripe-account-item{justify-content:space-between}
.stripe-account-heading h3{margin:0;font-size:16px}
.stripe-account-heading svg{color:var(--ui-accent)}
.stripe-account-list{display:grid;gap:12px;margin:16px 0}
.stripe-account-item{padding:16px;border:1px solid var(--ui-line);border-radius:12px;background:var(--ui-paper)}
.stripe-account-item:has(.stripe-account-active){border-color:var(--night-success,#8bd4c1)}
.stripe-account-item>div{min-width:0;overflow-wrap:anywhere}
.stripe-account-item p{margin:6px 0 0;color:var(--ui-muted);font-size:14px}
.stripe-account-active{display:inline-block;margin-left:8px;padding:3px 8px;border-radius:6px;background:var(--night-success-soft,#e4f8ee);color:var(--night-success,#086345);font-size:13px}
.stripe-account-actions button:not(.admin-primary){color:var(--ui-accent);background:var(--ui-paper);border:1px solid var(--ui-line);padding:8px 12px;border-radius:9px}
.stripe-account-form{display:grid;grid-template-columns:repeat(auto-fit,minmax(min(250px,100%),1fr));gap:14px;padding:16px;background:var(--ui-wash);border:1px solid var(--ui-line);border-radius:12px}
.stripe-account-form h3,.stripe-account-form p,.stripe-account-form .admin-billing-form-actions{grid-column:1/-1;margin:0}
.stripe-account-error{color:var(--night-danger,#ad3144)}
.stripe-account-form input{min-width:0;width:100%;box-sizing:border-box;background:var(--ui-paper)}
.stripe-account-form label{min-width:0;overflow-wrap:anywhere}

.studio-dialog .stripe-account-form{margin:0;padding:0;border:0;background:transparent}
.studio-dialog .admin-billing-form-actions{display:flex;justify-content:flex-end;gap:10px}
</style>
