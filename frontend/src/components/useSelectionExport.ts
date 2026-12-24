import { ref } from 'vue'
import { AlbumRequestError } from '../api/album'
import { exportSelection, selectionExportError, type ExportedSelection } from '../api/confirmedSelections'

export interface SelectionExportNotice {
  selectionId: string
  kind: 'success' | 'error'
  message: string
  retryable: boolean
  refreshable: boolean
}

function saveExportedBlob({ blob, filename }: ExportedSelection) {
  const url = URL.createObjectURL(blob)
  const link = document.createElement('a')
  link.href = url
  link.download = filename
  link.rel = 'noopener'
  document.body.append(link)
  link.click()
  link.remove()
  window.setTimeout(() => URL.revokeObjectURL(url), 1000)
}

function isRetryableExportError(error: unknown): boolean {
  if (!(error instanceof AlbumRequestError)) return true
  return error.status !== 401 && error.status !== 403 && error.status !== 404 && error.status !== 409
}

/**
 * 管理已确认清单的原图 ZIP 导出状态。
 * 同一活动同一时刻只允许一个导出请求，切换活动、身份或离开清单时取消在途请求。
 */
export function useSelectionExport(
  getEventId: () => string,
  getToken: () => string,
  onDownload: (exported: ExportedSelection) => void = saveExportedBlob,
) {
  const downloadingId = ref<string | null>(null)
  const notice = ref<SelectionExportNotice | null>(null)
  let activeController: AbortController | undefined

  function abort() {
    activeController?.abort()
    activeController = undefined
    downloadingId.value = null
  }

  function reset() {
    abort()
    notice.value = null
  }

  function noticeFor(selectionId: string): SelectionExportNotice | null {
    return notice.value?.selectionId === selectionId ? notice.value : null
  }

  async function download(selectionId: string): Promise<boolean> {
    if (downloadingId.value) return false
    const controller = new AbortController()
    activeController = controller
    downloadingId.value = selectionId
    if (notice.value?.selectionId === selectionId) {
      notice.value = null
    }

    try {
      const exported = await exportSelection(getEventId(), selectionId, getToken(), controller.signal)
      if (controller.signal.aborted || activeController !== controller) return false
      onDownload(exported)
      notice.value = {
        selectionId,
        kind: 'success',
        message: '已开始下载 ZIP。',
        retryable: false,
        refreshable: false,
      }
      return true
    } catch (cause) {
      if (controller.signal.aborted || activeController !== controller) return false
      notice.value = {
        selectionId,
        kind: 'error',
        message: selectionExportError(cause),
        retryable: isRetryableExportError(cause),
        refreshable: cause instanceof AlbumRequestError && cause.status === 404,
      }
      return false
    } finally {
      if (activeController === controller) {
        activeController = undefined
        downloadingId.value = null
      }
    }
  }

  return { downloadingId, notice, noticeFor, download, abort, reset }
}
