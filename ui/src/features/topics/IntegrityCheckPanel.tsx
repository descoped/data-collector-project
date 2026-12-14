import * as React from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { ArrowRight, Eye, Play, RefreshCw, Square } from 'lucide-react'
import { startIntegrityCheck, stopIntegrityCheck } from '@/api/endpoints/integrity'
import {
  integrityFullQueryOptions,
  integrityListQueryOptions,
  integritySummaryQueryOptions,
  POLL_MS,
  queryKeys,
} from '@/api/queries'
import {
  canFetchFullDuplicates,
  isUnreadableTopicEndingInFull,
  isValidTopicName,
  mergeIntegrityCheckRows,
  normalizeEpochSentinel,
} from '@/api/server-workarounds'
import { DcApiError, type IntegrityCheckSummary } from '@/api/types'
import { ConfirmDialog } from '@/components/shared/ConfirmDialog'
import { StatePanel } from '@/components/shared/StatePanel'
import { StatusBadge, type StatusTone } from '@/components/shared/StatusBadge'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { cn } from '@/lib/cn'
import { formatTimestamp } from '@/lib/duration'
import { DuplicatesTable } from './DuplicatesTable'

export interface IntegrityCheckPanelProps {
  selectedTopic: string | null
  onSelectTopic: (topic: string) => void
  onOpenRecovery: (topic: string) => void
}

function statusToTone(status: string): StatusTone {
  if (status === 'RUNNING') return 'running'
  if (status === 'CLOSED') return 'success'
  if (status === 'FAILED') return 'danger'
  return 'neutral'
}

function formatNumber(value: number | undefined | null): string {
  if (value === undefined || value === null || Number.isNaN(value)) return '—'
  return value.toLocaleString()
}

function formatRate(value: number | undefined | null): string {
  if (value === undefined || value === null || Number.isNaN(value)) return '—'
  return `${value.toFixed(1)} pos/s`
}

function getStartErrorMessage(error: unknown): string {
  if (error instanceof DcApiError) {
    if (error.status === 400) {
      return (
        error.serverMessage ??
        'The server rejected the topic name. Use letters, digits, underscores, dots, or hyphens.'
      )
    }
    if (error.status === 409) {
      return (
        error.serverMessage ??
        'An integrity check is already running, or a task or recovery currently holds this topic.'
      )
    }
    return error.message
  }
  return 'Could not start the integrity check. Try again.'
}

function getSummaryErrorMessage(error: unknown): { title: string; description: string } {
  if (error instanceof DcApiError) {
    if (error.status === 404) {
      return {
        title: 'Summary not found on disk',
        description:
          'No integrity check summary file was found on disk for this topic. Start a new check to generate one.',
      }
    }
    if (error.status === 400) {
      return {
        title: 'No check for this topic',
        description:
          'The server has no integrity check recorded for this topic. Start a check above to scan its positions.',
      }
    }
    return {
      title: 'Could not read integrity summary',
      description: error.message,
    }
  }
  return {
    title: 'Could not read integrity summary',
    description: 'Check that dc is reachable and try again.',
  }
}

function getFullErrorMessage(error: unknown): string {
  if (error instanceof DcApiError) {
    if (error.status === 404) {
      return 'The full duplicates report is not on disk for this check.'
    }
    if (error.status === 400) {
      return 'No full integrity report exists for this topic.'
    }
    return error.message
  }
  return 'Could not read the duplicates list from the server.'
}

