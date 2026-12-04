import { albumRequest, photoPath, type AlbumPhoto } from './album'

function versionPath(eventId: string, photo: AlbumPhoto) {
  return `${photoPath(eventId, photo.photoId)}/versions/${encodeURIComponent(photo.photoVersionId)}`
}

interface Roster {
  subjectRevision: number
  rosterConfirmed: boolean
  userIds: string[]
}

export interface Correction {
  reporterId: string
  userId: string
  includeSubject: boolean
}

interface Review {
  subjectRevision: number
  corrections: Correction[]
}

export async function readRoster(eventId: string, photo: AlbumPhoto, token: string, signal: AbortSignal): Promise<Roster> {
  return (await albumRequest(`${versionPath(eventId, photo)}/subjects`, token, { signal })).json()
}

export async function readCorrections(eventId: string, photo: AlbumPhoto, token: string, signal: AbortSignal): Promise<Review> {
  return (await albumRequest(`${versionPath(eventId, photo)}/subject-corrections`, token, { signal })).json()
}

export async function reportCorrection(
  eventId: string, photo: AlbumPhoto, userId: string, includeSubject: boolean, token: string, signal: AbortSignal,
) {
  await albumRequest(`${versionPath(eventId, photo)}/subject-corrections/${encodeURIComponent(userId)}`, token, {
    method: 'PUT', headers: { 'Content-Type': 'application/json' }, signal,
    body: JSON.stringify({ subjectRevision: photo.subjectRevision, includeSubject }),
  })
}

export async function confirmRoster(
  eventId: string, photo: AlbumPhoto, subjectRevision: number, userIds: string[], token: string, signal: AbortSignal,
): Promise<AlbumPhoto & { rosterConfirmed: boolean }> {
  return (await albumRequest(`${versionPath(eventId, photo)}/subjects`, token, {
    method: 'PUT', headers: { 'Content-Type': 'application/json' }, signal,
    body: JSON.stringify({ subjectRevision, userIds }),
  })).json()
}
