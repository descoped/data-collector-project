/**
 * Theme management (FR-42): follows OS prefers-color-scheme by default,
 * allows per-tab light/dark switching, and uses ZERO inline scripts (strict CSP FR-47).
 */

export type ThemePreference = 'system' | 'light' | 'dark'
export type ResolvedTheme = 'light' | 'dark'

const SESSION_THEME_KEY = 'dc.ui.tab.theme'

type ThemeListener = (preference: ThemePreference, resolved: ResolvedTheme) => void

function getSystemTheme(): ResolvedTheme {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') {
    return 'light'
  }
  return window.matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light'
}

function readTabPreference(): ThemePreference {
  if (typeof window === 'undefined' || !window.sessionStorage) return 'system'
  try {
    const val = window.sessionStorage.getItem(SESSION_THEME_KEY)
    if (val === 'light' || val === 'dark' || val === 'system') return val
  } catch {
    // Ignore storage failures
  }
  return 'system'
}

function applyResolvedTheme(resolved: ResolvedTheme): void {
  if (typeof document === 'undefined') return
  const root = document.documentElement
  root.classList.add('theme-switching')
  root.classList.toggle('dark', resolved === 'dark')
  root.dataset.theme = resolved
  // Force synchronous style flush so theme contrast switches instantaneously without mid-transition lag.
  void root.offsetHeight
  root.classList.remove('theme-switching')
}

class ThemeManager {
  private preference: ThemePreference = 'system'
  private resolved: ResolvedTheme = 'light'
  private listeners = new Set<ThemeListener>()
  private initialized = false

  init(): void {
    if (this.initialized) return
    this.initialized = true
    this.preference = readTabPreference()
    this.resolved = this.preference === 'system' ? getSystemTheme() : this.preference
    applyResolvedTheme(this.resolved)

    if (typeof window !== 'undefined' && typeof window.matchMedia === 'function') {
      const media = window.matchMedia('(prefers-color-scheme: dark)')
      const onChange = () => {
        if (this.preference === 'system') {
          this.resolved = getSystemTheme()
          applyResolvedTheme(this.resolved)
          this.emit()
        }
      }
      media.addEventListener?.('change', onChange)
    }
  }

  getPreference(): ThemePreference {
    return this.preference
  }

  getResolved(): ResolvedTheme {
    return this.resolved
  }

  setPreference(next: ThemePreference): void {
    this.preference = next
    this.resolved = next === 'system' ? getSystemTheme() : next
    applyResolvedTheme(this.resolved)
    if (typeof window !== 'undefined' && window.sessionStorage) {
      try {
        if (next === 'system') {
          window.sessionStorage.removeItem(SESSION_THEME_KEY)
        } else {
          window.sessionStorage.setItem(SESSION_THEME_KEY, next)
        }
      } catch {
        // Ignore storage failures
      }
    }
    this.emit()
  }

  toggle(): void {
    this.setPreference(this.resolved === 'dark' ? 'light' : 'dark')
  }

  subscribe(listener: ThemeListener): () => void {
    this.listeners.add(listener)
    return () => {
      this.listeners.delete(listener)
    }
  }

  private emit(): void {
    for (const listener of this.listeners) {
      listener(this.preference, this.resolved)
    }
  }
}

export const themeManager = new ThemeManager()
