import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { startBrowserLogin, takeLoginReturn } from './browserSession'

const startAuthorization = vi.fn()

beforeEach(() => {
  const storage = new Map<string, string>()
  vi.stubGlobal('sessionStorage', {
    setItem: (key: string, value: string) => storage.set(key, value),
    getItem: (key: string) => storage.get(key) ?? null,
    removeItem: (key: string) => storage.delete(key),
  })
  vi.stubGlobal('window', { location: { origin: 'http://127.0.0.1:5173', assign: startAuthorization } })
  startAuthorization.mockClear()
})

afterEach(() => vi.unstubAllGlobals())

describe('OIDC login return', () => {
  it.each([
    '/invite#synthetic-invite',
    '/album?event=event-id&photo=photo-id',
    '/album?event=event-id&photo=photo-id&version=version-id',
  ])(
    'preserves %s across a failed attempt and consumes it after success',
    original => {
      startBrowserLogin(original)
      startBrowserLogin('/events?login=failed', true)
      expect(startAuthorization).toHaveBeenCalledTimes(2)
      expect(startAuthorization).toHaveBeenLastCalledWith('/oauth2/authorization/frame')
      expect(takeLoginReturn()).toBe(original)
      expect(takeLoginReturn()).toBe('/events')
    },
  )

  it('returns to the activity list when retry has no saved address', () => {
    startBrowserLogin('/events?login=failed', true)
    expect(takeLoginReturn()).toBe('/events')
  })
})
