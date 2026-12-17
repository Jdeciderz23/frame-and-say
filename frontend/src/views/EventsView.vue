<script setup lang="ts">
import { ref } from 'vue'
import { localTokenKey } from '../api/album'
import MemberEvents from '../components/MemberEvents.vue'

const token = ref(sessionStorage.getItem(localTokenKey) ?? '')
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
      <button v-if="token" type="button" class="button secondary" @click="disconnect">断开联调身份</button>
    </header>
    <MemberEvents v-if="token" :key="token" :token="token" />
    <form v-else class="surface-panel form-stack connection-form" @submit.prevent="connect">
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
