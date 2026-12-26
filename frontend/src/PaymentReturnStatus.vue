<script setup>
defineProps({ state: Object })
defineEmits(['check'])
</script>

<template>
  <section class="payment-return-status" aria-label="Payment status" :aria-busy="state.busy">
    <div aria-live="polite">
      <strong>{{ state.phase === 'refreshing' ? 'Payment received' : 'Confirming your payment' }}</strong>
      <p>{{ state.phase === 'refreshing' ? 'Updating your account. Please do not pay again.' : state.phase === 'unavailable' ? 'Unable to check right now. Your payment may still have completed. Please check again before paying.' : state.exhausted ? 'Confirmation is taking longer than usual. Check this order again; please do not pay again.' : 'Your payment is being checked. Please do not pay again.' }}</p>
    </div>
    <button type="button" :disabled="state.busy" @click="$emit('check')">{{ state.busy ? 'Checking…' : 'Check payment status' }}</button>
  </section>
</template>

<style scoped>
.payment-return-status{position:fixed;z-index:190;bottom:max(16px,env(safe-area-inset-bottom));left:50%;transform:translateX(-50%);box-sizing:border-box;width:calc(100% - 32px);max-width:560px;max-height:45dvh;overflow:auto;display:flex;align-items:center;gap:16px;padding:16px 18px;border:1px solid #dab87b;border-radius:16px;background:#18151ff5;color:#fff;box-shadow:0 8px 40px #0009;font-size:14px;line-height:1.5;text-align:left}
.payment-return-status strong{font-size:16px;color:#ffe0ab}.payment-return-status p{margin:5px 0 0;color:#e1dce6;overflow-wrap:anywhere}.payment-return-status button{flex-shrink:0;min-height:44px;max-width:100%;padding:10px 14px;border:1px solid #f0d09c;border-radius:10px;background:#eed1a2;color:#241a0d;font:inherit;font-weight:700;cursor:pointer}.payment-return-status button:disabled{opacity:.65;cursor:wait}.payment-return-status button:focus-visible{outline:2px solid #fff;outline-offset:3px}
@media(max-width:520px){.payment-return-status{align-items:stretch;flex-direction:column;gap:10px;padding:14px}.payment-return-status button{width:100%}}
</style>
