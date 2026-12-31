<script setup>
import { useOperatorPermission } from './operator-permissions.js'
const can = useOperatorPermission()
import StudioTableFocus from './StudioTableFocus.vue'
import AdminCopy from './AdminCopy.vue'
import StudioDialog from './StudioDialog.vue'
import { MessageSquareText, Search } from '@lucide/vue'
import AdminDateRange from './AdminDateRange.vue'
import { adminDate } from './admin-time.js'
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import AdminPagination from './AdminPagination.vue'
import SystemReadNotice from './SystemReadNotice.vue'
import { changedFilters, createSystemRead, emptyPage, queryUrl } from './system-query.js'
import SearchableSelect from './SearchableSelect.vue'

const props = defineProps({ api: Function, dramas: { type: Array, default: () => [] } })
const defaults = () => ({ status: 'PENDING', type: '', dramaId: '', q: '', from: '', to: '' })
const filters = reactive(defaults())
const read = createSystemRead(props.api, args => queryUrl('/api/admin/comments', args), emptyPage())
const result = computed(() => read.data), busy = computed(() => read.busy)
const saving = ref(false), error = ref(''), message = ref(''), reviewing = ref(null), reason = ref('')
const commentDetail = ref(null)
const draft = computed(() => ({ ...filters, q: filters.q.trim() }))
const dirty = computed(() => changedFilters(draft.value, read.applied))
const blocked = computed(() => busy.value || saving.value || !!read.error || dirty.value)
const statuses = { PENDING: '待审核', APPROVED: '已通过', REJECTED: '已拒绝', HIDDEN: '已隐藏' }
const dramaOptions = computed(() => [{ value: '', label: '全部短剧' }, ...props.dramas.map(d => ({ value: d.id, label: d.title, keywords: `${d.en || ''} ${d.id}` }))])
function load(page = 1, size = result.value.size, query = read.applied || defaults()) {
  error.value = ''
  return read.run({ ...query, page, size })
}
function search() {
  if (filters.from && filters.to && filters.to < filters.from) { error.value = '结束日期不能早于开始日期'; return }
  message.value = ''; reviewing.value = null; void load(1, result.value.size, draft.value)
}
function reset() { Object.assign(filters, defaults()); search() }
function openReview(item, status) { reviewing.value = { ...item, nextStatus: status }; reason.value = ''; error.value = ''; message.value = '' }
async function review() {
  if (!reviewing.value || saving.value) return
  const item = reviewing.value; saving.value = true; error.value = ''
  try {
    const outcome = await props.api(`/api/admin/comments/${item.id}/review`, { method: 'PUT', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ expectedStatus: item.status, status: item.nextStatus, reason: reason.value.trim() }) })
    message.value = item.nextStatus !== 'APPROVED' ? '评论' + statuses[item.nextStatus] + '，访客不可见' :
      outcome?.publiclyVisible === true ? '审核通过，访客可见' :
      item.parentId && outcome?.parentStatus !== 'APPROVED' ? '回复审核通过，主评未公开，访客暂时看不到这条回复' :
      '审核通过，请刷新确认公开状态'
    reviewing.value = null
    // A completed review invalidates even the last successful page. Retry the GET only.
    if (!read.applied) return
    const refresh = { ...read.applied, page: result.value.page, size: result.value.size }
    read.clear()
    await read.run(refresh)
  } catch (e) { error.value = e.message }
  finally { saving.value = false }
}
const date = adminDate
onMounted(() => load())
onBeforeUnmount(() => read.clear())
</script>

