import { afterEach, expect, it, vi } from 'vitest'
import { AlbumRequestError } from './album'
import {
  confirmSelection,
  exportSelection,
  listSelections,
  SelectionExportFormatError,
  selectionExportError,
} from './confirmedSelections'

afterEach(() => vi.unstubAllGlobals())

it('posts the reviewed versions and revisions in display order using the selected purpose', async () => {
  const photos = [
    { photoId: 'b', photoVersionId: 'v2', subjectRevision: 3, number: 1 },
    { photoId: 'a', photoVersionId: 'v1', subjectRevision: 1, number: 2 },
  ]
  const fetchMock = vi.fn().mockResolvedValue(Response.json({ selectionId: 'saved' }, { status: 201 }))
  vi.stubGlobal('fetch', fetchMock)
  const signal = new AbortController().signal
  await confirmSelection('one/event', 'organizer', 'PUBLIC_POST', photos, signal)
  const [path, request] = fetchMock.mock.calls[0]
  expect(path).toBe('/api/events/one%2Fevent/confirmed-selections')
  expect(request).toMatchObject({ method: 'POST', signal })
  expect(request.headers.get('Authorization')).toBe('Bearer organizer')
  expect(JSON.parse(request.body)).toStrictEqual({ purpose: 'PUBLIC_POST', items: [
    { photoId: 'b', photoVersionId: 'v2', subjectRevision: 3 },
    { photoId: 'a', photoVersionId: 'v1', subjectRevision: 1 },
  ] })
})

it('reloads the member view from the server with the current identity after permissions change', async () => {
  const visible = [{ selectionId: 'saved', eventId: 'event', purpose: 'INTERNAL_SHARE', items: [
    { photoId: 'a', photoVersionId: 'v1', subjectRevision: 1 },
  ] }]
  const fetchMock = vi.fn().mockResolvedValueOnce(Response.json(visible)).mockResolvedValueOnce(Response.json([]))
  vi.stubGlobal('fetch', fetchMock)
  const signal = new AbortController().signal
  expect(await listSelections('event', 'member', signal)).toEqual(visible)
  expect(await listSelections('event', 'member', signal)).toEqual([])
  for (const [path, request] of fetchMock.mock.calls) {
    expect(path).toBe('/api/events/event/confirmed-selections')
    expect(request.headers.get('Authorization')).toBe('Bearer member')
    expect(request).toMatchObject({ signal, cache: 'no-store' })
  }
})

it('exports a confirmed selection zip with encoded path and attachment filename', async () => {
  const zipBytes = new Uint8Array([0x50, 0x4b, 0x03, 0x04])
  const fetchMock = vi.fn().mockResolvedValue(new Response(zipBytes, {
    status: 200,
    headers: {
      'Content-Type': 'application/zip',
      'Content-Disposition': 'attachment; filename="photos-sel-1.zip"',
      'Cache-Control': 'no-store',
    },
  }))
  vi.stubGlobal('fetch', fetchMock)
  const signal = new AbortController().signal

  const exported = await exportSelection('event/1', 'sel/1', 'organizer-token', signal)
  const [path, request] = fetchMock.mock.calls[0]
  expect(path).toBe('/api/events/event%2F1/confirmed-selections/sel%2F1/export')
  expect(request).toMatchObject({ signal, cache: 'no-store', redirect: 'error' })
  expect(request.headers.get('Authorization')).toBe('Bearer organizer-token')
  expect(exported.filename).toBe('photos-sel-1.zip')
  expect(new Uint8Array(await exported.blob.arrayBuffer())).toEqual(zipBytes)
})

it('rejects export responses without zip content type, attachment header, or body', async () => {
  const signal = new AbortController().signal
  const wrongType = new Response('{"detail":"error"}', {
    status: 200,
    headers: {
      'Content-Type': 'application/problem+json',
      'Content-Disposition': 'attachment; filename="photos-s1.zip"',
    },
  })
  const missingAttachment = new Response(new Uint8Array([0x50, 0x4b]), {
    status: 200,
    headers: { 'Content-Type': 'application/zip' },
  })
  const emptyBody = new Response(new Uint8Array([]), {
    status: 200,
    headers: {
      'Content-Type': 'application/zip',
      'Content-Disposition': 'attachment; filename="photos-s1.zip"',
    },
  })
  vi.stubGlobal('fetch', vi.fn()
    .mockResolvedValueOnce(wrongType)
    .mockResolvedValueOnce(missingAttachment)
    .mockResolvedValueOnce(emptyBody))

  await expect(exportSelection('e1', 's1', '', signal)).rejects.toBeInstanceOf(SelectionExportFormatError)
  await expect(exportSelection('e1', 's1', '', signal)).rejects.toBeInstanceOf(SelectionExportFormatError)
  await expect(exportSelection('e1', 's1', '', signal)).rejects.toBeInstanceOf(SelectionExportFormatError)
})

it('maps export error statuses to user-facing messages', () => {
  expect(selectionExportError(new AlbumRequestError(409))).toBe('这份清单已失效，请重新确认后再下载。')
  expect(selectionExportError(new AlbumRequestError(403))).toBe('当前身份无权下载这份清单。')
  expect(selectionExportError(new AlbumRequestError(404))).toBe('这份清单已不存在，请刷新清单后再试。')
  expect(selectionExportError(new AlbumRequestError(503))).toBe('暂时无法读取原图或生成 ZIP，请重试。')
  expect(selectionExportError(new AlbumRequestError(401, true))).toBe('登录已失效，请重新登录。')
  expect(selectionExportError(new SelectionExportFormatError())).toBe('下载响应格式无效，未保存文件，请重试。')
  expect(selectionExportError(new TypeError('Failed to fetch'))).toBe('无法连接服务，请重试。')
})
