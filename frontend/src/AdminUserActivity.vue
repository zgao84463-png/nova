<script setup>
import StudioDialog from './StudioDialog.vue'
import { adminDate } from './admin-time.js'
import AdminPagination from './AdminPagination.vue'
import AdminUserConsumption from './AdminUserConsumption.vue'
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { watchStates, watchTime } from './watch-format.js'
const props = defineProps({ api: Function, user: Object })
const emit = defineEmits(['close'])
const tab = ref('activity')
const page=ref(1),size=ref(20),total=ref(0)
const items = ref([]), error = ref(''), loading = ref(true)
let generation = 0
const names = { WATCH_EXIT: '离开播放', WATCH_ENDED: '播放结束', VIEW_DRAMA: '浏览短剧', PAGE_VIEW: '浏览页面', PLAY: '播放剧集', COIN_PAYWALL: '金币套餐弹窗展示', TIME_PAYWALL: '时间订阅弹窗展示', REGISTER: '邮箱注册', LOGIN: '邮箱登录', CHECKOUT: '创建订单（无需付款）', RECHARGE: '金币充值（模拟）', SUBSCRIBE: '时间订阅（模拟）', UNLOCK: '金币解锁', BATCH_UNLOCK: '批量购买' }
async function load(next=1,limit=size.value){const version=++generation;loading.value=true;error.value='';try{const result=await props.api('/api/admin/users/'+encodeURIComponent(props.user.subject)+'/activity-page?'+new URLSearchParams({page:next,size:limit}));if(version===generation){items.value=result.items;page.value=result.page;size.value=result.size;total.value=result.total}}catch(e){if(version===generation)error.value=e.message}finally{if(version===generation)loading.value=false}}
onBeforeUnmount(()=>{generation++})
onMounted(()=>load())
</script>
<template>
  <StudioDialog title="用户行为" size="full" stable class="account-activity-panel"
    :subtitle="(user.display_name || user.email || user.subject)+' · 游客登录后的记录归入账户'" close-label="关闭记录" @close="emit('close')">
    <div class="user-behavior-tabs" role="group" aria-label="用户行为类型"><button type="button" :class="{ 'admin-secondary': tab !== 'activity' }" :aria-pressed="tab === 'activity'" @click="tab = 'activity'">行为记录</button><button type="button" :class="{ 'admin-secondary': tab !== 'consumption' }" :aria-pressed="tab === 'consumption'" @click="tab = 'consumption'">消费行为</button></div>
    <AdminUserConsumption v-if="tab === 'consumption'" :api="api" :user="user" />
    <template v-else>
    <p v-if="error" role="alert">{{ error }}</p>
    <div class="table-wrap"><table><thead><tr><th>行为</th><th>剧集 / 订单</th><th>退出位置 / 视频时长</th><th>观看时长</th><th>离开方式</th><th>时间（UTC−7）</th></tr></thead><tbody><tr v-for="(item,index) in items" :key="index"><td>{{ item.event_name === 'REGISTER' && item.content_id === 'guest_checkout' ? '游客注册（首次结账）' : names[item.event_name] || item.event_name }}</td><td>{{ item.drama_title ? item.drama_title + ' · EP.' + item.episode_number : item.content_id || '—' }}</td><td>{{ item.position_seconds == null ? '—' : watchTime(item.position_seconds) + ' / ' + (item.duration_seconds > 0 ? watchTime(item.duration_seconds) : '未知') }}</td><td>{{ item.watched_seconds == null ? '—' : watchTime(item.watched_seconds) }}</td><td>{{ watchStates[item.exit_reason] || '—' }}</td><td>{{ adminDate(item.created_at) }}</td></tr><tr v-if="!items.length"><td colspan="6" class="admin-hint">{{ loading ? '正在加载…' : '暂无记录' }}</td></tr></tbody></table></div>
    <AdminPagination :page="page" :size="size" :total="total" :busy="loading" @update:page="load($event)" @update:size="load(1,$event)" />
    </template>
  </StudioDialog>
</template>
<style scoped>
.user-behavior-tabs{display:flex;gap:10px;flex-wrap:wrap;margin:16px 0}.user-behavior-tabs button{min-width:100px}
</style>
