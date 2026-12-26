<script setup>
defineProps({ actions: Boolean })
</script>
<template>
  <div class="payment-form-skeleton" role="status" aria-label="Loading secure payment form" aria-live="polite">
    <div class="payment-skeleton-card" aria-hidden="true">
      <span class="payment-skeleton-heading"></span>
      <span class="payment-skeleton-label"></span><span class="payment-skeleton-input"></span>
      <div class="payment-skeleton-row"><div><span class="payment-skeleton-label"></span><span class="payment-skeleton-input"></span></div><div><span class="payment-skeleton-label"></span><span class="payment-skeleton-input"></span></div></div>
      <span class="payment-skeleton-copy"></span><span class="payment-skeleton-copy payment-skeleton-short"></span>
    </div>
    <template v-if="actions"><div class="payment-skeleton-pay" aria-hidden="true"></div><div class="payment-skeleton-wallets" aria-hidden="true"><span></span><span></span></div></template>
  </div>
</template>
<style scoped>
.payment-form-skeleton{width:100%;pointer-events:none}.payment-skeleton-card{min-height:278px;box-sizing:border-box;padding:18px 16px;border:1px solid #2c2c2c;border-radius:8px;background:#101010}
.payment-skeleton-card span{display:block;background:linear-gradient(100deg,#262626 20%,#343434 45%,#262626 70%);background-size:220% 100%;animation:payment-shimmer 1.5s linear infinite;border-radius:5px}
.payment-skeleton-heading{width:76px;height:15px;margin:0 0 25px}.payment-skeleton-label{width:90px;height:10px;margin:0 0 9px}.payment-skeleton-input{height:43px;margin:0 0 17px;border:1px solid #383838}.payment-skeleton-row{display:grid;grid-template-columns:1fr 1fr;gap:12px}.payment-skeleton-copy{height:10px;margin-top:12px}.payment-skeleton-short{width:76%}.payment-skeleton-pay{height:50px;margin-top:18px;border:1px solid #76613c;border-radius:12px;background:#4c3e25}.payment-skeleton-wallets{display:flex;gap:8px;margin-top:28px}.payment-skeleton-wallets span{height:48px;flex:1;border:1px solid #34302a;border-radius:8px;background:#101010}
@keyframes payment-shimmer{to{background-position:-220% 0}}@media(prefers-reduced-motion:reduce){.payment-skeleton-card span{animation:none}}
</style>
