<script setup>
import { computed, ref, watch } from 'vue'
import { ArrowUpRight, ReceiptText, ShieldCheck } from '@lucide/vue'
import AdminCopy from './AdminCopy.vue'
import { adminDate } from './admin-time.js'
import { guidance, label } from './dispute-review.js'
import { canRetryRead, detailLabel, evidenceStatus } from './stripe-details.js'
import { disputeReason, failureLabel, money, problem, stripeLink } from './stripe-monitor.js'
const props=defineProps({ api:Function, profile:String, handle:String, test:Boolean })
const item=ref(null), loading=ref(false), error=ref(''), retry=ref(false), attempt=ref(0)
const charge=computed(()=>item.value?.charge), bill=computed(()=>item.value?.invoice)
const dispute=computed(()=>item.value?.dispute), order=computed(()=>item.value?.siteOrder)
const time=t=>t ? adminDate(t*1000) : '未提供'
const link=(kind,id)=>stripeLink(kind,id,props.test)
watch([()=>props.profile,()=>props.handle,attempt],async ([profile,handle],_,onCleanup)=>{
  const controller=new AbortController()
  onCleanup(()=>controller.abort())
  error.value=''
  retry.value=false
  item.value=null
  loading.value=true
  try {
    const report=await props.api('/api/admin/stripe-monitor/records/'+encodeURIComponent(handle)+'?'+
      new URLSearchParams({profile}),{signal:controller.signal})
    if (controller.signal.aborted) return
    if (report.error) {
      error.value=problem(report.error)
      retry.value=canRetryRead(report.error)
    } else item.value=report
  } catch(e) {
    if (!controller.signal.aborted) {
      error.value=e.message || '详情加载失败'
      retry.value=true
    }
  }
  finally { if (!controller.signal.aborted) loading.value=false }
},{immediate:true})
</script>

