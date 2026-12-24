import { describe, expect, it } from 'vitest'
import { isCrossOriginFromPage, isLoopbackHostname, isSameConfiguredOrigin, validateServerOrigin } from './origin-guard'

describe('origin-guard', () => {
  it('recognizes loopback hostnames', () => {
    expect(isLoopbackHostname('localhost')).toBe(true)
    expect(isLoopbackHostname('127.0.0.1')).toBe(true)
    expect(isLoopbackHostname('[::1]')).toBe(true)
    expect(isLoopbackHostname('::1')).toBe(true)
    expect(isLoopbackHostname('dc.example.com')).toBe(false)
    expect(isLoopbackHostname('10.0.0.5')).toBe(false)
  })

  it('allows https:// for any host and http:// only for loopback', () => {
    expect(validateServerOrigin('https://dc.example.com/some/path')).toEqual({
      ok: true,
      origin: 'https://dc.example.com',
    })
    expect(validateServerOrigin('http://127.0.0.1:9995')).toEqual({
      ok: true,
      origin: 'http://127.0.0.1:9995',
    })
    expect(validateServerOrigin('http://localhost:9990')).toEqual({
      ok: true,
      origin: 'http://localhost:9990',
    })
    expect(validateServerOrigin('http://[::1]:9995')).toEqual({
      ok: true,
      origin: 'http://[::1]:9995',
    })
  })

  it('refuses plain http:// on non-loopback hosts', () => {
    const res = validateServerOrigin('http://dc.example.com:9990')
    expect(res.ok).toBe(false)
    if (!res.ok) {
      expect(res.reason).toContain('Plain http:// is refused')
    }
  })

  it('refuses non-http schemes and embedded credentials', () => {
    expect(validateServerOrigin('ftp://dc.example.com').ok).toBe(false)
    expect(validateServerOrigin('https://user:pass@dc.example.com').ok).toBe(false)
    expect(validateServerOrigin('').ok).toBe(false)
    expect(validateServerOrigin('not-a-url').ok).toBe(false)
  })

  it('enforces exact origin matching for Authorization headers', () => {
    expect(isSameConfiguredOrigin('http://127.0.0.1:9995/health', 'http://127.0.0.1:9995')).toBe(true)
    expect(isSameConfiguredOrigin('http://127.0.0.1:9990/health', 'http://127.0.0.1:9995')).toBe(false)
    expect(isSameConfiguredOrigin('https://evil.example.com/health', 'https://dc.example.com')).toBe(false)
  })

  it('detects cross-origin targets relative to the UI page origin', () => {
    expect(isCrossOriginFromPage('http://127.0.0.1:9995', 'http://127.0.0.1:9995')).toBe(false)
    expect(isCrossOriginFromPage('http://127.0.0.1:9990', 'http://127.0.0.1:9995')).toBe(true)
  })
})
