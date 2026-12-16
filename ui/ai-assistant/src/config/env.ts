import fs from 'node:fs'
import type { ReasoningEffort } from '@descoped/llm-client'

export interface AssistantEnvConfig {
  readonly host: string
  readonly port: number
  readonly dcUpstreamUrl: string
  readonly openaiApiKey?: string
  readonly openaiBaseUrl?: string
  readonly openaiDefaultModel?: string
  readonly anthropicApiKey?: string
  readonly anthropicBaseUrl?: string
  readonly anthropicDefaultModel?: string
  readonly geminiApiKey?: string
  readonly geminiBaseUrl?: string
  readonly geminiDefaultModel?: string
  readonly openaiCompatibleBaseUrl?: string
  readonly openaiCompatibleApiKey?: string
  readonly openaiCompatibleModel?: string
  readonly defaultModel?: string
  readonly defaultReasoning?: ReasoningEffort
  readonly maxToolRounds: number
  readonly maxOutputTokens: number
}

const VALID_REASONING = new Set<ReasoningEffort>(['none', 'minimal', 'low', 'medium', 'high'])

function readSecret(env: NodeJS.ProcessEnv, varName: string): string | undefined {
  const filePath = env[`${varName}_FILE`]?.trim()
  if (filePath && fs.existsSync(filePath)) {
    const raw = fs.readFileSync(filePath, 'utf8').replace(/\r?\n$/, '')
    if (raw.length > 0) return raw
  }
  const direct = env[varName]?.trim()
  return direct && direct.length > 0 ? direct : undefined
}

function parsePort(raw: string | undefined, fallback: number): number {
  if (!raw) return fallback
  const n = Number(raw)
  if (!Number.isInteger(n) || n < 1 || n > 65535) {
    throw new Error(`Invalid AI_PORT: must be an integer between 1 and 65535`)
  }
  return n
}

function parsePositiveInt(raw: string | undefined, fallback: number, name: string): number {
  if (!raw) return fallback
  const n = Number(raw)
  if (!Number.isInteger(n) || n < 1) {
    throw new Error(`Invalid ${name}: must be a positive integer`)
  }
  return n
}

function parseReasoning(raw: string | undefined): ReasoningEffort | undefined {
  if (!raw) return undefined
  const normalized = raw.trim().toLowerCase() as ReasoningEffort
  if (!VALID_REASONING.has(normalized)) {
    throw new Error(`Invalid AI_DEFAULT_REASONING: expected one of none, minimal, low, medium, high`)
  }
  return normalized
}

export function loadEnvConfig(env: NodeJS.ProcessEnv = process.env): AssistantEnvConfig {
  const dcUpstreamUrl = (env['DC_UPSTREAM_URL'] ?? 'http://127.0.0.1:9990').replace(/\/+$/, '')
  const parsed = new URL(dcUpstreamUrl)
  if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') {
    throw new Error('DC_UPSTREAM_URL must use http:// or https://')
  }

  return {
    host: env['AI_HOST']?.trim() || '0.0.0.0',
    port: parsePort(env['AI_PORT'], 9996),
    dcUpstreamUrl,
    openaiApiKey: readSecret(env, 'OPENAI_API_KEY'),
    openaiBaseUrl: env['OPENAI_BASE_URL']?.trim() || undefined,
    openaiDefaultModel: env['AI_OPENAI_MODEL']?.trim() || undefined,
    anthropicApiKey: readSecret(env, 'ANTHROPIC_API_KEY'),
    anthropicBaseUrl: env['ANTHROPIC_BASE_URL']?.trim() || undefined,
    anthropicDefaultModel: env['AI_ANTHROPIC_MODEL']?.trim() || undefined,
    geminiApiKey: readSecret(env, 'GEMINI_API_KEY') ?? readSecret(env, 'GOOGLE_API_KEY'),
    geminiBaseUrl: env['GEMINI_BASE_URL']?.trim() || undefined,
    geminiDefaultModel: env['AI_GEMINI_MODEL']?.trim() || undefined,
    openaiCompatibleBaseUrl: env['OPENAI_COMPATIBLE_BASE_URL']?.trim() || undefined,
    openaiCompatibleApiKey: readSecret(env, 'OPENAI_COMPATIBLE_API_KEY'),
    openaiCompatibleModel: env['OPENAI_COMPATIBLE_MODEL']?.trim() || undefined,
    defaultModel: env['AI_DEFAULT_MODEL']?.trim() || undefined,
    defaultReasoning: parseReasoning(env['AI_DEFAULT_REASONING']),
    maxToolRounds: parsePositiveInt(env['AI_MAX_TOOL_ROUNDS'], 8, 'AI_MAX_TOOL_ROUNDS'),
    maxOutputTokens: parsePositiveInt(env['AI_MAX_OUTPUT_TOKENS'], 8192, 'AI_MAX_OUTPUT_TOKENS'),
  }
}