export function IntegrityCheckPanel({
  selectedTopic,
  onSelectTopic,
  onOpenRecovery,
}: IntegrityCheckPanelProps) {
  const queryClient = useQueryClient()
  const [topicInput, setTopicInput] = React.useState('')
  const [validationError, setValidationError] = React.useState<string | null>(null)
  const [startError, setStartError] = React.useState<string | null>(null)
  const [stopError, setStopError] = React.useState<string | null>(null)
  const [pendingCheckTopic, setPendingCheckTopic] = React.useState<string | null>(null)
  const [confirmStopOpen, setConfirmStopOpen] = React.useState(false)

  const listQuery = useQuery({
    ...integrityListQueryOptions(POLL_MS.integrityIdle),
    refetchInterval: (query) => {
      const rows = mergeIntegrityCheckRows(query.state.data ?? [])
      return rows.some((row) => row.status === 'RUNNING')
        ? POLL_MS.integrityActive
        : POLL_MS.integrityIdle
    },
  })

  const mergedChecks = React.useMemo(
    () => mergeIntegrityCheckRows(listQuery.data ?? []),
    [listQuery.data],
  )

  const activeTopic = selectedTopic ?? mergedChecks[0]?.topic ?? null
  const topicEndsInFull = activeTopic !== null && isUnreadableTopicEndingInFull(activeTopic)
  const activeListRow = activeTopic ? mergedChecks.find((row) => row.topic === activeTopic) : undefined

  const summaryQuery = useQuery({
    ...integritySummaryQueryOptions(activeTopic ?? '', POLL_MS.integrityActive),
    enabled: Boolean(activeTopic) && !topicEndsInFull,
    refetchInterval: (query) => {
      const status = query.state.data?.status ?? activeListRow?.status
      if (query.state.error) return false
      return status === 'RUNNING' ? POLL_MS.integrityActive : false
    },
  })

  const summary: IntegrityCheckSummary | undefined = summaryQuery.data
  const canFetchFull = Boolean(activeTopic) && !topicEndsInFull && canFetchFullDuplicates(summary)

  const fullQuery = useQuery({
    ...integrityFullQueryOptions(activeTopic ?? '', canFetchFull),
  })

  const startMutation = useMutation({
    mutationFn: (topic: string) => startIntegrityCheck(topic),
    onSuccess: (_data, topic) => {
      setStartError(null)
      setStopError(null)
      setPendingCheckTopic(null)
      onSelectTopic(topic)
      void queryClient.invalidateQueries({ queryKey: queryKeys.integrityList() })
      void queryClient.invalidateQueries({ queryKey: queryKeys.integritySummary(topic) })
      void queryClient.invalidateQueries({ queryKey: queryKeys.integrityFull(topic) })
    },
    onError: (error) => {
      setPendingCheckTopic(null)
      setStartError(getStartErrorMessage(error))
    },
  })

  const stopMutation = useMutation({
    mutationFn: (topic: string) => stopIntegrityCheck(topic),
    onSuccess: (_data, topic) => {
      setStopError(null)
      setConfirmStopOpen(false)
      void queryClient.invalidateQueries({ queryKey: queryKeys.integrityList() })
      void queryClient.invalidateQueries({ queryKey: queryKeys.integritySummary(topic) })
    },
    onError: (error) => {
      setConfirmStopOpen(false)
      if (error instanceof DcApiError && (error.status === 400 || error.status === 404)) {
        setStopError('This integrity check is no longer running.')
      } else {
        setStopError(error instanceof DcApiError ? error.message : 'Could not stop the integrity check.')
      }
    },
  })

  const validateTopicInput = (): string | null => {
    const trimmed = topicInput.trim()
    if (!isValidTopicName(trimmed)) {
      setValidationError(
        'Topic names start with a letter or digit and use only letters, digits, underscores, dots, or hyphens (up to 200 characters).',
      )
      return null
    }
    setValidationError(null)
    return trimmed
  }

  const handleRequestCheck = (event: React.FormEvent<HTMLFormElement>) => {
    event.preventDefault()
    setStartError(null)
    const validTopic = validateTopicInput()
    if (!validTopic) return
    // Mandatory pre-check confirmation warning (FR-33).
    setPendingCheckTopic(validTopic)
  }

  const handleInspectTypedTopic = () => {
    setStartError(null)
    const validTopic = validateTopicInput()
    if (!validTopic) return
    onSelectTopic(validTopic)
  }

  const normalizedEnded = summary ? normalizeEpochSentinel(summary.ended) : null
  const isRunning = summary?.status === 'RUNNING'
  const duplicatePositions = summary?.duplicatePositions ?? 0
  const affectedPositions = summary?.affectedPositions ?? 0

  return (
    <div className="space-y-6">
      {/* Start check form (FR-16, FR-33) */}
      <Card>
        <CardHeader>
          <CardTitle>Run an integrity check</CardTitle>
          <CardDescription>
            Scan a topic&apos;s positions for duplicates. dc checks the topic in the background and writes a report.
          </CardDescription>
        </CardHeader>
        <CardContent className="space-y-3">
          <form onSubmit={handleRequestCheck} className="flex flex-col gap-3 sm:flex-row sm:items-end" noValidate>
            <div className="min-w-0 flex-1 space-y-1.5">
              <Label htmlFor="integrity-topic-input">Topic name</Label>
              <Input
                id="integrity-topic-input"
                value={topicInput}
                onChange={(e) => {
                  setTopicInput(e.target.value)
                  if (validationError) setValidationError(null)
                }}
                placeholder="acme-orders"
                aria-invalid={Boolean(validationError)}
                aria-describedby={validationError ? 'integrity-topic-error' : undefined}
              />
            </div>
            <div className="flex flex-wrap items-center gap-2">
              <Button type="submit" disabled={startMutation.isPending}>
                <Play className="h-4 w-4" aria-hidden="true" />
                <span>Check</span>
              </Button>
              <Button
                type="button"
                variant="outline"
                onClick={handleInspectTypedTopic}
                disabled={topicInput.trim().length === 0}
              >
                <Eye className="h-4 w-4" aria-hidden="true" />
                <span>Inspect</span>
              </Button>
            </div>
          </form>

          {validationError ? (
            <p id="integrity-topic-error" role="alert" className="text-sm text-destructive">
              {validationError}
            </p>
          ) : null}

          {startError ? (
            <StatePanel
              variant="error"
              title="Could not start integrity check"
              description={startError}
            />
          ) : null}
        </CardContent>
      </Card>

      <div className="grid gap-6 lg:grid-cols-12">
        {/* Checks list */}
        <Card className="min-w-0 lg:col-span-5">
          <CardHeader className="flex flex-row items-center justify-between gap-2 space-y-0">
            <div className="min-w-0 space-y-1">
              <CardTitle>Checks</CardTitle>
              <CardDescription>Topics with an integrity check index or active run.</CardDescription>
            </div>
            <Button
              type="button"
              variant="outline"
              size="sm"
              onClick={() => void listQuery.refetch()}
              aria-label="Refresh integrity checks list"
            >
              <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
              <span>Refresh</span>
            </Button>
          </CardHeader>
          <CardContent>
            {listQuery.isLoading && !listQuery.data ? (
              <StatePanel
                variant="loading"
                title="Loading checks"
                description="Reading integrity check status from dc."
              />
            ) : listQuery.isError ? (
              <StatePanel
                variant="error"
                title="Could not load checks"
                description={
                  listQuery.error instanceof DcApiError
                    ? listQuery.error.message
                    : 'Server not reachable. Check that dc is running.'
                }
                action={
                  <Button type="button" variant="outline" size="sm" onClick={() => void listQuery.refetch()}>
                    Retry
                  </Button>
                }
              />
            ) : mergedChecks.length === 0 ? (
              <StatePanel
                variant="empty"
                title="No integrity checks yet"
                description="Type a topic name above and press Check to scan it for duplicate positions."
              />
            ) : (
              <Table>
                <TableHeader>
                  <TableRow>
                    <TableHead>Topic</TableHead>
                    <TableHead className="w-28">Status</TableHead>
                  </TableRow>
                </TableHeader>
                <TableBody>
                  {mergedChecks.map((row) => {
                    const isSelected = row.topic === activeTopic
                    return (
                      <TableRow
                        key={row.topic}
                        className={cn(isSelected && 'bg-muted/70')}
                      >
                        <TableCell>
                          <button
                            type="button"
                            onClick={() => {
                              setStopError(null)
                              onSelectTopic(row.topic)
                            }}
                            aria-current={isSelected ? 'true' : undefined}
                            className="w-full text-left font-mono text-xs font-medium text-foreground underline-offset-4 hover:underline focus-visible:outline-2 focus-visible:outline-ring break-all cursor-pointer"
                          >
                            {row.topic}
                          </button>
                        </TableCell>
                        <TableCell>
                          <StatusBadge tone={statusToTone(row.status)} label={row.status} />
                        </TableCell>
                      </TableRow>
                    )
                  })}
                </TableBody>
              </Table>
            )}
          </CardContent>
        </Card>

        {/* Selected topic summary */}
        <div className="min-w-0 space-y-4 lg:col-span-7">
          {!activeTopic ? (
            <StatePanel
              variant="empty"
              title="No topic selected"
              description="Choose a topic from the Checks list or start a new check to see its summary."
            />
          ) : topicEndsInFull ? (
            <Card>
              <CardHeader>
                <div className="flex flex-wrap items-center justify-between gap-2">
                  <CardTitle className="font-mono text-base break-all">{activeTopic}</CardTitle>
                  <StatusBadge tone="warning" label="Summary unreadable" />
                </div>
              </CardHeader>
              <CardContent className="space-y-2 text-sm">
                <p className="font-medium text-foreground">This topic&apos;s summary cannot be read</p>
                <p className="text-muted-foreground">
                  The server routes any path ending in &ldquo;full&rdquo; to its duplicates endpoint, so
                  summaries for topics whose name ends in &ldquo;full&rdquo; cannot be read over HTTP.
                </p>
              </CardContent>
            </Card>
          ) : summaryQuery.isLoading && !summary ? (
            <StatePanel
              variant="loading"
              title={`Loading summary for ${activeTopic}`}
              description="Reading checked positions and duplicate counts."
            />
          ) : summaryQuery.isError ? (
            (() => {
              const err = getSummaryErrorMessage(summaryQuery.error)
              return (
                <StatePanel
                  variant="error"
                  title={err.title}
                  description={err.description}
                  action={
                    <Button type="button" variant="outline" size="sm" onClick={() => void summaryQuery.refetch()}>
                      Retry
                    </Button>
                  }
                />
              )
            })()
          ) : summary ? (
            <Card>
              <CardHeader className="space-y-3">
                <div className="flex flex-wrap items-start justify-between gap-3">
                  <div className="min-w-0 space-y-1">
                    <CardTitle className="font-mono text-base break-all">{summary.topic}</CardTitle>
                    <CardDescription>Integrity check summary and verdict.</CardDescription>
                  </div>
                  <div className="flex flex-wrap items-center gap-2">
                    <StatusBadge tone={statusToTone(summary.status)} label={summary.status} />
                    {summary.status === 'CLOSED' && duplicatePositions === 0 ? (
                      <StatusBadge tone="success" label="No duplicates" />
                    ) : null}
                    {summary.status !== 'RUNNING' && duplicatePositions > 0 ? (
                      <StatusBadge
                        tone="danger"
                        label={`${formatNumber(duplicatePositions)} duplicate${duplicatePositions === 1 ? '' : 's'}`}
                      />
                    ) : null}
                    {summary.status === 'FAILED' ? (
                      <StatusBadge tone="danger" label="Check failed" />
                    ) : null}
                  </div>
                </div>

                {isRunning ? (
                  <div className="space-y-2 rounded-md border border-border bg-muted/40 p-3">
                    <div className="flex flex-wrap items-center justify-between gap-2 text-xs">
                      <span className="font-medium text-foreground">
                        Scanning topic positions ({formatNumber(summary.checkedPositions)} checked)
                      </span>
                      <span className="font-mono text-muted-foreground">
                        {formatRate(summary.averageCheckedPositionsPerSecond)}
                      </span>
                    </div>
                    <div
                      role="progressbar"
                      aria-label={`Integrity check running for ${summary.topic}`}
                      className="h-2 w-full overflow-hidden rounded-full bg-muted"
                    >
                      <div className="h-full w-2/5 animate-pulse rounded-full bg-primary" />
                    </div>
                    <div className="flex flex-wrap items-center justify-between gap-2 pt-1">
                      <span className="text-xs text-muted-foreground">
                        Duplicates are fetched only after the check ends.
                      </span>
                      <Button
                        type="button"
                        variant="destructive"
                        size="sm"
                        onClick={() => setConfirmStopOpen(true)}
                        disabled={stopMutation.isPending}
                      >
                        <Square className="h-3.5 w-3.5" aria-hidden="true" />
                        <span>Stop check</span>
                      </Button>
                    </div>
                  </div>
                ) : null}

                {stopError ? (
                  <StatePanel variant="error" title="Could not stop check" description={stopError} />
                ) : null}
              </CardHeader>

              <CardContent className="space-y-5">
                <dl className="grid grid-cols-2 gap-3 sm:grid-cols-4">
                  <div className="rounded-md border border-border p-3">
                    <dt className="text-xs text-muted-foreground">Checked positions</dt>
                    <dd className="mt-1 font-mono text-base font-semibold">
                      {formatNumber(summary.checkedPositions)}
                    </dd>
                  </div>
                  <div className="rounded-md border border-border p-3">
                    <dt className="text-xs text-muted-foreground">Average rate</dt>
                    <dd className="mt-1 font-mono text-base font-semibold">
                      {formatRate(summary.averageCheckedPositionsPerSecond)}
                    </dd>
                  </div>
                  <div className="rounded-md border border-border p-3">
                    <dt className="text-xs text-muted-foreground">Duplicate positions</dt>
                    <dd className="mt-1 font-mono text-base font-semibold">
                      {formatNumber(duplicatePositions)}
                    </dd>
                  </div>
                  <div className="rounded-md border border-border p-3">
                    <dt className="text-xs text-muted-foreground">Affected positions</dt>
                    <dd className="mt-1 font-mono text-base font-semibold">
                      {formatNumber(affectedPositions)}
                    </dd>
                  </div>
                </dl>

                <dl className="grid gap-3 text-xs sm:grid-cols-2">
                  <div className="min-w-0 space-y-0.5">
                    <dt className="text-muted-foreground">Started</dt>
                    <dd className="font-mono break-all text-foreground">
                      {summary.started ? formatTimestamp(summary.started) : '—'}
                    </dd>
                  </div>
                  <div className="min-w-0 space-y-0.5">
                    <dt className="text-muted-foreground">Ended</dt>
                    <dd className="font-mono break-all text-foreground">
                      {normalizedEnded ? formatTimestamp(normalizedEnded) : 'Not ended'}
                    </dd>
                  </div>
                  <div className="min-w-0 space-y-0.5">
                    <dt className="text-muted-foreground">First position</dt>
                    <dd className="font-mono break-all text-foreground">{summary.firstPosition ?? '—'}</dd>
                  </div>
                  <div className="min-w-0 space-y-0.5">
                    <dt className="text-muted-foreground">Current position</dt>
                    <dd className="font-mono break-all text-foreground">{summary.currentPosition ?? '—'}</dd>
                  </div>
                  <div className="min-w-0 space-y-0.5 sm:col-span-2">
                    <dt className="text-muted-foreground">Last position</dt>
                    <dd className="font-mono break-all text-foreground">{summary.lastPosition ?? '—'}</dd>
                  </div>
                </dl>

                {summary.status !== 'RUNNING' && duplicatePositions > 0 ? (
                  <div className="flex flex-wrap items-center justify-between gap-2 rounded-md border border-red-700/30 bg-red-50 p-3 text-sm text-red-950 dark:border-red-400/30 dark:bg-red-950/40 dark:text-red-100">
                    <span>
                      Duplicates found ({formatNumber(duplicatePositions)} duplicate,{' '}
                      {formatNumber(affectedPositions)} affected). Recover into a new topic to remove them.
                    </span>
                    <Button
                      type="button"
                      variant="outline"
                      size="sm"
                      onClick={() => onOpenRecovery(summary.topic)}
                    >
                      <span>Open Recovery</span>
                      <ArrowRight className="h-3.5 w-3.5" aria-hidden="true" />
                    </Button>
                  </div>
                ) : null}

                {/* Duplicates table: fetched ONLY when canFetchFullDuplicates(summary) is true */}
                {canFetchFull ? (
                  <DuplicatesTable
                    duplicates={fullQuery.data?.duplicates ?? []}
                    isLoading={fullQuery.isLoading && !fullQuery.data}
                    errorMessage={
                      fullQuery.isError
                        ? fullQuery.error instanceof DcApiError &&
                          fullQuery.error.status === 404 &&
                          duplicatePositions === 0
                          ? null
                          : getFullErrorMessage(fullQuery.error)
                        : null
                    }
                    hasDuplicatesInSummary={duplicatePositions > 0}
                  />
                ) : null}
              </CardContent>
            </Card>
          ) : null}
        </div>
      </div>

      {/* Mandatory pre-check warning dialog (FR-33) */}
      <ConfirmDialog
        open={pendingCheckTopic !== null}
        onOpenChange={(open) => {
          if (!open) setPendingCheckTopic(null)
        }}
        title={pendingCheckTopic ? `Start integrity check on "${pendingCheckTopic}"?` : 'Start integrity check?'}
        description={
          <>
            <p>
              Warning: checking the topic that the server dumps as files stops those files from being
              written until the server restarts.
            </p>
            <p>
              Because configuration values are masked, the UI cannot see which topic is dumped. Confirm to
              start checking <strong className="font-mono text-foreground">{pendingCheckTopic}</strong>.
            </p>
          </>
        }
        confirmLabel="Confirm"
        cancelLabel="Cancel"
        destructive={false}
        busy={startMutation.isPending}
        onConfirm={() => {
          if (pendingCheckTopic) {
            startMutation.mutate(pendingCheckTopic)
          }
        }}
      />

      {/* Confirm stop running integrity check */}
      <ConfirmDialog
        open={confirmStopOpen && Boolean(activeTopic)}
        onOpenChange={setConfirmStopOpen}
        title={activeTopic ? `Stop integrity check on "${activeTopic}"?` : 'Stop integrity check?'}
        description={
          <p>
            Stopping cancels the running scan on <strong className="font-mono text-foreground">{activeTopic}</strong>.
            You can start a new check later.
          </p>
        }
        confirmLabel="Stop check"
        cancelLabel="Cancel"
        destructive
        busy={stopMutation.isPending}
        onConfirm={() => {
          if (activeTopic) {
            stopMutation.mutate(activeTopic)
          }
        }}
      />
    </div>
  )
}
