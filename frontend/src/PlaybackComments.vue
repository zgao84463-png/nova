<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue'
import CloseIcon from './CloseIcon.vue'
import CommentEntry from './CommentEntry.vue'
import './playback-comments.css'

const props = defineProps({ api: Function, dramaId: Number, title: String, episode: Number, authenticated: Boolean, locale: String })
const emit = defineEmits(['close', 'login', 'count'])
const zh = computed(() => props.locale === 'zh-CN')
const text = (en, cn) => zh.value ? cn : en
const sheet = ref(null), result = ref({ items: [], total: 0, page: 1, size: 20 })
const loading = ref(false), sending = ref(false), draft = ref(''), error = ref(''), notice = ref('')
const threads = ref({}), liking = ref({}), replyTarget = ref(null)
const total = computed(() => result.value.commentTotal ?? result.value.total)
const length = computed(() => Array.from(draft.value.trim()).length)
const viewHeight = ref(window.visualViewport?.height || innerHeight), viewTop = ref(window.visualViewport?.offsetTop || 0)
let previousFocus, generation = 0, alive = true
function viewport() { viewHeight.value = window.visualViewport?.height || innerHeight; viewTop.value = window.visualViewport?.offsetTop || 0 }
async function load(page = 1) {
  const version = ++generation; loading.value = true; error.value = ''
  try {
    const data = await props.api(`/api/dramas/${props.dramaId}/comments?page=${page}&size=20`)
    if (alive && version === generation) { result.value = data; threads.value = {}; replyTarget.value = null; emit('count', total.value) }
  } catch (e) { if (alive && version === generation) error.value = e.message }
  finally { if (alive && version === generation) loading.value = false }
}
async function reply(item) {
  if (!props.authenticated) { emit('login'); return }
  if (sending.value) return
  replyTarget.value = item; notice.value = ''; await nextTick(); sheet.value?.querySelector('#comment-draft')?.focus()
}
async function loadReplies(root, more = false) {
  if (!threads.value[root.id]) threads.value[root.id] = { items: [], total: root.replyCount || 0, page: 0, open: true, busy: false, error: '', sequence: 0 }
  const thread = threads.value[root.id]
  if (thread.busy) return
  thread.open = true; thread.busy = true; thread.error = ''
  const version = generation, sequence = ++thread.sequence, page = more ? thread.page + 1 : 1
  try {
    const data = await props.api(`/api/dramas/${props.dramaId}/comments/${root.id}/replies?page=${page}&size=10`)
    if (!alive || version !== generation || sequence !== thread.sequence) return
    const items = more ? [...thread.items, ...data.items] : data.items
    thread.items = [...new Map(items.map(item => [item.id, item])).values()]; thread.total = data.total; thread.page = data.page
    root.replyCount = data.total
    if (data.commentTotal != null) { result.value.commentTotal = data.commentTotal; emit('count', total.value) }
  } catch (e) { if (alive && version === generation && sequence === thread.sequence) { thread.error = e.message; if (e.status === 404) thread.items = [] } }
  finally { if (alive && sequence === thread.sequence) thread.busy = false }
}
async function like(item) {
  if (!props.authenticated) { emit('login'); return }
  if (liking.value[item.id]) return
  liking.value[item.id] = true; error.value = ''
  try {
    const data = await props.api(`/api/dramas/${props.dramaId}/comments/${item.id}/like`, { method: 'PUT', body: JSON.stringify({ liked: !item.liked }) })
    if (alive) { item.liked = data.liked; item.likeCount = data.likeCount }
  } catch (e) { if (alive) error.value = e.message }
  finally { if (alive) delete liking.value[item.id] }
}
async function submit() {
  if (sending.value || !length.value || length.value > 1000) return
  if (!props.authenticated) { emit('login'); return }
  sending.value = true; error.value = ''; notice.value = ''
  try {
    const target = replyTarget.value
    const body = { content: draft.value.trim(), episode: props.episode }
    if (target) body.replyToId = target.id
    const item = await props.api(`/api/dramas/${props.dramaId}/comments`, { method: 'POST', body: JSON.stringify(body) })
    if (alive) {
      if (target) {
        const root = result.value.items.find(root => root.id === (target.parentId || target.id))
        if (root) {
          if (!threads.value[root.id]) threads.value[root.id] = { items: [], total: root.replyCount || 0, page: 0, open: true, busy: false, error: '', sequence: 0 }
          const thread = threads.value[root.id]
          thread.sequence++; thread.busy = false; thread.open = true
          const exists = thread.items.some(existing => existing.id === item.id)
          thread.items = [item, ...thread.items.filter(existing => existing.id !== item.id)]
          thread.total += exists ? 0 : 1; root.replyCount = thread.total
          result.value.commentTotal = total.value + (exists ? 0 : 1); emit('count', total.value)
          draft.value = ''; replyTarget.value = null; notice.value = text('Comment posted.', '评论已发布。')
          await loadReplies(root)
        }
        return
      }
      // 使用服务端保存后的正文立即回显；随后的查询失败也不会丢失已提交的评论。
      generation++
      const exists = result.value.items.some(existing => existing.id === item.id)
      result.value = { ...result.value, page: 1, commentTotal: total.value + (exists ? 0 : 1), total: result.value.total + (exists ? 0 : 1), items: [item, ...result.value.items.filter(existing => existing.id !== item.id)].slice(0, result.value.size) }
      emit('count', total.value)
      draft.value = ''; notice.value = text('Comment posted.', '评论已发布。')
      sheet.value?.querySelector('.comments-list')?.scrollTo({ top: 0 })
      await load(1)
    }
  } catch (e) { if (alive) error.value = e.message }
  finally { if (alive) sending.value = false }
}
function trap(event) {
  if (event.key !== 'Tab') return
  const elements = [...sheet.value.querySelectorAll('button:not([disabled]),textarea:not([disabled])')].filter(el => el.getClientRects().length)
  const first = elements[0], last = elements.at(-1)
  if (event.shiftKey && document.activeElement === first) { event.preventDefault(); last?.focus() }
  else if (!event.shiftKey && document.activeElement === last) { event.preventDefault(); first?.focus() }
  // App has its own outer dialog focus trap; this sheet handles its textarea locally.
  event.stopPropagation()
}
onMounted(async () => {
  previousFocus = document.activeElement
  window.visualViewport?.addEventListener('resize', viewport); window.visualViewport?.addEventListener('scroll', viewport)
  await nextTick(); sheet.value?.querySelector('button')?.focus({ preventScroll: true }); void load()
})
onBeforeUnmount(() => { alive = false; generation++; window.visualViewport?.removeEventListener('resize', viewport); window.visualViewport?.removeEventListener('scroll', viewport); previousFocus?.focus({ preventScroll: true }) })
defineExpose({ dismiss: () => emit('close') })
</script>

