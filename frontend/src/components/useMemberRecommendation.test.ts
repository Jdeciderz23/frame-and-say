import { setImmediate as settle } from 'node:timers/promises'
import { effectScope, reactive, ref } from 'vue'
import { afterEach, describe, expect, it, vi } from 'vitest'
import type { AlbumEvent } from '../api/album'
import type { Purpose } from '../api/consent'
import type { Recommendation } from '../api/recommendation'
import { useMemberRecommendation } from './useMemberRecommendation'

const photo = { photoId: 'p1', photoVersionId: 'v1', subjectRevision: 1, thumbnailAvailable: true }

function summary(purpose: Purpose, stale = false) {
  return Response.json({
    purpose, stale, selectedPhotoVersionIds: ['v1'], requestedCount: 1, complete: true,
    reasons: [], metrics: { eligiblePhotoCount: 1 },
  } satisfies Recommendation)
}

function setup(fetchMock: typeof fetch, role: AlbumEvent['memberRole'] = 'PARTICIPANT') {
  vi.stubGlobal('fetch', fetchMock)
  const album = reactive({
    event: { id: 'a', name: '相册', memberRole: role },
    token: 'demo', photos: [photo], visible: true,
  })
  const purpose = ref<Purpose>('INTERNAL_SHARE')
  const scope = effectScope()
  const reader = scope.run(() => useMemberRecommendation(album, purpose))!
  return { album, purpose, reader, scope }
}

afterEach(() => vi.unstubAllGlobals())

describe('member recommendation reads', () => {
  it('reloads the current purpose after a direct upload and ignores the previous response', async () => {
    let finish!: (response: Response) => void
    const fetchMock = vi.fn<typeof fetch>()
      .mockResolvedValueOnce(summary('INTERNAL_SHARE'))
      .mockImplementationOnce(() => new Promise<Response>(resolve => { finish = resolve }))
      .mockResolvedValueOnce(summary('PUBLIC_POST', true))
    const { album, purpose, reader, scope } = setup(fetchMock)
    await settle()
    purpose.value = 'PUBLIC_POST'
    await settle()
    expect(reader.result.value).toBeUndefined()
    album.photos = [...album.photos, { ...photo, photoId: 'p2', photoVersionId: 'v2' }]
    await settle()
    expect(fetchMock.mock.calls[1][1]?.signal?.aborted).toBe(true)
    finish(summary('PUBLIC_POST'))
    await settle()
    expect(reader.result.value).toMatchObject({ purpose: 'PUBLIC_POST', stale: true })
    expect(fetchMock.mock.calls.map(([url, init]) => [url, init?.method ?? 'GET'])).toEqual([
      ['/api/events/a/selections?purpose=INTERNAL_SHARE', 'GET'],
      ['/api/events/a/selections?purpose=PUBLIC_POST', 'GET'],
      ['/api/events/a/selections?purpose=PUBLIC_POST', 'GET'],
    ])
    scope.stop()
  })

  it('checks again after viewing a photo even if only consent changed', async () => {
    const fetchMock = vi.fn<typeof fetch>()
      .mockResolvedValueOnce(summary('INTERNAL_SHARE'))
      .mockResolvedValueOnce(summary('INTERNAL_SHARE', true))
    const { album, reader, scope } = setup(fetchMock)
    await settle()
    album.visible = false
    await settle()
    expect(reader.result.value).toBeUndefined()
    expect(fetchMock).toHaveBeenCalledTimes(1)
    album.visible = true
    await settle()
    expect(reader.result.value?.stale).toBe(true)
    expect(fetchMock).toHaveBeenCalledTimes(2)
    scope.stop()
  })

  it('distinguishes missing data from transient errors and allows a read-only retry', async () => {
    const fetchMock = vi.fn<typeof fetch>()
      .mockResolvedValueOnce(new Response(null, { status: 404 }))
      .mockResolvedValueOnce(new Response(null, { status: 503 }))
      .mockResolvedValueOnce(summary('INTERNAL_SHARE'))
    const { reader, scope } = setup(fetchMock)
    await settle()
    expect(reader.notGenerated.value).toBe(true)
    expect(reader.error.value).toBe('')
    reader.refresh()
    await settle()
    expect(reader.notGenerated.value).toBe(false)
    expect(reader.error.value).toContain('503')
    reader.refresh()
    await settle()
    expect(reader.error.value).toBe('')
    expect(reader.result.value?.selectedPhotoVersionIds).toEqual(['v1'])
    expect(fetchMock.mock.calls.every(([, init]) => (init?.method ?? 'GET') === 'GET')).toBe(true)
    scope.stop()
  })

  it('leaves organizer generation and progress verification independent', async () => {
    const fetchMock = vi.fn<typeof fetch>()
    const { album, purpose, scope } = setup(fetchMock, 'ORGANIZER')
    purpose.value = 'PUBLIC_POST'
    album.photos = []
    await settle()
    expect(fetchMock).not.toHaveBeenCalled()
    scope.stop()
  })
})
