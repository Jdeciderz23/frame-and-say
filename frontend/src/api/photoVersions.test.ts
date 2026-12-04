import { describe, expect, it } from 'vitest'
import { newestRosterSnapshot } from './photoVersions'

const versionPhoto = {
  photoId: 'photo',
  photoVersionId: 'version-1',
  subjectRevision: 1,
  thumbnailAvailable: true,
  rosterConfirmed: true,
}

describe('newestRosterSnapshot', () => {
  it('uses the detail revision when the album list is stale', () => {
    const detail = { ...versionPhoto, subjectRevision: 2 }
    expect(newestRosterSnapshot(detail, versionPhoto)).toBe(detail)
  })

  it('keeps the newly saved revision when history still holds the previous revision', () => {
    const beforeSave = { ...versionPhoto, subjectRevision: 0, rosterConfirmed: false }
    expect(newestRosterSnapshot(beforeSave, versionPhoto)).toEqual(versionPhoto)
  })

  it('does not reuse revisions from another photo version', () => {
    const other = { ...versionPhoto, photoVersionId: 'version-2', subjectRevision: 3 }
    expect(newestRosterSnapshot(versionPhoto, other)).toBe(versionPhoto)
  })
})