<template>
  <section class="stripe-record" :aria-busy="loading">
    <div v-if="loading" role="status">正在核对原付款与账单…</div>
    <div v-else-if="error" role="alert">{{ error }} <button v-if="retry" type="button" class="admin-secondary" @click="attempt++">重试读取</button></div>
    <template v-else-if="item">
      <section v-if="dispute" class="record-evidence">
        <h4><ShieldCheck :size="16"/>举证进度 · {{ label(dispute.status,true) }}</h4>
        <strong>{{ disputeReason(dispute.reason) }} · {{ evidenceStatus(dispute) }}</strong>
        <p>争议发起 {{ time(dispute.created) }} · {{ dispute.pastDue ? '截止时间已过' : '举证截止' }} {{ time(dispute.due) }} UTC−7</p>
        <p>{{ guidance(dispute.reason,true) }}</p>
      </section>
      <div class="record-grid">
        <section v-if="charge">
          <h4><ReceiptText :size="16"/>原扣款 · {{ detailLabel(charge.status) }}</h4>
          <p class="stamp">{{ time(charge.at) }} UTC−7</p>
          <dl>
            <dt>尝试金额</dt><dd>{{ money(charge.amount,charge.currency) }}</dd>
            <dt>实扣 / 退款</dt><dd>{{ money(charge.captured,charge.currency) }} / {{ money(charge.refunded,charge.currency) }}</dd>
            <dt>付款方式</dt><dd>{{ charge.brand?.toUpperCase() || detailLabel(charge.method) }}<template v-if="charge.wallet"> · {{ detailLabel(charge.wallet) }}</template></dd>
            <dt>3D Secure</dt><dd>{{ charge.auth ? [charge.authVersion,detailLabel(charge.auth)].filter(Boolean).join(' · ') : '未返回验证结果' }}</dd>
            <dt>网络状态</dt><dd>{{ detailLabel(charge.networkStatus) }}</dd>
            <dt>Stripe 风险</dt><dd>{{ detailLabel(charge.risk) }}</dd>
            <template v-if="charge.type"><dt>处理结果</dt><dd>{{ detailLabel(charge.type) }}</dd></template>
            <template v-if="charge.reason && charge.status==='failed'"><dt>失败原因</dt><dd>{{ failureLabel(charge.reason,charge.label) }} · {{ charge.reason }}</dd></template>
            <template v-if="charge.networkCode"><dt>网络拒绝码</dt><dd>{{ charge.networkCode }}</dd></template>
            <template v-if="charge.advice || charge.networkAdvice"><dt>网络建议</dt><dd>{{ [charge.advice && detailLabel(charge.advice),charge.networkAdvice].filter(Boolean).join(' · ') }}</dd></template>
          </dl>
          <a v-if="link('payments',item.payment)" :href="link('payments',item.payment)" target="_blank" rel="noopener noreferrer">查看原付款 <ArrowUpRight :size="13"/></a>
        </section>
        <section>
          <h4>账单与本站订单</h4>
          <template v-if="bill">
            <p class="stamp">{{ time(bill.at) }} UTC−7</p>
            <dl>
              <dt>账单类型</dt><dd>{{ detailLabel(bill.type) }}</dd>
              <dt>账单状态</dt><dd>{{ detailLabel(bill.status) }}</dd>
              <dt>应付 / 已付</dt><dd>{{ money(bill.due,bill.currency) }} / {{ money(bill.paid,bill.currency) }}</dd>
            </dl>
            <a v-if="link('invoices',bill.id)" :href="link('invoices',bill.id)" target="_blank" rel="noopener noreferrer">查看 Stripe 账单 <ArrowUpRight :size="13"/></a>
          </template>
          <p v-else-if="item.invoiceError" role="alert">Stripe 账单 · {{ problem(item.invoiceError) }}
            <button v-if="canRetryRead(item.invoiceError)" type="button" class="admin-secondary" @click="attempt++">重试读取</button>
          </p>
          <p v-else>未找到唯一关联账单</p>
          <dl v-if="order" class="record-order">
            <dt>本站订单</dt><dd>{{ order.id }} <AdminCopy :value="order.id" label="订单编号"/></dd>
            <dt>套餐</dt><dd>{{ order.title }}</dd>
            <dt>订单金额</dt><dd>{{ money(order.amount,order.currency) }}</dd>
            <dt>下单时间</dt><dd>{{ adminDate(order.createdAt) }}</dd>
            <dt>到账时间</dt><dd>{{ adminDate(order.paidAt) }}</dd>
          </dl>
          <p v-else>当前站点未找到唯一匹配的已关联订单。账户可能由多个站点共用。</p>
        </section>
      </div>
      <section v-if="item.movements?.length" class="record-funds">
        <h4>争议资金变动</h4>
        <div v-for="(row,i) in item.movements" :key="i">
          <time>{{ time(row.at) }}</time>
          <span>金额 {{ money(row.amount,row.currency) }}</span>
          <span>手续费 {{ money(row.fee,row.currency) }}</span>
          <strong>净额 {{ money(row.net,row.currency) }}</strong>
        </div>
      </section>
    </template>
  </section>
</template>
<style scoped>
.stripe-record{min-width:0;display:grid;gap:12px;padding:14px;border:1px solid var(--ui-line);border-radius:12px;background:var(--ui-wash);color:var(--ui-ink);font-size:13px;line-height:1.6;overflow-wrap:anywhere}
.record-grid{display:grid;grid-template-columns:repeat(2,minmax(0,1fr));gap:12px}
.record-grid>section,.record-evidence,.record-funds{background:var(--ui-paper);border:1px solid var(--ui-line);border-radius:9px;padding:13px;min-width:0}
.stripe-record h4,.stripe-record a{display:flex;align-items:center;gap:5px;color:var(--ui-accent);margin:0 0 7px;font-size:14px}
.stripe-record p,.stripe-record .stamp{color:var(--ui-muted);margin:6px 0 0}
.stripe-record dl{display:grid;grid-template-columns:80px minmax(0,1fr);gap:6px;margin:10px 0 0}
.stripe-record dt{color:var(--ui-muted)}
.stripe-record dd{margin:0}
.stripe-record a{display:inline-flex;margin:10px 0 0;font-size:13px;text-decoration:none}
.record-order{border-top:1px solid var(--ui-line);padding-top:10px}
.record-funds>div{display:flex;align-items:baseline;gap:5px 16px;flex-wrap:wrap;margin:6px 0}
@media(max-width:700px){.stripe-record{padding:8px}.record-grid{grid-template-columns:minmax(0,1fr)}.record-grid>section{padding:10px}.stripe-record dl{grid-template-columns:70px minmax(0,1fr)}}
</style>
