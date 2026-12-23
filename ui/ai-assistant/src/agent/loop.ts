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
  type ReasoningEffort,
  type TokenUsage,
} from '@descoped/llm-client'
import type { ProviderRegistry } from '../config/providers.js'
import type { DcClient, DcDiagnostic } from '../dc/client.js'
import type { EphemeralDocStore } from '../knowledge/doc-inspector.js'
import type { KnowledgeBase } from '../knowledge/index.js'
import type { LiveLanguageCache } from '../knowledge/language-cache.js'
import {
  compactTaggedHistory,
  normalizeHistoryForProvider,
  type TaggedMessage,
} from './history.js'
import { buildSystemPrompt } from './prompt.js'
import {
  buildToolDefinitions,
  dispatchToolCall,
  fenceUntrusted,
  type AssistantProposal,
} from './tools.js'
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
      readonly data: {
        readonly inputTokens: number
        readonly outputTokens: number
        readonly cachedTokens: number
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

function classifyClientError(err: unknown): { kind: string; message: string; retryable: boolean } {
  if (err instanceof LlmClientError) {
    const kind = err.kind
    switch (kind) {
      case 'cancelled':
        return { kind, message: 'Generation stopped.', retryable: false }
      case 'rate_limited':
        return { kind, message: 'The LLM provider rate-limited this request. Try again shortly.', retryable: true }
      case 'context_exceeded':
        return { kind, message: 'The conversation or attached document exceeded the model context limit. Start a new chat or attach a smaller excerpt.', retryable: false }
      case 'upstream_timeout':
        return { kind, message: 'The LLM provider timed out before finishing the response.', retryable: true }
      case 'transient':
        return { kind, message: 'The LLM provider returned a temporary server error. Try again.', retryable: true }
      case 'filtered':
        return { kind, message: 'The LLM provider filtered the response.', retryable: false }
      default:
        return { kind, message: err.message, retryable: false }
    }
  }
  const msg = err instanceof Error ? err.message : 'Unexpected assistant error'
  return { kind: 'internal', message: msg, retryable: false }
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

  try {
    const [liveFeatures, capabilities] = await Promise.all([
      deps.languageCache.getIndex(req.bearerToken, signal).catch(() => []),
      deps.dc.probeCapabilities(req.bearerToken, signal),
    ])

    const systemPrompt = buildSystemPrompt(deps.kb, liveFeatures, capabilities, { uiBridgeEnabled })
    const tools = buildToolDefinitions(capabilities, { uiBridgeEnabled })

    const contextPrefix = buildContextPreamble(req.context, deps.docStore)
    const taggedHistory: TaggedMessage[] = []
    for (let i = 0; i < req.turns.length; i++) {
      const turn = req.turns[i]!
      const isLastUser = i === req.turns.length - 1 && turn.role === 'user'
      const text = isLastUser && contextPrefix ? `${contextPrefix}${turn.text}` : turn.text
      taggedHistory.push({
        message:
          turn.role === 'user'
            ? userMessage(text)
            : { role: 'assistant', content: [{ kind: 'text', text }] },
      })
    }

    const totalUsage: { inputTokens: number; outputTokens: number; cachedTokens: number } = {
      inputTokens: 0,
      outputTokens: 0,
      cachedTokens: 0,
    }

    let finalFinishReason = 'end_turn'
    let rounds = 0

    for (let round = 1; round <= deps.maxToolRounds; round++) {
      if (signal?.aborted) {
        throw LlmClientError.cancelled()
      }
      rounds = round

      const compacted = compactTaggedHistory(taggedHistory, 180_000)
      const wireMessages = [
        systemMessage(systemPrompt),
        ...normalizeHistoryForProvider(compacted, resolved.profile.kind),
      ]

      const maxTokens = Math.max(
        resolved.chat.minOutputTokens(),
        Math.min(deps.maxOutputTokens, resolved.catalogEntry.max_output),
      )

      const llmRequest = createRequest({
        model: resolved.model,
        messages: wireMessages,
        max_tokens: maxTokens,
        tools,
        reasoning,
        prompt_caching: promptCaching,
      })

      const stream = await resolved.chat.dispatchStream(llmRequest, signal)
      const response = await collectStream(stream, (chunk) => {
        switch (chunk.kind) {
          case 'text_delta':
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
      taggedHistory.push({
        message: toAssistantMessage(response),
        sourceProviderKind: resolved.profile.kind,
      })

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
          capabilities,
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

      taggedHistory.push({ message: toolResultsMessage(resultBlocks) })

      if (round === deps.maxToolRounds) {
        emit({
          event: 'text_delta',
          data: {
            text: '\n\n*(Reached the maximum tool verification steps for this turn. Ask me to continue if you want another pass.)*',
          },
        })
      }
    }

    emit({
      event: 'usage',
      data: {
        inputTokens: totalUsage.inputTokens,
        outputTokens: totalUsage.outputTokens,
        cachedTokens: totalUsage.cachedTokens,
        rounds,
      },
    })
    emit({ event: 'done', data: { finishReason: finalFinishReason } })
  } catch (err) {
    const info = classifyClientError(err)
    emit({ event: 'error', data: info })
    emit({ event: 'done', data: { finishReason: info.kind } })
  } finally {
    deps.uiBroker?.cancelForCall(callId)
  }
}

function addUsage(
  acc: { inputTokens: number; outputTokens: number; cachedTokens: number },
  usage: TokenUsage,
): void {
  acc.inputTokens += usage.input_tokens
  acc.outputTokens += usage.output_tokens
  acc.cachedTokens += usage.cached_tokens
}
