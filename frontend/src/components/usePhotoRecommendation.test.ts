import { afterEach, describe, expect, it, vi } from 'vitest'
import { saveConsent } from '../api/consent'
import type { Recommendation } from '../api/recommendation'
import { usePhotoRecommendation } from './usePhotoRecommendation'

afterEach(() => vi.unstubAllGlobals())

function recommendation(overrides: Partial<Recommendation> = {}): Recommendation {
  return {
    purpose: 'INTERNAL_SHARE',
    requestedCount: 1,
    selectedPhotoVersionIds: ['v1'],
    complete: true,
    reasons: [],
    metrics: { eligiblePhotoCount: 1, minimumMemberUtility: 1, totalMemberUtility: 1 },
    ...overrides,
  }
}

describe('recommendation invalidation after local eligibility changes', () => {
  it('clears the stale internal-share recommendation after denying consent on the selected photo and recalculates to 0', async () => {
    const fetchMock = vi.fn<typeof fetch>()
      .mockResolvedValueOnce(Response.json(recommendation()))
      .mockResolvedValueOnce(new Response(null, { status: 204 }))
      .mockResolvedValueOnce(Response.json(recommendation({
        selectedPhotoVersionIds: [],
        complete: false,
        reasons: [
          { code: 'AUTHORIZATION_REQUIRED', photoCount: 1 },
          { code: 'INSUFFICIENT_CANDIDATES', photoCount: 1 },
        ],
        metrics: { eligiblePhotoCount: 0 },
      })))
    vi.stubGlobal('fetch', fetchMock)

    const rec = usePhotoRecommendation(() => 'event-1', () => 'organizer-token', 1)
    await rec.calculate()
    expect(rec.result.value?.complete).toBe(true)
    expect(rec.result.value?.selectedPhotoVersionIds).toEqual(['v1'])
    expect(rec.stale.value).toBe(false)

    // Round-trip: open selected photo, change INTERNAL_SHARE consent from ALLOW to DENY, then return to album.
    await saveConsent(
      'event-1',
      { photoId: 'p1', photoVersionId: 'v1', thumbnailAvailable: true, subjectRevision: 1 },
      'organizer-token',
      { photoVersionId: 'v1', purpose: 'INTERNAL_SHARE', subjectRevision: 1, canDecide: true, decision: 'ALLOW' },
      'DENY',
      new AbortController().signal,
    )
    rec.invalidate('INTERNAL_SHARE')

    expect(rec.result.value).toBeUndefined()
    expect(rec.stale.value).toBe(true)

    await rec.calculate()
    expect(rec.stale.value).toBe(false)
    expect(rec.result.value?.selectedPhotoVersionIds).toEqual([])
    expect(rec.result.value?.complete).toBe(false)
    expect(rec.result.value?.reasons).toContainEqual({ code: 'AUTHORIZATION_REQUIRED', photoCount: 1 })
  })

  it('keeps an internal-share recommendation when only public-post consent changes, and clears it for global changes', async () => {
    vi.stubGlobal('fetch', vi.fn<typeof fetch>().mockResolvedValueOnce(Response.json(recommendation())))
    const rec = usePhotoRecommendation(() => 'event-1', () => 'organizer-token', 1)
    await rec.calculate()

    rec.invalidate('PUBLIC_POST')
    expect(rec.result.value?.selectedPhotoVersionIds).toEqual(['v1'])
    expect(rec.stale.value).toBe(false)

    rec.invalidate()
    expect(rec.result.value).toBeUndefined()
    expect(rec.stale.value).toBe(true)
  })

  it('aborts an in-flight recommendation when eligibility changes and does not warn when no result exists', async () => {
    const rec = usePhotoRecommendation(() => 'event-1', () => 'organizer-token', 1)
    rec.invalidate('INTERNAL_SHARE')
    expect(rec.stale.value).toBe(false)

    let aborted = false
    let resolveRequest!: (response: Response) => void
    vi.stubGlobal('fetch', vi.fn<typeof fetch>().mockImplementation((_url, init) => new Promise<Response>((resolve, reject) => {
      resolveRequest = resolve
      init?.signal?.addEventListener('abort', () => {
        aborted = true
        reject(new DOMException('Aborted', 'AbortError'))
      })
    })))

    const pending = rec.calculate()
    expect(rec.loading.value).toBe(true)
    rec.invalidate('INTERNAL_SHARE')
    expect(aborted).toBe(true)
    expect(rec.loading.value).toBe(false)
    expect(rec.stale.value).toBe(true)

    resolveRequest(Response.json(recommendation()))
    await pending
    expect(rec.result.value).toBeUndefined()
    expect(rec.error.value).toBe('')
  })
})
