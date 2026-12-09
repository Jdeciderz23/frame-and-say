import { afterEach, expect, it, vi } from 'vitest'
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
