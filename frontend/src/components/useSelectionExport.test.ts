import { afterEach, describe, expect, it, vi } from 'vitest'
import type { ExportedSelection } from '../api/confirmedSelections'
import { useSelectionExport } from './useSelectionExport'

afterEach(() => vi.unstubAllGlobals())

function zipResponse(filename = 'photos-sel-1.zip') {
  return new Response(new Uint8Array([0x50, 0x4b, 0x03, 0x04]), {
    status: 200,
    headers: {
      'Content-Type': 'application/zip',
      'Content-Disposition': `attachment; filename="${filename}"`,
      'Cache-Control': 'no-store',
    },
  })
}

describe('useSelectionExport', () => {
  it('triggers a single zip download on success and prevents duplicate clicks', async () => {
    let finish!: (response: Response) => void
    const fetchMock = vi.fn<typeof fetch>()
      .mockImplementationOnce(() => new Promise<Response>(resolve => { finish = resolve }))
    vi.stubGlobal('fetch', fetchMock)
    const onDownload = vi.fn<(exported: ExportedSelection) => void>()

    const exporter = useSelectionExport(() => 'event-1', () => 'organizer-token', onDownload)
    const first = exporter.download('sel-1')
    const duplicate = exporter.download('sel-1')
    const other = exporter.download('sel-2')

    expect(exporter.downloadingId.value).toBe('sel-1')
    expect(await duplicate).toBe(false)
    expect(await other).toBe(false)
    expect(fetchMock).toHaveBeenCalledTimes(1)

    finish(zipResponse())
    expect(await first).toBe(true)
    expect(onDownload).toHaveBeenCalledTimes(1)
    expect(onDownload.mock.calls[0][0].filename).toBe('photos-sel-1.zip')
    expect(exporter.downloadingId.value).toBeNull()
    expect(exporter.noticeFor('sel-1')).toMatchObject({
      kind: 'success',
      message: '已开始下载 ZIP。',
      retryable: false,
      refreshable: false,
    })
  })

  it('aborts in-flight download on reset and ignores late responses after switching events', async () => {
    let finish!: (response: Response) => void
    const fetchMock = vi.fn<typeof fetch>()
      .mockImplementationOnce(() => new Promise<Response>(resolve => { finish = resolve }))
    vi.stubGlobal('fetch', fetchMock)
    const onDownload = vi.fn()

    let currentEvent = 'event-1'
    const exporter = useSelectionExport(() => currentEvent, () => 'organizer-token', onDownload)
    const pending = exporter.download('sel-1')

    currentEvent = 'event-2'
    exporter.reset()
    expect(fetchMock.mock.calls[0][1]?.signal?.aborted).toBe(true)
    expect(exporter.downloadingId.value).toBeNull()

    finish(zipResponse())
    expect(await pending).toBe(false)
    expect(onDownload).not.toHaveBeenCalled()
    expect(exporter.notice.value).toBeNull()
  })

  it('marks 409 expired selection as non-retryable and does not save error body as zip', async () => {
    vi.stubGlobal('fetch', vi.fn<typeof fetch>().mockResolvedValueOnce(
      Response.json({ detail: 'The confirmed selection is no longer valid; review it again' }, {
        status: 409,
        headers: { 'Content-Type': 'application/problem+json' },
      }),
    ))
    const onDownload = vi.fn()

    const exporter = useSelectionExport(() => 'event-1', () => 'organizer-token', onDownload)
    expect(await exporter.download('sel-1')).toBe(false)
    expect(onDownload).not.toHaveBeenCalled()
    expect(exporter.noticeFor('sel-1')).toMatchObject({
      kind: 'error',
      message: '这份清单已失效，请重新确认后再下载。',
      retryable: false,
      refreshable: false,
    })
  })

  it('marks 404 as refreshable and non-retryable', async () => {
    vi.stubGlobal('fetch', vi.fn<typeof fetch>().mockResolvedValueOnce(
      Response.json({ detail: 'Confirmed selection not found' }, {
        status: 404,
        headers: { 'Content-Type': 'application/problem+json' },
      }),
    ))
    const onDownload = vi.fn()

    const exporter = useSelectionExport(() => 'event-1', () => 'organizer-token', onDownload)
    expect(await exporter.download('sel-1')).toBe(false)
    expect(onDownload).not.toHaveBeenCalled()
    expect(exporter.noticeFor('sel-1')).toMatchObject({
      kind: 'error',
      message: '这份清单已不存在，请刷新清单后再试。',
      retryable: false,
      refreshable: true,
    })
  })

  it('allows explicit retry after 503 failure and succeeds when storage recovers', async () => {
    const fetchMock = vi.fn<typeof fetch>()
      .mockResolvedValueOnce(Response.json({ detail: 'Photo export is unavailable' }, {
        status: 503,
        headers: { 'Content-Type': 'application/problem+json' },
      }))
      .mockResolvedValueOnce(zipResponse('photos-sel-1.zip'))
    vi.stubGlobal('fetch', fetchMock)
    const onDownload = vi.fn()

    const exporter = useSelectionExport(() => 'event-1', () => 'organizer-token', onDownload)
    expect(await exporter.download('sel-1')).toBe(false)
    expect(onDownload).not.toHaveBeenCalled()
    expect(exporter.noticeFor('sel-1')).toMatchObject({
      kind: 'error',
      message: '暂时无法读取原图或生成 ZIP，请重试。',
      retryable: true,
      refreshable: false,
    })

    expect(await exporter.download('sel-1')).toBe(true)
    expect(fetchMock).toHaveBeenCalledTimes(2)
    expect(onDownload).toHaveBeenCalledTimes(1)
    expect(exporter.noticeFor('sel-1')).toMatchObject({
      kind: 'success',
      message: '已开始下载 ZIP。',
      retryable: false,
      refreshable: false,
    })
  })
})
