import { randomUUID } from 'node:crypto'
import {
  collectStream,
  createRequest,
  LlmClientError,
  responseToolUses,
  systemMessage,
  toAssistantMessage,
  toolResultBlock,
  toolResultsMessage,
  userMessage,
  type Message,
  type ReasoningEffort,
  type TokenUsage,
} from '@descoped/llm-client'
import type { ProviderRegistry } from '../config/providers.js'
import type { DcClient, DcDiagnostic } from '../dc/client.js'
import type { EphemeralDocStore } from '../knowledge/doc-inspector.js'
import type { KnowledgeBase } from '../knowledge/index.js'
import type { LiveLanguageCache } from '../knowledge/language-cache.js'
import { buildSystemPrompt } from './prompt.js'
import {
  buildToolDefinitions,
  dispatchToolCall,
  fenceUntrusted,
  type AssistantProposal,
} from './tools.js'
import { TurnRecord } from './turn-record.js'
import { UiToolBroker } from './ui-bridge.js'

export interface ChatContextSnapshot {
  readonly route?: string
  readonly spec?: string
  readonly specLabel?: string
  readonly diagnostics?: readonly DcDiagnostic[]
  readonly dryRun?: {
    readonly functionName?: string
    readonly status?: number
    readonly body?: string
    readonly lastResultSummary?: string
  }
  readonly docIds?: readonly string[]
  /** The responses the workbench has, the newest first. */
  readonly samples?: readonly { readonly label: string; readonly status: number; readonly body: string }[]
  readonly taskFailure?: {
    readonly taskId?: string
    readonly specificationId?: string
    readonly status?: string
    readonly failureCause?: string
  }
  readonly hostName?: string
}

export interface IncomingChatTurn {
  readonly role: 'user' | 'assistant'
  readonly text: string
}

export interface ChatRunRequest {
  readonly bearerToken: string | null
  readonly model?: string
  readonly reasoning?: ReasoningEffort
  readonly turns: readonly IncomingChatTurn[]
  readonly context?: ChatContextSnapshot
  readonly uiBridge?: boolean
}

export type ChatStreamEvent =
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
  | {
      readonly event: 'ui_tool_call'
      readonly data: {
        readonly callId: string
        readonly requestId: string
        readonly toolUseId: string
        readonly name: string
        readonly input: Record<string, unknown>
      }
    }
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
  | { readonly event: 'proposal'; readonly data: AssistantProposal }
  | {
      readonly event: 'usage'
      /** The sum of each count over the rounds that reported it; `null` when the provider reported none. */
      readonly data: {
        readonly inputTokens: number | null
        readonly outputTokens: number | null
        readonly cachedTokens: number | null
        readonly rounds: number
      }
    }
  | {
      readonly event: 'error'
      readonly data: { readonly kind: string; readonly message: string; readonly retryable: boolean }
    }
  | { readonly event: 'done'; readonly data: { readonly finishReason: string } }

export interface AgentLoopDeps {
  readonly registry: ProviderRegistry
  readonly dc: DcClient
  readonly kb: KnowledgeBase
  readonly languageCache: LiveLanguageCache
  readonly docStore: EphemeralDocStore
  readonly uiBroker?: UiToolBroker
  readonly maxToolRounds: number
  readonly maxOutputTokens: number
}

/**
 * Puts the responses of the workbench where the tools read them by their id, for this turn. The model gets their
 * names, not their text: it reads one only with a tool.
 */
function keepSamples(ctx: ChatContextSnapshot | undefined, docStore: EphemeralDocStore): { id: string; line: string }[] {
  return (Array.isArray(ctx?.samples) ? ctx.samples : [])
    .filter((sample) => typeof sample?.label === 'string' && typeof sample.body === 'string' && sample.body.length > 0)
    .slice(0, MOST_SAMPLES)
    .map((sample) => {
      const doc = docStore.add(sample.label, sample.body)
      return {
        id: doc.docId,
        line: `- doc_id="${doc.docId}" name="${doc.name}" kind="${doc.kind}" status=${Number(sample.status)} bytes=${doc.sizeBytes}`,
      }
    })
}

const MOST_SAMPLES = 5

