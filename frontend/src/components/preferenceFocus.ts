export interface FocusSnapshot {
  panelContainsActive: boolean
  activeIsBody: boolean
  documentHasFocus: boolean
}

export function shouldRestorePreferenceFocus(
  hadPanelFocus: boolean,
  current: FocusSnapshot,
  forceRestore = false,
): boolean {
  if (forceRestore) return true
  if (current.panelContainsActive) return true
  return hadPanelFocus && current.documentHasFocus && current.activeIsBody
}
