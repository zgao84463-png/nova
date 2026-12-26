<script setup>
import { computed } from 'vue'
const props = defineProps({ item: Object, locale: String, busy: Boolean })
defineEmits(['reply', 'like'])
const zh = computed(() => props.locale === 'zh-CN')
const date = computed(() => { const d = new Date(props.item.createdAt); return Number.isNaN(d.getTime()) ? '' : d.toLocaleDateString(zh.value ? 'zh-CN' : 'en-US', { month: 'short', day: 'numeric', year: 'numeric' }) })
</script>
<template>
  <article class="comment-item" :data-comment-id="item.id">
    <span class="comment-avatar" aria-hidden="true">{{ Array.from(item.author || 'V')[0].toUpperCase() }}</span>
    <div><div class="comment-byline"><strong>{{ item.own ? (zh ? '我' : 'You') : item.author }}</strong><time>{{ date }}</time></div>
      <small v-if="item.episode">EP.{{ item.episode }}</small>
      <small v-if="item.replyToAuthor" class="comment-target">{{ zh ? '回复' : 'Replying to' }} {{ item.replyToAuthor }}</small>
      <p>{{ item.content }}</p>
      <div class="comment-actions"><button type="button" @click="$emit('reply', item)">{{ zh ? '回复' : 'Reply' }}</button><button type="button" class="comment-like" :class="{ liked: item.liked }" :aria-label="zh ? '点赞评论' : 'Like comment'" :aria-pressed="!!item.liked" :disabled="busy" @click="$emit('like', item)"><svg viewBox="0 0 24 24" aria-hidden="true"><path d="M20.8 4.6a5.5 5.5 0 0 0-7.8 0L12 5.7l-1.1-1.1a5.5 5.5 0 0 0-7.8 7.8L12 21l8.8-8.6a5.5 5.5 0 0 0 0-7.8Z" /></svg><span>{{ Number(item.likeCount || 0).toLocaleString() }}</span></button></div>
    </div>
  </article>
</template>
