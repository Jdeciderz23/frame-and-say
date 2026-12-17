<script setup lang="ts">
import { nextTick, onUnmounted, ref, watch } from 'vue'
import { AlbumRequestError, albumError, type AlbumPhoto } from '../api/album'
import { purposes, readConsent, saveConsent, type ConsentStatus, type Decision, type MyConsent, type Purpose } from '../api/consent'

const props = defineProps<{ eventId: string; photo: AlbumPhoto; token: string }>()
const emit = defineEmits<{
  refresh: []
  saving: [purpose: Purpose]
  saved: [purpose: Purpose]
  failed: [purpose: Purpose, uncertain: boolean]
  abandoned: [purpose: Purpose]
}>()
const open = ref(false)
const trigger = ref<HTMLButtonElement>()
const purposeSelect = ref<HTMLSelectElement>()
const refreshButton = ref<HTMLButtonElement>()
const readAttempt = ref(0)
const purpose = ref<Purpose>('INTERNAL_SHARE')
const consent = ref<MyConsent>()
const loading = ref(false)
const saving = ref(false)
type ConsentRequest = 'read' | 'save'
const conflict = ref<ConsentRequest>()
const saved = ref(false)
const error = ref('')
const selected = ref<Decision | null>(null)
const labels: Record<ConsentStatus, string> = { PENDING: '待确认', ALLOW: '已同意', DENY: '已拒绝' }
const audiences: Record<Purpose, string> = {
  INTERNAL_SHARE: '照片可分享给本活动成员。',
  PUBLIC_POST: '照片可能在公开渠道被任何人看到。',
}

const saveController = new AbortController()
let pendingSavePurpose: Purpose | undefined
onUnmounted(() => {
  if (pendingSavePurpose) {
    const abandoned = pendingSavePurpose
    pendingSavePurpose = undefined
    emit('abandoned', abandoned)
  }
  saveController.abort()
})

function closePanel() {
  if (saving.value) return
  selected.value = null
  open.value = false
  trigger.value?.focus()
}

function handleError(cause: unknown, request: ConsentRequest) {
  if (cause instanceof AlbumRequestError && cause.status === 409) {
    conflict.value = request
    selected.value = null
    consent.value = undefined
    error.value = '照片版本或出镜名单已更新。请刷新后核对当前照片和名单，再重新选择并确认。'
  } else if (request === 'save' && cause instanceof AlbumRequestError && cause.status === 403) {
    selected.value = null
    consent.value = undefined
    error.value = '当前身份无权提交。仅已确认名单中的本人可决定分享用途。'
  } else {
    error.value = albumError(cause)
  }
}

function refreshAfterConflict() {
  if (conflict.value === 'read') emit('refresh')
  else readAttempt.value++
}

watch([open, purpose, readAttempt], async ([isOpen, currentPurpose, attempt], [, , previousAttempt], cleanup) => {
  loading.value = isOpen
  consent.value = undefined
  conflict.value = undefined
  saved.value = false
  selected.value = null
  error.value = ''
  if (!isOpen) return

  const controller = new AbortController()
  cleanup(() => controller.abort())
  try {
    const result = await readConsent(props.eventId, props.photo, props.token, currentPurpose, controller.signal)
    if (!controller.signal.aborted) consent.value = result
  } catch (cause) {
    if (controller.signal.aborted) return
    if (attempt > 0 && attempt !== previousAttempt && cause instanceof AlbumRequestError && cause.status === 409) {
      emit('refresh')
    } else {
      handleError(cause, 'read')
    }
  } finally {
    if (!controller.signal.aborted) loading.value = false
  }
}, { immediate: true })

