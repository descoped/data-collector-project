import type { ModelSpec, ChatCapability, ReasoningEffort } from '@descoped/llm-client'

// What the model may use; whether the provider's chat sends it is `chat.capabilities()`, checked at run time.
const MODEL_CAPS: ReadonlySet<ChatCapability> = new Set([
  'streaming',
  'tool_use',
  'structured_outputs',
  'prompt_caching',
])

export interface CatalogEntry extends ModelSpec {
  readonly default_reasoning: ReasoningEffort
  readonly role: string
}

/**
 * Curated December 2026 default catalog for OpenAI, Anthropic, and Gemini.
 * Operators can override or append custom models via environment variables
 * (`AI_OPENAI_MODEL`, `AI_ANTHROPIC_MODEL`, `AI_GEMINI_MODEL`, `OPENAI_COMPATIBLE_MODEL`).
 */
export const DEFAULT_MODEL_CATALOG: readonly CatalogEntry[] = [
  // OpenAI (Responses API)
  {
    provider: 'openai',
    id: 'gpt-6.2-sol',
    aliases: ['openai-default', 'sol'],
    display_name: 'GPT-6.2 Sol',
    context_window: 1_050_000,
    max_output: 128_000,
    capabilities: MODEL_CAPS,
    supported_reasoning: ['low', 'medium', 'high'],
    default_reasoning: 'low',
    role: 'OpenAI coding & multi-step tool workhorse',
  },
  {
    provider: 'openai',
    id: 'gpt-6-luna',
    aliases: ['openai-fast', 'luna'],
    display_name: 'GPT-6 Luna',
    context_window: 1_050_000,
    max_output: 128_000,
    capabilities: MODEL_CAPS,
    supported_reasoning: ['none', 'low', 'medium', 'high'],
    default_reasoning: 'low',
    role: 'Fast, low-cost OpenAI authoring model',
  },
  {
    provider: 'openai',
    id: 'gpt-6.1-terra',
    aliases: ['terra'],
    display_name: 'GPT-6.1 Terra',
    context_window: 1_050_000,
    max_output: 128_000,
    capabilities: MODEL_CAPS,
    supported_reasoning: ['none', 'low', 'medium', 'high'],
    default_reasoning: 'low',
    role: 'Structured OpenAI authoring model',
  },

  // Anthropic (Messages API, adaptive thinking + top-level prompt caching). Sonnet 5.6 and Opus 5.6 cannot turn
  // thinking off, so they do not offer 'none'.
  {
    provider: 'anthropic',
    id: 'claude-sonnet-5-6',
    aliases: ['claude-sonnet', 'anthropic-default'],
    display_name: 'Claude Sonnet 5.6',
    context_window: 1_000_000,
    max_output: 128_000,
    capabilities: MODEL_CAPS,
    supported_reasoning: ['low', 'medium', 'high'],
    default_reasoning: 'low',
    role: 'Anthropic fast coding & tool workhorse',
  },
  {
    provider: 'anthropic',
    id: 'claude-opus-5-6',
    aliases: ['claude-opus'],
    display_name: 'Claude Opus 5.6',
    context_window: 1_000_000,
    max_output: 128_000,
    capabilities: MODEL_CAPS,
    supported_reasoning: ['low', 'medium', 'high'],
    default_reasoning: 'medium',
    role: 'Anthropic deep reasoning for complex journeys & auth',
  },
  {
    provider: 'anthropic',
    id: 'claude-haiku-5-5',
    aliases: ['claude-haiku', 'anthropic-fast'],
    display_name: 'Claude Haiku 5.5',
    context_window: 1_000_000,
    max_output: 128_000,
    capabilities: MODEL_CAPS,
    supported_reasoning: ['none', 'low', 'medium', 'high'],
    default_reasoning: 'none',
    role: 'Anthropic ultra-fast authoring & quick fixes',
  },

  // Gemini (Developer API)
  {
    provider: 'gemini',
    id: 'gemini-3.8-flash',
    aliases: ['gemini-default'],
    display_name: 'Gemini 3.8 Flash',
    context_window: 1_000_000,
    max_output: 64_000,
    capabilities: MODEL_CAPS,
    supported_reasoning: ['low', 'medium', 'high'],
    default_reasoning: 'low',
    role: 'Gemini 1M-context coding & tool workhorse',
  },
  {
    provider: 'gemini',
    id: 'gemini-3.5-flash-lite',
    aliases: ['gemini-fast'],
    display_name: 'Gemini 3.5 Flash Lite',
    context_window: 1_000_000,
    max_output: 64_000,
    capabilities: MODEL_CAPS,
    supported_reasoning: ['minimal', 'low', 'medium', 'high'],
    default_reasoning: 'minimal',
    role: 'Ultra-fast budget Gemini model',
  },
]

export function makeCustomModelSpec(
  provider: 'openai' | 'anthropic' | 'gemini',
  id: string,
  options?: { role?: string },
): CatalogEntry {
  return {
    provider,
    id,
    aliases: [],
    display_name: id,
    context_window: 200_000,
    max_output: 32_000,
    capabilities: MODEL_CAPS,
    supported_reasoning: ['none', 'low', 'medium', 'high'],
    default_reasoning: 'low',
    role: options?.role ?? `Custom ${provider} model`,
  }
}

export function buildCatalog(customModels: readonly CatalogEntry[]): readonly CatalogEntry[] {
  const byKey = new Map<string, CatalogEntry>()
  for (const entry of DEFAULT_MODEL_CATALOG) {
    byKey.set(`${entry.provider}:${entry.id}`, entry)
  }
  for (const custom of customModels) {
    const key = `${custom.provider}:${custom.id}`
    if (!byKey.has(key)) {
      byKey.set(key, custom)
    }
  }
  return [...byKey.values()]
}
