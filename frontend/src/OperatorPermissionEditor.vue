<script setup>
import { onMounted, ref } from 'vue'
import StudioDialog from './StudioDialog.vue'
import OperatorPermissionFields from './OperatorPermissionFields.vue'
import { useAdminConfirm } from './admin-confirm.js'
import { permissionSummary } from './operator-permissions.js'

const props = defineProps({ api: Function, operator: Object })
const emit = defineEmits(['close', 'saved'])
const confirmAction = useAdminConfirm()
const menus = ref([]), granted = ref([]), loading = ref(false), saving = ref(false), error = ref('')
const path = '/api/admin/operators/' + props.operator.id + '/permissions'
async function load() {
  loading.value = true
  error.value = ''
  try {
    const data = await props.api(path)
    menus.value = data.menus
    granted.value = data.granted
  } catch (e) {
    error.value = e.message
  } finally {
    loading.value = false
  }
}
async function save() {
  if (loading.value || saving.value || !menus.value.length) return
  const summary = permissionSummary(menus.value, granted.value)
  if (!await confirmAction(`${props.operator.name}（${props.operator.username}）的两站权限将立即更新。\n\n${summary}`, '确认修改权限')) return
  saving.value = true
  error.value = ''
  try {
    await props.api(path, { method: 'PUT', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(granted.value) })
    emit('saved')
    emit('close')
  } catch (e) {
    error.value = e.message
  } finally {
    saving.value = false
  }
}
onMounted(load)
</script>
<template>
  <StudioDialog :title="'权限分配 · '+operator.name" subtitle="NOVA 和 GLOWS 共用账号和权限。保存后立即生效。"
    :error="error" :locked="saving" close-label="关闭权限分配" @close="emit('close')">
    <p v-if="loading" role="status">正在读取当前权限…</p>
    <OperatorPermissionFields v-else-if="menus.length" v-model="granted" :menus="menus" :disabled="saving" />
    <button v-else class="admin-secondary" @click="load">重新读取权限</button>
    <template #footer>
      <button class="admin-secondary" :disabled="saving" @click="emit('close')">取消</button>
      <button class="admin-primary" :disabled="loading || saving || !menus.length" @click="save">{{ saving ? '保存中…' : '保存权限' }}</button>
    </template>
  </StudioDialog>
</template>
