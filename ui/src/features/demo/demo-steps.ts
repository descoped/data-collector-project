import { ACME_GALLERY, type AcmeGalleryEntry } from '@/generated/acme-gallery'
import { extractHealthWorkers, mergeIntegrityCheckRows } from '@/api/server-workarounds'
import type {
  HealthReport,
  HostLimitStatus,
  IntegrityCheckJobStatus,
  ProbeStatus,
  RunningTask,
  WorkerResource,
} from '@/api/types'
import { sessionStore, type EditorDraftState } from '@/lib/session-store'

export type DemoStepId =
  | 'connect'
  | 'open-acme-orders'
  | 'planted-mistake'
  | 'fix-and-reference'
  | 'dry-run'
  | 'run-with-limit'
  | 'watch-metrics'
  | 'stop-and-resume'
  | 'limits-and-block'
  | 'integrity-and-server'

export interface DemoStepSpecAction {
  specId: string
  label: string
  plantMistake?: boolean
}

export interface DemoStepLinkAction {
  to: '/' | '/tasks' | '/editor' | '/language' | '/hosts' | '/metrics' | '/topics' | '/server'
  label: string
}

export interface DemoStepDefinition {
  number: number
  id: DemoStepId
  title: string
  frRefs: string
  description: string
  specActions?: DemoStepSpecAction[]
  links: DemoStepLinkAction[]
}

export const DEMO_STEPS: DemoStepDefinition[] = [
  {
    number: 1,
    id: 'connect',
    title: 'Connect & verify server UP',
    frRefs: 'FR-01, FR-02',
    description:
      'Confirm that dc is connected and reports UP, alive, and ready on Overview before starting the walkthrough.',
    links: [{ to: '/', label: 'Open Overview' }],
  },
  {
    number: 2,
    id: 'open-acme-orders',
    title: 'Open acme-orders from gallery',
    frRefs: 'FR-13, FR-17',
    description:
      'Load the bundled acme-orders specification into the Editor to inspect its syntax highlighting and paired saved answers.',
    specActions: [{ specId: 'acme-orders', label: 'Load acme-orders in editor' }],
    links: [{ to: '/editor', label: 'Open Editor' }],
  },
  {
    number: 3,
    id: 'planted-mistake',
    title: 'Check a planted mistake & jump to line',
    frRefs: 'FR-07, FR-18, FR-19',
    description:
      'Load acme-orders without its uses line so live validation underlines spec.missing-uses, then click the diagnostic to jump straight to its line.',
    specActions: [{ specId: 'acme-orders', label: 'Load planted mistake in editor', plantMistake: true }],
    links: [{ to: '/editor', label: 'Open Editor' }],
  },
  {
    number: 4,
    id: 'fix-and-reference',
    title: 'Fix it & browse language reference',
    frRefs: 'FR-07, FR-20',
    description:
      'Restore uses api 1, jq 1 so the check turns Valid, then open the Language reference to browse the server’s installed features, words, and codes.',
    specActions: [{ specId: 'acme-orders', label: 'Restore valid acme-orders' }],
    links: [{ to: '/language', label: 'Open Language reference' }],
  },
  {
    number: 5,
    id: 'dry-run',
    title: 'Try one page with saved answer (Dry run)',
    frRefs: 'FR-11, FR-12',
    description:
      'Run a dry run against a bundled Acme saved answer (api/orders/1.json) to inspect the request, extracted items, stored parts, and next paging value.',
    specActions: [{ specId: 'acme-orders-page', label: 'Load acme-orders-page in editor' }],
    links: [{ to: '/editor', label: 'Open Editor' }],
  },
  {
    number: 6,
    id: 'run-with-limit',
    title: 'Run acme-orders with a limit',
    frRefs: 'FR-08, FR-09',
    description:
      'Start acme-orders from the Editor with a limit (for example 5). Even when it finishes in under a second, dc finds the task in running tasks or history.',
    specActions: [{ specId: 'acme-orders', label: 'Load acme-orders in editor' }],
    links: [{ to: '/tasks', label: 'View Tasks' }],
  },
  {
    number: 7,
    id: 'watch-metrics',
    title: 'Watch counts, positions & metrics',
    frRefs: 'FR-03, FR-04, FR-30',
    description:
      'Open a task detail screen and the Metrics view to watch request counts, rates, published positions, and rolling charts move.',
    links: [
      { to: '/tasks', label: 'View Tasks' },
      { to: '/metrics', label: 'Open Metrics' },
    ],
  },
  {
    number: 8,
    id: 'stop-and-resume',
    title: 'Stop acme-slow & press "Run again" with no repeated position',
    frRefs: 'FR-05, FR-06, FR-27',
    description:
      'Start acme-slow (two pages per minute), stop it so it appears as CANCELED in History, then press "Run again" to resume cleanly with zero repeated positions.',
    specActions: [{ specId: 'acme-slow', label: 'Load acme-slow in editor' }],
    links: [{ to: '/tasks', label: 'View Tasks' }],
  },
  {
    number: 9,
    id: 'limits-and-block',
    title: 'Run acme-orders-limits & acme-reports (429 pause, 451 block) & clear block on Hosts',
    frRefs: 'FR-14, FR-15, FR-28',
    description:
      'Run acme-orders-limits to watch caps and budgets on Hosts, then run acme-reports to see the 429 pause and 451 block, and clear the block on Hosts.',
    specActions: [
      { specId: 'acme-orders-limits', label: 'Load acme-orders-limits' },
      { specId: 'acme-reports', label: 'Load acme-reports' },
    ],
    links: [{ to: '/hosts', label: 'Open Hosts' }],
  },
  {
    number: 10,
    id: 'integrity-and-server',
    title: 'Run integrity check (no duplicates) & inspect Server health/store/modules with zero secrets',
    frRefs: 'FR-16, FR-29, FR-45',
    description:
      'Check acme-orders or acme-orders-from on Topics to verify zero duplicate positions, then inspect Server health, host-state store, modules, and masked configuration.',
    links: [
      { to: '/topics', label: 'Open Topics' },
      { to: '/server', label: 'Open Server' },
    ],
  },
]

