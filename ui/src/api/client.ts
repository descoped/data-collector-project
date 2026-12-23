import { isCrossOriginFromPage, isLoopbackHostname, isSameConfiguredOrigin, validateServerOrigin } from '@/auth/origin-guard'
import { tokenStore } from '@/auth/token-store'
import { DcApiError, type Diagnostic } from './types'

/**
 * Single HTTP chokepoint for every request to the dc server (FR-01, FR-46, FR-47).
 * ESLint bans raw `fetch` everywhere else in `src/`.
 */

export interface DcFetchOptions {
  method?: 'GET' | 'PUT' | 'POST' | 'DELETE'
  path: string
  query?: Record<string, string | number | boolean | string[] | undefined | null>
  body?: string
  contentType?: string
  accept?: string
  /** Extra request headers, such as If-Match. Never Authorization: the client sets that itself. */
  headers?: Record<string, string>
  /** Read the answer as bytes (the content of a topic), not as text. */
  binary?: boolean
  signal?: AbortSignal
  /** Explicit credentials used only by the Connect probe before storing credentials. */
  overrideAuth?: {
    origin: string
    token: string | null
    devNoAuth?: boolean
  }
  /** When true, returns the raw Response without throwing on specific non-2xx statuses handled by callers (e.g. /health/ready 503). */
  allowStatuses?: number[]
}

export interface DcFetchResult<T = unknown> {
  status: number
  headers: Headers
  data: T
  text: string
  /** The body as bytes, when the request asked for them. */
  bytes?: Uint8Array
}

type UnauthorizedHandler = () => void
let unauthorizedHandler: UnauthorizedHandler | null = null

export function setUnauthorizedHandler(handler: UnauthorizedHandler | null): void {
  unauthorizedHandler = handler
}

function buildUrl(origin: string, path: string, query?: DcFetchOptions['query']): string {
  const cleanPath = path.startsWith('/') ? path : `/${path}`
  const url = new URL(cleanPath, origin)
  if (query) {
    for (const [key, value] of Object.entries(query)) {
      if (value === undefined || value === null || value === '') continue
      if (Array.isArray(value)) {
        for (const item of value) {
          url.searchParams.append(key, item)
        }
      } else {
        url.searchParams.append(key, String(value))
      }
    }
  }
  return url.toString()
}

function tryParseJson(text: string): unknown {
  if (!text) return null
  try {
    return JSON.parse(text)
  } catch {
    return null
  }
}

