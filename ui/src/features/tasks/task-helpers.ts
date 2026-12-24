import type { HealthReport, RunningTask, WorkerResource } from '@/api/types'
import type { StatusTone } from '@/components/shared/StatusBadge'
import { computeRunningDuration, formatDurationMs } from '@/lib/duration'

export interface JoinedRunningTask {
  taskId: string
  specificationId: string
  name: string
  description: string
  status: string
  started?: string
  worker?: WorkerResource
}

export interface ResolvedTask {
  source: 'running' | 'history'
  taskId: string
  specificationId: string
  name: string
  description?: string
  status: string
  worker?: WorkerResource
}

export function getTaskStatusTone(status: string | undefined): StatusTone {
  switch (status) {
    case 'RUNNING':
      return 'running'
    case 'COMPLETED':
      return 'success'
    case 'CANCELED':
      return 'warning'
    case 'FAILED':
      return 'danger'
    default:
      return 'neutral'
  }
}

/** The running tasks of the health report: its members `worker-<task-id>`. */
export function extractHealthWorkers(health: Record<string, unknown> | null | undefined): Record<string, WorkerResource> {
  const result: Record<string, WorkerResource> = {}
  if (!health) return result
  for (const [key, value] of Object.entries(health)) {
    if (key.startsWith('worker-') && key !== 'worker-history' && value && typeof value === 'object') {
      const worker = value as WorkerResource
      const id = worker['worker-id'] || key.slice('worker-'.length)
      result[id] = worker
    }
  }
  return result
}

export function joinRunningTasks(
  tasks: RunningTask[] | undefined,
  health: HealthReport | undefined,
): JoinedRunningTask[] {
  const healthWorkers = extractHealthWorkers(health)
  const list = tasks ?? []
  return list.map((task) => {
    const taskId = task['task-id']
    const worker = healthWorkers[taskId]
    return {
      taskId,
      specificationId: task['specification-id'] || worker?.specificationId || '—',
      name: worker?.name || task.description || task['specification-id'] || 'Unnamed task',
      description: task.description || '',
      status: worker?.status || 'RUNNING',
      started: worker?.started,
      worker,
    }
  })
}

export function findTaskById(
  taskId: string,
  tasks: RunningTask[] | undefined,
  health: HealthReport | undefined,
): ResolvedTask | null {
  const healthWorkers = extractHealthWorkers(health)
  const runningEntry = (tasks ?? []).find((t) => t['task-id'] === taskId)
  const activeWorker = healthWorkers[taskId]

  if (runningEntry || activeWorker) {
    return {
      source: 'running',
      taskId,
      specificationId: runningEntry?.['specification-id'] || activeWorker?.specificationId || '—',
      name: activeWorker?.name || runningEntry?.description || activeWorker?.specificationId || 'Running task',
      description: runningEntry?.description,
      status: activeWorker?.status || 'RUNNING',
      worker: activeWorker,
    }
  }

  const history = health?.['worker-history'] ?? []
  const historyMatch = history.find((w) => w['worker-id'] === taskId)
  if (historyMatch) {
    return {
      source: 'history',
      taskId: historyMatch['worker-id'] ?? taskId,
      specificationId: historyMatch.specificationId || '—',
      name: historyMatch.name || historyMatch.specificationId || 'Ended task',
      status: historyMatch.status || 'COMPLETED',
      worker: historyMatch,
    }
  }

  return null
}

/**
 * Computes live running duration from ISO `started` timestamp for running tasks (FR-03),
 * and elapsed duration from `started`/`ended` (falling back to server `duration` text) for ended tasks.
 */
export function computeTaskDuration(
  worker: Pick<WorkerResource, 'status' | 'started' | 'ended' | 'duration'> | undefined,
  nowMs: number,
  isRunning: boolean,
): string {
  if (!worker) return '—'
  if (isRunning || (worker.status === 'RUNNING' && !worker.ended)) {
    if (worker.started) {
      return computeRunningDuration(worker.started, nowMs)
    }
    return worker.duration ?? '—'
  }
  if (worker.started && worker.ended) {
    const startMs = Date.parse(worker.started)
    const endMs = Date.parse(worker.ended)
    if (!Number.isNaN(startMs) && !Number.isNaN(endMs) && endMs >= startMs) {
      return formatDurationMs(endMs - startMs)
    }
  }
  return worker.duration ?? '—'
}

/**
 * Converts a worker's thread-dump (which dc emits as a JSON object from HealthThreadsResource,
 * or which may be a plain string) strictly to plain text for CodeBlock rendering (FR-06, FR-47).
 */
export function formatThreadDump(raw: unknown): string | null {
  if (raw === null || raw === undefined) return null
  if (typeof raw === 'string') {
    const trimmed = raw.trim()
    return trimmed.length > 0 ? raw : null
  }
  if (typeof raw === 'object') {
    try {
      return JSON.stringify(raw, null, 2)
    } catch {
      return String(raw)
    }
  }
  return String(raw)
}

export function formatCount(value: number | null | undefined): string {
  if (value === null || value === undefined || Number.isNaN(value)) return '—'
  return value.toLocaleString()
}

export function formatRate(value: number | null | undefined): string {
  if (value === null || value === undefined || Number.isNaN(value)) return '—'
  return `${value.toFixed(2)} req/s`
}

export function formatMillis(value: number | null | undefined): string {
  if (value === null || value === undefined || Number.isNaN(value)) return '—'
  return `${value.toLocaleString()} ms`
}

export function formatBytes(bytes: number | null | undefined): string {
  if (bytes === null || bytes === undefined || Number.isNaN(bytes)) return '—'
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 * 1024) return `${(bytes / 1024).toFixed(1)} KiB`
  return `${(bytes / (1024 * 1024)).toFixed(2)} MiB`
}
