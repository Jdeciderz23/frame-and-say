import { afterEach, describe, expect, it, vi } from 'vitest'
import { saveConsent } from '../api/consent'
import type { Recommendation } from '../api/recommendation'
import { progressMatchesSelection, usePhotoRecommendation } from './usePhotoRecommendation'

afterEach(() => vi.unstubAllGlobals())

function recommendation(overrides: Partial<Recommendation> = {}): Recommendation {
  return {
    purpose: 'INTERNAL_SHARE',
    requestedCount: 1,
    selectedPhotoVersionIds: ['v1'],
    complete: true,
    stale: false,
    reasons: [],
    metrics: { eligiblePhotoCount: 1, minimumMemberUtility: 1, totalMemberUtility: 1 },
    ...overrides,
  }
}

describe('recommendation invalidation after local and remote eligibility changes', () => {
  it('checks eligibility after a delayed POST if the organizer returned while it was running', async () => {
    let finish!: (response: Response) => void
    const fetchMock = vi.fn<typeof fetch>()
      .mockImplementationOnce(() => new Promise<Response>(resolve => { finish = resolve }))
      .mockResolvedValueOnce(Response.json([{ photoId: 'p1', photoVersionId: 'v1', eligible: false }]))
    vi.stubGlobal('fetch', fetchMock)
    const rec = usePhotoRecommendation(() => 'event-1', () => 'organizer-token', 1)
    rec.purpose.value = 'PUBLIC_POST'
    const pending = rec.calculate()
    await rec.verifyEligibility()
    await rec.verifyEligibility()
    expect(fetchMock).toHaveBeenCalledTimes(1)
    finish(Response.json(recommendation({ purpose: 'PUBLIC_POST' })))
    await pending

    expect(rec.result.value).toBeUndefined()
    expect(rec.staleReason.value).toBe('ineligible')
    expect(rec.verifying.value).toBe(false)
    expect(fetchMock.mock.calls.map(([url, init]) => [init?.method ?? 'GET', url])).toEqual([
      ['POST', '/api/events/event-1/selections'],
      ['GET', '/api/events/event-1/consent-progress?purpose=PUBLIC_POST'],
    ])
  })

  it('ignores a late eligibility response from before the latest calculation', async () => {
    let finish!: (response: Response) => void
    const fetchMock = vi.fn<typeof fetch>()
      .mockResolvedValueOnce(Response.json(recommendation()))
      .mockImplementationOnce(() => new Promise<Response>(resolve => { finish = resolve }))
      .mockResolvedValueOnce(Response.json(recommendation()))
    vi.stubGlobal('fetch', fetchMock)
    const rec = usePhotoRecommendation(() => 'event-1', () => 'organizer-token', 1)
    await rec.calculate()
    const oldRead = rec.verifyEligibility()
    expect(rec.verifying.value).toBe(true)
    await rec.calculate()
    expect(fetchMock.mock.calls[1][1]?.signal?.aborted).toBe(true)
    finish(Response.json([{ photoId: 'p1', photoVersionId: 'v1', eligible: false }]))
    await oldRead
    expect(rec.result.value?.complete).toBe(true)
    expect(rec.verifying.value).toBe(false)
    expect(rec.stale.value).toBe(false)
  })

  it('detects outdated progress even for empty selections and equal eligible counts', () => {
    const progress = [{ photoId: 'p1', photoVersionId: 'v1', eligible: true }]
    expect(progressMatchesSelection(recommendation(), progress)).toBe(true)
    expect(progressMatchesSelection(recommendation({ selectedPhotoVersionIds: ['v2'] }), progress)).toBe(false)
    const empty = recommendation({ selectedPhotoVersionIds: [], complete: false, metrics: { eligiblePhotoCount: 0 } })
    expect(progressMatchesSelection(empty, progress)).toBe(false)
    expect(progressMatchesSelection(empty, [])).toBe(true)
  })

  it('drops the pending return check when an uncertain rating invalidates the calculation', async () => {
    let finish!: (response: Response) => void
    const fetchMock = vi.fn<typeof fetch>()
      .mockImplementationOnce(() => new Promise<Response>(resolve => { finish = resolve }))
      .mockResolvedValueOnce(Response.json(recommendation({ selectedPhotoVersionIds: ['v2'] })))
    vi.stubGlobal('fetch', fetchMock)
    const rec = usePhotoRecommendation(() => 'event-1', () => 'organizer-token', 1)
    const pending = rec.calculate()
    await rec.verifyEligibility()
    rec.invalidate(undefined, 'ratingUncertain')
    finish(Response.json(recommendation()))
    await pending
    expect(rec.result.value).toBeUndefined()
    expect(rec.staleReason.value).toBe('ratingUncertain')
    expect(fetchMock).toHaveBeenCalledTimes(1)
    await rec.calculate()
    expect(rec.result.value?.selectedPhotoVersionIds).toEqual(['v2'])
    expect(fetchMock).toHaveBeenCalledTimes(2)
  })

  it('clears the stale internal-share recommendation after normal consent DENY save and recalculates to 0', async () => {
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

    // Normal save round-trip: change INTERNAL_SHARE consent from ALLOW to DENY, wait for 204, return to album.
    await saveConsent(
      'event-1',
      { photoId: 'p1', photoVersionId: 'v1', thumbnailAvailable: true, subjectRevision: 1 },
      'organizer-token',
      { photoVersionId: 'v1', purpose: 'INTERNAL_SHARE', subjectRevision: 1, canDecide: true, decision: 'ALLOW' },
      'DENY',
      new AbortController().signal,
    )
    rec.invalidate('INTERNAL_SHARE', 'updated')

    expect(rec.result.value).toBeUndefined()
    expect(rec.stale.value).toBe(true)
    expect(rec.staleReason.value).toBe('updated')

    await rec.calculate()
    expect(rec.stale.value).toBe(false)
    expect(rec.staleReason.value).toBeNull()
    expect(rec.result.value?.selectedPhotoVersionIds).toEqual([])
    expect(rec.result.value?.complete).toBe(false)
    expect(rec.result.value?.reasons).toContainEqual({ code: 'AUTHORIZATION_REQUIRED', photoCount: 1 })
  })

  it('verifies latest eligibility via GET on return and invalidates when another member revoked consent without auto-POST', async () => {
    const fetchMock = vi.fn<typeof fetch>()
      .mockResolvedValueOnce(Response.json(recommendation()))
      // Member B revoked INTERNAL_SHARE consent while organizer A was viewing the photo
      .mockResolvedValueOnce(Response.json([{ photoId: 'p1', photoVersionId: 'v1', eligible: false }]))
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

    // Organizer returns to album list -> read-only GET /consent-progress checks original recommendation purpose
    await rec.verifyEligibility()
    expect(rec.result.value).toBeUndefined()
    expect(rec.stale.value).toBe(true)
    expect(rec.staleReason.value).toBe('ineligible')
    // Must only issue GET /consent-progress, never auto-POST /selections
    expect(fetchMock.mock.calls.map(([url, init]) => `${init?.method ?? 'GET'} ${url}`)).toEqual([
      'POST /api/events/event-1/selections',
      'GET /api/events/event-1/consent-progress?purpose=INTERNAL_SHARE',
    ])

    await rec.calculate()
    expect(rec.result.value?.selectedPhotoVersionIds).toEqual([])
    expect(rec.result.value?.complete).toBe(false)
  })

  it('keeps recommendation when return eligibility check confirms all selected versions remain eligible', async () => {
    const fetchMock = vi.fn<typeof fetch>()
      .mockResolvedValueOnce(Response.json(recommendation()))
      .mockResolvedValueOnce(Response.json([{ photoId: 'p1', photoVersionId: 'v1', eligible: true }]))
    vi.stubGlobal('fetch', fetchMock)

    const rec = usePhotoRecommendation(() => 'event-1', () => 'organizer-token', 1)
    await rec.calculate()
    await rec.verifyEligibility()

    expect(rec.result.value?.selectedPhotoVersionIds).toEqual(['v1'])
    expect(rec.stale.value).toBe(false)
    expect(rec.verifyWarning.value).toBe('')
  })

  it('conservatively hides old recommendation when leaving mid-save with delayed consent response and never resends PUT', async () => {
    let aborted = false
    const fetchMock = vi.fn<typeof fetch>()
      .mockResolvedValueOnce(Response.json(recommendation()))
      .mockImplementationOnce((_url, init) => new Promise<Response>((_resolve, reject) => {
        init?.signal?.addEventListener('abort', () => {
          aborted = true
          reject(new DOMException('Aborted', 'AbortError'))
        })
      }))
    vi.stubGlobal('fetch', fetchMock)

    const rec = usePhotoRecommendation(() => 'event-1', () => 'organizer-token', 1)
    await rec.calculate()

    const saveController = new AbortController()
    const pendingSave = saveConsent(
      'event-1',
      { photoId: 'p1', photoVersionId: 'v1', thumbnailAvailable: true, subjectRevision: 1 },
      'organizer-token',
      { photoVersionId: 'v1', purpose: 'INTERNAL_SHARE', subjectRevision: 1, canDecide: true, decision: 'ALLOW' },
      'DENY',
      saveController.signal,
    ).catch(() => {})

    // User leaves photo viewer while PUT is still waiting for delayed 204 response
    saveController.abort()
    rec.invalidate('INTERNAL_SHARE', 'uncertain')
    await pendingSave

    expect(aborted).toBe(true)
    expect(rec.result.value).toBeUndefined()
    expect(rec.stale.value).toBe(true)
    expect(rec.staleReason.value).toBe('uncertain')
    // Only the initial POST /selections and single aborted PUT /consents/me occurred
    expect(fetchMock.mock.calls.map(([, init]) => init?.method ?? 'GET')).toEqual(['POST', 'PUT'])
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

  it('shows a verification warning when return eligibility GET fails and never auto-POSTs', async () => {
    const fetchMock = vi.fn<typeof fetch>()
      .mockResolvedValueOnce(Response.json(recommendation()))
      .mockResolvedValueOnce(new Response(null, { status: 503 }))
    vi.stubGlobal('fetch', fetchMock)

    const rec = usePhotoRecommendation(() => 'event-1', () => 'organizer-token', 1)
    await rec.calculate()
    await rec.verifyEligibility()

    expect(rec.result.value?.selectedPhotoVersionIds).toEqual(['v1'])
    expect(rec.stale.value).toBe(false)
    expect(rec.verifyWarning.value).toContain('无法核对')
    expect(fetchMock.mock.calls.map(([url, init]) => `${init?.method ?? 'GET'} ${url}`)).toEqual([
      'POST /api/events/event-1/selections',
      'GET /api/events/event-1/consent-progress?purpose=INTERNAL_SHARE',
    ])
  })

  it('ignores unrelated purpose progress snapshots and invalidates when same-purpose selected version becomes ineligible', async () => {
    vi.stubGlobal('fetch', vi.fn<typeof fetch>().mockResolvedValueOnce(Response.json(recommendation())))
    const rec = usePhotoRecommendation(() => 'event-1', () => 'organizer-token', 1)
    await rec.calculate()

    expect(rec.applyProgress('PUBLIC_POST', [{ photoId: 'p1', photoVersionId: 'v1', eligible: false }])).toBe(false)
    expect(rec.result.value?.selectedPhotoVersionIds).toEqual(['v1'])

    expect(rec.applyProgress('INTERNAL_SHARE', [{ photoId: 'p1', photoVersionId: 'v1', eligible: false }])).toBe(true)
    expect(rec.result.value).toBeUndefined()
    expect(rec.stale.value).toBe(true)
    expect(rec.staleReason.value).toBe('ineligible')
  })
})
