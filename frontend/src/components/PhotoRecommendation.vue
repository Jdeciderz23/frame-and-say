<script setup lang="ts">
import { computed, onUnmounted, watch } from 'vue'
import type { AlbumEvent, AlbumPhoto } from '../api/album'
import { purposes, type PhotoProgress, type Purpose } from '../api/consent'
import {
  staleMessages,
  usePhotoRecommendation,
  type RecommendationInvalidation,
} from './usePhotoRecommendation'

const props = defineProps<{
  event: AlbumEvent
  token: string
  photos: AlbumPhoto[]
  visible?: boolean
  invalidation?: RecommendationInvalidation
  progressSnapshot?: { purpose: Purpose; items: PhotoProgress[] }
}>()
const {
  count,
  purpose,
  result,
  stale,
  staleReason,
  verifyWarning,
  error,
  loading,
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
onUnmounted(abort)

watch(() => props.event.desiredPhotoCount, (next, previous) => {
  if (count.value === (previous ?? '')) count.value = next ?? ''
})

watch(() => props.invalidation?.revision, () => {
  invalidate(props.invalidation?.purpose, props.invalidation?.reason)
})

watch(() => props.visible, (isVisible, wasVisible) => {
  if (isVisible && wasVisible === false) void verifyEligibility()
})

watch(() => props.progressSnapshot, snapshot => {
  if (snapshot) applyProgress(snapshot.purpose, snapshot.items)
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
    <h3 id="recommendation-heading">推荐选片</h3>
    <form novalidate @submit.prevent="calculate">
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
    <p v-if="error" class="error-message" role="alert">{{ error }}</p>
    <p v-else-if="stale" class="muted" role="status">{{ staleMessages[staleReason ?? 'updated'] }}</p>
    <p v-if="verifyWarning" class="muted" role="status">{{ verifyWarning }}</p>
    <template v-if="result">
      <p role="status">{{ purposeLabel(result.purpose) }} · 目标 {{ result.requestedCount }} 张 · 选 {{ selected.length }} 张 · {{ result.complete ? '完整' : '数量不足' }}</p>
      <ul v-if="result.reasons.length" class="recommendation-reasons">
        <li v-for="reason in result.reasons" :key="reason.code">{{ reasonLabels[reason.code] }} {{ reason.photoCount }} 张</li>
      </ul>
      <ol v-if="selected.length" aria-label="入选版本">
        <li v-for="item in selected" :key="item.version">
          <RouterLink v-if="item.photoId" :to="{ path: '/album', query: { event: event.id, photo: item.photoId, version: item.version } }">
            打开照片 {{ item.number }}
          </RouterLink>
          <span v-else>版本 {{ item.version }}</span>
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
.recommendation form { display: flex; flex-wrap: wrap; align-items: end; gap: 8px 12px; }
.recommendation label { display: block; margin-bottom: 4px; }
.recommendation input { width: 7em; }
.recommendation :is(ul, ol) { margin: 0; padding-inline-start: 1.5rem; }
.recommendation a { text-decoration: underline; }
.recommendation summary { width: fit-content; cursor: pointer; font-weight: 650; }
.recommendation details > p { margin-top: 8px; line-height: 1.6; }
.recommendation dl { display: flex; flex-wrap: wrap; gap: 12px 20px; margin-bottom: 0; }
.recommendation dd { margin: 2px 0 0; font-weight: 650; }
</style>
