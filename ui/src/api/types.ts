/**
 * Code-verified TypeScript types for the dc server REST API.
 * Every field matches data-collector-server/src/main/java.
 */

// ---------------------------------------------------------------------------
// Diagnostics & Specification Validation
// ---------------------------------------------------------------------------

export type DiagnosticSeverity = 'ERROR' | 'WARNING'

export interface DiagnosticRange {
  start: number
  end: number
}

export interface Diagnostic {
  severity: DiagnosticSeverity
  code: string
  address: string | null
  field: string | null
  range: DiagnosticRange | null
  line: number | null
  column: number | null
  message: string
}

export interface ValidateResponse {
  valid: boolean
  diagnostics: Diagnostic[]
}

// ---------------------------------------------------------------------------
// Tasks
// ---------------------------------------------------------------------------

export interface RunningTask {
  'task-id': string
  'specification-id': string
  description: string
}

export interface TaskSettingsParams {
  limit?: number
  'read-ahead'?: number
  debug?: boolean
  previous?: string
  parameters?: Record<string, string>
}

export interface StartTaskResult {
  taskId: string
}

// ---------------------------------------------------------------------------
// Dry Run
// ---------------------------------------------------------------------------

export interface DryRunResponseInput {
  status?: number
  headers?: Record<string, string | string[]>
  body?: string
  bodyBase64?: string
}

export interface DryRunRequestBody {
  specification: string
  response: DryRunResponseInput
  parameters?: Record<string, string | number | boolean>
  arguments?: Record<string, string | number | boolean | null>
}

export interface DryRunSentRequest {
  method: string
  url: string
  headers: Record<string, string[]>
  auth: string | null
  defaultHeaders: Record<string, string>
}

export interface DryRunStoredDocument {
  key: string
  resourceType: 'entry' | 'document' | 'record'
  contentType: string | null
  size: number
  sha256: string
  text: string | null
  state: Record<string, string | number | boolean | null>
}

export interface DryRunReportedCall {
  function: string
  arguments: Record<string, string | number | boolean | null>
  request: DryRunSentRequest | null
}

export interface DryRunItem {
  position: string | null
  stored: DryRunStoredDocument[]
  calls: DryRunReportedCall[]
}

export interface DryRunCrawledLink {
  url: string
  fate:
    | 'followed'
    | 'seen'
    | 'out-of-scope'
    | 'excepted'
    | 'too-deep'
    | 'nofollow'
    | 'cut'
    | 'not-a-url'
    | string
}

export interface DryRunCrawledEntry {
  url: string
  depth: number
  outcome: string
  status: number | null
  kind: string | null
  code: string | null
  noindex: boolean
  nofollow: boolean
  overridden: boolean
  links: number | null
  listed: DryRunCrawledLink[]
  robots: string | null
}

export interface DryRunHostLimitsPreview {
  host: string
  atOnce: number | null
  spacingMillis: number | null
  start: number | null
  busyWhen: number[]
  blockedWhen: number[]
  blockedUnderBytes: number | null
  cost: number | null
  state: HostLimitStatus | null
}

export interface DryRunResult {
  function: string
  request: DryRunSentRequest | null
  items: DryRunItem[]
  calls: DryRunReportedCall[]
  next: string | number | boolean | null
  endOfStream: boolean
  ends: boolean | null
  keptPage: string | null
  failure: string | null
  redirect: string | null
  crawl: DryRunCrawledEntry | null
  limits: DryRunHostLimitsPreview | null
  diagnostics: Diagnostic[]
}

// ---------------------------------------------------------------------------
// Host Limits (/limits)
// ---------------------------------------------------------------------------

export interface HostBlock {
  why: 'BLOCKED' | 'REFUSED' | string
  endsInMillis: number
  count: number
}

export interface BudgetAllotment {
  granted: number
  spent: number
  left: number
  renewedAgoMillis: number | null
  expiresInMillis: number | null
}

export interface BudgetStoreState {
  counted: number
  ended: number
  others: number
  othersGranted: number
  unallotted: number
}

export interface HostBudget {
  window: string
  fixed: boolean
  units: number
  spent: number
  left: number
  renewsInMillis: number | null
  sourceLeft: number | null
  heldForMillis: number | null
  allotment: BudgetAllotment | null
  store: BudgetStoreState | null
}

export interface HostLimitStatus {
  host: string
  limit: number
  inFlight: number
  waiting: number
  spacingMillis: number
  pauseMillis: number
  block: HostBlock | null
  tasks: number
  tasksEnded: number
  ceiling: number | null
  stored: boolean
  share: number | null
  instances: number
  fallback: boolean
  shared: boolean
  egress: string | null
  storeRead: boolean | null
  budgets: HostBudget[]
}