async function submit(event: SubmitEvent) {
  const current = consent.value
  const decision = selected.value
  if (!current?.canDecide || !decision || saving.value) return
  const form = event.currentTarget
  const hadFormFocus = form instanceof HTMLFormElement && form.contains(document.activeElement)
  saving.value = true
  saved.value = false
  error.value = ''
  pendingSavePurpose = current.purpose
  emit('saving', current.purpose)
  try {
    await saveConsent(props.eventId, props.photo, props.token, current, decision, saveController.signal)
    if (saveController.signal.aborted) return
    pendingSavePurpose = undefined
    consent.value = { ...current, decision }
    selected.value = null
    saved.value = true
    emit('saved', current.purpose)
  } catch (cause) {
    if (!saveController.signal.aborted) {
      pendingSavePurpose = undefined
      handleError(cause, 'save')
      const uncertain = !(cause instanceof AlbumRequestError) || cause.status >= 500 || cause.status === 409
      emit('failed', current.purpose, uncertain)
    }
  } finally {
    saving.value = false
    await nextTick()
    if (hadFormFocus && open.value && !saveController.signal.aborted
        && document.hasFocus() && document.activeElement === document.body) {
      (refreshButton.value ?? purposeSelect.value)?.focus()
    }
  }
}
</script>

<template>
  <section class="consent" :class="{ 'action-panel-open': open }" aria-labelledby="consent-trigger" @keydown.esc="open && closePanel()">
    <button id="consent-trigger" ref="trigger" class="button secondary" type="button" :aria-expanded="open"
      aria-controls="consent-panel" :disabled="saving" @click="open ? closePanel() : open = true">
      {{ open ? '关闭分享决定' : '分享决定' }}
    </button>
    <div v-show="open" id="consent-panel" class="consent-panel">
      <slot v-if="open" name="preview" />
      <label for="consent-purpose">分享用途</label>
      <select id="consent-purpose" ref="purposeSelect" v-model="purpose" :disabled="saving || Boolean(conflict)">
        <option v-for="option in purposes" :key="option.value" :value="option.value">{{ option.label }}</option>
      </select>
      <p class="muted">{{ audiences[purpose] }}</p>
      <p v-if="loading" role="status">正在读取授权…</p>
      <p v-if="error" class="error-message" role="alert">{{ error }}</p>
      <button v-if="conflict" ref="refreshButton" class="button primary" type="button" @click="refreshAfterConflict">刷新照片和名单状态</button>
      <button v-else-if="!consent && !loading" class="button primary" type="button" @click="readAttempt++">重试读取授权</button>
      <template v-if="consent">
        <p v-if="!consent.canDecide">仅已确认名单中的本人可决定分享用途。</p>
        <form v-else @submit.prevent="submit" @change="saved = false">
          <p role="status">{{ saved ? '授权已保存。' : '' }}当前决定 {{ labels[consent.decision] }}。</p>
          <p class="muted">出镜名单修订 {{ consent.subjectRevision }}</p>
          <fieldset :disabled="saving">
            <legend>对此用途的决定</legend>
            <label><input v-model="selected" type="radio" name="consent" value="ALLOW" /> 同意</label>
            <label><input v-model="selected" type="radio" name="consent" value="DENY" /> 拒绝</label>
          </fieldset>
          <div class="consent-actions">
            <button class="button primary" type="submit" :disabled="saving || selected === null">
              {{ saving ? '正在保存…' : error ? '重试保存授权' : '确认授权决定' }}
            </button>
            <button class="button secondary" type="button" :disabled="saving" @click="closePanel">取消</button>
          </div>
        </form>
      </template>
    </div>
  </section>
</template>

<style scoped>
.consent { display: grid; gap: 8px; align-content: start; }
.consent-panel { display: grid; gap: var(--spacing-2); padding: var(--spacing-3); border-radius: var(--radius-element); background: var(--color-background-muted); }
.consent-panel select { width: 100%; }
.consent-panel > button { justify-self: start; }
.consent form { display: grid; gap: 10px; justify-items: start; }
.consent-actions { display: flex; flex-wrap: wrap; gap: 8px; }
.consent-actions .button.secondary { background: var(--color-background-card); border-color: var(--color-border-control); }
.consent fieldset { display: flex; flex-wrap: wrap; gap: 4px 12px; padding: 0; margin: 0; border: 0; }
.consent fieldset label { display: inline-flex; gap: 5px; align-items: center; min-height: 44px; }
.consent input { accent-color: var(--accent); }
</style>
