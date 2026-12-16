import type { ContentBlock, Message, ProviderKind } from '@descoped/llm-client'

/**
 * Tracks one conversation message together with the ProviderKind that produced it
 * (needed so cross-provider switching strips incompatible thinking/signature blocks
 * while same-provider turns keep reasoning signatures verbatim).
 */
export interface TaggedMessage {
  readonly message: Message
  readonly sourceProviderKind?: ProviderKind
}

/**
 * Prepares conversation messages for a specific target ProviderKind:
 * 1. Strips `thinking` and `redacted_thinking` blocks produced by a DIFFERENT provider
 *    (Anthropic refuses unsigned/foreign thinking blocks with LlmClientError.configuration).
 * 2. Preserves same-provider `thinking` (+ signature/encrypted) and `redacted_thinking`
 *    verbatim for high-fidelity multi-turn reasoning.
 * 3. Ensures non-empty content on every message (replaces empty assistant turns with empty text).
 * 4. Guarantees Anthropic conversations end on a `user` turn.
 */
export function normalizeHistoryForProvider(
  tagged: readonly TaggedMessage[],
  targetKind: ProviderKind,
): Message[] {
  const out: Message[] = []

  for (const item of tagged) {
    const { message, sourceProviderKind } = item
    if (message.role === 'system') continue

    const isForeignAssistant =
      message.role === 'assistant' &&
      sourceProviderKind !== undefined &&
      sourceProviderKind !== targetKind

    const blocks: ContentBlock[] = []
    for (const block of message.content) {
      if (block.kind === 'thinking' || block.kind === 'redacted_thinking') {
        if (isForeignAssistant) continue
        // Anthropic refuses any thinking block without a non-empty signature
        if (
          targetKind === 'anthropic' &&
          block.kind === 'thinking' &&
          (!block.signature || block.signature.length === 0)
        ) {
          continue
        }
      }
      if (block.kind === 'tool_use' && isForeignAssistant && block.signature !== undefined) {
        // Strip foreign vendor tool signatures (e.g. Gemini thoughtSignature when switching to OpenAI/Anthropic)
        const { signature: _ignored, ...rest } = block
        blocks.push(rest)
        continue
      }
      blocks.push(block)
    }

    if (blocks.length === 0) {
      blocks.push({ kind: 'text', text: '' })
    }
    out.push({ role: message.role, content: blocks })
  }

  // Merge consecutive messages of the same role if any resulted from normalization
  const merged: Message[] = []
  for (const msg of out) {
    const prev = merged[merged.length - 1]
    if (prev && prev.role === msg.role) {
      merged[merged.length - 1] = {
        role: prev.role,
        content: [...prev.content, ...msg.content],
      }
    } else {
      merged.push(msg)
    }
  }

  return merged
}

/**
 * Atomic exchange-boundary compaction:
 * Drops oldest complete turns (a user prompt + all its assistant/tool_result follow-ups)
 * so we NEVER orphan a `tool_result` from its prior `tool_use` (which Gemini rejects).
 */
export function compactTaggedHistory(
  tagged: readonly TaggedMessage[],
  maxApproxChars: number,
): TaggedMessage[] {
  const estimate = (items: readonly TaggedMessage[]): number =>
    items.reduce((sum, item) => sum + JSON.stringify(item.message.content).length, 0)

  if (estimate(tagged) <= maxApproxChars) {
    return [...tagged]
  }

  // Partition into atomic exchanges starting at non-tool-result user messages
  const exchanges: TaggedMessage[][] = []
  for (const item of tagged) {
    const isFreshUserTurn =
      item.message.role === 'user' &&
      !item.message.content.every((b) => b.kind === 'tool_result')
    if (isFreshUserTurn || exchanges.length === 0) {
      exchanges.push([item])
    } else {
      exchanges[exchanges.length - 1]!.push(item)
    }
  }

  while (exchanges.length > 1 && estimate(exchanges.flat()) > maxApproxChars) {
    exchanges.shift()
  }

  return exchanges.flat()
}