export async function dcFetch<T = unknown>(options: DcFetchOptions): Promise<DcFetchResult<T>> {
  const stored = tokenStore.getState()
  const auth = options.overrideAuth ?? {
    origin: stored.origin,
    token: stored.token,
    devNoAuth: stored.devNoAuth,
  }

  const originCheck = validateServerOrigin(auth.origin)
  if (!originCheck.ok) {
    throw new DcApiError({
      kind: 'origin-refused',
      status: 0,
      message: originCheck.reason,
    })
  }

  const allowNoAuth = Boolean(auth.devNoAuth && isLoopbackHostname(new URL(originCheck.origin).hostname))
  if (!auth.token && !allowNoAuth) {
    throw new DcApiError({
      kind: 'unauthorized',
      status: 401,
      message: 'Sign in with a bearer token to reach dc.',
    })
  }

  const targetUrl = buildUrl(originCheck.origin, options.path, options.query)

  // Security invariant (FR-46): attach Authorization ONLY when target origin equals configured dc origin.
  const headers = new Headers()
  if (!isSameConfiguredOrigin(targetUrl, originCheck.origin)) {
    throw new DcApiError({
      kind: 'origin-refused',
      status: 0,
      message: 'Refused to send the bearer token to a different origin.',
    })
  }
  if (auth.token) {
    headers.set('Authorization', `Bearer ${auth.token}`)
  }

  if (options.contentType) {
    headers.set('Content-Type', options.contentType)
  }
  if (options.accept) {
    headers.set('Accept', options.accept)
  }
  for (const [name, value] of Object.entries(options.headers ?? {})) {
    if (name.toLowerCase() !== 'authorization') {
      headers.set(name, value)
    }
  }

  let response: Response
  try {
    response = await fetch(targetUrl, {
      method: options.method ?? 'GET',
      headers,
      body: options.body,
      credentials: 'omit',
      cache: 'no-store',
      signal: options.signal,
    })
  } catch (error) {
    if (error instanceof DOMException && error.name === 'AbortError') {
      throw error
    }
    const pageOrigin = typeof window !== 'undefined' && window.location ? window.location.origin : originCheck.origin
    if (isCrossOriginFromPage(originCheck.origin, pageOrigin)) {
      throw new DcApiError({
        kind: 'cors',
        status: 0,
        message: 'This server does not allow the UI to call it from here.',
      })
    }
    throw new DcApiError({
      kind: 'network',
      status: 0,
      message: 'Server not reachable. Check that dc is running and try again.',
    })
  }

  if (response.status === 401) {
    if (!options.overrideAuth) {
      tokenStore.clear('The token was refused')
      unauthorizedHandler?.()
    }
    throw new DcApiError({
      kind: 'unauthorized',
      status: 401,
      message: 'The token was refused',
    })
  }

  if (options.binary && response.ok) {
    const bytes = new Uint8Array(await response.arrayBuffer())
    return { status: response.status, headers: response.headers, data: undefined as T, text: '', bytes }
  }

  const text = await response.text()
  const contentType = response.headers.get('content-type') ?? ''
  const parsedJson = contentType.includes('application/json') ? tryParseJson(text) : null

  if (response.ok || (options.allowStatuses && options.allowStatuses.includes(response.status))) {
    const data = (contentType.includes('application/json') ? parsedJson : text) as T
    return {
      status: response.status,
      headers: response.headers,
      data,
      text,
    }
  }

  const jsonObj = parsedJson && typeof parsedJson === 'object' ? (parsedJson as Record<string, unknown>) : null
  const serverMessage = typeof jsonObj?.message === 'string' ? jsonObj.message : null
  const diagnostics = Array.isArray(jsonObj?.diagnostics) ? (jsonObj.diagnostics as Diagnostic[]) : []

  if (response.status === 413) {
    throw new DcApiError({
      kind: 'payload-too-large',
      status: 413,
      message: serverMessage ?? 'The body is larger than the 16 MiB limit the server reads.',
      serverMessage,
      data: parsedJson,
    })
  }

  if (response.status === 409) {
    throw new DcApiError({
      kind: 'conflict',
      status: 409,
      message: serverMessage ?? 'A running operation is already using this resource.',
      serverMessage,
      data: parsedJson,
    })
  }

  if (response.status === 403) {
    throw new DcApiError({
      kind: 'forbidden',
      status: 403,
      message: serverMessage ?? 'The server refuses this.',
      serverMessage,
      data: parsedJson,
    })
  }

  if (response.status === 412) {
    throw new DcApiError({
      kind: 'changed',
      status: 412,
      message: serverMessage ?? 'The stored specification changed since it was opened.',
      serverMessage,
      data: parsedJson,
    })
  }

  if (response.status === 404) {
    throw new DcApiError({
      kind: 'not-found',
      status: 404,
      message: serverMessage ?? 'The requested resource was not found on the server.',
      serverMessage,
      data: parsedJson,
    })
  }

  if (response.status === 400 && diagnostics.length > 0) {
    throw new DcApiError({
      kind: 'diagnostics',
      status: 400,
      message: 'The specification has errors that must be fixed.',
      diagnostics,
      data: parsedJson,
    })
  }

  if (response.status === 400) {
    throw new DcApiError({
      kind: 'bad-request',
      status: 400,
      message: serverMessage ?? 'The server rejected the request.',
      serverMessage,
      data: parsedJson,
    })
  }

  throw new DcApiError({
    kind: 'server',
    status: response.status,
    message: serverMessage ?? 'The server could not complete the request.',
    serverMessage,
    data: parsedJson,
  })
}

/**
 * Checks `/ui/dev-auth.json` on loopback origins only.
 * In stock builds and production this static file is `{"enabled":false}` (200 OK, zero console noise).
 * Only the opt-in local-dev compose overlay (`compose.dev-local.yaml`) serves `{"enabled":true}`
 * while attaching the server bearer token server-side inside nginx (never exposing it to the browser).
 */
export async function detectLoopbackDevProxy(): Promise<boolean> {
  if (typeof window === 'undefined' || !window.location) return false
  if (!isLoopbackHostname(window.location.hostname)) return false
  if (tokenStore.isAuthenticated()) return false
  try {
    const resp = await fetch(new URL('/ui/dev-auth.json', window.location.origin).toString(), {
      method: 'GET',
      credentials: 'omit',
      cache: 'no-store',
    })
    if (!resp.ok) return false
    const json = (await resp.json().catch(() => null)) as { enabled?: unknown } | null
    if (json?.enabled === true) {
      tokenStore.setDevNoAuth(window.location.origin)
      return true
    }
    return false
  } catch {
    return false
  }
}