export interface LimitsListResponse {
  hosts: HostLimitStatus[]
}

// ---------------------------------------------------------------------------
// Health (/health)
// ---------------------------------------------------------------------------

export interface ApplicationHealth {
  status: string
  host: string
  port: number
  since: string
  now: string
  uptime: string
}

export interface WorkerRequestInfo {
  'http-connect-timeout'?: string | null
  'http-request-timeout'?: string | null
  'request-headers'?: Record<string, string[]>
  'request-count'?: number
  'avg-requests-per-second'?: number
  'last-request-duration-millis'?: number
  'avg-request-duration-millis'?: number
  'retry-on-failure-count'?: number
  'prefetch-threshold'?: number
  'prefetch-count'?: number
  'expected-count'?: number
  'completed-count'?: number
}

export interface WorkerContentStream {
  topic?: string
  'start-position'?: string | null
  'last-position'?: string | null
  'last-seen'?: string | null
  'page-document-count'?: number
  'avg-page-document-size-bytes'?: number
  'last-page-document-write-duration-millis'?: number
  'avg-page-document-write-duration-millis'?: number
  'page-entry-count'?: number
  'avg-page-entry-size-bytes'?: number
  'entry-document-count'?: number
  'avg-entry-document-size-bytes'?: number
  'published-position-count'?: number
  'last-published-position-write-duration-millis'?: number
  'avg-published-position-write-duration-millis'?: number
}

export interface WorkerResource {
  status: 'RUNNING' | 'COMPLETED' | 'CANCELED' | 'FAILED' | string
  'worker-id'?: string
  specificationId: string
  name: string
  started?: string
  ended?: string
  duration?: string
  'start-function'?: string
  'start-function-id'?: string
  security?: {
    'ssl-bundle-name'?: string | null
  }
  'request-info'?: WorkerRequestInfo
  'content-stream'?: WorkerContentStream
  'thread-pool'?: {
    'core-pool-size'?: number
    'maximum-pool-size'?: number
  }
  'failure-cause'?: string | null
  'thread-dump'?: string | null
}

export interface ServerModuleInfo {
  moduleName: string
  groupId: string
  artifactId: string
  version: string
}

export interface HostStateStoreHealth {
  store: string
  hosts: number
  failures: number
  shared: boolean
  reachable: boolean
  fallback: number
  egress: string
}

export interface HealthContextEntry {
  contextPath: string
  allowedMethods: string[]
  controller: string
}

export interface HealthRuntimeInfo {
  availableProcessors: number
  freeMemoryInMegaBytes: number
  maxMemoryInMegaBytes: number
  totalMemoryInMegaBytes: number
}

export interface HealthThreadEntry {
  name?: string
  id?: number
  state?: string
  daemon?: boolean
  priority?: number
  [key: string]: unknown
}

export interface HealthThreadInfo {
  'thread-group-count'?: number
  'thread-count'?: number
  threads?: Record<string, HealthThreadEntry[]>
}

export interface HealthReport {
  status: 'UP' | 'DOWN' | string
  application: ApplicationHealth
  'worker-history': WorkerResource[]
  modules?: ServerModuleInfo[]
  'host-limits'?: Array<Record<string, unknown>>
  'host-state-store'?: HostStateStoreHealth
  configuration?: Record<string, string>
  contexts?: HealthContextEntry[]
  runtime?: HealthRuntimeInfo
  'thread-info'?: HealthThreadInfo
  [key: string]: unknown
}

export interface ProbeStatus {
  ok: boolean
  statusCode: number
}

// ---------------------------------------------------------------------------
// Integrity Check (/check-integrity)
// ---------------------------------------------------------------------------

export type IntegrityCheckStatus = 'RUNNING' | 'CLOSED' | 'FAILED'

export interface IntegrityCheckJobStatus {
  topic: string
  status: IntegrityCheckStatus | string
}

export interface IntegrityCheckSummary {
  topic: string
  status: IntegrityCheckStatus | string
  started?: string
  ended?: string | null
  since?: string
  firstPosition?: string
  lastPosition?: string
  currentPosition?: string
  checkedPositions?: number
  averageCheckedPositionsPerSecond?: number
  duplicatePositions?: number
  affectedPositions?: number
}

export interface IntegrityDuplicateEntry {
  position: string
  duplicateCount: number
  ulid: string[]
}

export interface IntegrityCheckFullSummary extends IntegrityCheckSummary {
  duplicates: IntegrityDuplicateEntry[]
}

// ---------------------------------------------------------------------------
// Recovery (/recovery)
// ---------------------------------------------------------------------------

export type RecoveryStatus = 'RUNNING' | 'COMPLETED' | 'FAILED'

