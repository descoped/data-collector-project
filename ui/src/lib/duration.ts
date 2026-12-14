/**
 * Running duration and human-readable time formatting utilities (FR-03, FR-14).
 */

export function formatDurationMs(totalMs: number): string {
  const safeMs = Math.max(0, Math.floor(totalMs))
  const totalSeconds = Math.floor(safeMs / 1000)
  const days = Math.floor(totalSeconds / 86_400)
  const hours = Math.floor((totalSeconds % 86_400) / 3600)
  const minutes = Math.floor((totalSeconds % 3600) / 60)
  const seconds = totalSeconds % 60

  if (days > 0) {
    return `${days}d ${hours}h ${minutes}m`
  }
  if (hours > 0) {
    return `${hours}h ${minutes}m ${seconds}s`
  }
  if (minutes > 0) {
    return `${minutes}m ${seconds}s`
  }
  if (totalSeconds > 0) {
    return `${seconds}s`
  }
  return `${safeMs}ms`
}

export function computeRunningDuration(
  startedIso: string | null | undefined,
  nowMs: number = Date.now(),
): string {
  if (!startedIso) return '—'
  const startedMs = Date.parse(startedIso)
  if (Number.isNaN(startedMs)) return '—'
  return formatDurationMs(nowMs - startedMs)
}

export function formatCountdownMs(ms: number | null | undefined): string {
  if (ms === null || ms === undefined || ms <= 0) return '0s'
  if (ms < 1000) return `${Math.ceil(ms)}ms`
  const seconds = Math.ceil(ms / 1000)
  if (seconds < 60) return `${seconds}s`
  const minutes = Math.floor(seconds / 60)
  const remSeconds = seconds % 60
  if (minutes < 60) return remSeconds > 0 ? `${minutes}m ${remSeconds}s` : `${minutes}m`
  const hours = Math.floor(minutes / 60)
  const remMinutes = minutes % 60
  return remMinutes > 0 ? `${hours}h ${remMinutes}m` : `${hours}h`
}

export function formatTimestamp(iso: string | null | undefined, fallback = '—'): string {
  if (!iso) return fallback
  const ms = Date.parse(iso)
  if (Number.isNaN(ms)) return iso
  return new Date(ms).toLocaleTimeString([], {
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
    hour12: false,
  })
}
