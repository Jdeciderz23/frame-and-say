<script setup lang="ts">
import { onMounted, ref } from 'vue'
import { getHealth, type HealthStatus } from '../api/health'

const loading = ref(false)
const health = ref<HealthStatus | null>(null)
const error = ref('')
const checkedAt = ref('')

async function checkConnection() {
  if (loading.value) return
  loading.value = true
  health.value = null
  error.value = ''
  checkedAt.value = ''
  try {
    health.value = await getHealth()
    checkedAt.value = new Date().toLocaleTimeString('zh-CN')
  } catch (cause) {
    error.value = cause instanceof Error ? cause.message : '连接失败，请稍后重试。'
  } finally {
    loading.value = false
  }
}

onMounted(checkConnection)
</script>

<template>
  <section class="page-width is-compact">
    <header class="page-heading">
      <h1>服务连接</h1>
      <p>检查浏览器能否访问后端应用。</p>
    </header>
    <div class="surface-panel" :aria-busy="loading">
      <div class="panel-heading"><h2>后端应用</h2><code>GET /api/health</code></div>
      <div aria-live="polite" aria-atomic="true" class="health-result">
        <p v-if="loading" class="connection-state">正在连接…</p>
        <template v-else-if="health">
          <p class="success-message">连接正常</p>
          <p>应用 <code>{{ health.application }}</code></p>
          <p class="muted">检查时间 {{ checkedAt }}</p>
        </template>
      </div>
      <p v-if="error" role="alert" class="error-message">{{ error }}</p>
      <div class="form-actions">
        <button class="button primary" type="button" :disabled="loading" @click="checkConnection">{{ loading ? '检查中…' : '重新检查' }}</button>
        <RouterLink to="/events" class="button">我的活动</RouterLink>
      </div>
    </div>
  </section>
</template>

<style scoped>
.panel-heading { display: flex; flex-wrap: wrap; align-items: center; justify-content: space-between; gap: var(--spacing-2); }
.panel-heading code { color: var(--color-text-secondary); font-size: .875rem; }
.health-result { display: grid; gap: var(--spacing-2); }
.health-result:empty { display: none; }
</style>