export interface RecoverySummary {
  status: RecoveryStatus | string
  started?: string
  ended?: string | null
  since?: string
  startPosition?: string | null
  currentPosition?: string | null
  lastPosition?: string | null
  indexDatabasePath?: string | null
  sourceTopic: string
  targetTopic: string
  bufferedPositions: number
  copiedPositions: number
  averageCopiedPositionsPerSecond: number
  postCheckFromTimestamp?: string | null
  postCheckStartPosition?: string | null
  postCheckLastPosition?: string | null
  postCheckCheckedPositions: number
}

// ---------------------------------------------------------------------------
// Optional / Future Backend Endpoints (clean 404 absent states)
// ---------------------------------------------------------------------------

export interface DraftReader {
  name: string
  title: string
}

/** The answer of POST /specifications/draft: the resources of a document, or the draft of the chosen ones. */
export interface DraftResponse {
  reader: string
  resources?: string[]
  text?: string
  /** What a person must settle before the draft runs. */
  warnings?: Diagnostic[]
  /** The check of the drafted text. */
  diagnostics?: Diagnostic[]
}

export interface FormatResponse {
  text: string | null
  diagnostics: Diagnostic[]
}

/** The request a probe sent, as dc shows it: a secret's value masked. */
export interface ProbeSentRequest {
  method: string
  url: string
  headers: Record<string, string[]>
}

/** What the source answered to the one request a probe sent. */
export interface ProbeAnswer {
  status: number
  /** The URL the answer is from, at the end of its redirects. */
  finalUrl: string | null
  redirects: number
  headers: Record<string, string[]>
  contentType: string | null
  /** The size of the whole body. */
  bytes: number
  /** Whether the body here is cut to the most a probe gives back. */
  truncated: boolean
  /** The body as text, or null when it is not text. */
  body: string | null
  /** The body in base64 when it is not text, or null. */
  bodyBase64: string | null
}

/** The answer of POST /specifications/probe: the request dc sent for a function, and what came back. */
export interface ProbeResult {
  function: string
  request: ProbeSentRequest | null
  response: ProbeAnswer | null
  failure: string | null
  diagnostics: Diagnostic[]
}

/** A specification the server stores, as the list gives it. */
export interface StoredSpecification {
  name: string
  bytes: number
  modified: string
  etag: string
}

export interface StoredSpecificationText extends StoredSpecification {
  text: string
}

export interface TopicContent {
  key: string
  type: string | null
  bytes: number
}

export interface TopicMessage {
  id: string
  position: string
  timestamp: string
  contents: TopicContent[]
}

export interface TopicMessagesPage {
  topic: string
  messages: TopicMessage[]
  end: boolean
  last: { id: string; position: string; timestamp: string } | null
  encrypted: boolean
}

// ---------------------------------------------------------------------------
// API Error Types
// ---------------------------------------------------------------------------

export type DcApiErrorKind =
  | 'unauthorized'
  | 'cors'
  | 'network'
  | 'origin-refused'
  | 'payload-too-large'
  | 'conflict'
  | 'not-found'
  | 'forbidden'
  | 'changed'
  | 'diagnostics'
  | 'bad-request'
  | 'server'

export class DcApiError extends Error {
  readonly kind: DcApiErrorKind
  readonly status: number
  readonly serverMessage: string | null
  readonly diagnostics: Diagnostic[]
  readonly data: unknown

  constructor(options: {
    kind: DcApiErrorKind
    status: number
    message: string
    serverMessage?: string | null
    diagnostics?: Diagnostic[]
    data?: unknown
  }) {
    super(options.message)
    this.name = 'DcApiError'
    this.kind = options.kind
    this.status = options.status
    this.serverMessage = options.serverMessage ?? null
    this.diagnostics = options.diagnostics ?? []
    this.data = options.data
  }
}

/** A value as `POST /specifications/outline` gives it: its type, and its text as the specification has it. */
export interface OutlineValue {
  type: 'string' | 'integer' | 'boolean' | 'template' | 'setting' | 'secret' | 'call' | 'request' | null
  default: string | number | boolean | null
}

export interface OutlineResponse {
  /** Whether the whole text was read; otherwise the outline is of the part that could be read. */
  complete: boolean
  id: string | null
  name: string | null
  topic: string | null
  uses: { feature: string; version: string }[]
  parameters: (OutlineValue & { name: string; line: number })[]
  functions: {
    id: string
    kind: 'get' | 'post' | 'put' | 'delete' | 'feed' | 'crawl' | 'journey' | 'connector'
    connector: string | null
    parameters: string[]
    paging: (OutlineValue & { name: string }) | null
    carries: boolean
    'items-file': boolean
    process: boolean
    line: number
  }[]
}
