import { isLoopbackHostname, isSameConfiguredOrigin, validateServerOrigin } from '@/auth/origin-guard'
import { tokenStore } from '@/auth/token-store'
import { DcApiError, type Diagnostic } from './types'

/**
 * Same-origin HTTP & SSE client for the optional /ai/* sidecar.
 * Enforces identical origin and bearer-token guards as `dcFetch` (FR-46, FR-47).
 */

export type ReasoningEffort = 'none' | 'minimal' | 'low' | 'medium' | 'high'

export interface AiProviderSummary {
  readonly id: string
  readonly kind: string
  readonly authMode: string
  readonly defaultModel: string | null
}

export interface AiModelSummary {
  readonly id: string
  readonly displayName: string
  readonly providerId: string
  readonly providerKind: string
  readonly role: string
  readonly contextWindow: number
  readonly maxOutput: number
  readonly supportedReasoning: readonly ReasoningEffort[]
  readonly defaultReasoning: ReasoningEffort
  readonly promptCaching: boolean
}

export interface AiHealthResponse {
  readonly status: 'UP' | 'UNCONFIGURED' | 'ABSENT'
  readonly configured: boolean
  readonly providers: readonly AiProviderSummary[]
  readonly models: readonly AiModelSummary[]
  readonly defaultModel: string | null
  readonly defaultReasoning: ReasoningEffort
  readonly skills?: readonly string[]
  readonly uiBridge?: boolean
}

export interface AiUploadedDocMeta {
  readonly docId: string
  readonly name: string
  readonly kind: string
  readonly sizeBytes: number
  readonly summary: string
}

export interface AiOperatorRequirement {
  readonly kind: 'secret-origins' | 'secret-issuers' | 'setting'
  readonly name: string
  readonly propertyKey: string
  readonly suggestedValue: string
  readonly configured: boolean | null
}

export interface AiSpecEditProposal {
  readonly kind: 'spec_edit'
  readonly payload: {
    readonly specification: string
    readonly previousSpecification?: string
    readonly applied?: boolean
    readonly title: string
    readonly summary: string
    readonly valid: boolean
    readonly errorCount: number
    readonly warningCount: number
    readonly diagnostics: readonly {
      readonly severity: string
      readonly code: string
      readonly line: number | null
      readonly column: number | null
      readonly message: string
    }[]
    readonly operatorRequirements: readonly AiOperatorRequirement[]
    readonly notes: readonly string[]
    /** What dc's dry run made of this text; empty when the assistant tried no function of it. */
    readonly tried: readonly AiTriedFunction[]
  }
}

export interface AiTriedFunction {
  readonly functionName: string
  /** The entries the page gave, or `null` when dc did not try the function. */
  readonly items: number | null
  /** The value for the next page as JSON, or `null` for none. */
  readonly next: string | null
  /** Why the page failed or was not tried. */
  readonly problem: string | null
}

export interface AiDryRunFixtureProposal {
  readonly kind: 'dry_run_fixture'
  readonly payload: {
    readonly functionName: string
    readonly status: number
    readonly headers: Record<string, string>
    readonly body: string
    readonly arguments: Record<string, string>
    readonly parameters: Record<string, string>
    readonly summary: string
  }
}

export interface AiUiActionProposal {
  readonly kind: 'action'
  readonly payload: {
    readonly action: 'start_test_run' | 'confirm_start_task' | 'confirm_fetch_sample' | 'open_limits' | 'open_draft'
    readonly label: string
    readonly reason: string
    readonly target: string
    readonly limit?: number
    /** For confirm_fetch_sample: the arguments of the function. */
    readonly arguments?: Record<string, string | number | boolean | null>
  }
}

export type AiProposal = AiSpecEditProposal | AiDryRunFixtureProposal | AiUiActionProposal

export interface AiUiToolCallEventData {
  readonly callId: string
  readonly requestId: string
  readonly toolUseId: string
  readonly name: string
  readonly input: Record<string, unknown>
}

