<script setup>
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { stripeAppearance, warmStripeClient } from './stripe-loader.js'

const props = defineProps({ config: Object, active: Boolean })
const emit = defineEmits(['ready', 'unavailable'])
const target = ref(null)
let element, disposed = false

onMounted(async () => {
  try {
    const { key, mode, amount, currency } = props.config
    const stripe = await warmStripeClient(key)
    if (disposed) return
    const elements = stripe.elements({ mode, amount, currency, appearance: stripeAppearance,
      paymentMethodTypes: ['card'], paymentMethodCreation: 'manual' })
    element = elements.create('payment', {
      fields: { billingDetails: { email: 'never', address: 'if_required' } },
      terms: { card: 'never' }, wallets: { applePay: 'never', googlePay: 'never', link: 'never' }
    })
    element.on('ready', () => {
      if (!disposed) emit('ready', {
        config: props.config,
        clear: () => element.clear(),
        async paymentMethod(email) {
          const validation = await elements.submit()
          if (validation.error) return validation
          return stripe.createPaymentMethod({ elements, params: { billing_details: { email } } })
        }
      })
    })
    element.on('loaderror', () => { if (!disposed) emit('unavailable') })
    element.mount(target.value)
  } catch {
    if (!disposed) emit('unavailable')
  }
})
onBeforeUnmount(() => { disposed = true; element?.destroy() })
</script>

<template>
  <div class="stripe-preloaded-card" :class="{ 'stripe-preloaded-card-hidden': !active }" :inert="!active || undefined">
    <div ref="target" class="stripe-payment-element"></div>
  </div>
</template>

<style scoped>
.stripe-preloaded-card{margin:20px 0 0;min-height:100px}
.stripe-preloaded-card-hidden{position:absolute;inset:0 0 auto;visibility:hidden;pointer-events:none;margin:0}
</style>
