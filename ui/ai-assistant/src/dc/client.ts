export interface DcDiagnostic {
  readonly severity: 'ERROR' | 'WARNING' | string
  readonly code: string
  readonly address: string | null
  readonly field: string | null
  readonly range: { readonly start: number; readonly end: number } | null
  readonly line: number | null
  readonly column: number | null
  readonly message: string
}

export interface DcValidateResult {
  readonly valid: boolean
  readonly diagnostics: readonly DcDiagnostic[]
}

export interface DcLanguageFeatureSummary {
  readonly feature: string
  readonly version: string
  readonly kind: string
  readonly title: string
  readonly document: string
}

export interface DcLanguageIndex {
  readonly features: readonly DcLanguageFeatureSummary[]
}

export interface DcCapabilities {
  readonly draft: boolean
  readonly format: boolean
  readonly probe: boolean
}

export interface DcDryRunInput {
  readonly specification: string
  readonly functionName: string
  readonly response: {
    readonly status?: number
    readonly headers?: Record<string, string | string[]>
    readonly body?: string
    readonly bodyBase64?: string
  }
  readonly parameters?: Record<string, string | number | boolean>
  readonly arguments?: Record<string, string | number | boolean | null>
}

export interface DcUpstreamError extends Error {
  readonly status: number
  readonly diagnostics?: readonly DcDiagnostic[]
}

function makeDcError(status: number, message: string, diagnostics?: readonly DcDiagnostic[]): DcUpstreamError {
  const err = new Error(message) as DcUpstreamError & { status: number; diagnostics?: readonly DcDiagnostic[] }
  err.name = 'DcUpstreamError'
  err.status = status
  if (diagnostics) {
    err.diagnostics = diagnostics
  }
  return err
}

export interface DcClient {
  readonly upstreamUrl: string
  ping(bearerToken: string | null, signal?: AbortSignal): Promise<boolean>
  getLanguageIndex(bearerToken: string | null, signal?: AbortSignal): Promise<DcLanguageIndex>
  getLanguageFeature(
    bearerToken: string | null,
    feature: string,
    version: string,
    signal?: AbortSignal,
  ): Promise<Record<string, unknown>>
  validateSpec(
    bearerToken: string | null,
    specification: string,
    parameters?: Record<string, string | number | boolean>,
    signal?: AbortSignal,
  ): Promise<DcValidateResult>
  dryRunSpec(
    bearerToken: string | null,
    input: DcDryRunInput,
    signal?: AbortSignal,
  ): Promise<Record<string, unknown>>
  formatSpec(
    bearerToken: string | null,
    specification: string,
    signal?: AbortSignal,
  ): Promise<{ readonly available: boolean; readonly specification?: string }>
  draftSpec(
    bearerToken: string | null,
    body: { readonly document: string; readonly filename: string; readonly resource?: string },
    signal?: AbortSignal,
  ): Promise<{ readonly available: boolean; readonly result?: Record<string, unknown> }>
  probeSpec(
    bearerToken: string | null,
    input: {
      readonly specification: string
      readonly functionName: string
      readonly parameters?: Record<string, string | number | boolean>
      readonly arguments?: Record<string, string | number | boolean | null>
    },
    signal?: AbortSignal,
  ): Promise<{ readonly available: boolean; readonly result?: Record<string, unknown> }>
  getHealth(
    bearerToken: string | null,
    query?: { readonly config?: boolean; readonly contexts?: boolean; readonly all?: boolean },
    signal?: AbortSignal,
  ): Promise<Record<string, unknown>>
  listTasks(bearerToken: string | null, signal?: AbortSignal): Promise<readonly Record<string, unknown>[]>
  getLimits(bearerToken: string | null, host?: string, signal?: AbortSignal): Promise<Record<string, unknown>>
  probeCapabilities(bearerToken: string | null, signal?: AbortSignal): Promise<DcCapabilities>
}

/** A call to dc ends after this long, whether or not the caller's signal fires. */
const DC_CALL_TIMEOUT_MS = 60_000

