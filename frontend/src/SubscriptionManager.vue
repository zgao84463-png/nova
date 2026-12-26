<script setup>
import { onMounted, ref } from 'vue'
const props = defineProps({ api: Function }); const emit = defineEmits(['close'])
const items = ref([]), busy = ref(false), error = ref(''), page = ref(1), total = ref(0)
async function load() { busy.value = true; error.value = ''; try { const r = await props.api(`/api/billing/subscriptions?page=${page.value}&size=10`); items.value = r.items; total.value = r.total; page.value = r.page } catch (e) { error.value = e.message } finally { busy.value = false } }
async function move(delta) { page.value += delta; await load() }
onMounted(load)
</script>
<template><div class="modal-backdrop billing-backdrop" @click.self="!busy && emit('close')"><section class="billing-modal subscription-manager" role="dialog" aria-modal="true" aria-label="Manage subscriptions"><button class="billing-close" :disabled="busy" @click="emit('close')" aria-label="Close">×</button><h2>My subscriptions</h2><p v-if="error" role="alert" class="billing-error">{{ error }}</p><p v-if="busy" role="status">Loading…</p><p v-if="!busy && !items.length">No subscriptions yet.</p><article v-for="item in items" :key="item.id"><strong>{{ item.title }}</strong><p v-if="item.kind === 'TIME' && item.access_until">VIP access through {{ new Date(item.access_until).toLocaleString() }}</p><p v-else-if="item.period_end">Paid through {{ new Date(item.period_end).toLocaleString() }}</p><p v-if="item.cancel_at_period_end">Automatic renewal cancelled.</p></article><div v-if="total > 10"><button :disabled="busy || page <= 1" @click="move(-1)">Previous</button> {{ page }} <button :disabled="busy || page * 10 >= total" @click="move(1)">Next</button></div></section></div></template>
<style scoped>.subscription-manager{padding-top:50px;color:#eee}.subscription-manager article{border:1px solid #d7b46d;border-radius:10px;padding:15px;margin:15px 0}.subscription-manager p{font-size:13px;line-height:1.6}.subscription-manager h2{font-size:23px}</style>