function buildContextPreamble(ctx: ChatContextSnapshot | undefined, docStore: EphemeralDocStore): string {
  if (!ctx) return ''
  const parts: string[] = []

  if (ctx.route) {
    parts.push(`Current Operator UI page: ${ctx.route}`)
  }

  if (ctx.spec && ctx.spec.trim().length > 0) {
    const label = ctx.specLabel ? ` (${ctx.specLabel})` : ''
    parts.push(`Current editor specification${label}:\n\`\`\`dc\n${ctx.spec.slice(0, 32_000)}\n\`\`\``)
  }

  if (ctx.diagnostics && ctx.diagnostics.length > 0) {
    const diagText = ctx.diagnostics
      .slice(0, 30)
      .map((d) => `- [${d.severity}] ${d.code} (L${d.line ?? '?'}:${d.column ?? '?'}): ${d.message}`)
      .join('\n')
    parts.push(`Current validation diagnostics:\n${diagText}`)
  }

  if (ctx.dryRun && (ctx.dryRun.body || ctx.dryRun.lastResultSummary)) {
    const lines = [
      ctx.dryRun.functionName ? `function=${ctx.dryRun.functionName}` : '',
      ctx.dryRun.status ? `status=${ctx.dryRun.status}` : '',
      ctx.dryRun.lastResultSummary ? `lastResult=${ctx.dryRun.lastResultSummary}` : '',
      ctx.dryRun.body ? `sampleBody=${ctx.dryRun.body.slice(0, 6000)}` : '',
    ].filter(Boolean)
    parts.push(fenceUntrusted('dry_run_context', lines.join('\n')))
  }

  if (ctx.docIds && ctx.docIds.length > 0) {
    const docLines: string[] = []
    for (const id of ctx.docIds) {
      const doc = docStore.get(id)
      if (doc) {
        docLines.push(`- doc_id="${doc.id}" name="${doc.name}" kind="${doc.kind}" bytes=${doc.sizeBytes}`)
      }
    }
    if (docLines.length > 0) {
      parts.push(
        `Attached session documents (use inspect_uploaded_doc with doc_id):\n${docLines.join('\n')}`,
      )
    }
  }

  if (ctx.taskFailure) {
    parts.push(
      fenceUntrusted(
        'task_failure',
        JSON.stringify({
          taskId: ctx.taskFailure.taskId,
          specificationId: ctx.taskFailure.specificationId,
          status: ctx.taskFailure.status,
          failureCause: ctx.taskFailure.failureCause?.slice(0, 4000),
        }),
      ),
    )
  }

  if (ctx.hostName) {
    parts.push(`Focused host for limits inspection: ${ctx.hostName}`)
  }

  return parts.length > 0 ? `[Active workbench context]\n${parts.join('\n\n')}\n\n` : ''
}

function clampReasoning(
  requested: ReasoningEffort | undefined,
  supported: readonly ReasoningEffort[],
  fallback: ReasoningEffort,
): ReasoningEffort {
  if (requested && supported.includes(requested)) return requested
  if (supported.includes(fallback)) return fallback
  return supported[0] ?? 'low'
}

export function classifyClientError(err: unknown): { kind: string; message: string; retryable: boolean } {
  if (err instanceof LlmClientError) {
    const e = err.error
    switch (e.kind) {
      case 'cancelled':
        return { kind: e.kind, message: 'Generation stopped.', retryable: false }
      case 'rate_limited':
        if (e.reason === 'limiter') {
          return {
            kind: 'limiter',
            message: `dc did not admit the call to the LLM provider: ${e.message ?? 'its host limiter refused it'}. See the Hosts page.`,
            retryable: true,
          }
        }
        return e.reason === 'quota'
          ? {
              kind: 'quota',
              message: `The LLM account has reached its credit or spending limit. Check billing with the provider.${providerSaid(e.message)}`,
              retryable: false,
            }
          : {
              kind: e.kind,
              message: `The LLM provider rate-limited this request. Try again shortly.${providerSaid(e.message)}`,
              retryable: true,
            }
      case 'context_exceeded':
        return { kind: e.kind, message: 'The conversation or attached document exceeded the model context limit. Start a new chat or attach a smaller excerpt.', retryable: false }
      case 'upstream_timeout': {
        const what =
          e.phase === 'awaiting_response'
            ? 'did not start responding in time'
            : e.phase === 'stream_idle'
              ? 'stopped sending in the middle of the response'
              : 'took too long to finish'
        return { kind: e.kind, message: `The LLM provider ${what}.`, retryable: true }
      }
      case 'transient':
        return { kind: e.kind, message: 'The LLM provider returned a temporary server error. Try again.', retryable: true }
      case 'filtered':
        return { kind: e.kind, message: "The LLM provider's content policy refused the request or its response.", retryable: false }
      case 'status':
        if (e.status === 401 || e.status === 403) {
          return { kind: e.kind, message: 'The LLM provider refused the API key, or the key has no access to this model.', retryable: false }
        }
        if (e.status === 404) {
          return { kind: e.kind, message: 'The LLM provider does not know this model. Check the model id.', retryable: false }
        }
        return { kind: e.kind, message: err.message, retryable: false }
      default:
        return { kind: e.kind, message: err.message, retryable: false }
    }
  }
  const msg = err instanceof Error ? err.message : 'Unexpected assistant error'
  return { kind: 'internal', message: msg, retryable: false }
}

