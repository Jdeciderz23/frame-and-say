import { AlbumRequestError, albumRequest, eventPath } from './album'
import type { Purpose } from './consent'

export interface ReviewedPhoto {
  photoId: string
  photoVersionId: string
  subjectRevision: number
}

export interface ConfirmedSelection {
  selectionId: string
  eventId: string
  purpose: Purpose
  items: ReviewedPhoto[]
}

export interface ExportedSelection {
  blob: Blob
  filename: string
}

/** 导出响应缺少合法 ZIP 附件头或类型时抛出，避免将错误响应保存为文件。 */
export class SelectionExportFormatError extends Error {
  constructor() {
    super('下载响应格式无效，未保存文件，请重试。')
  }
}

export async function listSelections(eventId: string, token: string, signal: AbortSignal): Promise<ConfirmedSelection[]> {
  return (await albumRequest(`${eventPath(eventId)}/confirmed-selections`, token, { signal })).json()
}

export async function confirmSelection(eventId: string, token: string, purpose: Purpose, photos: ReviewedPhoto[],
  signal: AbortSignal): Promise<ConfirmedSelection> {
  const items = photos.map(({ photoId, photoVersionId, subjectRevision }) => ({ photoId, photoVersionId, subjectRevision }))
  return (await albumRequest(`${eventPath(eventId)}/confirmed-selections`, token, {
    method: 'POST', headers: { 'Content-Type': 'application/json' }, signal, body: JSON.stringify({ purpose, items }),
  })).json()
}

function isZipContentType(header: string | null): boolean {
  const mediaType = header?.split(';', 1)[0]?.trim().toLowerCase()
  return mediaType === 'application/zip'
}

function parseAttachmentFilename(header: string | null, fallback: string): string | null {
  if (!header || !/^\s*attachment(?:\s*;|$)/i.test(header)) return null
  const encodedMatch = header.match(/;\s*filename\*\s*=\s*UTF-8''([^;]+)/i)
  const rawMatch = header.match(/;\s*filename\s*=\s*(?:"([^"]*)"|([^;]+))/i)
  let candidate = fallback
  if (encodedMatch?.[1]) {
    try {
      candidate = decodeURIComponent(encodedMatch[1].trim())
    } catch {
      candidate = fallback
    }
  } else if (rawMatch) {
    candidate = (rawMatch[1] ?? rawMatch[2] ?? '').trim()
  }
  const sanitized = candidate.replace(/[/\\:*?"<>|\u0000-\u001f\u007f]+/g, '').trim()
  return sanitized || fallback
}

/** 发起人导出已确认清单的原图 ZIP，并严格校验响应类型为附件 ZIP。 */
export async function exportSelection(
  eventId: string,
  selectionId: string,
  token: string,
  signal: AbortSignal,
): Promise<ExportedSelection> {
  const path = `${eventPath(eventId)}/confirmed-selections/${encodeURIComponent(selectionId)}/export`
  const response = await albumRequest(path, token, { signal })
  if (!isZipContentType(response.headers.get('Content-Type'))) {
    throw new SelectionExportFormatError()
  }
  const filename = parseAttachmentFilename(response.headers.get('Content-Disposition'), `photos-${selectionId}.zip`)
  if (!filename) {
    throw new SelectionExportFormatError()
  }
  const blob = await response.blob()
  if (blob.size === 0) {
    throw new SelectionExportFormatError()
  }
  return { blob, filename }
}

/** 将清单导出异常映射为面向用户的中文提示。 */
export function selectionExportError(error: unknown): string {
  if (error instanceof SelectionExportFormatError) {
    return error.message
  }
  if (error instanceof AlbumRequestError) {
    switch (error.status) {
      case 403: return '当前身份无权下载这份清单。'
      case 404: return '这份清单已不存在，请刷新清单后再试。'
      case 409: return '这份清单已失效，请重新确认后再下载。'
      case 503: return '暂时无法读取原图或生成 ZIP，请重试。'
      default: return error.message
    }
  }
  return '无法连接服务，请重试。'
}
