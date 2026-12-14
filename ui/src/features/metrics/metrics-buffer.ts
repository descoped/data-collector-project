import {
  computeCounterRate,
  computeHistogramQuantiles,
  getHistogram,
  getSamples,
  groupMetricByLabel,
  hasDcMetricsActivity,
  parsePrometheusText,
  sumMetric,
  type HistogramData,
} from './prometheus'

/**
 * Rolling in-memory browser time-series store for Prometheus /metrics scrapes (FR-30).
 * Keeps up to 10 minutes (max 300 samples at 2s polling) strictly in memory.
 */

export const METRICS_WINDOW_MS = 10 * 60 * 1000
export const METRICS_MAX_SAMPLES = 300

const REQUEST_DURATION_NAMES = ['dc_client_request_duration', 'dc_client_request_duration_seconds'] as const
const POSITION_DURATION_NAMES = [
  'dc_content_stream_pagination_entry_publish_position_duration',
  'dc_content_stream_pagination_entry_publish_position_duration_seconds',
] as const
const PAGE_DURATION_NAMES = [
  'dc_content_stream_pagination_page_publish_duration',
  'dc_content_stream_pagination_page_publish_duration_seconds',
] as const

export interface SpecWorkerBreakdown {
  specification: string
  started: number
  completed: number
  canceled: number
  failed: number
  otherFinished: number
}

export interface HostBudgetMetric {
  window: string
  units: number
  left: number
  spentTotal: number
}

export interface HostMetricSnapshot {
  host: string
  limit: number
  inFlight: number
  spacingSeconds: number
  pausesTotal: number
  blocksTotal: number
  cutsTotal: number
  retryRefusedTotal: number
  budgetWaitTotal: number
  budgetEndedTotal: number
  budgets: HostBudgetMetric[]
}

export interface MetricsPoint {
  timestampMs: number
  // Tasks
  tasksStartedTotal: number
  tasksFinishedTotal: number
  tasksStartedRate: number
  tasksFinishedRate: number
  // Requests
  requestsStartedTotal: number
  requestsCompletedTotal: number
  requestsFailureTotal: number
  requestsRetryTotal: number
  requestsStartedRate: number
  requestsCompletedRate: number
  requestsFailureRate: number
  requestsRetryRate: number
  requestDurationP50Ms: number | null
  requestDurationP95Ms: number | null
  requestDurationP99Ms: number | null
  // Pages & items
  pagesTotal: number
  itemsTotal: number
  pagesRate: number
  itemsRate: number
  // Content stream
  positionsPublishedTotal: number
  pagesPublishedTotal: number
  entriesBufferedTotal: number
  documentsBufferedTotal: number
  positionsPublishedRate: number
  pagesPublishedRate: number
  positionWriteP50Ms: number | null
  positionWriteP95Ms: number | null
  positionWriteP99Ms: number | null
  pageWriteP50Ms: number | null
  pageWriteP95Ms: number | null
  pageWriteP99Ms: number | null
  // Host gauges keyed by host
  hosts: Record<string, HostMetricSnapshot>
}

interface RawCounterSnapshot {
  timestampMs: number
  tasksStarted: number
  tasksFinished: number
  requestsStarted: number
  requestsCompleted: number
  requestsFailure: number
  requestsRetry: number
  pages: number
  items: number
  positionsPublished: number
  pagesPublished: number
  requestDuration: HistogramData
  positionWriteDuration: HistogramData
  pageWriteDuration: HistogramData
}

export interface MetricsBufferState {
  points: MetricsPoint[]
  hasActivity: boolean
  specBreakdown: SpecWorkerBreakdown[]
  statusCodeCounts: Record<string, number>
  hostNames: string[]
  latestHosts: Record<string, HostMetricSnapshot>
  lastRaw: RawCounterSnapshot | null
}

export function createEmptyMetricsBuffer(): MetricsBufferState {
  return {
    points: [],
    hasActivity: false,
    specBreakdown: [],
    statusCodeCounts: {},
    hostNames: [],
    latestHosts: {},
    lastRaw: null,
  }
}

