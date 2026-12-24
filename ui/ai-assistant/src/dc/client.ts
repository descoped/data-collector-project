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

export interface DcFormatResult {
  /** The text in the formatter's layout, or null when the text does not read. */
  readonly text: string | null
  readonly diagnostics: readonly unknown[]
}

export interface DcDraftInput {
  /** The API document itself. */
  readonly document: string
  readonly reader?: string
  readonly service?: string
  /** The resources to draft; without any, dc lists the document's resources. */
  readonly resources?: readonly string[]
  readonly id?: string
  readonly topic?: string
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

export interface DcAdmissionInput {
  readonly url: string
  readonly method: string
  /** The longest dc may wait before it answers, an ISO-8601 duration of at most a minute. */
  readonly within: string
}

/** What dc's host limiter answered to a request that a client wants to send itself. */
export type DcAdmission =
  | {
      readonly kind: 'admitted'
      readonly id: string
      /** Whether a cost line of the host reads a body, so that one is worth telling. */
      readonly readsBody: boolean
    }
  | { readonly kind: 'refused'; readonly reason: string; readonly message: string }
  /** The operator declared no limits for the host. */
  | { readonly kind: 'undeclared' }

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
  formatSpec(bearerToken: string | null, specification: string, signal?: AbortSignal): Promise<DcFormatResult>
  draftSpec(bearerToken: string | null, input: DcDraftInput, signal?: AbortSignal): Promise<Record<string, unknown>>
  getHealth(
    bearerToken: string | null,
    query?: { readonly config?: boolean; readonly contexts?: boolean; readonly all?: boolean },
    signal?: AbortSignal,
  ): Promise<Record<string, unknown>>
  listTasks(bearerToken: string | null, signal?: AbortSignal): Promise<readonly Record<string, unknown>[]>
  getLimits(bearerToken: string | null, host?: string, signal?: AbortSignal): Promise<Record<string, unknown>>
  /** Waits for a permit of the host limiter; an admitted request is answered or given up. */
  admit(bearerToken: string | null, input: DcAdmissionInput): Promise<DcAdmission>
  /** Tells how an admitted request ended; an empty `answer` when no response came. */
  answerAdmission(bearerToken: string | null, id: string, answer: Record<string, unknown>): Promise<void>
  /** Gives back the permit of a request that was not sent. */
  giveUpAdmission(bearerToken: string | null, id: string): Promise<void>
}

/** A call to dc ends after this long, whether or not the caller's signal fires. */
const DC_CALL_TIMEOUT_MS = 60_000

export function createDcClient(upstreamUrl: string): DcClient {
  const base = upstreamUrl.replace(/\/+$/, '')

  async function request(
    bearerToken: string | null,
    method: 'GET' | 'POST' | 'DELETE',
    path: string,
    options?: {
      query?: Record<string, string | number | boolean | readonly string[] | undefined>
      body?: string
      contentType?: string
      signal?: AbortSignal
    },
  ): Promise<{ status: number; text: string; json: unknown }> {
    const url = new URL(path.startsWith('/') ? path : `/${path}`, base)
    if (options?.query) {
      for (const [k, v] of Object.entries(options.query)) {
        for (const value of Array.isArray(v) ? v : [v]) {
          if (value !== undefined && value !== '') {
            url.searchParams.append(k, String(value))
          }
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

    const timeout = AbortSignal.timeout(DC_CALL_TIMEOUT_MS)
    const resp = await fetch(url, {
      method,
      headers,
      body: options?.body,
      redirect: 'manual',
      signal: options?.signal ? AbortSignal.any([options.signal, timeout]) : timeout,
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

  /** The JSON object of a 200 answer; any other answer is thrown with dc's message and diagnostics. */
  function answerObject(
    res: { readonly status: number; readonly json: unknown },
    fallback: string,
  ): Record<string, unknown> {
    if (res.status === 200 && res.json && typeof res.json === 'object') {
      return res.json as Record<string, unknown>
    }
    throw makeDcError(res.status, extractErrorMessage(res.status, res.json, fallback), extractDiagnostics(res.json))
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
      return answerObject(res, 'Format failed') as unknown as DcFormatResult
    },

    async draftSpec(bearerToken, input, signal) {
      const res = await request(bearerToken, 'POST', '/specifications/draft', {
        query: {
          reader: input.reader,
          service: input.service,
          resource: input.resources,
          id: input.id,
          topic: input.topic,
        },
        body: input.document,
        contentType: 'application/octet-stream',
        signal,
      })
      return answerObject(res, 'Draft failed')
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

    async admit(bearerToken, input) {
      const res = await request(bearerToken, 'POST', '/admissions', {
        body: JSON.stringify(input),
        contentType: 'application/json; charset=utf-8',
      })
      const answer = res.json && typeof res.json === 'object' ? (res.json as Record<string, unknown>) : {}
      // any other 404 is not the limiter's: a server without the endpoint, or a proxy with a wrong path
      if (res.status === 404 && answer['reason'] === 'undeclared') {
        return { kind: 'undeclared' }
      }
      if (res.status === 201 && typeof answer['id'] === 'string') {
        return { kind: 'admitted', id: answer['id'], readsBody: answer['readsBody'] === true }
      }
      const message = extractErrorMessage(res.status, res.json, 'The host limiter did not admit the request')
      if (res.status === 409) {
        return { kind: 'refused', reason: String(answer['reason']), message }
      }
      throw makeDcError(res.status, message)
    },

    async answerAdmission(bearerToken, id, answer) {
      const res = await request(bearerToken, 'POST', `/admissions/${encodeURIComponent(id)}/answer`, {
        body: JSON.stringify(answer),
        contentType: 'application/json; charset=utf-8',
      })
      if (res.status !== 200) {
        throw makeDcError(res.status, extractErrorMessage(res.status, res.json, 'Failed to answer the admission'))
      }
    },

    async giveUpAdmission(bearerToken, id) {
      const res = await request(bearerToken, 'DELETE', `/admissions/${encodeURIComponent(id)}`)
      if (res.status !== 200) {
        throw makeDcError(res.status, extractErrorMessage(res.status, res.json, 'Failed to give up the admission'))
      }
    },
  }
}
