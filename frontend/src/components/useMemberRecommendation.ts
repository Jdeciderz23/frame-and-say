import { ref, watch, type Ref } from 'vue'
import { AlbumRequestError, albumError, type AlbumEvent, type AlbumPhoto } from '../api/album'
import type { Purpose } from '../api/consent'
import { readRecommendation, type Recommendation } from '../api/recommendation'

interface AlbumContext {
  event: AlbumEvent
  token: string
  photos: AlbumPhoto[]
  visible: boolean
}

export function useMemberRecommendation(album: AlbumContext, purpose: Ref<Purpose>) {
  const result = ref<Recommendation>()
  const error = ref('')
  const loading = ref(false)
  const notGenerated = ref(false)
  const refreshCount = ref(0)

  // 进入观片页或重新加载照片时先取消旧读取，返回后仍按成员选定的用途查回。
  const activeEvent = () => album.visible && album.event.memberRole === 'PARTICIPANT' ? album.event.id : undefined
  watch([activeEvent, () => album.token, purpose, () => album.photos, refreshCount],
    async ([eventId, token, currentPurpose], _, cleanup) => {
      result.value = undefined
      error.value = ''
      notGenerated.value = false
      loading.value = Boolean(eventId)
      if (!eventId) return

      const controller = new AbortController()
      cleanup(() => controller.abort())
      try {
        const selection = await readRecommendation(eventId, token, currentPurpose, controller.signal)
        if (!controller.signal.aborted) result.value = selection
      } catch (cause) {
        if (controller.signal.aborted) return
        if (cause instanceof AlbumRequestError && cause.status === 404) notGenerated.value = true
        else error.value = albumError(cause)
      } finally {
        if (!controller.signal.aborted) loading.value = false
      }
    }, { immediate: true })

  return { result, error, loading, notGenerated, refresh: () => refreshCount.value++ }
}