export function createDcClient(upstreamUrl: string): DcClient {
  const base = upstreamUrl.replace(/\/+$/, '')

  async function request(
    bearerToken: string | null,
    method: 'GET' | 'POST',
    path: string,
    options?: {
      query?: Record<string, string | number | boolean | undefined>
      body?: string
      contentType?: string
      signal?: AbortSignal
    },
  ): Promise<{ status: number; text: string; json: unknown }> {
    const url = new URL(path.startsWith('/') ? path : `/${path}`, base)
    if (options?.query) {
      for (const [k, v] of Object.entries(options.query)) {
        if (v !== undefined && v !== '') {
          url.searchParams.set(k, String(v))
        }
      }
    }

    const headers: Record<string, string> = {
      Accept: 'application/json, text/plain;q=0.9',
    }
    if (bearerToken) {
      headers['Authorization'] = `Bearer ${bearerToken}`
    }
    if (options?.contentType) {
      headers['Content-Type'] = options.contentType
    }

    const resp = await fetch(url, {
      method,
      headers,
      body: options?.body,
      redirect: 'manual',
      signal: options?.signal ? AbortSignal.any([options.signal, AbortSignal.timeout(DC_CALL_TIMEOUT_MS)]) : AbortSignal.timeout(DC_CALL_TIMEOUT_MS),
    })

    const text = await resp.text()
    let json: unknown = null
    const ct = resp.headers.get('content-type') ?? ''
    if (text && (ct.includes('application/json') || text.startsWith('{') || text.startsWith('['))) {
      try {
        json = JSON.parse(text)
      } catch {
        json = null
      }
    }
    return { status: resp.status, text, json }
  }

  function extractErrorMessage(status: number, json: unknown, fallback: string): string {
    if (json && typeof json === 'object' && 'message' in json) {
      const msg = (json as Record<string, unknown>)['message']
      if (typeof msg === 'string' && msg.trim().length > 0) return msg
    }
    return `${fallback} (HTTP ${status})`
  }

  function extractDiagnostics(json: unknown): readonly DcDiagnostic[] | undefined {
    if (json && typeof json === 'object' && 'diagnostics' in json) {
      const d = (json as Record<string, unknown>)['diagnostics']
      if (Array.isArray(d)) return d as DcDiagnostic[]
    }
    return undefined
  }

  function isAbsentOptionalEndpoint(status: number, text: string, json: unknown): boolean {
    if (status === 404 || status === 405) return true
    // dc's SpecificationController returns HTTP 400 with empty body for unknown /specifications/* sub-paths.
    if (status === 400 && text.trim().length === 0 && json === null) return true
    return false
  }

  return {
    upstreamUrl: base,

    async ping(bearerToken, signal) {
      try {
        const res = await request(bearerToken, 'GET', '/ping', { signal })
        return res.status === 200
      } catch {
        return false
      }
    },

    async getLanguageIndex(bearerToken, signal) {
      const res = await request(bearerToken, 'GET', '/language', { signal })
      if (res.status !== 200 || !res.json || typeof res.json !== 'object') {
        throw makeDcError(res.status, extractErrorMessage(res.status, res.json, 'Failed to read /language'))
      }
      return res.json as DcLanguageIndex
    },

    async getLanguageFeature(bearerToken, feature, version, signal) {
      const safeFeature = encodeURIComponent(feature)
      const safeVersion = encodeURIComponent(version)
      const res = await request(bearerToken, 'GET', `/language/${safeFeature}/${safeVersion}`, { signal })
      if (res.status !== 200 || !res.json || typeof res.json !== 'object') {
        throw makeDcError(
          res.status,
          extractErrorMessage(res.status, res.json, `Failed to read /language/${feature}/${version}`),
        )
      }
      return res.json as Record<string, unknown>
    },

    async validateSpec(bearerToken, specification, parameters, signal) {
      const res = await request(bearerToken, 'POST', '/specifications/validate', {
        query: parameters,
        body: specification,
        contentType: 'text/plain; charset=utf-8',
        signal,
      })
      if (res.status === 200 && res.json && typeof res.json === 'object') {
        return res.json as DcValidateResult
      }
      const diags = extractDiagnostics(res.json)
      if (res.status === 400 && diags) {
        return { valid: false, diagnostics: diags }
      }
      throw makeDcError(
        res.status,
        extractErrorMessage(res.status, res.json, 'Specification validation failed'),
        diags,
      )
    },

    async dryRunSpec(bearerToken, input, signal) {
      const payload: Record<string, unknown> = {
        specification: input.specification,
        response: input.response,
      }
      if (input.parameters && Object.keys(input.parameters).length > 0) {
        payload['parameters'] = input.parameters
      }
      if (input.arguments && Object.keys(input.arguments).length > 0) {
        payload['arguments'] = input.arguments
      }
      const res = await request(bearerToken, 'POST', '/specifications/dry-run', {
        query: { function: input.functionName },
        body: JSON.stringify(payload),
        contentType: 'application/json; charset=utf-8',
        signal,
      })
      if (res.status === 200 && res.json && typeof res.json === 'object') {
        return res.json as Record<string, unknown>
      }
      throw makeDcError(
        res.status,
        extractErrorMessage(res.status, res.json, 'Dry run failed'),
        extractDiagnostics(res.json),
      )
    },

    async formatSpec(bearerToken, specification, signal) {
      const res = await request(bearerToken, 'POST', '/specifications/format', {
        body: specification,
        contentType: 'text/plain; charset=utf-8',
        signal,
      })
      if (isAbsentOptionalEndpoint(res.status, res.text, res.json)) {
        return { available: false }
      }
      if (res.status === 200) {
        if (res.json && typeof res.json === 'object' && 'specification' in res.json) {
          const spec = (res.json as Record<string, unknown>)['specification']
          if (typeof spec === 'string') return { available: true, specification: spec }
        }
        return { available: true, specification: res.text }
      }
      throw makeDcError(
        res.status,
        extractErrorMessage(res.status, res.json, 'Format failed'),
        extractDiagnostics(res.json),
      )
    },

    async draftSpec(bearerToken, body, signal) {
      const res = await request(bearerToken, 'POST', '/specifications/draft', {
        body: JSON.stringify(body),
        contentType: 'application/json; charset=utf-8',
        signal,
      })
      if (isAbsentOptionalEndpoint(res.status, res.text, res.json)) {
        return { available: false }
      }
      if (res.status === 200 && res.json && typeof res.json === 'object') {
        return { available: true, result: res.json as Record<string, unknown> }
      }
      throw makeDcError(res.status, extractErrorMessage(res.status, res.json, 'Draft failed'))
    },

    async probeSpec(bearerToken, input, signal) {
      const payload: Record<string, unknown> = { specification: input.specification }
      if (input.parameters && Object.keys(input.parameters).length > 0) {
        payload['parameters'] = input.parameters
      }
      if (input.arguments && Object.keys(input.arguments).length > 0) {
        payload['arguments'] = input.arguments
      }
      const res = await request(bearerToken, 'POST', '/specifications/probe', {
        query: { function: input.functionName },
        body: JSON.stringify(payload),
        contentType: 'application/json; charset=utf-8',
        signal,
      })
      if (isAbsentOptionalEndpoint(res.status, res.text, res.json)) {
        return { available: false }
      }
      if (res.status === 200 && res.json && typeof res.json === 'object') {
        return { available: true, result: res.json as Record<string, unknown> }
      }
      throw makeDcError(
        res.status,
        extractErrorMessage(res.status, res.json, 'Probe failed'),
        extractDiagnostics(res.json),
      )
    },

    async getHealth(bearerToken, query, signal) {
      const q: Record<string, string | undefined> = {}
      if (query?.all) q['all'] = 'true'
      else {
        if (query?.config) q['config'] = 'true'
        if (query?.contexts) q['contexts'] = 'true'
      }
      const res = await request(bearerToken, 'GET', '/health', { query: q, signal })
      if (res.status !== 200 || !res.json || typeof res.json !== 'object') {
        throw makeDcError(res.status, extractErrorMessage(res.status, res.json, 'Failed to read /health'))
      }
      return res.json as Record<string, unknown>
    },

    async listTasks(bearerToken, signal) {
      const res = await request(bearerToken, 'GET', '/tasks', { signal })
      if (res.status !== 200 || !Array.isArray(res.json)) {
        throw makeDcError(res.status, extractErrorMessage(res.status, res.json, 'Failed to read /tasks'))
      }
      return res.json as Record<string, unknown>[]
    },

    async getLimits(bearerToken, host, signal) {
      const path = host ? `/limits/${encodeURIComponent(host)}` : '/limits'
      const res = await request(bearerToken, 'GET', path, { signal })
      if (res.status !== 200 || !res.json || typeof res.json !== 'object') {
        throw makeDcError(res.status, extractErrorMessage(res.status, res.json, `Failed to read ${path}`))
      }
      return res.json as Record<string, unknown>
    },

    async probeCapabilities(bearerToken, signal) {
      // Lightweight non-mutating check: inspect /health?contexts if exposed, otherwise probe optional endpoints.
      try {
        const health = await this.getHealth(bearerToken, { contexts: true }, signal)
        const serialized = JSON.stringify(health)
        const draft = serialized.includes('/specifications/draft')
        const format = serialized.includes('/specifications/format')
        const probe = serialized.includes('/specifications/probe')
        return { draft, format, probe }
      } catch {
        return { draft: false, format: false, probe: false }
      }
    },
  }
}
