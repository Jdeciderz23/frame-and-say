<script setup lang="ts">
import { ref } from 'vue'
import { useRoute } from 'vue-router'
import { browserSession, browserSessionError, logoutBrowser, refreshBrowserSession, startBrowserLogin } from '../api/browserSession'

const route = useRoute()
const busy = ref(false)
const logoutError = ref('')

function login() {
  startBrowserLogin(route.fullPath, route.path === '/events' && route.query.login === 'failed')
}

async function logout() {
  busy.value = true
  logoutError.value = ''
  try {
    await logoutBrowser()
  } catch {
    logoutError.value = '无法退出登录，请重试。'
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <div class="browser-login">
    <template v-if="browserSessionError && !browserSession">
      <p class="error-message" role="alert">{{ browserSessionError }}</p>
      <button class="button" type="button" @click="refreshBrowserSession">重试</button>
    </template>
    <p v-else-if="!browserSession" role="status">正在检查登录状态…</p>
    <template v-else-if="browserSession.userId">
      <button class="button" type="button" :disabled="busy" @click="logout">退出登录</button>
      <p v-if="logoutError" class="error-message" role="alert">{{ logoutError }}</p>
    </template>
    <template v-else>
      <p v-if="route.query.login === 'failed'" class="error-message" role="alert">登录未完成，请重新登录。</p>
      <button class="button primary" type="button" @click="login">登录</button>
    </template>
  </div>
</template>

<style scoped>
.browser-login { display: grid; gap: 8px; justify-items: start; }
</style>
