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
  /** 读取时按当前版本、名单修订和用途资格检查，生成接口固定返回 false。 */
  stale: boolean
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
