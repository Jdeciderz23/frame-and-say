import { describe, expect, it } from 'vitest'
import { shouldRestorePreferenceFocus } from './preferenceFocus'

describe('preference panel focus restoration', () => {
  it('preserves focus moved elsewhere while async preference save was in flight', () => {
    expect(shouldRestorePreferenceFocus(true, {
      panelContainsActive: false,
      activeIsBody: false,
      documentHasFocus: true,
    })).toBe(false)
  })

  it('restores focus to the trigger when disabling the chosen option dropped focus to body', () => {
    expect(shouldRestorePreferenceFocus(true, {
      panelContainsActive: false,
      activeIsBody: true,
      documentHasFocus: true,
    })).toBe(true)
  })

  it('restores focus to the trigger when focus is still inside the preference panel', () => {
    expect(shouldRestorePreferenceFocus(false, {
      panelContainsActive: true,
      activeIsBody: false,
      documentHasFocus: true,
    })).toBe(true)
  })

  it('does not steal focus if the document lost window focus during async save', () => {
    expect(shouldRestorePreferenceFocus(true, {
      panelContainsActive: false,
      activeIsBody: true,
      documentHasFocus: false,
    })).toBe(false)
  })

  it('always restores focus when explicitly dismissed with Esc or the toggle button', () => {
    expect(shouldRestorePreferenceFocus(false, {
      panelContainsActive: false,
      activeIsBody: false,
      documentHasFocus: false,
    }, true)).toBe(true)
  })
})
