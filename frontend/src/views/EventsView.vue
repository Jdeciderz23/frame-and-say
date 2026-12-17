<script setup lang="ts">
import { computed, ref } from 'vue'
import { localTokenKey } from '../api/album'
import { useBrowserSession } from '../api/browserSession'
import BrowserLogin from '../components/BrowserLogin.vue'
import MemberEvents from '../components/MemberEvents.vue'

const browser = useBrowserSession()
const demo = computed(() => browser.value?.oidcEnabled === false)
const token = ref(sessionStorage.getItem(localTokenKey) ?? '')
const activeId = computed(() => demo.value ? token.value : browser.value?.userId)
const enteredToken = ref('')

function connect() {
  const value = enteredToken.value.trim()
  if (!value) return
  sessionStorage.setItem(localTokenKey, value)
  token.value = value
  enteredToken.value = ''
}

function disconnect() {
  sessionStorage.removeItem(localTokenKey)
  token.value = ''
}
</script>

<template>
  <section class="page-width">
    <header class="page-heading events-heading">
      <h1>我的活动</h1>
      <BrowserLogin v-if="!demo" />
      <button v-else-if="token" type="button" class="button secondary" @click="disconnect">断开联调身份</button>
    </header>
    <MemberEvents v-if="activeId" :key="activeId" :token="demo ? token : ''" />
    <form v-else-if="demo" class="surface-panel form-stack connection-form" @submit.prevent="connect">
      <label for="events-token">本机联调令牌</label>
      <p id="token-help" class="muted">使用本机的合成身份查看或创建选片活动。</p>
      <input id="events-token" v-model="enteredToken" type="password" autocomplete="off" required aria-describedby="token-help" />
      <button class="button primary" type="submit">连接活动</button>
    </form>
  </section>
</template>

<style scoped>
.events-heading { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; }
.connection-form { max-width: 520px; }
</style>
