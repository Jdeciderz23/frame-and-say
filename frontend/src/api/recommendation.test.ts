import { afterEach, expect, it, vi } from 'vitest'
import { AlbumRequestError } from './album'
import { readRecommendation, recommendPhotos, type Recommendation } from './recommendation'

const token = 'participant-token'
const signal = new AbortController().signal
const summary: Recommendation = {
  purpose: 'INTERNAL_SHARE',
  selectedPhotoVersionIds: ['v1', 'v2'],
  requestedCount: 2,
  complete: true,
  reasons: [],
  metrics: { eligiblePhotoCount: 2, minimumMemberUtility: 1, totalMemberUtility: 2 },
  stale: false,
}

afterEach(() => vi.unstubAllGlobals())

it('generates a selection with an explicit count and purpose', async () => {
  const fetchMock = vi.fn().mockResolvedValueOnce(Response.json(summary))
  vi.stubGlobal('fetch', fetchMock)
  await expect(recommendPhotos('event', token, 2, 'INTERNAL_SHARE', signal)).resolves.toEqual(summary)
  expect(fetchMock.mock.calls[0][0]).toBe('/api/events/event/selections')
  expect(fetchMock.mock.calls[0][1].method).toBe('POST')
  expect(fetchMock.mock.calls[0][1].body).toBe(JSON.stringify({ count: 2, purpose: 'INTERNAL_SHARE' }))
})

it('reads the saved summary read-only with a purpose query', async () => {
  const fetchMock = vi.fn().mockResolvedValueOnce(Response.json(summary))
  vi.stubGlobal('fetch', fetchMock)
  await expect(readRecommendation('event', token, 'INTERNAL_SHARE', signal)).resolves.toEqual(summary)
  expect(fetchMock.mock.calls[0][0]).toContain('/api/events/event/selections?purpose=INTERNAL_SHARE')
  expect(fetchMock.mock.calls[0][1].method).toBeUndefined()
})

it('surfaces 404 when the organizer has not generated a recommendation for the purpose', async () => {
  const fetchMock = vi.fn().mockResolvedValueOnce(new Response(
    JSON.stringify({ title: 'Not Found', status: 404, detail: 'Not generated' }),
    { status: 404, headers: { 'Content-Type': 'application/problem+json' } },
  ))
  vi.stubGlobal('fetch', fetchMock)
  const error = await readRecommendation('event', token, 'PUBLIC_POST', signal).catch(cause => cause)
  expect(error).toBeInstanceOf(AlbumRequestError)
  expect((error as AlbumRequestError).status).toBe(404)
})

it('retries a transient 503 failure with GET on the same purpose and reads stale summaries', async () => {
  const staleSummary: Recommendation = { ...summary, purpose: 'PUBLIC_POST', stale: true }
  const fetchMock = vi.fn()
    .mockResolvedValueOnce(new Response(
      JSON.stringify({ title: 'Service Unavailable', status: 503 }),
      { status: 503, headers: { 'Content-Type': 'application/problem+json' } },
    ))
    .mockResolvedValueOnce(Response.json(staleSummary))
  vi.stubGlobal('fetch', fetchMock)

  await expect(readRecommendation('event', token, 'PUBLIC_POST', signal))
    .rejects.toBeInstanceOf(AlbumRequestError)
  await expect(readRecommendation('event', token, 'PUBLIC_POST', signal))
    .resolves.toEqual(staleSummary)

  expect(fetchMock).toHaveBeenCalledTimes(2)
  expect(fetchMock.mock.calls[0][0]).toContain('/api/events/event/selections?purpose=PUBLIC_POST')
  expect(fetchMock.mock.calls[1][0]).toContain('/api/events/event/selections?purpose=PUBLIC_POST')
  expect(fetchMock.mock.calls[0][1].method).toBeUndefined()
  expect(fetchMock.mock.calls[1][1].method).toBeUndefined()
})