/**
 * The earlier turns as messages. Consecutive turns of one role are joined, since the drawer can send two user
 * turns in a row and the vendors want the roles to alternate. The oldest turns go first when the history is over
 * half of the model's context window (at about 4 characters a token); the last turn always stays, and the first
 * message left is a user turn.
 */
export function historyMessages(turns: readonly IncomingChatTurn[], contextWindow: number, lastText: string): Message[] {
  const joined: { role: 'user' | 'assistant'; text: string }[] = []
  turns.forEach((turn, i) => {
    const text = i === turns.length - 1 ? lastText : turn.text
    const prev = joined[joined.length - 1]
    if (prev && prev.role === turn.role) prev.text += `\n\n${text}`
    else joined.push({ role: turn.role, text })
  })
  const messages: Message[] = joined.map((t) =>
    t.role === 'user' ? userMessage(t.text) : { role: 'assistant', content: [{ kind: 'text', text: t.text }] },
  )
  const size = (m: Message): number => JSON.stringify(m.content).length
  let total = messages.reduce((sum, m) => sum + size(m), 0)
  let first = 0
  while (total > contextWindow * 2 && first < messages.length - 1) {
    total -= size(messages[first]!)
    first++
    while (first < messages.length - 1 && messages[first]!.role !== 'user') {
      total -= size(messages[first]!)
      first++
    }
  }
  return messages.slice(first)
}

