/**
 * Origin and transport security guards for dc API requests (FR-01, FR-46).
 *
 * Rules:
 * - Only http:// and https:// schemes are permitted.
 * - Plain http:// is allowed ONLY for loopback hosts (localhost, 127.0.0.1, [::1]).
 * - Credentials / Authorization headers may only be sent to the exact configured dc origin.
 */

const LOOPBACK_HOSTS = new Set(['localhost', '127.0.0.1', '[::1]', '::1'])

export interface OriginValidationResult {
  ok: true
  origin: string
}

export interface OriginValidationError {
  ok: false
  reason: string
}

export function isLoopbackHostname(hostname: string): boolean {
  const normalized = hostname.trim().toLowerCase()
  return LOOPBACK_HOSTS.has(normalized)
}

export function validateServerOrigin(rawInput: string): OriginValidationResult | OriginValidationError {
  const trimmed = rawInput.trim()
  if (!trimmed) {
    return { ok: false, reason: 'Enter the server address.' }
  }

  let parsed: URL
  try {
    parsed = new URL(trimmed)
  } catch {
    return { ok: false, reason: 'Enter a valid server address, such as https://dc.example.com or http://127.0.0.1:9995.' }
  }

  if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') {
    return { ok: false, reason: 'Only https:// (or http:// on localhost) addresses are allowed.' }
  }

  if (parsed.username || parsed.password) {
    return { ok: false, reason: 'Do not include credentials in the server address.' }
  }

  if (parsed.protocol === 'http:' && !isLoopbackHostname(parsed.hostname)) {
    return {
      ok: false,
      reason: 'Plain http:// is refused for non-local servers. Use https:// so the bearer token is encrypted in transit.',
    }
  }

  return { ok: true, origin: parsed.origin }
}

export function isSameConfiguredOrigin(targetUrl: string, configuredOrigin: string): boolean {
  try {
    const target = new URL(targetUrl)
    const configured = new URL(configuredOrigin)
    return target.origin === configured.origin
  } catch {
    return false
  }
}

export function isCrossOriginFromPage(configuredOrigin: string, pageOrigin: string): boolean {
  try {
    return new URL(configuredOrigin).origin !== new URL(pageOrigin).origin
  } catch {
    return true
  }
}