function secondsToMs(seconds: number | null): number | null {
  if (seconds === null || !Number.isFinite(seconds)) return null
  return seconds * 1000
}

function extractSpecBreakdown(
  startedSamples: ReturnType<typeof getSamples>,
  finishedSamples: ReturnType<typeof getSamples>,
): SpecWorkerBreakdown[] {
  const bySpec = new Map<string, SpecWorkerBreakdown>()

  const getRow = (specification: string): SpecWorkerBreakdown => {
    let row = bySpec.get(specification)
    if (!row) {
      row = {
        specification: specification || '(unnamed)',
        started: 0,
        completed: 0,
        canceled: 0,
        failed: 0,
        otherFinished: 0,
      }
      bySpec.set(specification, row)
    }
    return row
  }

  for (const s of startedSamples) {
    if (!Number.isFinite(s.value)) continue
    getRow(s.labels.specification ?? '').started += s.value
  }

  for (const s of finishedSamples) {
    if (!Number.isFinite(s.value)) continue
    const row = getRow(s.labels.specification ?? '')
    const status = (s.labels.status ?? '').toUpperCase()
    if (status === 'COMPLETED') row.completed += s.value
    else if (status === 'CANCELED') row.canceled += s.value
    else if (status === 'FAILED') row.failed += s.value
    else row.otherFinished += s.value
  }

  return Array.from(bySpec.values()).sort((a, b) => a.specification.localeCompare(b.specification))
}

function extractHostMetrics(parsed: ReturnType<typeof parsePrometheusText>): Record<string, HostMetricSnapshot> {
  const hosts = new Map<string, HostMetricSnapshot>()
  const budgetsByHost = new Map<string, Map<string, HostBudgetMetric>>()

  const ensureHost = (host: string): HostMetricSnapshot => {
    let entry = hosts.get(host)
    if (!entry) {
      entry = {
        host,
        limit: 0,
        inFlight: 0,
        spacingSeconds: 0,
        pausesTotal: 0,
        blocksTotal: 0,
        cutsTotal: 0,
        retryRefusedTotal: 0,
        budgetWaitTotal: 0,
        budgetEndedTotal: 0,
        budgets: [],
      }
      hosts.set(host, entry)
    }
    return entry
  }

  const ensureBudget = (host: string, windowName: string): HostBudgetMetric => {
    ensureHost(host)
    let map = budgetsByHost.get(host)
    if (!map) {
      map = new Map()
      budgetsByHost.set(host, map)
    }
    let budget = map.get(windowName)
    if (!budget) {
      budget = { window: windowName, units: 0, left: 0, spentTotal: 0 }
      map.set(windowName, budget)
    }
    return budget
  }

  for (const s of getSamples(parsed, 'dc_host_limit')) {
    if (s.labels.host && Number.isFinite(s.value)) ensureHost(s.labels.host).limit = s.value
  }
  for (const s of getSamples(parsed, 'dc_host_in_flight')) {
    if (s.labels.host && Number.isFinite(s.value)) ensureHost(s.labels.host).inFlight = s.value
  }
  for (const s of getSamples(parsed, 'dc_host_spacing_seconds')) {
    if (s.labels.host && Number.isFinite(s.value)) ensureHost(s.labels.host).spacingSeconds = s.value
  }
  for (const s of getSamples(parsed, 'dc_host_pause_total')) {
    if (s.labels.host && Number.isFinite(s.value)) ensureHost(s.labels.host).pausesTotal += s.value
  }
  for (const s of getSamples(parsed, 'dc_host_block_total')) {
    if (s.labels.host && Number.isFinite(s.value)) ensureHost(s.labels.host).blocksTotal += s.value
  }
  for (const s of getSamples(parsed, 'dc_host_limit_cut_total')) {
    if (s.labels.host && Number.isFinite(s.value)) ensureHost(s.labels.host).cutsTotal += s.value
  }
  for (const s of getSamples(parsed, 'dc_host_retry_refused_total')) {
    if (s.labels.host && Number.isFinite(s.value)) ensureHost(s.labels.host).retryRefusedTotal += s.value
  }
  for (const s of getSamples(parsed, 'dc_host_budget_wait_total')) {
    if (s.labels.host && Number.isFinite(s.value)) ensureHost(s.labels.host).budgetWaitTotal += s.value
  }
  for (const s of getSamples(parsed, 'dc_host_budget_ended_total')) {
    if (s.labels.host && Number.isFinite(s.value)) ensureHost(s.labels.host).budgetEndedTotal += s.value
  }

  for (const s of getSamples(parsed, 'dc_host_budget_units')) {
    if (s.labels.host && s.labels.window && Number.isFinite(s.value)) {
      ensureBudget(s.labels.host, s.labels.window).units = s.value
    }
  }
  for (const s of getSamples(parsed, 'dc_host_budget_left')) {
    if (s.labels.host && s.labels.window && Number.isFinite(s.value)) {
      ensureBudget(s.labels.host, s.labels.window).left = s.value
    }
  }
  for (const s of getSamples(parsed, 'dc_host_units_spent_total')) {
    if (s.labels.host && s.labels.window && Number.isFinite(s.value)) {
      ensureBudget(s.labels.host, s.labels.window).spentTotal = s.value
    }
  }

  const result: Record<string, HostMetricSnapshot> = {}
  for (const [hostName, snapshot] of hosts.entries()) {
    const hostBudgets = budgetsByHost.get(hostName)
    snapshot.budgets = hostBudgets
      ? Array.from(hostBudgets.values()).sort((a, b) => a.window.localeCompare(b.window))
      : []
    result[hostName] = snapshot
  }
  return result
}

