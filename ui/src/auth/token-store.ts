import { isLoopbackHostname, validateServerOrigin } from './origin-guard'

/**
 * Bearer token and server origin store (FR-01, FR-46).
 *
 * Security invariants:
 * - Default storage is strictly in-memory (lost on page reload).
 * - sessionStorage is used ONLY after explicit per-tab user opt-in ("Remember for this tab").
 * - NEVER writes to localStorage, cookies, or URLs.
 * - Cleared synchronously on disconnect or any 401 response.
 */

const SESSION_TOKEN_KEY = 'dc.ui.tab.bearer'
const SESSION_ORIGIN_KEY = 'dc.ui.tab.origin'

export interface AuthState {
  origin: string
  token: string | null
  /** Strictly in-memory loopback dev mode negotiated only when dc itself answers 200 without auth. */
  devNoAuth: boolean
  rememberInTab: boolean
  notice: string | null
}

type Listener = (state: AuthState) => void

function defaultPageOrigin(): string {
  if (typeof window !== 'undefined' && window.location && window.location.origin && window.location.origin !== 'null') {
    return window.location.origin
  }
  return 'http://127.0.0.1:9995'
}

function readInitialSession(): { origin: string; token: string | null; rememberInTab: boolean } {
  const fallbackOrigin = defaultPageOrigin()
  if (typeof window === 'undefined' || !window.sessionStorage) {
    return { origin: fallbackOrigin, token: null, rememberInTab: false }
  }
  try {
    const savedToken = window.sessionStorage.getItem(SESSION_TOKEN_KEY)
    const savedOrigin = window.sessionStorage.getItem(SESSION_ORIGIN_KEY)
    if (savedToken && savedOrigin) {
      const check = validateServerOrigin(savedOrigin)
      if (check.ok) {
        return { origin: check.origin, token: savedToken, rememberInTab: true }
      }
    }
  } catch {
    // Ignore storage access failures in restricted environments.
  }
  return { origin: fallbackOrigin, token: null, rememberInTab: false }
}

function clearSessionStorage(): void {
  if (typeof window === 'undefined' || !window.sessionStorage) return
  try {
    window.sessionStorage.removeItem(SESSION_TOKEN_KEY)
    window.sessionStorage.removeItem(SESSION_ORIGIN_KEY)
  } catch {
    // Ignore storage access failures.
  }
}

class TokenStore {
  private state: AuthState
  private listeners = new Set<Listener>()

  constructor() {
    const initial = readInitialSession()
    this.state = {
      origin: initial.origin,
      token: initial.token,
      devNoAuth: false,
      rememberInTab: initial.rememberInTab,
      notice: null,
    }
  }

  getState(): AuthState {
    return this.state
  }

  isAuthenticated(): boolean {
    return Boolean(this.state.origin && (this.state.token || this.state.devNoAuth))
  }

  subscribe(listener: Listener): () => void {
    this.listeners.add(listener)
    return () => {
      this.listeners.delete(listener)
    }
  }

  private emit(): void {
    for (const listener of this.listeners) {
      listener(this.state)
    }
  }

  setCredentials(originInput: string, tokenInput: string, rememberInTab: boolean): void {
    const check = validateServerOrigin(originInput)
    if (!check.ok) {
      throw new Error(check.reason)
    }
    const cleanToken = tokenInput.trim()
    if (!cleanToken) {
      throw new Error('Enter the server bearer token.')
    }

    this.state = {
      origin: check.origin,
      token: cleanToken,
      devNoAuth: false,
      rememberInTab,
      notice: null,
    }

    if (rememberInTab && typeof window !== 'undefined' && window.sessionStorage) {
      try {
        window.sessionStorage.setItem(SESSION_TOKEN_KEY, cleanToken)
        window.sessionStorage.setItem(SESSION_ORIGIN_KEY, check.origin)
      } catch {
        // Memory copy still holds credentials if sessionStorage is unavailable.
      }
    } else {
      clearSessionStorage()
    }

    this.emit()
  }

  setDevNoAuth(originInput: string): void {
    const check = validateServerOrigin(originInput)
    if (!check.ok) {
      throw new Error(check.reason)
    }
    const hostname = new URL(check.origin).hostname
    if (!isLoopbackHostname(hostname)) {
      throw new Error('Unauthenticated dev mode is allowed on loopback origins only.')
    }
    clearSessionStorage()
    this.state = {
      origin: check.origin,
      token: null,
      devNoAuth: true,
      rememberInTab: false,
      notice: null,
    }
    this.emit()
  }

  clear(notice: string | null = null): void {
    clearSessionStorage()
    this.state = {
      origin: this.state.origin || defaultPageOrigin(),
      token: null,
      devNoAuth: false,
      rememberInTab: false,
      notice,
    }
    this.emit()
  }

  clearNotice(): void {
    if (this.state.notice === null) return
    this.state = { ...this.state, notice: null }
    this.emit()
  }

  /** Test helper to reset in-memory state cleanly between unit tests. */
  resetForTests(origin = defaultPageOrigin()): void {
    clearSessionStorage()
    this.state = {
      origin,
      token: null,
      devNoAuth: false,
      rememberInTab: false,
      notice: null,
    }
    this.emit()
  }
}

export const tokenStore = new TokenStore()
