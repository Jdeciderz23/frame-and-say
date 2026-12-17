import { ref } from 'vue'
import { albumError } from '../api/album'
import type { Purpose } from '../api/consent'
import { recommendPhotos, type Recommendation } from '../api/recommendation'

export interface RecommendationInvalidation {
  revision: number
  purpose?: Purpose
}

export function usePhotoRecommendation(
  eventId: () => string,
  token: () => string,
  initialCount?: number | null,
) {
  const count = ref<number | ''>(initialCount ?? '')
  const purpose = ref<Purpose>('INTERNAL_SHARE')
  const result = ref<Recommendation>()
  const stale = ref(false)
  const error = ref('')
  const loading = ref(false)
  let request: AbortController | undefined

  function abort() {
    request?.abort()
    request = undefined
  }

  function invalidate(changedPurpose?: Purpose) {
    const activePurpose = result.value?.purpose ?? (loading.value ? purpose.value : undefined)
    if (!activePurpose) return
    if (changedPurpose && changedPurpose !== activePurpose) return
    abort()
    loading.value = false
    result.value = undefined
    error.value = ''
    stale.value = true
  }

  async function calculate() {
    if (loading.value) return
    const target = count.value
    if (typeof target !== 'number' || !Number.isInteger(target) || target < 1 || target > 100) {
      error.value = '请输入 1–100 之间的整数。'
      return
    }
    abort()
    const controller = new AbortController()
    request = controller
    loading.value = true
    error.value = ''
    result.value = undefined
    stale.value = false
    try {
      const next = await recommendPhotos(eventId(), token(), target, purpose.value, controller.signal)
      if (!controller.signal.aborted) result.value = next
    } catch (cause) {
      if (!controller.signal.aborted) error.value = albumError(cause)
    } finally {
      if (request === controller) {
        request = undefined
        loading.value = false
      }
    }
  }

  return { count, purpose, result, stale, error, loading, calculate, invalidate, abort }
}
