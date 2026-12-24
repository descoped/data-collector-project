import { beforeEach, describe, expect, it } from 'vitest'
import { tokenStore } from './token-store'

describe('token-store', () => {
  beforeEach(() => {
    window.localStorage.clear()
    window.sessionStorage.clear()
    tokenStore.resetForTests('http://127.0.0.1:9995')
  })

  it('keeps the token in memory only by default and never touches localStorage or sessionStorage', () => {
    tokenStore.setCredentials('http://127.0.0.1:9995', 'test-token-123', false)

    expect(tokenStore.isAuthenticated()).toBe(true)
    expect(tokenStore.getState().token).toBe('test-token-123')
    expect(window.localStorage.length).toBe(0)
    expect(window.sessionStorage.length).toBe(0)
  })

  it('writes to sessionStorage only when rememberInTab is explicitly true, never localStorage', () => {
    tokenStore.setCredentials('http://127.0.0.1:9995', 'tab-token-456', true)

    expect(tokenStore.isAuthenticated()).toBe(true)
    expect(window.localStorage.length).toBe(0)
    expect(window.sessionStorage.getItem('dc.ui.tab.bearer')).toBe('tab-token-456')
    expect(window.sessionStorage.getItem('dc.ui.tab.origin')).toBe('http://127.0.0.1:9995')
  })

  it('clears both memory and sessionStorage on clear() and preserves the notice', () => {
    tokenStore.setCredentials('http://127.0.0.1:9995', 'tab-token-456', true)
    tokenStore.clear('The token was refused')

    expect(tokenStore.isAuthenticated()).toBe(false)
    expect(tokenStore.getState().token).toBeNull()
    expect(tokenStore.getState().notice).toBe('The token was refused')
    expect(window.sessionStorage.length).toBe(0)
    expect(window.localStorage.length).toBe(0)
  })

  it('refuses non-loopback http:// origins', () => {
    expect(() => tokenStore.setCredentials('http://dc.example.com', 'tok', false)).toThrow(/Plain http:\/\//)
    expect(tokenStore.isAuthenticated()).toBe(false)
  })
})