export function findAcmeEntry(specId: string): AcmeGalleryEntry | undefined {
  return ACME_GALLERY.find((entry) => entry.id === specId)
}

export function createPlantedMistakeText(sourceText: string): string {
  const withoutUses = sourceText.replace(/^\s*uses\s+[^\n]*\n/m, '')
  if (withoutUses !== sourceText) {
    return withoutUses
  }
  return `// Planted mistake: removed uses line\n${sourceText}`
}

export function loadAcmeSpecInEditor(specId: string, options?: { plantMistake?: boolean }): boolean {
  const entry = findAcmeEntry(specId)
  if (!entry) return false
  const text = options?.plantMistake ? createPlantedMistakeText(entry.text) : entry.text
  const label = options?.plantMistake ? `${entry.id} (planted mistake)` : entry.id
  sessionStore.loadIntoEditor({
    text,
    label,
    resumeNotice: null,
    settings: {},
    defaultFunction: entry.defaultFunction,
    defaultArguments: entry.defaultArguments,
    savedAnswers: entry.savedAnswers,
  })
  return true
}

export interface DemoEvaluationInput {
  health: HealthReport | undefined
  alive: ProbeStatus | undefined
  ready: ProbeStatus | undefined
  tasks: RunningTask[]
  limits: HostLimitStatus[]
  integrityChecks: IntegrityCheckJobStatus[]
  editorDraft: EditorDraftState
  hasRecordedOrdersRun: boolean
  manualDone: ReadonlySet<DemoStepId>
}

export interface DemoStepEvaluation {
  id: DemoStepId
  status: 'done' | 'in-progress' | 'pending'
  source: 'auto' | 'manual' | 'none'
  detail: string
}

function collectAllWorkers(health: HealthReport | undefined): WorkerResource[] {
  if (!health) return []
  const history = Array.isArray(health['worker-history']) ? health['worker-history'] : []
  const running = Object.values(extractHealthWorkers(health))
  return [...running, ...history]
}

