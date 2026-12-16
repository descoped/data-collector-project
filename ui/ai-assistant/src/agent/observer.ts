import type { AttemptEndEvent, CallEndEvent, LlmObserver } from '@descoped/llm-client'

/**
 * Secret-free structured JSON observer for @descoped/llm-client.
 * Logs only timing, HTTP status, retry info, safe allowlisted headers, and token counts —
 * never prompts, responses, API keys, or dc bearer tokens.
 */
export function createStructuredObserver(
  sink: (line: string) => void = (line) => process.stdout.write(`${line}\n`),
): LlmObserver {
  return {
    onAttemptEnd(event: AttemptEndEvent): void {
      sink(
        JSON.stringify({
          event: 'llm_attempt_end',
          call_id: event.call_id,
          operation: event.operation,
          attempt: event.attempt,
          http_status: event.http_status,
          duration_ms: event.duration_ms,
          retry: event.retry,
          safe_headers: event.safe_headers,
        }),
      )
    },
    onCallEnd(event: CallEndEvent): void {
      sink(
        JSON.stringify({
          event: 'llm_call_end',
          call_id: event.call_id,
          operation: event.operation,
          provider: event.provider,
          provider_kind: event.provider_kind,
          model: event.model,
          outcome: event.outcome,
          duration_ms: event.duration_ms,
          attempts: event.attempts,
          ttft_ms: event.ttft_ms,
          usage: event.usage,
          error_kind: event.error_kind,
          timeout_phase: event.timeout_phase,
        }),
      )
    },
  }
}
