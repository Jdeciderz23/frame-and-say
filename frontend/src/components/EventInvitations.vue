<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { albumError } from '../api/album'
import { createInvitation, listInvitations, revokeInvitation, type Invitation } from '../api/invitations'

const props = defineProps<{ eventId: string; token: string }>()
const invitations = ref<Invitation[]>([])
const latest = ref<{ id: string; url: string }>()
const busy = ref(false)
const error = ref('')
const feedback = ref('')
const requests = new AbortController()
const labels = { ACTIVE: '可使用', REVOKED: '已撤销', EXPIRED: '已过期', ACCEPTED: '已领取' }
const date = new Intl.DateTimeFormat('zh-CN', { dateStyle: 'short', timeStyle: 'short' })
const linkId = computed(() => `invite-link-${props.eventId}`)

async function update(action: () => Promise<void>) {
  if (busy.value) return
  busy.value = true
  error.value = ''
  feedback.value = ''
  try {
    await action()
  } catch (cause) {
    if (!requests.signal.aborted) error.value = albumError(cause)
  } finally {
    busy.value = false
  }
}

function reload() {
  return update(async () => {
    invitations.value = await listInvitations(props.eventId, props.token, requests.signal)
    if (latest.value && !invitations.value.some(item => item.id === latest.value?.id && item.status === 'ACTIVE')) {
      latest.value = undefined
    }
  })
}

function generate() {
  return update(async () => {
    const { id, expiresAt, token } = await createInvitation(props.eventId, props.token, requests.signal)
    const url = new URL('/invite', window.location.origin)
    url.hash = token
    latest.value = { id, url: url.href }
    invitations.value = [{ id, expiresAt, status: 'ACTIVE' }, ...invitations.value]
    feedback.value = `邀请 ${id} 已生成。请复制链接发送给同行者。`
  })
}

function revoke(id: string) {
  return update(async () => {
    const result = await revokeInvitation(props.eventId, id, props.token, requests.signal)
    invitations.value = invitations.value.map(item => item.id === id ? result : item)
    if (latest.value?.id === id) latest.value = undefined
    feedback.value = `邀请 ${result.id} 已撤销。`
  })
}

onMounted(reload)
onBeforeUnmount(() => requests.abort())
</script>

<template>
  <section class="invitations" aria-label="活动邀请">
    <div class="invite-actions">
      <button class="button primary" :disabled="busy" type="button" @click="generate">生成邀请</button>
      <button class="button" :disabled="busy" type="button" @click="reload">刷新邀请</button>
    </div>
    <p v-if="error" class="error-message" role="alert">{{ error }}</p>
    <p v-if="feedback" role="status">{{ feedback }}</p>
    <div v-if="latest">
      <label :for="linkId">本次邀请链接</label>
      <input :id="linkId" :value="latest.url" readonly @focus="($event.target as HTMLInputElement).select()" />
    </div>
    <ul v-if="invitations.length">
      <li v-for="invite in invitations" :key="invite.id">
        <div class="invite-info">
          <span>编号 {{ invite.id }}</span>
          <span>{{ labels[invite.status] }} · {{ date.format(new Date(invite.expiresAt)) }} 截止</span>
        </div>
        <button v-if="invite.status === 'ACTIVE'" class="button" :disabled="busy" type="button"
          :aria-label="`撤销邀请 ${invite.id}`" @click="revoke(invite.id)">撤销邀请</button>
      </li>
    </ul>
  </section>
</template>

<style scoped>
.invitations, ul { display: grid; gap: 8px; }
.invite-actions, li { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; }
ul { padding: 0; margin: 0; list-style: none; }
li { justify-content: space-between; }
.invite-info { display: grid; gap: 4px; min-width: 0; overflow-wrap: anywhere; }
.invitations input { width: 100%; }
button { min-height: 44px; padding: 8px 12px; }
</style>
