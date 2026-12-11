<script setup lang="ts">
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { albumError, AlbumRequestError, type AlbumEvent, type AlbumPhoto } from '../api/album'
import { purposes, type Purpose } from '../api/consent'
import { readRecommendation, recommendPhotos, type Recommendation } from '../api/recommendation'

const props = defineProps<{ event: AlbumEvent; token: string; photos: AlbumPhoto[]; readonly?: boolean; revision?: number }>()
const count = ref<number | ''>(props.event.desiredPhotoCount ?? '')
const purpose = ref<Purpose>('INTERNAL_SHARE')
const result = ref<Recommendation>()
const error = ref('')
const notGenerated = ref(false)
const loading = ref(false)
const controller = new AbortController()
let loadController: AbortController | undefined
onUnmounted(() => {
  controller.abort()
  loadController?.abort()
})

watch(() => props.event.desiredPhotoCount, (next, previous) => {
  if (count.value === (previous ?? '')) count.value = next ?? ''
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

async function calculate() {
  if (loading.value) return
  const target = count.value
  if (typeof target !== 'number' || !Number.isInteger(target) || target < 1 || target > 100) {
    error.value = '请输入 1–100 之间的整数。'
    return
  }
  loading.value = true
  error.value = ''
  result.value = undefined
  try {
    result.value = await recommendPhotos(props.event.id, props.token, target, purpose.value, controller.signal)
  } catch (cause) {
    if (!controller.signal.aborted) error.value = albumError(cause)
  } finally {
    loading.value = false
  }
}

async function load() {
  if (!props.readonly) return
  loadController?.abort()
  const request = new AbortController()
  loadController = request
  loading.value = true
  error.value = ''
  notGenerated.value = false
  result.value = undefined
  try {
    result.value = await readRecommendation(props.event.id, props.token, purpose.value, request.signal)
  } catch (cause) {
    if (request.signal.aborted) return
    if (cause instanceof AlbumRequestError && cause.status === 404) {
      notGenerated.value = true
    } else {
      error.value = albumError(cause)
    }
  } finally {
    if (!request.signal.aborted) loading.value = false
  }
}

onMounted(load)
watch(purpose, () => {
  if (props.readonly) void load()
})
// 成员返回推荐区或本地授权变更后，重读当前用途的资格状态，避免继续展示已失效的旧结果。
watch(() => props.revision, () => {
  if (props.readonly) void load()
})
</script>

<template>
  <section class="recommendation" aria-labelledby="recommendation-heading">
    <h3 id="recommendation-heading">{{ readonly ? '入选理由' : '推荐选片' }}</h3>
    <div v-if="readonly">
      <label for="recommendation-purpose">分享用途</label>
      <select id="recommendation-purpose" v-model="purpose" :disabled="loading">
        <option v-for="option in purposes" :key="option.value" :value="option.value">{{ option.label }}</option>
      </select>
    </div>
    <form v-else novalidate @submit.prevent="calculate">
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
        {{ loading ? '正在计算…' : result ? '重新计算' : '生成推荐' }}
      </button>
    </form>
    <p v-if="notGenerated" class="hint-message" role="status">发起人尚未生成该用途的推荐，请等待发起人生成后查看。</p>
    <p v-if="error" class="error-message" role="alert">{{ error }}</p>
    <button v-if="readonly && !loading && !result && error" class="button retry" type="button"
      @click="load">重新读取</button>
    <p v-if="loading" role="status">{{ readonly ? '正在读取推荐理由…' : '正在计算…' }}</p>
    <template v-if="result">
      <p role="status">{{ purposeLabel(result.purpose) }} · 目标 {{ result.requestedCount }} 张 · 选 {{ selected.length }} 张 · {{ result.complete ? '完整' : '数量不足' }}</p>
      <p v-if="result.stale" class="hint-message" role="status">该推荐对应的授权或名单已变化，内容可能已失效，请等待发起人重新生成。</p>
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
.recommendation { display: grid; gap: 12px; padding: 16px; border: 1px solid var(--line); border-radius: 8px; }
.recommendation form { display: flex; flex-wrap: wrap; align-items: end; gap: 8px 12px; }
.recommendation label { display: block; margin-bottom: 4px; }
.recommendation select {
  min-height: 44px;
  padding: 8px 12px;
  border: 1px solid var(--line);
  border-radius: 7px;
  color: inherit;
  background: #fcfcf9;
  font: inherit;
}
.recommendation input {
  width: 7em;
  min-height: 44px;
  padding: 8px 12px;
  border: 1px solid var(--line);
  border-radius: 7px;
  color: inherit;
  background: #fcfcf9;
  font: inherit;
}
.recommendation :is(ul, ol) { margin: 0; padding-inline-start: 1.5rem; }
.recommendation a { text-decoration: underline; }
.recommendation .hint-message { color: var(--muted); font-size: 13px; line-height: 1.6; margin: 0; }
.recommendation .retry { align-self: start; color: var(--accent); background: #e8eddc; }
.recommendation .retry:hover:not(:disabled) { background: #dce6ce; }
.recommendation summary { width: fit-content; cursor: pointer; font-weight: 650; }
.recommendation details > p { margin-top: 8px; line-height: 1.6; }
.recommendation dl { display: flex; flex-wrap: wrap; gap: 12px 20px; margin-bottom: 0; }
.recommendation dd { margin: 2px 0 0; font-weight: 650; }
</style>