export async function runAgentChatTurn(
  req: ChatRunRequest,
  deps: AgentLoopDeps,
  emit: (event: ChatStreamEvent) => void,
  signal?: AbortSignal,
): Promise<void> {
  const callId = randomUUID()
  const resolved = deps.registry.resolve(req.model)
  const reasoning = clampReasoning(
    req.reasoning,
    resolved.catalogEntry.supported_reasoning,
    resolved.catalogEntry.default_reasoning,
  )
  const promptCaching =
    resolved.catalogEntry.capabilities.has('prompt_caching') &&
    resolved.chat.capabilities().has('prompt_caching')

  emit({
    event: 'meta',
    data: {
      callId,
      providerId: resolved.profile.id,
      providerKind: resolved.profile.kind,
      model: resolved.model,
      reasoning,
      promptCaching,
    },
  })

  const uiBridgeEnabled = Boolean(req.uiBridge && deps.uiBroker)

  const turn = new TurnRecord()
  let samples: ReturnType<typeof keepSamples> = []

  const totalUsage: UsageTotals = { inputTokens: null, outputTokens: null, cachedTokens: null }
  let finalFinishReason = 'end_turn'
  let rounds = 0

  try {
    samples = keepSamples(req.context, deps.docStore)
    const liveFeatures = await deps.languageCache.getIndex(req.bearerToken, signal).catch(() => [])

    const systemPrompt = buildSystemPrompt(deps.kb, liveFeatures, { uiBridgeEnabled })
    const tools = buildToolDefinitions({ uiBridgeEnabled })

    const contextPrefix =
      buildContextPreamble(req.context, deps.docStore) +
      (samples.length > 0
        ? `[Responses in the workbench, the newest first: analyze_sample and dry_run_spec take their doc_id]\n${samples.map((sample) => sample.line).join('\n')}\n\n`
        : '')
    const lastTurn = req.turns[req.turns.length - 1]!
    const messages = historyMessages(
      req.turns,
      resolved.catalogEntry.context_window,
      contextPrefix ? `${contextPrefix}${lastTurn.text}` : lastTurn.text,
    )

    let wroteText = false
    for (let round = 1; round <= deps.maxToolRounds; round++) {
      if (signal?.aborted) {
        throw LlmClientError.cancelled()
      }
      rounds = round

      // The last round has no tools to call, so the model must answer with what it has.
      // So has the round after a repair loop that brings the same error back.
      const lastRound = round === deps.maxToolRounds || turn.stuck

      const maxTokens = Math.max(
        resolved.chat.minOutputTokens(),
        Math.min(deps.maxOutputTokens, resolved.catalogEntry.max_output),
      )

      const llmRequest = createRequest({
        model: resolved.model,
        messages: [systemMessage(systemPrompt), ...messages],
        max_tokens: maxTokens,
        tools,
        ...(lastRound ? { tool_choice: { kind: 'none' as const } } : {}),
        reasoning,
        prompt_caching: promptCaching,
      })

      // the text of a round is a paragraph of its own, apart from the text before its tool calls
      let separate = wroteText
      const stream = await resolved.chat.dispatchStream(llmRequest, signal)
      const response = await collectStream(stream, (chunk) => {
        switch (chunk.kind) {
          case 'text_delta':
            if (separate && chunk.text) {
              emit({ event: 'text_delta', data: { text: '\n\n' } })
              separate = false
            }
            wroteText ||= chunk.text.length > 0
            emit({ event: 'text_delta', data: { text: chunk.text } })
            break
          case 'thinking_delta':
            emit({ event: 'thinking_delta', data: { text: chunk.text } })
            break
          case 'tool_use_start':
            emit({ event: 'tool_start', data: { id: chunk.id, name: chunk.name } })
            break
          default:
            break
        }
      })

      addUsage(totalUsage, response.usage)
      finalFinishReason = response.finish_reason.kind

      // The provider says the output broke the form of a tool call: the answer is discarded and none of its
      // tool calls run. The round was paid for, so its tokens are reported.
      if (response.finish_reason.kind === 'malformed_output') {
        emit({ event: 'usage', data: { ...totalUsage, rounds } })
        emit({
          event: 'error',
          data: {
            kind: 'malformed_output',
            message: 'The model wrote a tool call that does not have the form it must have, so nothing of it was run. Send the message again.',
            retryable: true,
          },
        })
        emit({ event: 'done', data: { finishReason: 'malformed_output' } })
        return
      }

      messages.push(toAssistantMessage(response))

      if (response.finish_reason.kind === 'max_tokens') {
        emit({
          event: 'text_delta',
          data: { text: '\n\n*(The response reached the output limit and was cut off. Ask me to continue.)*' },
        })
      }

      const toolUses = responseToolUses(response)
      if (toolUses.length === 0) {
        break
      }

      const resultBlocks = []
      for (const toolUse of toolUses) {
        if (signal?.aborted) {
          throw LlmClientError.cancelled()
        }
        const startedAt = performance.now()
        const result = await dispatchToolCall(toolUse.name, toolUse.input, {
          bearerToken: req.bearerToken,
          dc: deps.dc,
          kb: deps.kb,
          languageCache: deps.languageCache,
          docStore: deps.docStore,
          turn,
          onProposal: (proposal) => emit({ event: 'proposal', data: proposal }),
          ...(uiBridgeEnabled && deps.uiBroker
            ? {
                invokeUiTool: async (uiToolName, uiToolInput) => {
                  const { requestId, promise } = deps.uiBroker!.prepareCall(callId, uiToolName, signal)
                  emit({
                    event: 'ui_tool_call',
                    data: {
                      callId,
                      requestId,
                      toolUseId: toolUse.id,
                      name: uiToolName,
                      input: uiToolInput,
                    },
                  })
                  return promise
                },
              }
            : {}),
          signal,
        })
        const durationMs = Math.round(performance.now() - startedAt)
        emit({
          event: 'tool_end',
          data: {
            id: toolUse.id,
            name: toolUse.name,
            ok: result.ok,
            durationMs,
            summary: result.summary,
          },
        })
        resultBlocks.push(toolResultBlock(toolUse, result.output, !result.ok))
      }

      messages.push(toolResultsMessage(resultBlocks))
    }

    emit({ event: 'usage', data: { ...totalUsage, rounds } })
    emit({ event: 'done', data: { finishReason: finalFinishReason } })
  } catch (err) {
    const info = classifyClientError(err)
    // The rounds that finished were paid for, so their tokens are reported even when a later round failed.
    if (rounds > 0) {
      emit({ event: 'usage', data: { ...totalUsage, rounds: rounds - 1 } })
    }
    emit({ event: 'error', data: info })
    emit({ event: 'done', data: { finishReason: info.kind } })
  } finally {
    deps.uiBroker?.cancelForCall(callId)
    for (const sample of samples) deps.docStore.delete(sample.id)
  }
}

interface UsageTotals {
  inputTokens: number | null
  outputTokens: number | null
  cachedTokens: number | null
}

// A count the provider did not report stays absent: nothing is counted as 0 that was not said to be 0.
function addUsage(acc: UsageTotals, usage: TokenUsage | undefined): void {
  if (!usage) return
  if (usage.input_tokens !== undefined) acc.inputTokens = (acc.inputTokens ?? 0) + usage.input_tokens
  if (usage.output_tokens !== undefined) acc.outputTokens = (acc.outputTokens ?? 0) + usage.output_tokens
  if (usage.cached_tokens !== undefined) acc.cachedTokens = (acc.cachedTokens ?? 0) + usage.cached_tokens
}

// The provider's own error text, which llm-client gives with every credential redacted.
function providerSaid(message: string | undefined): string {
  const text = message?.trim()
  return text ? ` The provider said: ${text.length > 300 ? `${text.slice(0, 300)}…` : text}` : ''
}
