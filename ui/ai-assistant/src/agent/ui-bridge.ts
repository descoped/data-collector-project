import { randomUUID } from 'node:crypto'

export interface UiToolExecutionResult {
  readonly ok: boolean
  readonly summary: string
  readonly data?: unknown
}

export interface PendingUiToolEntry {
  readonly callId: string
  readonly requestId: string
  readonly toolName: string
  readonly resolve: (result: UiToolExecutionResult) => void
  readonly timer: ReturnType<typeof setTimeout>
}

/**
 * In-memory broker coordinating browser-executed UI tools during an active SSE chat turn.
 *
 * Flow:
 * 1. Agent loop calls `invoke(...)` and emits `event: ui_tool_call` over the SSE stream.
 * 2. Browser workbench executes the command on live React/Monaco/Router state and POSTs
 *    the result to `POST /ai/tool-result` with `{ callId, requestId, ok, summary, data }`.
 * 3. Broker resolves the pending promise so the agent loop feeds the live UI result
 *    back to the LLM in the same turn.
 *
 * Every pending entry is bound to its `callId`, bounded by a timeout, and cleaned up on
 * abort or SSE close so nothing leaks in memory.
 */
export class UiToolBroker {
  private readonly pending = new Map<string, PendingUiToolEntry>()
  private readonly defaultTimeoutMs: number

  constructor(defaultTimeoutMs = 20_000) {
    this.defaultTimeoutMs = defaultTimeoutMs
  }

  prepareCall(
    callId: string,
    toolName: string,
    signal?: AbortSignal,
    timeoutMs: number = this.defaultTimeoutMs,
  ): { readonly requestId: string; readonly promise: Promise<UiToolExecutionResult> } {
    const requestId = randomUUID()

    const promise = new Promise<UiToolExecutionResult>((resolve) => {
      if (signal?.aborted) {
        resolve({ ok: false, summary: `Cancelled ${toolName}`, data: { cancelled: true } })
        return
      }

      const cleanup = () => {
        const entry = this.pending.get(requestId)
        if (entry) {
          clearTimeout(entry.timer)
          this.pending.delete(requestId)
        }
        signal?.removeEventListener('abort', onAbort)
      }

      const onAbort = () => {
        cleanup()
        resolve({ ok: false, summary: `Cancelled ${toolName}`, data: { cancelled: true } })
      }

      const timer = setTimeout(() => {
        cleanup()
        resolve({
          ok: false,
          summary: `UI did not respond to ${toolName} within ${Math.round(timeoutMs / 1000)}s`,
          data: { timeout: true },
        })
      }, timeoutMs)

      signal?.addEventListener('abort', onAbort, { once: true })

      this.pending.set(requestId, {
        callId,
        requestId,
        toolName,
        resolve: (result) => {
          cleanup()
          resolve(result)
        },
        timer,
      })
    })

    return { requestId, promise }
  }

  completeCall(callId: string, requestId: string, result: UiToolExecutionResult): boolean {
    const entry = this.pending.get(requestId)
    if (!entry || entry.callId !== callId) {
      return false
    }
    entry.resolve(result)
    return true
  }

  cancelForCall(callId: string): void {
    for (const [requestId, entry] of this.pending.entries()) {
      if (entry.callId === callId) {
        entry.resolve({
          ok: false,
          summary: `Chat turn closed before ${entry.toolName} finished`,
          data: { cancelled: true },
        })
        this.pending.delete(requestId)
      }
    }
  }

  clearAll(): void {
    for (const entry of this.pending.values()) {
      clearTimeout(entry.timer)
      entry.resolve({ ok: false, summary: 'Assistant server shutting down', data: { cancelled: true } })
    }
    this.pending.clear()
  }
}