<template>
  <section class="admin-card admin-comments">
    <div class="section-head"><div><h2 class="studio-panel-title"><MessageSquareText :size="18" aria-hidden="true" />评论审核</h2><p class="admin-hint">发布者可以立即看到自己的评论。审核通过后其他用户才能看到，审核操作会留下记录。</p></div><span v-if="read.applied" class="studio-count">{{ result.total }} 条评论</span></div>
    <form class="admin-filter-grid" @submit.prevent="search">
      <label>审核状态<select v-model="filters.status"><option value="">全部状态</option><option v-for="(name, status) in statuses" :key="status" :value="status">{{ name }}</option></select></label>
      <label>评论类型<select v-model="filters.type"><option value="">全部类型</option><option value="ROOT">主评论</option><option value="REPLY">回复</option></select></label>
      <label>所属短剧<SearchableSelect drama v-model="filters.dramaId" :options="dramaOptions" placeholder="全部短剧" /></label>
      <label>内容 / 昵称 / 邮箱 / 评论编号<input v-model="filters.q" maxlength="255" placeholder="输入关键词" /></label>
      <AdminDateRange v-model:from="filters.from" v-model:to="filters.to" label="提交日期" :disabled="busy" optional @change="search" />
      <div class="review-controls"><button class="admin-primary" :disabled="busy || saving"><Search :size="15" aria-hidden="true" />查询</button><button type="button" class="admin-secondary" :disabled="busy || saving" @click="reset">重置</button></div>
    </form>
    <p v-if="error && !reviewing" class="admin-error" role="alert">{{ error }}</p>
    <StudioDialog v-if="commentDetail" title="评论详情" :subtitle="commentDetail.dramaTitle" @close="commentDetail=null">
      <blockquote v-if="commentDetail.parentId" class="admin-comment-reference">{{ commentDetail.replyToContent || '原评论已删除' }}</blockquote>
      <blockquote class="review-text">{{ commentDetail.content }}</blockquote>
      <dl class="studio-pairs">
        <dt>评论编号</dt><dd>{{ commentDetail.id }} <AdminCopy :value="String(commentDetail.id)" label="评论编号"/></dd>
        <dt>用户</dt><dd>{{ commentDetail.author || commentDetail.subject }}</dd>
        <dt>提交时间</dt><dd>{{ date(commentDetail.createdAt) }}</dd>
        <dt>状态</dt><dd>{{ statuses[commentDetail.status] }}</dd>
        <dt>审核人</dt><dd>{{ commentDetail.reviewedBy || '—' }}</dd>
        <dt>审核备注</dt><dd>{{ commentDetail.reviewReason || '—' }}</dd>
      </dl>
    </StudioDialog>
    <StudioDialog v-if="reviewing" :title="statuses[reviewing.nextStatus].slice(1)+'评论'"
      :subtitle="[reviewing.author,reviewing.dramaTitle].filter(Boolean).join(' · ')" :locked="saving"
      :error="error" @close="reviewing=null;error=''">
      <form class="studio-form" @submit.prevent="review">
        <blockquote v-if="reviewing.parentId" class="admin-comment-reference">主评（{{ statuses[reviewing.parentStatus] || '状态待核对' }}） · {{ reviewing.parentContent || '原文不可用' }}</blockquote>
        <p v-if="reviewing.parentId && reviewing.parentStatus!=='APPROVED'" class="admin-hint">主评未公开，回复通过后仍对访客隐藏。</p>
        <blockquote class="review-text">{{ reviewing.content }}</blockquote>
        <label>审核备注（仅后台可见）<textarea v-model="reason" maxlength="500" rows="3" placeholder="可填写通过、拒绝或隐藏的原因" /></label>
        <div class="studio-form-actions">
          <button type="button" class="admin-secondary" :disabled="saving" @click="reviewing=null;error=''">取消</button>
          <button class="admin-primary" :disabled="saving">{{ saving ? '处理中…' : '确认' + statuses[reviewing.nextStatus].slice(1) }}</button>
        </div>
      </form>
    </StudioDialog>
    <StudioTableFocus adaptive title="评论列表" :page="result.page" :total="result.total" :error="error">
      <p v-if="message" class="admin-hint" role="status">{{ message }}</p>
      <p v-if="dirty && !busy && !read.error" class="admin-hint" role="status">筛选已修改，请查询后再审核或翻页。</p>
      <SystemReadNotice class="admin-error" :query="read" label="评论列表" />
      <div class="table-wrap" :aria-busy="busy"><table><thead><tr><th>用户</th><th>短剧 / 集数</th><th>评论内容</th><th>状态</th><th>提交时间</th><th>最近审核</th><th>操作</th></tr></thead><tbody>
      <tr v-for="item in result.items" :key="item.id"><td>{{ item.author }}<small>{{ item.email }}</small><small>{{ item.subject }}</small></td><td>{{ item.dramaTitle }}<small>{{ item.episode ? 'EP.' + item.episode : '整剧评论' }}</small></td><td class="admin-comment-content"><blockquote v-if="item.parentId" class="admin-comment-reference"><strong>回复 {{ item.replyToAuthor || '已删除的评论' }}</strong><p>{{ item.replyToContent || '原评论已删除' }}</p></blockquote><p class="admin-comment-text">{{ item.content }}</p><small>点赞 {{ item.likeCount || 0 }} · {{ item.parentId ? '回复' : '主评论' }}</small><button type="button" class="comment-detail-action" aria-haspopup="dialog" @click="commentDetail=item">评论详情</button></td><td><span class="comment-state" :class="item.status">{{ statuses[item.status] }}</span><small v-if="item.parentId && item.parentStatus!=='APPROVED'">主评未公开，回复暂不可见</small></td><td>{{ date(item.createdAt) }}</td><td>{{ item.reviewedBy || '—' }}<small>{{ date(item.reviewedAt) }}</small><small>{{ item.reviewReason }}</small></td><td><div class="comment-admin-actions"><button v-if="can('comments.review') && item.status !== 'APPROVED'" class="admin-secondary" :disabled="blocked" aria-haspopup="dialog" @click="openReview(item, 'APPROVED')">通过</button><button v-if="can('comments.review') && item.status === 'PENDING'" class="danger-link" :disabled="blocked" aria-haspopup="dialog" @click="openReview(item, 'REJECTED')">拒绝</button><button v-if="can('comments.review') && item.status === 'APPROVED'" class="danger-link" :disabled="blocked" aria-haspopup="dialog" @click="openReview(item, 'HIDDEN')">隐藏</button></div></td></tr>
      <tr v-if="!result.items.length"><td colspan="7" class="admin-hint">{{ busy ? '正在查询…' : read.error ? '评论列表暂不可用' : '没有匹配的评论' }}</td></tr>
    </tbody></table></div>
    <AdminPagination v-if="read.applied" :page="result.page" :size="result.size" :total="result.total" :busy="blocked" @update:page="load($event)" @update:size="load(1, $event)" />
      </StudioTableFocus>
  </section>
