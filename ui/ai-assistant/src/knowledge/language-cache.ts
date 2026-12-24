import type { DcClient, DcLanguageFeatureSummary } from '../dc/client.js'

interface CachedIndex {
  readonly fetchedAt: number
  readonly features: readonly DcLanguageFeatureSummary[]
}

interface CachedFeature {
  readonly fetchedAt: number
  readonly doc: Record<string, unknown>
}

export interface DiagnosticCodeInfo {
  readonly code: string
  readonly feature: string
  readonly version: string
  readonly meaning: string
}

const TTL_MS = 60_000

/**
 * Caches live `GET /language` and `GET /language/<feature>/<version>` schemas from dc
 * so custom installed plugins, exact word ASTs, and all 180+ diagnostic codes are always live.
 */
export class LiveLanguageCache {
  readonly #dc: DcClient
  #index: CachedIndex | null = null
  readonly #features = new Map<string, CachedFeature>()
  readonly #codes = new Map<string, DiagnosticCodeInfo>()
  #codesHydratedAt = 0

  constructor(dc: DcClient) {
    this.#dc = dc
  }

  async getIndex(bearerToken: string | null, signal?: AbortSignal): Promise<readonly DcLanguageFeatureSummary[]> {
    const now = Date.now()
    if (this.#index && now - this.#index.fetchedAt < TTL_MS) {
      return this.#index.features
    }
    const res = await this.#dc.getLanguageIndex(bearerToken, signal)
    this.#index = { fetchedAt: now, features: res.features }
    return res.features
  }

  async getFeature(
    bearerToken: string | null,
    feature: string,
    version?: string,
    signal?: AbortSignal,
  ): Promise<Record<string, unknown>> {
    const index = await this.getIndex(bearerToken, signal)
    const entry = index.find((f) => f.feature === feature)
    const resolvedVersion = version?.trim() || entry?.version || '1'
    const key = `${feature}@${resolvedVersion}`
    const now = Date.now()
    const cached = this.#features.get(key)
    if (cached && now - cached.fetchedAt < TTL_MS) {
      return cached.doc
    }
    const doc = await this.#dc.getLanguageFeature(bearerToken, feature, resolvedVersion, signal)
    this.#features.set(key, { fetchedAt: now, doc })
    this.#indexCodes(feature, resolvedVersion, doc)
    return doc
  }

  async queryFeature(
    bearerToken: string | null,
    feature: string,
    options?: {
      readonly version?: string
      readonly block?: string
      readonly word?: string
      readonly code?: string
    },
    signal?: AbortSignal,
  ): Promise<Record<string, unknown>> {
    const doc = await this.getFeature(bearerToken, feature, options?.version, signal)

    if (options?.code) {
      const codes = Array.isArray(doc['codes']) ? (doc['codes'] as Record<string, unknown>[]) : []
      const match = codes.filter(
        (c) => typeof c['code'] === 'string' && c['code'].toLowerCase().includes(options.code!.toLowerCase()),
      )
      return {
        feature: doc['feature'],
        version: doc['version'],
        matchedCodes: match,
      }
    }

    if (options?.word) {
      const needle = options.word.toLowerCase()
      const words = Array.isArray(doc['words']) ? (doc['words'] as Record<string, unknown>[]) : []
      const takes = Array.isArray(doc['takes']) ? (doc['takes'] as Record<string, unknown>[]) : []
      return {
        feature: doc['feature'],
        version: doc['version'],
        matchedWords: words.filter(
          (w) => typeof w['word'] === 'string' && w['word'].toLowerCase().includes(needle),
        ),
        matchedTakes: takes.filter(
          (t) => typeof t['word'] === 'string' && t['word'].toLowerCase().includes(needle),
        ),
      }
    }

    if (options?.block) {
      const needle = options.block.toLowerCase()
      const blocks = Array.isArray(doc['blocks']) ? (doc['blocks'] as Record<string, unknown>[]) : []
      const words = Array.isArray(doc['words']) ? (doc['words'] as Record<string, unknown>[]) : []
      return {
        feature: doc['feature'],
        version: doc['version'],
        matchedBlocks: blocks.filter(
          (b) => typeof b['name'] === 'string' && b['name'].toLowerCase().includes(needle),
        ),
        wordsInBlock: words.filter(
          (w) => Array.isArray(w['in']) && (w['in'] as unknown[]).some((x) => String(x).toLowerCase() === needle),
        ),
      }
    }

    // Compact summary (avoids dumping 60KB of api-1.json in one turn unless filtered)
    const blocks = Array.isArray(doc['blocks']) ? (doc['blocks'] as Record<string, unknown>[]) : []
    const words = Array.isArray(doc['words']) ? (doc['words'] as Record<string, unknown>[]) : []
    const takes = Array.isArray(doc['takes']) ? (doc['takes'] as Record<string, unknown>[]) : []
    const codes = Array.isArray(doc['codes']) ? (doc['codes'] as Record<string, unknown>[]) : []
    return {
      feature: doc['feature'],
      version: doc['version'],
      kind: doc['kind'],
      title: doc['title'],
      meaning: doc['meaning'],
      buildsOn: doc['buildsOn'],
      blocks: blocks.map((b) => ({ name: b['name'], noun: b['noun'], meaning: b['meaning'], entry: b['entry'] })),
      words: words.map((w) => ({
        word: w['word'],
        in: w['in'],
        required: w['required'],
        meaning: w['meaning'],
      })),
      takes: takes.map((t) => ({ word: t['word'], owner: t['owner'], in: t['in'] })),
      queries: doc['queries'],
      functions: doc['functions'],
      signers: doc['signers'],
      options: doc['options'],
      codeCount: codes.length,
      hint: 'Pass block, word, or code to inspect exact follows AST or diagnostic code meanings.',
    }
  }

  async lookupDiagnostic(
    bearerToken: string | null,
    code: string,
    signal?: AbortSignal,
  ): Promise<DiagnosticCodeInfo | null> {
    const exact = this.#codes.get(code)
    if (exact && Date.now() - this.#codesHydratedAt < TTL_MS) return exact

    const index = await this.getIndex(bearerToken, signal)
    await Promise.all(
      index.map((f) =>
        this.getFeature(bearerToken, f.feature, f.version, signal).catch(() => undefined),
      ),
    )
    this.#codesHydratedAt = Date.now()
    return this.#codes.get(code) ?? null
  }

  #indexCodes(feature: string, version: string, doc: Record<string, unknown>): void {
    const codes = Array.isArray(doc['codes']) ? (doc['codes'] as Record<string, unknown>[]) : []
    for (const c of codes) {
      const code = c['code']
      const meaning = c['meaning']
      if (typeof code === 'string' && typeof meaning === 'string') {
        this.#codes.set(code, { code, feature, version, meaning })
      }
    }
  }
}
