<script setup lang="ts">
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { AlbumRequestError, albumError, localTokenKey } from '../api/album'
import { useBrowserSession } from '../api/browserSession'
import { acceptInvitation } from '../api/invitations'
import BrowserLogin from '../components/BrowserLogin.vue'

const route = useRoute()
const invitation = computed(() => route.hash.slice(1))
const valid = computed(() => /^[A-Za-z0-9_-]{43}$/.test(invitation.value))
const browser = useBrowserSession()
const demo = computed(() => browser.value?.oidcEnabled === false)
const token = ref(sessionStorage.getItem(localTokenKey) ?? '')
const activeId = computed(() => demo.value ? token.value : browser.value?.userId)
const enteredToken = ref('')
const eventId = ref('')
const busy = ref(false)
const error = ref('')
let request: AbortController | undefined
onBeforeUnmount(() => request?.abort())
watch([invitation, activeId], () => {
  request?.abort()
  request = undefined
  eventId.value = ''
  error.value = ''
  busy.value = false
})

function connect() {
  const value = enteredToken.value.trim()
  if (!value) return
  sessionStorage.setItem(localTokenKey, value)
  token.value = value
  enteredToken.value = ''
  error.value = ''
}

function disconnect() {
  sessionStorage.removeItem(localTokenKey)
  token.value = ''
  eventId.value = ''
  error.value = ''
}

async function accept() {
  if (!valid.value || !activeId.value || busy.value) return
  const controller = new AbortController()
  request = controller
  busy.value = true
  error.value = ''
  try {
    const accepted = await acceptInvitation(invitation.value, demo.value ? token.value : '', controller.signal)
    if (!controller.signal.aborted) eventId.value = accepted.eventId
  } catch (cause) {
    if (controller.signal.aborted) return
    const status = cause instanceof AlbumRequestError ? cause.status : undefined
    const messages: Record<number, string> = {
      404: '邀请不存在，请向活动发起人确认链接。',
      409: '邀请已撤销，请向活动发起人索取新链接。',
      410: '邀请已过期，请向活动发起人索取新链接。',
      422: '邀请已由另一个账号领取，请向活动发起人索取新链接。',
    }
    error.value = messages[status ?? 0] ?? albumError(cause)
  } finally {
    if (request === controller) {
      request = undefined
      busy.value = false
    }
  }
}
</script>

<template>
  <section class="events-page">
    <header class="events-heading">
      <h1>加入活动</h1>
    </header>
    <div class="health-panel event-form">
      <p v-if="!valid" role="alert">邀请链接不完整，请向活动发起人索取新链接。</p>
      <template v-else-if="eventId">
        <p role="status">已加入活动。</p>
        <RouterLink :to="{ path: '/album', query: { event: eventId } }" replace class="button primary">打开活动相册</RouterLink>
      </template>
      <template v-else>
        <BrowserLogin v-if="!demo" />
        <form v-if="demo && !token" class="event-form" @submit.prevent="connect">
          <label for="invite-token">本机联调令牌</label>
          <input id="invite-token" v-model="enteredToken" type="password" required autocomplete="off" />
          <button type="submit" class="button">连接联调身份</button>
        </form>
        <template v-if="activeId">
          <p v-if="error" class="error-message" role="alert">{{ error }}</p>
          <button class="button primary" :disabled="busy" type="button" @click="accept">{{ busy ? '正在确认…' : '接受邀请' }}</button>
          <button v-if="demo" class="button" :disabled="busy" type="button" @click="disconnect">切换联调身份</button>
        </template>
      </template>
    </div>
  </section>
</template>

<style scoped>
.events-page { max-width: 560px; margin: 0 auto; padding: 36px 16px; }
.events-heading { margin-bottom: 16px; }
.event-form { display: grid; gap: 12px; justify-items: start; }
input { min-height: 44px; max-width: 100%; font: inherit; }
</style>
