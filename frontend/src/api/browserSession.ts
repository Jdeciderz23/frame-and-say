import { computed, onMounted, ref, shallowRef } from 'vue'

interface BrowserSession {
  oidcEnabled: boolean
  userId: string | null
  csrfToken: string | null
}

const state = shallowRef<BrowserSession>()
const error = ref('')
const returnKey = 'frame-and-say:login-return'
const returnPaths = ['/album', '/events', '/invite']
let reading: Promise<void> | undefined

export const browserSession = computed(() => state.value)
export const browserSessionError = computed(() => error.value)

export function refreshBrowserSession() {
  reading ??= (async () => {
    error.value = ''
    try {
      const response = await fetch('/api/auth/session', { cache: 'no-store', redirect: 'error' })
      if (!response.ok) throw new Error('Session lookup failed')
      state.value = await response.json()
    } catch {
      error.value = '暂时无法检查登录状态，请重试。'
    } finally {
      reading = undefined
    }
  })()
  return reading
}

export function useBrowserSession() {
  onMounted(() => { void refreshBrowserSession() })
  return browserSession
}

export function browserCsrfToken() {
  return state.value?.csrfToken
}

export function endBrowserSession() {
  if (state.value?.oidcEnabled) {
    state.value = { oidcEnabled: true, userId: null, csrfToken: null }
  }
}

export async function logoutBrowser() {
  const csrfToken = browserCsrfToken()
  if (!csrfToken) return
  const response = await fetch('/api/auth/logout', {
    method: 'POST', headers: { 'X-CSRF-TOKEN': csrfToken }, cache: 'no-store', redirect: 'error',
  })
  if (!response.ok && response.status !== 401) throw new Error('Logout failed')
  endBrowserSession()
}

export function startBrowserLogin(path: string, retry = false) {
  if (!retry) sessionStorage.setItem(returnKey, path)
  window.location.assign('/oauth2/authorization/frame')
}

export function takeLoginReturn() {
  const stored = sessionStorage.getItem(returnKey)
  sessionStorage.removeItem(returnKey)
  if (!stored) return '/events'
  const target = new URL(stored, window.location.origin)
  if (target.origin !== window.location.origin || !returnPaths.includes(target.pathname)) return '/events'
  return target.pathname + target.search + target.hash
}