export function appendMetricsSample(
  state: MetricsBufferState,
  rawText: string,
  timestampMs: number = Date.now(),
): MetricsBufferState {
  const parsed = parsePrometheusText(rawText)
  const activity = state.hasActivity || hasDcMetricsActivity(parsed)

  const tasksStarted = sumMetric(parsed, 'dc_worker_started_total')
  const tasksFinished = sumMetric(parsed, 'dc_worker_finished_total')
  const requestsStarted = sumMetric(parsed, 'dc_client_request_started_total')
  const requestsCompleted = sumMetric(parsed, 'dc_client_request_completed_total')
  const requestsFailure = sumMetric(parsed, 'dc_client_request_failure_total')
  const requestsRetry = sumMetric(parsed, 'dc_client_request_retry_total')
  const pages = sumMetric(parsed, 'dc_pagination_page_total')
  const items = sumMetric(parsed, 'dc_parallel_entry_total')
  const positionsPublished = sumMetric(parsed, 'dc_content_stream_pagination_entry_publish_position_count_total')
  const pagesPublished = sumMetric(parsed, 'dc_content_stream_pagination_page_publish_count_total')
  const entriesBuffered = sumMetric(parsed, 'dc_content_stream_buffer_pagination_entry_count_total')
  const documentsBuffered = sumMetric(parsed, 'dc_content_stream_buffer_entry_document_count_total')

  const requestDuration = getHistogram(parsed, REQUEST_DURATION_NAMES)
  const positionWriteDuration = getHistogram(parsed, POSITION_DURATION_NAMES)
  const pageWriteDuration = getHistogram(parsed, PAGE_DURATION_NAMES)

  const prev = state.lastRaw
  const dtSeconds = prev ? (timestampMs - prev.timestampMs) / 1000 : 0

  const reqQuantiles = computeHistogramQuantiles(prev?.requestDuration ?? null, requestDuration)
  const posQuantiles = computeHistogramQuantiles(prev?.positionWriteDuration ?? null, positionWriteDuration)
  const pageQuantiles = computeHistogramQuantiles(prev?.pageWriteDuration ?? null, pageWriteDuration)

  const latestHosts = extractHostMetrics(parsed)

  const point: MetricsPoint = {
    timestampMs,
    tasksStartedTotal: tasksStarted,
    tasksFinishedTotal: tasksFinished,
    tasksStartedRate: prev ? computeCounterRate(prev.tasksStarted, tasksStarted, dtSeconds) : 0,
    tasksFinishedRate: prev ? computeCounterRate(prev.tasksFinished, tasksFinished, dtSeconds) : 0,
    requestsStartedTotal: requestsStarted,
    requestsCompletedTotal: requestsCompleted,
    requestsFailureTotal: requestsFailure,
    requestsRetryTotal: requestsRetry,
    requestsStartedRate: prev ? computeCounterRate(prev.requestsStarted, requestsStarted, dtSeconds) : 0,
    requestsCompletedRate: prev ? computeCounterRate(prev.requestsCompleted, requestsCompleted, dtSeconds) : 0,
    requestsFailureRate: prev ? computeCounterRate(prev.requestsFailure, requestsFailure, dtSeconds) : 0,
    requestsRetryRate: prev ? computeCounterRate(prev.requestsRetry, requestsRetry, dtSeconds) : 0,
    requestDurationP50Ms: secondsToMs(reqQuantiles.p50),
    requestDurationP95Ms: secondsToMs(reqQuantiles.p95),
    requestDurationP99Ms: secondsToMs(reqQuantiles.p99),
    pagesTotal: pages,
    itemsTotal: items,
    pagesRate: prev ? computeCounterRate(prev.pages, pages, dtSeconds) : 0,
    itemsRate: prev ? computeCounterRate(prev.items, items, dtSeconds) : 0,
    positionsPublishedTotal: positionsPublished,
    pagesPublishedTotal: pagesPublished,
    entriesBufferedTotal: entriesBuffered,
    documentsBufferedTotal: documentsBuffered,
    positionsPublishedRate: prev ? computeCounterRate(prev.positionsPublished, positionsPublished, dtSeconds) : 0,
    pagesPublishedRate: prev ? computeCounterRate(prev.pagesPublished, pagesPublished, dtSeconds) : 0,
    positionWriteP50Ms: secondsToMs(posQuantiles.p50),
    positionWriteP95Ms: secondsToMs(posQuantiles.p95),
    positionWriteP99Ms: secondsToMs(posQuantiles.p99),
    pageWriteP50Ms: secondsToMs(pageQuantiles.p50),
    pageWriteP95Ms: secondsToMs(pageQuantiles.p95),
    pageWriteP99Ms: secondsToMs(pageQuantiles.p99),
    hosts: latestHosts,
  }

  const cutoffMs = timestampMs - METRICS_WINDOW_MS
  const nextPoints = [...state.points, point]
    .filter((p) => p.timestampMs >= cutoffMs)
    .slice(-METRICS_MAX_SAMPLES)

  const specBreakdown = extractSpecBreakdown(
    getSamples(parsed, 'dc_worker_started_total'),
    getSamples(parsed, 'dc_worker_finished_total'),
  )
  const statusCodeCounts = groupMetricByLabel(parsed, 'dc_client_request_completed_total', 'statusCode')

  const hostNameSet = new Set<string>(state.hostNames)
  for (const h of Object.keys(latestHosts)) {
    hostNameSet.add(h)
  }

  return {
    points: nextPoints,
    hasActivity: activity,
    specBreakdown,
    statusCodeCounts,
    hostNames: Array.from(hostNameSet).sort((a, b) => a.localeCompare(b)),
    latestHosts,
    lastRaw: {
      timestampMs,
      tasksStarted,
      tasksFinished,
      requestsStarted,
      requestsCompleted,
      requestsFailure,
      requestsRetry,
      pages,
      items,
      positionsPublished,
      pagesPublished,
      requestDuration,
      positionWriteDuration,
      pageWriteDuration,
    },
  }
}
