<script setup lang="ts">
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { AlbumRequestError, albumError, listEventMembers, type EventMember } from '../api/album'

const props = defineProps<{ eventId: string; token: string }>()
const request = new AbortController()
const members = ref<EventMember[]>([])
const loading = ref(false)
const error = ref('')

async function loadMembers() {
  if (loading.value || request.signal.aborted) return
  loading.value = true
  error.value = ''
  members.value = []
  try {
    const result = await listEventMembers(props.eventId, props.token, request.signal)
    if (!request.signal.aborted) members.value = result
  } catch (cause) {
    if (request.signal.aborted) return
    error.value = cause instanceof AlbumRequestError && cause.status === 403
      ? '当前身份无法查看该活动的成员名单。'
      : albumError(cause)
  } finally {
    loading.value = false
  }
}

onMounted(loadMembers)
onBeforeUnmount(() => request.abort())
</script>

<template>
  <section class="member-panel" aria-label="成员与角色">
    <p v-if="loading" role="status">正在读取活动成员…</p>
    <div v-else-if="error" class="member-error">
      <p class="error-message" role="alert">{{ error }}</p>
      <button type="button" class="button" @click="loadMembers">重试成员列表</button>
    </div>
    <p v-else-if="!members.length" class="muted">暂无成员。</p>
    <ul v-else class="members-list">
      <li v-for="member in members" :key="member.userId">
        <span class="member-name">{{ member.displayName || member.userId }}</span>
        <span class="member-role">{{ member.role === 'ORGANIZER' ? '发起人' : '参与者' }}</span>
      </li>
    </ul>
  </section>
</template>

<style scoped>
.member-panel { border: 1px solid var(--line); border-radius: 6px; padding: 10px 12px; }
.member-error { display: grid; justify-items: start; gap: 8px; }
.members-list { display: grid; gap: 6px; list-style: none; padding: 0; margin: 0; }
.members-list li { display: grid; grid-template-columns: minmax(0, 1fr) auto; gap: 12px; align-items: baseline; }
.member-name { overflow-wrap: anywhere; }
.member-role { color: var(--muted); font-size: .875rem; }
</style>