<template>
  <div class="comments-backdrop" :style="{ '--comment-height': viewHeight + 'px', '--comment-top': viewTop + 'px' }" @click.self="emit('close')">
    <section ref="sheet" class="comments-sheet" role="dialog" aria-modal="true" aria-labelledby="comments-title" tabindex="-1" @keydown="trap" @keydown.esc.stop="emit('close')">
      <span class="comments-handle" aria-hidden="true"></span>
      <header class="comments-header"><div><h2 id="comments-title">{{ text('Comments', '评论') }} <small>{{ total.toLocaleString() }}</small></h2><p>{{ title }}</p></div><button type="button" class="comments-close" :aria-label="text('Close comments', '关闭评论')" @click="emit('close')"><CloseIcon /></button></header>
      <div class="comments-list" :aria-busy="loading">
        <p v-if="loading" class="comments-empty" role="status">{{ text('Loading comments…', '正在加载评论…') }}</p>
        <div v-for="item in result.items" :key="item.id" class="comment-thread">
          <CommentEntry :item="item" :locale="locale" :busy="!!liking[item.id]" @reply="reply" @like="like" />
          <button v-if="item.replyCount || threads[item.id]" type="button" class="comment-replies-toggle" :aria-expanded="!!threads[item.id]?.open" @click="threads[item.id]?.open ? threads[item.id].open = false : loadReplies(item)">{{ threads[item.id]?.open ? text('Hide replies', '收起回复') : text('View replies', '查看回复') + ' (' + (item.replyCount || 0) + ')' }}</button>
          <div v-if="threads[item.id]?.open" class="comment-replies">
            <CommentEntry v-for="entry in threads[item.id].items" :key="entry.id" :item="entry" :locale="locale" :busy="!!liking[entry.id]" @reply="reply" @like="like" />
            <p v-if="threads[item.id].busy" class="comment-thread-status" role="status">{{ text('Loading replies…', '正在加载回复…') }}</p>
            <p v-if="threads[item.id].error" class="comment-thread-status" role="alert">{{ threads[item.id].error }} <button type="button" @click="loadReplies(item)">{{ text('Retry', '重试') }}</button></p>
            <button v-if="!threads[item.id].busy && threads[item.id].items.length < threads[item.id].total" type="button" class="comment-replies-toggle" @click="loadReplies(item, true)">{{ text('More replies', '更多回复') }}</button>
          </div>
        </div>
        <p v-if="!loading && !result.items.length" class="comments-empty">{{ text('No comments yet. Start the conversation.', '暂无评论，来聊聊这部剧吧。') }}</p>
        <nav v-if="result.total > result.size" class="comments-pages" :aria-label="text('Comment pages', '评论分页')"><button :disabled="loading || sending || result.page <= 1" @click="load(result.page - 1)">{{ text('Previous', '上一页') }}</button><span>{{ result.page }} / {{ Math.ceil(result.total / result.size) }}</span><button :disabled="loading || sending || result.page * result.size >= result.total" @click="load(result.page + 1)">{{ text('Next', '下一页') }}</button></nav>
      </div>
      <p v-if="error" class="comments-error" role="alert">{{ error }} <button type="button" :disabled="loading || sending" @click="load(result.page)">{{ text('Refresh', '刷新') }}</button></p>
      <p v-if="notice" class="comments-notice" role="status">{{ notice }}</p>
      <form v-if="authenticated" class="comment-composer" @submit.prevent="submit">
        <div v-if="replyTarget" class="comment-replying"><span>{{ text('Replying to', '回复') }} {{ replyTarget.own ? text('You', '我') : replyTarget.author }}</span><button type="button" :disabled="sending" @click="replyTarget = null">{{ text('Cancel reply', '取消回复') }}</button></div>
        <label for="comment-draft">{{ text('Your comment', '发表看法') }}</label><textarea id="comment-draft" v-model="draft" rows="2" maxlength="2000" :disabled="sending" :placeholder="text('What do you think of this drama?', '聊聊你对这部剧的看法…')" aria-describedby="comment-length" />
        <div><p id="comment-length"><span :class="{ invalid: length > 1000 }">{{ length }}/1000</span></p><button type="submit" :disabled="sending || !length || length > 1000">{{ sending ? text('Sending…', '提交中…') : text('Post', '发布') }}</button></div>
      </form>
      <div v-else class="comments-signin"><p>{{ text('Sign in to leave a comment.', '登录后即可发表评论。') }}</p><button type="button" @click="emit('login')">{{ text('Sign in to comment', '登录发表评论') }}</button></div>
    </section>
  </div>
</template>
