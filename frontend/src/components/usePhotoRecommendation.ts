import { ref } from 'vue'
import { albumError } from '../api/album'
import { readShareProgress, type PhotoProgress, type Purpose } from '../api/consent'
import { recommendPhotos, type Recommendation } from '../api/recommendation'

export type StaleReason = 'updated' | 'ineligible' | 'uncertain'

export interface RecommendationInvalidation {
  revision: number
  purpose?: Purpose
  reason?: StaleReason
}

export const staleMessages: Record<StaleReason, string> = {
  updated: '照片、名单、评分或分享决定已更新，原推荐结果已失效，请重新计算。',
  ineligible: '原推荐中已有入选照片不再满足所选用途的分享条件，结果已失效，请重新计算。',
  uncertain: '此前提交的分享决定在离开观片页时结果未明，已暂时隐藏旧推荐。请先核对授权状态，再重新计算。',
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
  const staleReason = ref<StaleReason | null>(null)
  const verifyWarning = ref('')
  const error = ref('')
  const loading = ref(false)
  let request: AbortController | undefined
  let verifyRequest: AbortController | undefined

  function abortVerify() {
    verifyRequest?.abort()
    verifyRequest = undefined
  }

  function abort() {
    request?.abort()
    request = undefined
    abortVerify()
  }

  function invalidate(changedPurpose?: Purpose, reason: StaleReason = 'updated') {
    const activePurpose = result.value?.purpose ?? (loading.value ? purpose.value : undefined)
    if (!activePurpose) return
    if (changedPurpose && changedPurpose !== activePurpose) return
    abort()
    loading.value = false
    result.value = undefined
    error.value = ''
    verifyWarning.value = ''
    stale.value = true
    staleReason.value = reason
  }

  function applyProgress(checkedPurpose: Purpose, progress: PhotoProgress[]) {
    const current = result.value
    if (!current || loading.value || current.purpose !== checkedPurpose || !current.selectedPhotoVersionIds.length) {
      return false
    }
    const eligibleVersions = new Set(progress.filter(item => item.eligible).map(item => item.photoVersionId))
    if (current.selectedPhotoVersionIds.some(versionId => !eligibleVersions.has(versionId))) {
      invalidate(checkedPurpose, 'ineligible')
      return true
    }
    verifyWarning.value = ''
    return false
  }

  async function verifyEligibility() {
    const snapshot = result.value
    if (loading.value || !snapshot || !snapshot.selectedPhotoVersionIds.length) return
    abortVerify()
    const controller = new AbortController()
    verifyRequest = controller
    verifyWarning.value = ''
    try {
      const progress = await readShareProgress(eventId(), token(), snapshot.purpose, controller.signal)
      if (!controller.signal.aborted && result.value === snapshot) {
        applyProgress(snapshot.purpose, progress)
      }
    } catch {
      if (!controller.signal.aborted && result.value === snapshot) {
        verifyWarning.value = '暂时无法核对原推荐的最新分享资格，请稍后刷新或重新计算。'
      }
    } finally {
      if (verifyRequest === controller) verifyRequest = undefined
    }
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
    verifyWarning.value = ''
    result.value = undefined
    stale.value = false
    staleReason.value = null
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

  return {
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
  }
}
