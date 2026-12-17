<script setup lang="ts">
import { computed, onBeforeUnmount, watch } from 'vue'
import type { AlbumEvent, AlbumPhoto } from '../api/album'
import { purposes, type Purpose } from '../api/consent'
import type { Recommendation } from '../api/recommendation'
import { useMemberRecommendation } from './useMemberRecommendation'
import { staleMessages, usePhotoRecommendation } from './usePhotoRecommendation'

const props = defineProps<{
  event: AlbumEvent
  token: string
  photos: AlbumPhoto[]
  visible: boolean
}>()
const emit = defineEmits<{ generated: [selection: Recommendation] }>()
const {
  count,
  purpose,
  result: generated,
  stale,
  staleReason,
  verifyWarning,
  error,
  loading,
  verifying,
  calculate,
  invalidate,
  applyProgress,
  verifyEligibility,
  abort,
} = usePhotoRecommendation(
  () => props.event.id,
  () => props.token,
  props.event.desiredPhotoCount,
)
onBeforeUnmount(abort)
defineExpose({ invalidate, applyProgress })

const organizer = computed(() => props.event.memberRole === 'ORGANIZER')
const member = useMemberRecommendation(props, purpose)
const result = computed(() => organizer.value ? generated.value : member.result.value)

watch(() => props.event.desiredPhotoCount, (next, previous) => {
  if (count.value === (previous ?? '')) count.value = next ?? ''
})

// 先淘汰仍在途的旧进度，再允许新结果接受资格核对。
watch(generated, next => {
  if (next) emit('generated', next)
}, { flush: 'sync' })

watch(() => props.visible, (isVisible, wasVisible) => {
  if (organizer.value && isVisible && wasVisible === false) void verifyEligibility()
})

const selected = computed(() => (result.value?.selectedPhotoVersionIds ?? []).map(version => {
  const index = props.photos.findIndex(photo => photo.photoVersionId === version)
  return { version, photoId: props.photos[index]?.photoId, number: index + 1 }
}))

const reasonLabels = {
  ROSTER_UNCONFIRMED: '名单未确认',
  AUTHORIZATION_REQUIRED: '授权受限',
  INSUFFICIENT_CANDIDATES: '缺少',
}

function purposeLabel(value: Purpose) {
  return purposes.find(option => option.value === value)?.label
}
</script>

<template>
  <section class="recommendation" aria-labelledby="recommendation-heading">
    <h3 id="recommendation-heading">{{ organizer ? '推荐选片' : '入选理由' }}</h3>
    <form v-if="organizer" novalidate @submit.prevent="calculate">
      <div>
        <label for="recommendation-purpose">分享用途</label>
        <select id="recommendation-purpose" v-model="purpose" :disabled="loading">
          <option v-for="option in purposes" :key="option.value" :value="option.value">{{ option.label }}</option>
        </select>
      </div>
      <div>
        <label for="recommendation-count">本次目标张数</label>
        <input id="recommendation-count" v-model="count" type="number" min="1" max="100" step="1"
          required :disabled="loading" @input="error = ''" />
      </div>
      <button class="button primary" type="submit" :disabled="loading">
        {{ loading ? '正在计算…' : result || stale ? '重新计算' : '生成推荐' }}
      </button>
    </form>
    <template v-else>
      <div class="form-actions">
        <div>
          <label for="recommendation-purpose">分享用途</label>
          <select id="recommendation-purpose" v-model="purpose">
            <option v-for="option in purposes" :key="option.value" :value="option.value">{{ option.label }}</option>
          </select>
        </div>
        <button class="button secondary" type="button" :disabled="member.loading.value || !visible" @click="member.refresh">
          {{ member.error.value ? '重新读取' : '刷新推荐' }}
        </button>
      </div>
      <p v-if="member.loading.value" role="status">正在读取推荐理由…</p>
      <p v-else-if="member.error.value" class="error-message" role="alert">{{ member.error.value }}</p>
      <p v-else-if="member.notGenerated.value" class="muted" role="status">发起人尚未生成该用途的推荐，生成后可刷新查看。</p>
      <p v-else-if="result?.stale" class="error-message" role="status">照片、名单或授权已变化。以下为生成时的记录，推荐已失效，请等待发起人重新生成。</p>
      <p v-else-if="result" class="muted">以下为发起人最近一次生成的推荐，效用按当时的评分计算。</p>
    </template>
    <p v-if="error" class="error-message" role="alert">{{ error }}</p>
    <p v-else-if="stale" class="muted" role="status">{{ staleMessages[staleReason ?? 'updated'] }}</p>
    <p v-if="verifying" class="muted" role="status">正在核对入选照片的分享资格…</p>
    <p v-else-if="verifyWarning" class="muted" role="status">{{ verifyWarning }}</p>
    <template v-else-if="result">
      <p role="status">{{ purposeLabel(result.purpose) }} · 目标 {{ result.requestedCount }} 张 · 选 {{ selected.length }} 张 · {{ result.stale ? '历史记录' : result.complete ? '完整' : '数量不足' }}</p>
      <ul v-if="result.reasons.length" class="recommendation-reasons">
        <li v-for="reason in result.reasons" :key="reason.code">{{ reasonLabels[reason.code] }} {{ reason.photoCount }} 张</li>
      </ul>
      <ol v-if="selected.length" aria-label="入选版本">
        <li v-for="item in selected" :key="item.version">
          <RouterLink v-if="item.photoId" :to="{ path: '/album', query: { event: event.id, photo: item.photoId, version: item.version } }">
            打开照片 {{ item.number }}
          </RouterLink>
          <span v-else>版本 {{ item.version }}（当前相册中不可用）</span>
        </li>
      </ol>
      <details>
        <summary>查看入选理由</summary>
        <p>先筛出满足所选用途的当前版本。逐张选择时优先提高最低成员效用，并列时依次比较总效用与版本 ID。成员效用是入选照片评分之和，未评分按 0 计入。这是贪心估算。</p>
        <dl>
          <div><dt>可选照片</dt><dd>{{ result.metrics.eligiblePhotoCount }} 张</dd></div>
          <div><dt>最低成员效用</dt><dd>{{ result.metrics.minimumMemberUtility ?? '未计算' }}</dd></div>
          <div><dt>总效用</dt><dd>{{ result.metrics.totalMemberUtility ?? '未计算' }}</dd></div>
        </dl>
      </details>
    </template>
  </section>
</template>

<style scoped>
.recommendation { display: grid; gap: var(--spacing-3); padding: var(--spacing-4); border: 1px solid var(--line); border-radius: var(--radius-element); background: var(--color-background-card); }
.recommendation :is(form, .form-actions) { display: flex; flex-wrap: wrap; align-items: end; gap: 8px 12px; }
.recommendation li { overflow-wrap: anywhere; }
.recommendation label { display: block; margin-bottom: 4px; }
.recommendation input { width: 7em; }
.recommendation :is(ul, ol) { margin: 0; padding-inline-start: 1.5rem; }
.recommendation a { text-decoration: underline; }
.recommendation summary { width: fit-content; cursor: pointer; font-weight: 650; }
.recommendation details > p { margin-top: 8px; line-height: 1.6; }
.recommendation dl { display: flex; flex-wrap: wrap; gap: 12px 20px; margin-bottom: 0; }
.recommendation dd { margin: 2px 0 0; font-weight: 650; }
</style>