export type AiStreamEvent =
  | {
      readonly event: 'meta'
      readonly data: {
        readonly callId: string
        readonly providerId: string
        readonly providerKind: string
        readonly model: string
        readonly reasoning: ReasoningEffort
        readonly promptCaching: boolean
      }
    }
  | { readonly event: 'thinking_delta'; readonly data: { readonly text: string } }
  | { readonly event: 'text_delta'; readonly data: { readonly text: string } }
  | { readonly event: 'tool_start'; readonly data: { readonly id: string; readonly name: string } }
  | { readonly event: 'ui_tool_call'; readonly data: AiUiToolCallEventData }
  | {
      readonly event: 'tool_end'
      readonly data: {
        readonly id: string
        readonly name: string
        readonly ok: boolean
        readonly durationMs: number
        readonly summary: string
      }
    }
  | { readonly event: 'proposal'; readonly data: AiProposal }
  | {
      readonly event: 'usage'
      readonly data: {
        readonly inputTokens: number | null
        readonly outputTokens: number | null
        readonly cachedTokens: number | null
        readonly rounds: number
      }
    }
  | { readonly event: 'error'; readonly data: { readonly kind: string; readonly message: string; readonly retryable: boolean } }
  | { readonly event: 'done'; readonly data: { readonly finishReason: string } }

export interface AiChatPayload {
  readonly model?: string
  readonly reasoning?: ReasoningEffort
  readonly uiBridge?: boolean
  readonly turns: readonly { readonly role: 'user' | 'assistant'; readonly text: string }[]
  readonly context?: {
    readonly route?: string
    readonly spec?: string
    readonly specLabel?: string
    readonly diagnostics?: readonly Diagnostic[]
    readonly dryRun?: {
      readonly functionName?: string
      readonly status?: number
      readonly body?: string
      readonly lastResultSummary?: string
    }
    readonly docIds?: readonly string[]
    /** The responses of the workbench, the newest first. The sidecar keeps them for the turn. */
    readonly samples?: readonly { readonly label: string; readonly status: number; readonly body: string }[]
    readonly taskFailure?: {
      readonly taskId?: string
      readonly specificationId?: string
      readonly status?: string
      readonly failureCause?: string
    }
    readonly hostName?: string
  }
}

const ABSENT_HEALTH: AiHealthResponse = {
  status: 'ABSENT',
  configured: false,
  providers: [],
  models: [],
  defaultModel: null,
  defaultReasoning: 'low',
}

function resolveAuthenticatedTarget(path: string): { url: string; headers: Headers } | null {
  const { origin, token, devNoAuth } = tokenStore.getState()
  const originCheck = validateServerOrigin(origin)
  if (!originCheck.ok) return null
  const allowNoAuth = Boolean(devNoAuth && isLoopbackHostname(new URL(originCheck.origin).hostname))
  if (!token && !allowNoAuth) return null
  const targetUrl = new URL(path.startsWith('/') ? path : `/${path}`, originCheck.origin).toString()
  if (!isSameConfiguredOrigin(targetUrl, originCheck.origin)) return null
  const headers = new Headers()
  if (token) {
    headers.set('Authorization', `Bearer ${token}`)
  }
  return { url: targetUrl, headers }
}

/**
 * Probes `GET /ai/health`. Returns `{ status: 'ABSENT' }` quietly when the optional
 * sidecar is not running (`404`, `502`, `503`, or network refusal).
 */
export async function fetchAiHealth(signal?: AbortSignal): Promise<AiHealthResponse> {
  const target = resolveAuthenticatedTarget('/ai/health')
  if (!target) return ABSENT_HEALTH

  try {
    const resp = await fetch(target.url, {
      method: 'GET',
      headers: target.headers,
      credentials: 'omit',
      cache: 'no-store',
      signal,
    })
    if (resp.status === 401) {
      return ABSENT_HEALTH
    }
    if (!resp.ok) {
      return ABSENT_HEALTH
    }
    const contentType = resp.headers.get('content-type') ?? ''
    if (!contentType.includes('application/json')) {
      return ABSENT_HEALTH
    }
    const data = (await resp.json()) as Partial<AiHealthResponse>
    if (data.status !== 'UP' && data.status !== 'UNCONFIGURED') {
      return ABSENT_HEALTH
    }
    return {
      status: data.status,
      configured: Boolean(data.configured),
      providers: Array.isArray(data.providers) ? data.providers : [],
      models: Array.isArray(data.models) ? data.models : [],
      defaultModel: typeof data.defaultModel === 'string' ? data.defaultModel : null,
      defaultReasoning: data.defaultReasoning ?? 'low',
      skills: Array.isArray(data.skills) ? data.skills : [],
      uiBridge: Boolean(data.uiBridge),
    }
  } catch {
    return ABSENT_HEALTH
  }
}

