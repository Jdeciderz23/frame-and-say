import { albumRequest, eventPath } from './album'
import type { Purpose } from './consent'

export interface Recommendation {
  purpose: Purpose
  selectedPhotoVersionIds: string[]
  requestedCount: number
  complete: boolean
  reasons: {
    code: 'ROSTER_UNCONFIRMED' | 'AUTHORIZATION_REQUIRED' | 'INSUFFICIENT_CANDIDATES'
    photoCount: number
  }[]
  metrics: {
    eligiblePhotoCount: number
    minimumMemberUtility?: number
    totalMemberUtility?: number
  }
  /** 生成后授权或名单已变化时为 true，表示该结果可能已失效；生成接口固定为 false，只读接口按资格指纹判定。 */
  stale?: boolean
}

export async function recommendPhotos(eventId: string, token: string, count: number, purpose: Purpose,
  signal: AbortSignal): Promise<Recommendation> {
  const response = await albumRequest(`${eventPath(eventId)}/selections`, token, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ count, purpose }),
    signal,
  })
  return response.json()
}

export async function readRecommendation(eventId: string, token: string, purpose: Purpose,
  signal: AbortSignal): Promise<Recommendation> {
  const query = new URLSearchParams({ purpose })
  return (await albumRequest(`${eventPath(eventId)}/selections?${query}`, token, { signal })).json()
}