</template>

<style scoped>
.admin-comment-reference{margin:0 0 10px;padding:8px 12px;border-left:3px solid var(--night-accent-border,#bba2db);background:var(--night-subtle,#f6f2fa);max-height:120px;overflow:auto;white-space:pre-wrap;font-size:15px}.admin-comment-reference p{margin:4px 0;color:var(--night-muted,#71647f);overflow-wrap:anywhere}
.admin-comment-text{margin:0;color:var(--night-ink,#272136);font-size:17px;line-height:1.7;white-space:pre-wrap;overflow-wrap:anywhere}.comment-id{margin-top:10px;white-space:normal;color:var(--night-muted,#8a8397);font-size:14px}.comment-id summary{cursor:pointer}
.admin-comments td{vertical-align:top;max-width:230px;overflow-wrap:anywhere}.admin-comments td small{display:block;margin-top:5px;color:var(--night-muted,#8a8397);font-size:14px}.admin-comment-content{min-width:220px;white-space:pre-wrap;line-height:1.7}.comment-admin-actions{display:flex;gap:12px;align-items:center;white-space:nowrap}.comment-state{display:inline-block;white-space:nowrap;padding:5px 9px;border-radius:20px;background:var(--night-accent-soft,#f3ebff);color:var(--night-accent,#7c45a8);font-size:15px}.comment-state.APPROVED{background:var(--night-subtle,#e8f5ee);color:var(--night-success,#287952)}.comment-state.REJECTED,.comment-state.HIDDEN{background:var(--night-subtle,#f9e9ed);color:var(--night-danger,#a3485c)}.comment-review-box{margin:16px 0;padding:18px;border:1px solid var(--night-line,#e0d7ee);border-radius:12px;background:var(--night-raised,#faf7ff)}.comment-review-box h3{margin:0 0 10px}.comment-review-box p{white-space:pre-wrap;overflow-wrap:anywhere;max-height:160px;overflow:auto}.comment-review-box label{display:block;font-size:16px}.comment-review-box textarea{box-sizing:border-box;display:block;width:100%;margin:8px 0 12px;padding:10px;border:1px solid var(--night-edge,#d9d1e5);border-radius:8px;font:inherit}.comment-review-box>div{display:flex;gap:10px}
.review-text{white-space:pre-wrap;overflow-wrap:anywhere;margin:0;background:var(--ui-wash);border-radius:10px;padding:14px 16px;color:var(--ui-ink)}
.admin-comments .comment-detail-action{color:var(--ui-accent);padding:4px 0;margin-top:5px;background:transparent;border:0;font-size:13px}
.admin-comments .comment-detail-action:hover{text-decoration:underline}
.admin-comments .review-text+.studio-pairs{margin-top:14px}
</style>
