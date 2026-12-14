import type {
  IntegrityCheckJobStatus,
  IntegrityCheckSummary,
  RunningTask,
  WorkerResource,
} from './types'

/**
 * Isolated workarounds for listed dc server defects.
 *
 * Every temporary workaround lives strictly in this module so each can be
 * deleted cleanly once the corresponding Java fix lands in data-collector-server.
 */

const UUID_REGEX = /^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$/i
const EPOCH_SENTINEL = '1970-01-01T00:00:00Z'
const TOPIC_NAME_REGEX = /^[A-Za-z0-9][A-Za-z0-9_.-]{0,199}$/

/**
 * Workaround 1 (FR-05):
 * DELETE /tasks/{id} returns 500 when id is not a valid UUID.
 * Refuse non-UUID task ids client-side before sending the request.
 */
export function isValidTaskUuid(id: string): boolean {
  return UUID_REGEX.test(id.trim())
}

export function assertValidTaskUuid(id: string): string {
  const trimmed = id.trim()
  if (!isValidTaskUuid(trimmed)) {
    throw new Error('The task id is not a valid UUID.')
  }
  return trimmed
}

/**
 * Workaround 2 (FR-31):
 * GET /check-integrity returns a running topic twice (once RUNNING, once CLOSED from its LMDB dir).
 * Deduplicate by topic, preferring RUNNING over CLOSED/FAILED.
 */
export function mergeIntegrityCheckRows(rows: IntegrityCheckJobStatus[]): IntegrityCheckJobStatus[] {
  const byTopic = new Map<string, IntegrityCheckJobStatus>()
  const priority = (status: string): number => {
    if (status === 'RUNNING') return 3
    if (status === 'FAILED') return 2
    return 1
  }

  for (const row of rows) {
    const existing = byTopic.get(row.topic)
    if (!existing || priority(row.status) > priority(existing.status)) {
      byTopic.set(row.topic, row)
    }
  }

  return Array.from(byTopic.values()).sort((a, b) => a.topic.localeCompare(b.topic))
}

/**
 * Workaround 3 (FR-16, FR-31):
 * Integrity check and recovery summaries emit "1970-01-01T00:00:00Z" while running or unrun.
 * Normalize the epoch sentinel to null so the UI renders "Not ended" / "Not run".
 */
export function normalizeEpochSentinel(iso: string | null | undefined): string | null {
  if (!iso) return null
  if (iso === EPOCH_SENTINEL) return null
  const parsed = Date.parse(iso)
  if (!Number.isNaN(parsed) && parsed === 0) {
    return null
  }
  return iso
}

/**
 * Workaround 4 (FR-16):
 * IntegrityCheckController routes any GET /check-integrity/... path ending in "full"
 * to getFullJobSummary (400), so a topic whose name ends in "full" cannot have its summary read.
 */
export function isUnreadableTopicEndingInFull(topic: string): boolean {
  return topic.endsWith('full')
}

export function isValidTopicName(topic: string): boolean {
  return TOPIC_NAME_REGEX.test(topic)
}

/**
 * Workaround 5 (FR-16):
 * Never call GET /check-integrity/{topic}/full while status is RUNNING
 * (historically returned 500; newer builds return 404 before reportPath is written).
 */
export function canFetchFullDuplicates(summary: Pick<IntegrityCheckSummary, 'status'> | null | undefined): boolean {
  if (!summary) return false
  return summary.status !== 'RUNNING'
}

/**
 * Workaround 6 (FR-09):
 * PUT /tasks returns 201 with an empty body and no task id.
 * Locate the newly started task by comparing current running tasks against beforeIds,
 * or by matching worker-history (for fast completions such as acme-orders or immediate FAILED starts).
 */
export type FoundStartedTask =
  | {
      location: 'running'
      taskId: string
      specificationId: string
      description: string
    }
  | {
      location: 'history'
      taskId: string | null
      worker: WorkerResource
    }

export function findStartedTask(params: {
  beforeIds: ReadonlySet<string>
  specId: string | null
  startedAfterMs: number
  tasks: RunningTask[]
  history: WorkerResource[]
  returnedTaskId?: string | null
}): FoundStartedTask | null {
  const { beforeIds, specId, startedAfterMs, tasks, history, returnedTaskId } = params

  // If the server already returned a task id (backend item 1), match it directly first.
  if (returnedTaskId) {
    const runningMatch = tasks.find((t) => t['task-id'] === returnedTaskId)
    if (runningMatch) {
      return {
        location: 'running',
        taskId: runningMatch['task-id'],
        specificationId: runningMatch['specification-id'],
        description: runningMatch.description,
      }
    }
    const historyMatch = history.find((w) => w['worker-id'] === returnedTaskId)
    if (historyMatch) {
      return {
        location: 'history',
        taskId: historyMatch['worker-id'] ?? returnedTaskId,
        worker: historyMatch,
      }
    }
  }

  // 1. Check for a newly running task not present before PUT /tasks.
  const newRunning = tasks.filter((t) => !beforeIds.has(t['task-id']))
  if (newRunning.length > 0) {
    const matched = (specId ? newRunning.find((t) => t['specification-id'] === specId) : null) ?? newRunning[0]!
    return {
      location: 'running',
      taskId: matched['task-id'],
      specificationId: matched['specification-id'],
      description: matched.description,
    }
  }

  // 2. Check worker-history for a fast-completing or immediately failed task started after the request.
  // Allow 2 seconds of clock skew between browser and server.
  const thresholdMs = startedAfterMs - 2_000
  const historyMatch = history.find((worker) => {
    if (specId && worker.specificationId !== specId) {
      return false
    }
    if (worker['worker-id'] && beforeIds.has(worker['worker-id'])) {
      return false
    }
    if (!worker.started) {
      return false
    }
    const startedMs = Date.parse(worker.started)
    return !Number.isNaN(startedMs) && startedMs >= thresholdMs
  })

  if (historyMatch) {
    return {
      location: 'history',
      taskId: historyMatch['worker-id'] ?? null,
      worker: historyMatch,
    }
  }

  return null
}

/**
 * Helper to extract running WorkerResource entries from GET /health dynamic `worker-<uuid>` keys.
 */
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
