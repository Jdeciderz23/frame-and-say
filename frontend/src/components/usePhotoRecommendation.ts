import { ref } from 'vue'
import { albumError } from '../api/album'
import { readShareProgress, type PhotoProgress, type Purpose } from '../api/consent'
import { recommendPhotos, type Recommendation } from '../api/recommendation'

export type StaleReason = 'updated' | 'ineligible' | 'uncertain' | 'ratingUncertain'

export const staleMessages: Record<StaleReason, string> = {
  updated: '照片、名单、评分或分享决定已更新，原推荐结果已失效，请重新计算。',
  ineligible: '原推荐中已有入选照片不再满足所选用途的分享条件，结果已失效，请重新计算。',
  uncertain: '分享决定的保存结果未明，已暂时隐藏旧推荐。请先核对授权状态，再重新计算。',
  ratingUncertain: '评分的保存结果未明，已暂时隐藏旧推荐。请先核对评分，再重新计算。',
}

function selectionsEligible(selection: Recommendation, progress: PhotoProgress[]) {
  const eligible = new Set(progress.filter(item => item.eligible).map(item => item.photoVersionId))
  return selection.selectedPhotoVersionIds.every(id => eligible.has(id))
}

export function progressMatchesSelection(selection: Recommendation, progress: PhotoProgress[]) {
  return progress.filter(item => item.eligible).length === selection.metrics.eligiblePhotoCount
    && selectionsEligible(selection, progress)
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
  const verifying = ref(false)
  let request: AbortController | undefined
  let verifyRequest: AbortController | undefined
  let verifyOnCompletion = false

  function abortVerify() {
    verifyRequest?.abort()
    verifyRequest = undefined
    verifying.value = false
  }

  function abort() {
    request?.abort()
    request = undefined
    verifyOnCompletion = false
    loading.value = false
    abortVerify()
  }

  function invalidate(changedPurpose?: Purpose, reason: StaleReason = 'updated') {
    const activePurpose = result.value?.purpose ?? (loading.value ? purpose.value : undefined)
    if (!activePurpose) return
    if (changedPurpose && changedPurpose !== activePurpose) return
    abort()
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
    if (!selectionsEligible(current, progress)) {
      invalidate(checkedPurpose, 'ineligible')
      return true
    }
    verifyWarning.value = ''
    return false
  }

  async function verifyEligibility() {
    // 返回相册时生成请求可能尚未送达。等它完成后再核对，不能用生成前的进度。
    if (loading.value) {
      verifyOnCompletion = true
      return
    }
    const snapshot = result.value
    if (!snapshot?.selectedPhotoVersionIds.length) return
    abortVerify()
    const controller = new AbortController()
    verifyRequest = controller
    verifying.value = true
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
      if (verifyRequest === controller) {
        verifyRequest = undefined
        verifying.value = false
      }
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
        if (verifyOnCompletion) {
          verifyOnCompletion = false
          await verifyEligibility()
        }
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
    verifying,
    calculate,
    invalidate,
    applyProgress,
    verifyEligibility,
    abort,
  }
}
