import {
  createProvider,
  ProviderCredential,
  RateLimitRetry,
  ProviderProfile,
  refuseAmbiguousRoutes,
  resolveModelRoute,
  type LlmObserver,
  type Chat,
  type ClientOptions,
  type Provider,
  type ProviderAuthMode,
  type ProviderKind,
  type ReasoningEffort,
} from '@descoped/llm-client'
import { buildCatalog, makeCustomModelSpec, type CatalogEntry } from './catalog.js'
import type { AssistantEnvConfig } from './env.js'

// A person waits for each answer: short timeouts and two retries instead of the library's batch defaults
// (docs/guide/retries-and-timeouts.md, "Timeouts for interactive use"). A stream runs as long as it keeps sending.
//
// No `limiter` is set, on purpose: the library's AimdLimiter is not used. Admission of calls to a vendor belongs to
// dc's host limiter (budgets, `left from header`, leases, the retry budget), through the library's `Limiter` seam,
// once dc gives a process outside the JVM a way to take a place. Until then nothing queues here, and the retry
// policy below is the interim.
const INTERACTIVE: ClientOptions = {
  connectTimeoutMs: 5_000,
  awaitingResponseMs: 60_000,
  streamIdleMs: 60_000,
  retryPolicy: new RateLimitRetry({ maxRetries: 2, maxRetryAfterMs: 10_000 }),
}

export interface PublicProviderSummary {
  readonly id: string
  readonly kind: ProviderKind
  readonly authMode: ProviderAuthMode
  readonly defaultModel: string | null
}

export interface PublicModelSummary {
  readonly id: string
  readonly displayName: string
  readonly providerId: string
  readonly providerKind: ProviderKind
  readonly role: string
  readonly contextWindow: number
  readonly maxOutput: number
  readonly supportedReasoning: readonly ReasoningEffort[]
  readonly defaultReasoning: ReasoningEffort
  readonly promptCaching: boolean
}

export interface ResolvedProviderCall {
  readonly provider: Provider
  readonly chat: Chat
  readonly profile: ProviderProfile
  readonly model: string
  readonly catalogEntry: CatalogEntry
}

export interface ProviderRegistry {
  readonly profiles: readonly ProviderProfile[]
  readonly catalog: readonly CatalogEntry[]
  readonly defaultModel: string | null
  readonly defaultReasoning: ReasoningEffort
  resolve(requestedModel?: string): ResolvedProviderCall
  listPublicProviders(): readonly PublicProviderSummary[]
  listPublicModels(): readonly PublicModelSummary[]
  closeAll(): void
}

export function createProviderRegistry(
  config: AssistantEnvConfig,
  observer: LlmObserver,
): ProviderRegistry {
  const customModels: CatalogEntry[] = []
  if (config.openaiDefaultModel) {
    customModels.push(makeCustomModelSpec('openai', config.openaiDefaultModel))
  }
  if (config.anthropicDefaultModel) {
    customModels.push(makeCustomModelSpec('anthropic', config.anthropicDefaultModel))
  }
  if (config.geminiDefaultModel) {
    customModels.push(makeCustomModelSpec('gemini', config.geminiDefaultModel))
  }
  if (config.openaiCompatibleBaseUrl && config.openaiCompatibleModel) {
    customModels.push(
      makeCustomModelSpec('openai', config.openaiCompatibleModel, {
        role: 'OpenAI-compatible endpoint model',
      }),
    )
  }

  const catalog = buildCatalog(customModels)
  const profiles: ProviderProfile[] = []
  const defaultModels = new Map<string, string>()
  const providersById = new Map<string, Provider>()

  const register = (
    profile: ProviderProfile,
    credential: ProviderCredential | null,
    defaultModel?: string,
  ): void => {
    try {
      const provider = createProvider(profile, credential, { ...INTERACTIVE, observer })
      profiles.push(profile)
      if (defaultModel) defaultModels.set(profile.id, defaultModel)
      providersById.set(profile.id, provider)
    } finally {
      credential?.close()
    }
  }

  try {
    if (config.anthropicApiKey) {
      const profile = ProviderProfile.create({
        id: 'anthropic',
        kind: 'anthropic',
        base_url: config.anthropicBaseUrl,
      })
      register(profile, ProviderCredential.apiKey(config.anthropicApiKey), config.anthropicDefaultModel ?? 'claude-sonnet-4-6')
    }

    if (config.openaiApiKey) {
      const profile = ProviderProfile.create({
        id: 'openai',
        kind: 'openai',
        base_url: config.openaiBaseUrl,
      })
      register(profile, ProviderCredential.apiKey(config.openaiApiKey), config.openaiDefaultModel ?? 'gpt-6.2-sol')
    }

    if (config.geminiApiKey) {
      const profile = ProviderProfile.create({
        id: 'gemini',
        kind: 'gemini',
        base_url: config.geminiBaseUrl,
      })
      register(profile, ProviderCredential.apiKey(config.geminiApiKey), config.geminiDefaultModel ?? 'gemini-3.8-flash')
    }

    if (config.openaiCompatibleBaseUrl) {
      const serves = config.openaiCompatibleModel ? [config.openaiCompatibleModel] : undefined
      const profile = ProviderProfile.create({
        id: 'openai-compatible',
        kind: 'openai_compatible',
        base_url: config.openaiCompatibleBaseUrl,
        serves,
      })
      const cred = config.openaiCompatibleApiKey
        ? ProviderCredential.apiKey(config.openaiCompatibleApiKey)
        : null
      register(profile, cred, config.openaiCompatibleModel)
    }

    // Fail closed at startup if two configured profiles claim the same model ambiguously.
    if (profiles.length > 1) {
      refuseAmbiguousRoutes(catalog, profiles)
    }
  } catch (err) {
    for (const provider of providersById.values()) {
      provider.close()
    }
    throw err
  }

  return buildRegistryFromProviders(
    profiles,
    providersById,
    catalog,
    config.defaultModel,
    config.defaultReasoning,
    defaultModels,
  )
}

