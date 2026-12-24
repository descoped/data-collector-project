import { DcApiError, type HostLimitStatus } from '@/api/types'
import { formatCountdownMs } from '@/lib/duration'

/**
 * Pure formatting and state helpers for the Hosts (host limiter) screen (FR-14, FR-15, FR-28).
 */

export function hasActiveHold(host: HostLimitStatus): boolean {
  return host.budgets.some((budget) => budget.heldForMillis !== null && budget.heldForMillis > 0)
}

export function hasActiveBlockOrHold(host: HostLimitStatus): boolean {
  return host.block !== null || hasActiveHold(host)
}

export function hasSharedStoreInfo(host: HostLimitStatus): boolean {
  return (
    host.shared ||
    host.instances > 1 ||
    host.fallback ||
    host.egress !== null ||
    host.share !== null ||
    host.storeRead !== null ||
    host.budgets.some((budget) => budget.allotment !== null || budget.store !== null)
  )
}

export function hasActiveCountdowns(hosts: HostLimitStatus[]): boolean {
  return hosts.some(
    (host) =>
      host.pauseMillis > 0 ||
      (host.block !== null && host.block.endsInMillis > 0) ||
      host.budgets.some(
        (budget) =>
          (budget.renewsInMillis !== null && budget.renewsInMillis > 0) ||
          (budget.heldForMillis !== null && budget.heldForMillis > 0) ||
          (budget.allotment !== null &&
            budget.allotment.expiresInMillis !== null &&
            budget.allotment.expiresInMillis > 0),
      ),
  )
}

export function computeRemainingMs(serverMillis: number | null | undefined, elapsedMs: number): number {
  if (serverMillis === null || serverMillis === undefined || serverMillis <= 0) {
    return 0
  }
  return Math.max(0, serverMillis - Math.max(0, elapsedMs))
}

/**
 * Formats a short countdown with 0.1s precision below 10s so 3-second 429 pauses visibly tick down.
 */
export function formatCountdownPrecise(ms: number | null | undefined): string {
  if (ms === null || ms === undefined || ms <= 0) {
    return '0s'
  }
  if (ms < 10_000) {
    const tenths = Math.ceil(ms / 100) / 10
    return `${tenths.toFixed(1)}s`
  }
  return formatCountdownMs(ms)
}

export function formatSpacingMs(ms: number): string {
  if (ms <= 0) return '0 ms'
  if (ms < 1000) return `${ms} ms`
  const seconds = ms / 1000
  return Number.isInteger(seconds) ? `${seconds} s` : `${seconds.toFixed(2)} s`
}

export function formatAgeMs(ms: number | null | undefined): string {
  if (ms === null || ms === undefined) return '—'
  if (ms <= 0) return 'just now'
  if (ms < 1000) return `${Math.round(ms)} ms ago`
  return `${formatCountdownMs(ms)} ago`
}

export function mapClearBlockError(error: unknown): string {
  if (error instanceof DcApiError) {
    if (error.status === 409 || error.kind === 'conflict') {
      return 'No block or hold is active for this host'
    }
    if (error.status === 404 || error.kind === 'not-found') {
      return 'dc has no state for this host'
    }
    return error.message
  }
  if (error instanceof Error) {
    return error.message
  }
  return 'Could not clear the block for this host.'
}
