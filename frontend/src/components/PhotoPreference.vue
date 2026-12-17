<script setup lang="ts">
import { nextTick, onBeforeUnmount, ref } from 'vue'
import { AlbumRequestError, albumError, type AlbumPhoto } from '../api/album'
import { readPreference, savePreference, type Preference } from '../api/preference'
import { shouldRestorePreferenceFocus } from './preferenceFocus'

const props = defineProps<{ eventId: string; photo: AlbumPhoto; token: string }>()
const emit = defineEmits<{ refresh: []; saved: []; uncertain: [] }>()
const controller = new AbortController()

const options = [
  { value: 1, label: '1 喜欢' },
  { value: 0, label: '0 一般' },
  { value: -1, label: '−1 不喜欢' },
] as const
const current = ref<Preference | null>(null)
const open = ref(false)
const section = ref<HTMLElement>()
const trigger = ref<HTMLButtonElement>()
const loaded = ref(false)
const loading = ref(false)
const saving = ref(false)
const error = ref('')
const saved = ref(false)
const stale = ref(false)

onBeforeUnmount(() => {
  // 取消浏览器等待并不能撤销已经落库的评分。
  if (saving.value) emit('uncertain')
  controller.abort()
})

function handleError(cause: unknown) {
  if (controller.signal.aborted) return
  if (cause instanceof AlbumRequestError && cause.status === 409) {
    stale.value = true
    current.value = null
    loaded.value = false
    error.value = '照片版本已更新。请刷新相册，打开新版本后重新选择评分。'
  } else {
    error.value = albumError(cause)
  }
}

async function loadPreference() {
  if (loading.value || stale.value) return
  loading.value = true
  error.value = ''
  try {
    const value = await readPreference(props.eventId, props.photo, props.token, controller.signal)
    current.value = value
    loaded.value = true
  } catch (cause) {
    handleError(cause)
  } finally {
    loading.value = false
  }
}

async function closePanel(forceRestore = true, hadPanelFocus = false) {
  if (saving.value) return
  const active = document.activeElement
  const shouldRestore = shouldRestorePreferenceFocus(
    hadPanelFocus,
    {
      panelContainsActive: Boolean(section.value?.contains(active)),
      activeIsBody: active === document.body || active === null,
      documentHasFocus: document.hasFocus(),
    },
    forceRestore,
  )
  open.value = false
  await nextTick()
  if (shouldRestore && !controller.signal.aborted) trigger.value?.focus()
}

async function submit(value: Preference) {
  if (!loaded.value || saving.value) return
  if (value === current.value) {
    await closePanel(true)
    return
  }
  const hadPanelFocus = Boolean(section.value?.contains(document.activeElement))
  saving.value = true
  error.value = ''
  saved.value = false
  try {
    await savePreference(props.eventId, props.photo, props.token, value, controller.signal)
    if (controller.signal.aborted) return
    current.value = value
    saved.value = true
    emit('saved')
  } catch (cause) {
    if (controller.signal.aborted) return
    handleError(cause)
    if (!(cause instanceof AlbumRequestError) || cause.status >= 500 || cause.status === 409) emit('uncertain')
  } finally {
    saving.value = false
  }
  if (saved.value && !controller.signal.aborted) await closePanel(false, hadPanelFocus)
}

void loadPreference()
</script>

<template>
  <section ref="section" class="preference" aria-labelledby="preference-trigger" @keydown.esc="open && closePanel(true)">
    <button id="preference-trigger" ref="trigger" class="button secondary" type="button" :aria-expanded="open"
      aria-controls="preference-panel" :disabled="saving" @click="open ? closePanel(true) : open = true">评价</button>
    <p v-if="loaded" role="status" class="muted">
      {{ saved ? '评分已保存。' : '' }}{{ current === null ? '当前未评分。' : `当前评分 ${current}。` }}
    </p>
    <div v-show="open" id="preference-panel" class="preference-panel">
      <p v-if="loading" role="status">正在读取评分…</p>
      <p v-if="error" role="alert" class="error-message">{{ error }}</p>
      <button v-if="stale" type="button" class="button primary" @click="emit('refresh')">刷新相册</button>
      <button v-else-if="!loaded && !loading" type="button" class="button primary" @click="loadPreference">重试读取评分</button>
      <template v-if="loaded">
        <p class="muted">{{ saving ? '正在保存评分…' : '评价仅用于选片。' }}</p>
        <div class="rating-options" role="group" aria-label="选择评分">
          <button v-for="option in options" :key="option.value" type="button" class="button secondary"
            :aria-pressed="current === option.value" :disabled="saving" @click="submit(option.value)">
            {{ option.label }}
          </button>
        </div>
      </template>
    </div>
  </section>
</template>

<style scoped>
.preference { display: grid; gap: 8px; align-content: start; }
.preference > p, .preference-panel > p { font-size: .875rem; }
.preference-panel { display: grid; gap: var(--spacing-2); padding: var(--spacing-3); border-radius: var(--radius-element); background: var(--color-background-muted); }
.rating-options { display: flex; flex-wrap: wrap; gap: 8px; }
.rating-options button { min-height: 44px; padding-inline: 12px; background: var(--color-background-card); border-color: var(--color-border-control); }
.rating-options button[aria-pressed='true'] { box-shadow: inset 0 0 0 1px var(--accent); }
</style>