export function evaluateDemoSteps(input: DemoEvaluationInput): Record<DemoStepId, DemoStepEvaluation> {
  const {
    health,
    alive,
    ready,
    tasks,
    limits,
    integrityChecks,
    editorDraft,
    hasRecordedOrdersRun,
    manualDone,
  } = input

  const allWorkers = collectAllWorkers(health)
  const history = Array.isArray(health?.['worker-history']) ? health['worker-history'] : []
  const mergedChecks = mergeIntegrityCheckRows(integrityChecks)

  const hasSpecActivity = (specId: string): boolean =>
    tasks.some((t) => t['specification-id'] === specId) ||
    allWorkers.some((w) => w.specificationId === specId)

  const wrap = (
    id: DemoStepId,
    auto: { done: boolean; inProgress?: boolean; detail: string },
  ): DemoStepEvaluation => {
    if (auto.done) {
      return { id, status: 'done', source: 'auto', detail: auto.detail }
    }
    if (manualDone.has(id)) {
      return { id, status: 'done', source: 'manual', detail: 'Marked done for this session.' }
    }
    if (auto.inProgress) {
      return { id, status: 'in-progress', source: 'auto', detail: auto.detail }
    }
    return { id, status: 'pending', source: 'none', detail: auto.detail }
  }

  // Step 1: Connect & server UP
  const serverUp = health?.status === 'UP'
  const probesOk = (alive?.ok ?? false) && (ready?.ok ?? false)
  const step1 = wrap('connect', {
    done: Boolean(serverUp && probesOk),
    inProgress: Boolean(serverUp && !probesOk),
    detail: serverUp
      ? probesOk
        ? 'Server is UP, alive, and ready.'
        : 'Server is UP; waiting for alive and ready probes.'
      : 'Waiting for server health to report UP.',
  })

  // Step 2: Open acme-orders
  const ordersLoaded =
    editorDraft.label.startsWith('acme-orders') ||
    editorDraft.text.includes('specification AcmeOrders ') ||
    hasSpecActivity('AcmeOrders')
  const step2 = wrap('open-acme-orders', {
    done: ordersLoaded,
    detail: ordersLoaded ? 'acme-orders has been loaded.' : 'Load acme-orders into the Editor.',
  })

  // Step 3: Planted mistake
  const mistakeLoaded =
    editorDraft.label.includes('planted mistake') ||
    (editorDraft.text.includes('specification AcmeOrders ') && !/^\s*uses\s+/m.test(editorDraft.text))
  const step3 = wrap('planted-mistake', {
    done: false,
    inProgress: mistakeLoaded,
    detail: mistakeLoaded
      ? 'Planted mistake loaded in Editor. Click a diagnostic to jump to its line, then mark done.'
      : 'Load the planted mistake in Editor, inspect the diagnostic, and mark done.',
  })

  // Step 4: Fix & browse reference
  const step4 = wrap('fix-and-reference', {
    done: false,
    detail: 'Restore uses api 1, jq 1, check Valid, browse Language reference, and mark done.',
  })

  // Step 5: Dry run
  const dryRunReady =
    editorDraft.label.includes('acme-orders-page') || editorDraft.savedAnswers.length > 0
  const step5 = wrap('dry-run', {
    done: false,
    inProgress: dryRunReady,
    detail: dryRunReady
      ? 'Saved answer ready in Editor. Run Dry run to inspect items and stored parts, then mark done.'
      : 'Load acme-orders-page in Editor, run Dry run, and mark done.',
  })

  // Step 6: Run acme-orders with a limit
  const ranOrders = hasSpecActivity('AcmeOrders') || hasRecordedOrdersRun
  const step6 = wrap('run-with-limit', {
    done: ranOrders,
    detail: ranOrders
      ? 'AcmeOrders task detected in running tasks or history.'
      : 'Start acme-orders from Editor with a limit.',
  })

  // Step 7: Watch counts, positions & metrics
  const sawActivityMetrics = allWorkers.some(
    (w) =>
      (w['request-info']?.['request-count'] ?? 0) > 0 ||
      (w['content-stream']?.['published-position-count'] ?? 0) > 0,
  )
  const step7 = wrap('watch-metrics', {
    done: sawActivityMetrics,
    detail: sawActivityMetrics
      ? 'Request counts and published positions recorded on dc.'
      : 'Run a task and watch counts and charts on Tasks and Metrics.',
  })

  // Step 8: Stop acme-slow & Run again
  const slowCanceled = history.some(
    (w) => w.specificationId === 'AcmeOrdersFrom' && w.status === 'CANCELED',
  )
  const slowResumed =
    tasks.some((t) => t['specification-id'] === 'AcmeOrdersFrom') ||
    allWorkers.some(
      (w) =>
        w.specificationId === 'AcmeOrdersFrom' &&
        (w.status === 'COMPLETED' || w.status === 'RUNNING'),
    )
  const step8 = wrap('stop-and-resume', {
    done: slowCanceled && slowResumed,
    inProgress: slowCanceled || slowResumed,
    detail:
      slowCanceled && slowResumed
        ? 'Canceled acme-slow run and resumed run both detected.'
        : slowCanceled
          ? 'Canceled acme-slow run seen. Press "Run again" in Tasks to resume.'
          : slowResumed
            ? 'acme-slow is running or finished. Stop a running run, then press "Run again".'
            : 'Start acme-slow, stop it on Tasks, then press "Run again".',
  })

  // Step 9: Run acme-orders-limits & acme-reports, clear 451 block
  const ranLimits = hasSpecActivity('AcmeOrdersLimits')
  const ranReports = hasSpecActivity('AcmeReports')
  const activeBlock = limits.some((h) => h.block !== null)
  const activePause = limits.some((h) => h.pauseMillis > 0)
  const step9 = wrap('limits-and-block', {
    done: ranLimits && ranReports && !activeBlock,
    inProgress: ranLimits || ranReports || activeBlock || activePause,
    detail:
      ranLimits && ranReports && !activeBlock
        ? 'Both limit specs ran and no host block remains active.'
        : activeBlock
          ? 'A 451 host block is active. Clear the block on Hosts to finish this step.'
          : ranLimits || ranReports
            ? 'Run both acme-orders-limits and acme-reports, then clear the 451 block on Hosts.'
            : 'Run acme-orders-limits and acme-reports and watch Hosts.',
  })

  // Step 10: Run integrity check & inspect Server
  const closedCheck = mergedChecks.some((c) => c.status === 'CLOSED')
  const runningCheck = mergedChecks.some((c) => c.status === 'RUNNING')
  const hasModules = Array.isArray(health?.modules) && health.modules.length > 0
  const step10 = wrap('integrity-and-server', {
    done: closedCheck && (hasModules || health !== undefined),
    inProgress: runningCheck,
    detail: closedCheck
      ? 'Completed integrity check and server health metadata detected.'
      : runningCheck
        ? 'Integrity check is running on Topics.'
        : 'Run an integrity check on Topics and inspect Server health and modules.',
  })

  return {
    connect: step1,
    'open-acme-orders': step2,
    'planted-mistake': step3,
    'fix-and-reference': step4,
    'dry-run': step5,
    'run-with-limit': step6,
    'watch-metrics': step7,
    'stop-and-resume': step8,
    'limits-and-block': step9,
    'integrity-and-server': step10,
  }
}

/**
 * Strictly in-memory session checkoff state for manual walkthrough steps.
 * Never persists to localStorage or sessionStorage.
 */
class DemoProgressStore {
  private manualDone = new Set<DemoStepId>()
  private listeners = new Set<() => void>()

  subscribe(listener: () => void): () => void {
    this.listeners.add(listener)
    return () => {
      this.listeners.delete(listener)
    }
  }

  private emit(): void {
    for (const listener of this.listeners) {
      listener()
    }
  }

  getManualDone(): ReadonlySet<DemoStepId> {
    return this.manualDone
  }

  toggle(id: DemoStepId): void {
    const next = new Set(this.manualDone)
    if (next.has(id)) {
      next.delete(id)
    } else {
      next.add(id)
    }
    this.manualDone = next
    this.emit()
  }

  reset(): void {
    this.manualDone = new Set()
    this.emit()
  }
}

export const demoProgressStore = new DemoProgressStore()