export async function uploadAiDoc(
  name: string,
  content: string,
  signal?: AbortSignal,
): Promise<AiUploadedDocMeta> {
  const target = resolveAuthenticatedTarget('/ai/docs')
  if (!target) {
    throw new DcApiError({ kind: 'unauthorized', status: 401, message: 'Sign in with a bearer token first.' })
  }
  target.headers.set('Content-Type', 'application/json')
  const resp = await fetch(target.url, {
    method: 'POST',
    headers: target.headers,
    body: JSON.stringify({ name, content }),
    credentials: 'omit',
    cache: 'no-store',
    signal,
  })
  if (resp.status === 401) {
    tokenStore.clear('The token was refused')
    throw new DcApiError({ kind: 'unauthorized', status: 401, message: 'The token was refused' })
  }
  const json = (await resp.json().catch(() => null)) as Record<string, unknown> | null
  if (!resp.ok || !json) {
    const msg = typeof json?.message === 'string' ? json.message : 'Could not attach document.'
    throw new DcApiError({ kind: 'server', status: resp.status, message: msg })
  }
  return json as unknown as AiUploadedDocMeta
}

export async function deleteAiDoc(docId: string, signal?: AbortSignal): Promise<void> {
  const target = resolveAuthenticatedTarget(`/ai/docs/${encodeURIComponent(docId)}`)
  if (!target) return
  await fetch(target.url, {
    method: 'DELETE',
    headers: target.headers,
    credentials: 'omit',
    cache: 'no-store',
    signal,
  }).catch(() => undefined)
}

export async function sendAiToolResult(
  payload: {
    readonly callId: string
    readonly requestId: string
    readonly ok: boolean
    readonly summary: string
    readonly data?: unknown
  },
  signal?: AbortSignal,
): Promise<void> {
  const target = resolveAuthenticatedTarget('/ai/tool-result')
  if (!target) return
  target.headers.set('Content-Type', 'application/json')
  await fetch(target.url, {
    method: 'POST',
    headers: target.headers,
    body: JSON.stringify(payload),
    credentials: 'omit',
    cache: 'no-store',
    signal,
  }).catch(() => undefined)
}

export async function streamAiChat(
  payload: AiChatPayload,
  onEvent: (event: AiStreamEvent) => void,
  signal?: AbortSignal,
): Promise<void> {
  const target = resolveAuthenticatedTarget('/ai/chat')
  if (!target) {
    throw new DcApiError({ kind: 'unauthorized', status: 401, message: 'Sign in with a bearer token first.' })
  }
  target.headers.set('Content-Type', 'application/json')
  target.headers.set('Accept', 'text/event-stream')

  const resp = await fetch(target.url, {
    method: 'POST',
    headers: target.headers,
    body: JSON.stringify(payload),
    credentials: 'omit',
    cache: 'no-store',
    signal,
  })

  if (resp.status === 401) {
    tokenStore.clear('The token was refused')
    throw new DcApiError({ kind: 'unauthorized', status: 401, message: 'The token was refused' })
  }

  if (!resp.ok || !resp.body) {
    const errJson = (await resp.json().catch(() => null)) as Record<string, unknown> | null
    const msg =
      typeof errJson?.message === 'string'
        ? errJson.message
        : `AI assistant returned HTTP ${resp.status}.`
    throw new DcApiError({ kind: 'server', status: resp.status, message: msg })
  }

  const reader = resp.body.getReader()
  const decoder = new TextDecoder()
  let buffer = ''

  const processFrame = (rawFrame: string) => {
    const trimmed = rawFrame.trim()
    if (!trimmed || trimmed.startsWith(':')) return
    let eventName = ''
    const dataLines: string[] = []
    for (const line of trimmed.split(/\r?\n/)) {
      if (line.startsWith('event:')) {
        eventName = line.slice(6).trim()
      } else if (line.startsWith('data:')) {
        dataLines.push(line.slice(5).trimStart())
      }
    }
    if (!eventName || dataLines.length === 0) return
    try {
      const parsed = JSON.parse(dataLines.join('\n')) as unknown
      onEvent({ event: eventName, data: parsed } as AiStreamEvent)
    } catch {
      // Ignore malformed SSE data frame
    }
  }

  try {
    while (true) {
      const { value, done } = await reader.read()
      if (done) break
      buffer += decoder.decode(value, { stream: true })
      let sepIdx = buffer.indexOf('\n\n')
      while (sepIdx !== -1) {
        const frame = buffer.slice(0, sepIdx)
        buffer = buffer.slice(sepIdx + 2)
        processFrame(frame)
        sepIdx = buffer.indexOf('\n\n')
      }
    }
    if (buffer.trim().length > 0) {
      processFrame(buffer)
    }
  } finally {
    reader.releaseLock()
  }
}