export function buildRegistryFromProviders(
  profiles: readonly ProviderProfile[],
  providersById: ReadonlyMap<string, Provider>,
  catalog: readonly CatalogEntry[],
  configuredDefaultModel?: string,
  configuredDefaultReasoning?: ReasoningEffort,
  defaultModels: ReadonlyMap<string, string> = new Map(),
): ProviderRegistry {
  const catalogById = new Map<string, CatalogEntry>()
  for (const entry of catalog) {
    catalogById.set(entry.id, entry)
  }

  const publicModels: PublicModelSummary[] = []
  for (const entry of catalog) {
    try {
      const route = resolveModelRoute(entry.id, catalog, profiles)
      const provider = providersById.get(route.profile_id)
      const profile = profiles.find((p) => p.id === route.profile_id)
      if (!provider || !profile) continue
      publicModels.push({
        id: entry.id,
        displayName: entry.display_name ?? entry.id,
        providerId: profile.id,
        providerKind: profile.kind,
        role: entry.role,
        contextWindow: entry.context_window,
        maxOutput: entry.max_output,
        supportedReasoning: entry.supported_reasoning,
        defaultReasoning: entry.default_reasoning,
        promptCaching:
          entry.capabilities.has('prompt_caching') &&
          (provider.chat?.capabilities().has('prompt_caching') ?? false),
      })
    } catch {
      // Model belongs to an unconfigured provider; skip cleanly.
    }
  }

  const fallbackModel =
    configuredDefaultModel ??
    (profiles[0] ? defaultModels.get(profiles[0].id) : undefined) ??
    publicModels[0]?.id ??
    null

  const defaultReasoning: ReasoningEffort = configuredDefaultReasoning ?? 'low'

  return {
    profiles,
    catalog,
    defaultModel: fallbackModel,
    defaultReasoning,

    resolve(requestedModel?: string): ResolvedProviderCall {
      const targetModel = requestedModel?.trim() || fallbackModel
      if (!targetModel) {
        throw new Error(
          'No LLM provider is configured. Set OPENAI_API_KEY, ANTHROPIC_API_KEY, GEMINI_API_KEY, or OPENAI_COMPATIBLE_BASE_URL.',
        )
      }
      const route = resolveModelRoute(targetModel, catalog, profiles)
      const provider = providersById.get(route.profile_id)
      const profile = profiles.find((p) => p.id === route.profile_id)
      const catalogEntry = catalogById.get(route.canonical_model)
      if (!provider || !profile || !catalogEntry) {
        throw new Error(`Configured profile '${route.profile_id}' is unavailable`)
      }
      if (!provider.chat) {
        throw new Error(`Configured profile '${route.profile_id}' has no chat`)
      }
      return {
        provider,
        chat: provider.chat,
        profile,
        model: route.canonical_model,
        catalogEntry,
      }
    },

    listPublicProviders(): readonly PublicProviderSummary[] {
      return profiles.map((p) => {
        const provider = providersById.get(p.id)
        return {
          id: p.id,
          kind: p.kind,
          authMode: provider ? provider.authMode() : 'unspecified',
          defaultModel: defaultModels.get(p.id) ?? null,
        }
      })
    },

    listPublicModels(): readonly PublicModelSummary[] {
      return publicModels
    },

    closeAll(): void {
      for (const provider of providersById.values()) {
        provider.close()
      }
    },
  }
}
