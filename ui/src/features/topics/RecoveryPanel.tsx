import * as React from 'react'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { ArrowRight, Play, RefreshCw, Square } from 'lucide-react'
import { startRecovery, stopRecovery } from '@/api/endpoints/recovery'
import {
  integrityListQueryOptions,
  integritySummaryQueryOptions,
  POLL_MS,
  queryKeys,
  recoveryListQueryOptions,
  recoverySummaryQueryOptions,
} from '@/api/queries'
import {
  isUnreadableTopicEndingInFull,
  isValidTopicName,
  mergeIntegrityCheckRows,
  normalizeEpochSentinel,
} from '@/api/server-workarounds'
import { DcApiError } from '@/api/types'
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

export interface RecoveryPanelProps {
  selectedTopic: string | null
  onSelectTopic: (topic: string) => void
  onOpenIntegrityChecks: (topic: string) => void
}

function recoveryStatusTone(status: string): StatusTone {
  if (status === 'RUNNING') return 'running'
  if (status === 'COMPLETED') return 'success'
  if (status === 'FAILED') return 'danger'
  return 'neutral'
}

function formatNumber(value: number | undefined | null): string {
  if (value === undefined || value === null || Number.isNaN(value)) return '—'
  return value.toLocaleString()
}

function getRecoveryStartError(error: unknown): string {
  if (error instanceof DcApiError) {
    if (error.status === 409) {
      return (
        error.serverMessage ??
        'The target topic already holds messages, or a task, check, or recovery currently holds this topic.'
      )
    }
    if (error.status === 400) {
      return (
        error.serverMessage ??
        'The server rejected the recovery request. Check that both topic names are valid and different.'
      )
    }
    return error.message
  }
  return 'Could not start recovery. Try again.'
}

export function RecoveryPanel({
  selectedTopic,
  onSelectTopic,
  onOpenIntegrityChecks,
}: RecoveryPanelProps) {
  const queryClient = useQueryClient()
  const [targetTopicInput, setTargetTopicInput] = React.useState('')
  const [startError, setStartError] = React.useState<string | null>(null)
  const [stopError, setStopError] = React.useState<string | null>(null)
  const [confirmStartOpen, setConfirmStartOpen] = React.useState(false)
  const [confirmStopOpen, setConfirmStopOpen] = React.useState(false)

  const recoveryListQuery = useQuery(recoveryListQueryOptions(POLL_MS.integrityIdle))
  const integrityListQuery = useQuery(integrityListQueryOptions(POLL_MS.integrityIdle))

  const knownTopics = React.useMemo(() => {
    const topicSet = new Set<string>()
    for (const topic of recoveryListQuery.data ?? []) {
      topicSet.add(topic)
    }
    for (const row of mergeIntegrityCheckRows(integrityListQuery.data ?? [])) {
      topicSet.add(row.topic)
    }
    if (selectedTopic) {
      topicSet.add(selectedTopic)
    }
    return Array.from(topicSet).sort((a, b) => a.localeCompare(b))
  }, [recoveryListQuery.data, integrityListQuery.data, selectedTopic])

  const activeTopic = selectedTopic ?? knownTopics[0] ?? null

  const recoverySummaryQuery = useQuery({
    ...recoverySummaryQueryOptions(activeTopic ?? '', POLL_MS.integrityActive),
    enabled: Boolean(activeTopic),
    refetchInterval: (query) => {
      if (query.state.error) return false
      return query.state.data?.status === 'RUNNING' ? POLL_MS.integrityActive : false
    },
  })

  const integrityTopicReadable = activeTopic !== null && !isUnreadableTopicEndingInFull(activeTopic)
  const integritySummaryQuery = useQuery({
    ...integritySummaryQueryOptions(activeTopic ?? '', false),
    enabled: Boolean(activeTopic) && integrityTopicReadable,
    refetchInterval: false,
  })

  const startMutation = useMutation({
    mutationFn: ({ source, target }: { source: string; target: string }) => startRecovery(source, target),
    onSuccess: (_data, vars) => {
      setStartError(null)
      setStopError(null)
      setConfirmStartOpen(false)
      void queryClient.invalidateQueries({ queryKey: queryKeys.recoverySummary(vars.source) })
      void queryClient.invalidateQueries({ queryKey: queryKeys.recoveryList() })
    },
    onError: (error) => {
      setConfirmStartOpen(false)
      setStartError(getRecoveryStartError(error))
    },
  })

  const stopMutation = useMutation({
    mutationFn: (topic: string) => stopRecovery(topic),
    onSuccess: (_data, topic) => {
      setStopError(null)
      setConfirmStopOpen(false)
      void queryClient.invalidateQueries({ queryKey: queryKeys.recoverySummary(topic) })
    },
    onError: (error) => {
      setConfirmStopOpen(false)
      if (error instanceof DcApiError && (error.status === 400 || error.status === 404)) {
        setStopError('No recovery is currently running for this topic.')
      } else {
        setStopError(error instanceof DcApiError ? error.message : 'Could not stop recovery.')
      }
    },
  })

  const recoverySummary = recoverySummaryQuery.data
  const isNoRecoveryYet =
    recoverySummaryQuery.isError &&
    recoverySummaryQuery.error instanceof DcApiError &&
    recoverySummaryQuery.error.status === 400

  const isRecoveryRunning = recoverySummary?.status === 'RUNNING'
  const integritySummary = integritySummaryQuery.data
  const hasFinishedCheckWithDuplicates =
    Boolean(integritySummary) &&
    integritySummary?.status !== 'RUNNING' &&
    (integritySummary?.duplicatePositions ?? 0) > 0

  const trimmedTarget = targetTopicInput.trim()
  const targetIsValidName = isValidTopicName(trimmedTarget)
  const targetDiffersFromSource = Boolean(activeTopic) && trimmedTarget !== activeTopic
  const canStartRecovery =
    Boolean(activeTopic) &&
    hasFinishedCheckWithDuplicates &&
    !isRecoveryRunning &&
    targetIsValidName &&
    targetDiffersFromSource

  let targetValidationHint: string | null = null
  if (trimmedTarget.length > 0) {
    if (!targetIsValidName) {
      targetValidationHint =
        'Target topic names start with a letter or digit and use only letters, digits, underscores, dots, or hyphens (up to 200 characters).'
    } else if (!targetDiffersFromSource) {
      targetValidationHint = 'Target topic must be different from the source topic.'
    }
  }

  const normalizedEnded = recoverySummary ? normalizeEpochSentinel(recoverySummary.ended) : null
  const normalizedPostCheckTs = recoverySummary
    ? normalizeEpochSentinel(recoverySummary.postCheckFromTimestamp)
    : null

  return (
    <div className="grid gap-6 lg:grid-cols-12">
      {/* Known indexed topics list */}
      <Card className="min-w-0 lg:col-span-4">
        <CardHeader className="flex flex-row items-center justify-between gap-2 space-y-0">
          <div className="min-w-0 space-y-1">
            <CardTitle>Known topics</CardTitle>
            <CardDescription>Topics from recovery indexes and integrity checks.</CardDescription>
          </div>
          <Button
            type="button"
            variant="outline"
            size="sm"
            onClick={() => {
              void recoveryListQuery.refetch()
              void integrityListQuery.refetch()
            }}
            aria-label="Refresh known topics list"
          >
            <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
            <span>Refresh</span>
          </Button>
        </CardHeader>
        <CardContent>
          {recoveryListQuery.isLoading && !recoveryListQuery.data && integrityListQuery.isLoading ? (
            <StatePanel
              variant="loading"
              title="Loading known topics"
              description="Reading recovery index directories and integrity checks."
            />
          ) : recoveryListQuery.isError && knownTopics.length === 0 ? (
            <StatePanel
              variant="error"
              title="Could not load known topics"
              description={
                recoveryListQuery.error instanceof DcApiError
                  ? recoveryListQuery.error.message
                  : 'Server not reachable. Check that dc is running.'
              }
              action={
                <Button type="button" variant="outline" size="sm" onClick={() => void recoveryListQuery.refetch()}>
                  Retry
                </Button>
              }
            />
          ) : knownTopics.length === 0 ? (
            <StatePanel
              variant="empty"
              title="No indexed topics yet"
              description="Run an integrity check on a topic first. Indexed topics appear here so you can check or run recovery."
            />
          ) : (
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead>Topic</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {knownTopics.map((topic) => {
                  const isSelected = topic === activeTopic
                  return (
                    <TableRow key={topic} className={cn(isSelected && 'bg-muted/70')}>
                      <TableCell>
                        <button
                          type="button"
                          onClick={() => {
                            setStartError(null)
                            setStopError(null)
                            onSelectTopic(topic)
                          }}
                          aria-current={isSelected ? 'true' : undefined}
                          className="w-full text-left font-mono text-xs font-medium text-foreground underline-offset-4 hover:underline focus-visible:outline-2 focus-visible:outline-ring break-all cursor-pointer"
                        >
                          {topic}
                        </button>
                      </TableCell>
                    </TableRow>
                  )
                })}
              </TableBody>
            </Table>
          )}
        </CardContent>
      </Card>

      {/* Selected topic recovery state + start recovery form */}
      <div className="min-w-0 space-y-4 lg:col-span-8">
        {!activeTopic ? (
          <StatePanel
            variant="empty"
            title="Select a topic"
            description="Choose a topic from the list to inspect its recovery state or recover it into a new topic."
          />
        ) : (
          <>
            {/* Current recovery status */}
            <Card>
              <CardHeader className="flex flex-wrap flex-row items-start justify-between gap-2 space-y-0">
                <div className="min-w-0 space-y-1">
                  <CardTitle className="font-mono text-base break-all">{activeTopic}</CardTitle>
                  <CardDescription>Recovery status since the server started.</CardDescription>
                </div>
                {recoverySummary ? (
                  <StatusBadge tone={recoveryStatusTone(recoverySummary.status)} label={recoverySummary.status} />
                ) : null}
              </CardHeader>
              <CardContent className="space-y-4">
                {recoverySummaryQuery.isLoading && !recoverySummary ? (
                  <StatePanel
                    variant="loading"
                    title={`Checking recovery for ${activeTopic}`}
                    description="Reading recovery status from dc."
                  />
                ) : isNoRecoveryYet ? (
                  <StatePanel
                    variant="empty"
                    title="No recovery has run on this topic since the server started"
                    description="Start a recovery below once a finished integrity check has found duplicate positions."
                  />
                ) : recoverySummaryQuery.isError ? (
                  <StatePanel
                    variant="error"
                    title="Could not read recovery status"
                    description={
                      recoverySummaryQuery.error instanceof DcApiError
                        ? recoverySummaryQuery.error.message
                        : 'Server not reachable. Check that dc is running.'
                    }
                    action={
                      <Button
                        type="button"
                        variant="outline"
                        size="sm"
                        onClick={() => void recoverySummaryQuery.refetch()}
                      >
                        Retry
                      </Button>
                    }
                  />
                ) : recoverySummary ? (
                  <div className="space-y-4">
                    <div className="flex flex-wrap items-center gap-2 text-sm">
                      <span className="font-mono font-medium break-all">{recoverySummary.sourceTopic}</span>
                      <ArrowRight className="h-4 w-4 shrink-0 text-muted-foreground" aria-hidden="true" />
                      <span className="font-mono font-medium break-all">{recoverySummary.targetTopic}</span>
                    </div>

                    {isRecoveryRunning ? (
                      <div className="space-y-2 rounded-md border border-border bg-muted/40 p-3">
                        <div className="flex flex-wrap items-center justify-between gap-2 text-xs">
                          <span className="font-medium text-foreground">
                            Copying unique positions ({formatNumber(recoverySummary.copiedPositions)} copied)
                          </span>
                          <span className="font-mono text-muted-foreground">
                            {recoverySummary.averageCopiedPositionsPerSecond.toFixed(1)} pos/s
                          </span>
                        </div>
                        <div
                          role="progressbar"
                          aria-label={`Recovery running from ${recoverySummary.sourceTopic} to ${recoverySummary.targetTopic}`}
                          className="h-2 w-full overflow-hidden rounded-full bg-muted"
                        >
                          <div className="h-full w-2/5 animate-pulse rounded-full bg-primary" />
                        </div>
                        <div className="flex justify-end pt-1">
                          <Button
                            type="button"
                            variant="destructive"
                            size="sm"
                            onClick={() => setConfirmStopOpen(true)}
                            disabled={stopMutation.isPending}
                          >
                            <Square className="h-3.5 w-3.5" aria-hidden="true" />
                            <span>Stop recovery</span>
                          </Button>
                        </div>
                      </div>
                    ) : null}

                    {stopError ? (
                      <StatePanel variant="error" title="Could not stop recovery" description={stopError} />
                    ) : null}

                    <dl className="grid grid-cols-1 gap-3 sm:grid-cols-3">
                      <div className="rounded-md border border-border p-3">
                        <dt className="text-xs text-muted-foreground">Copied positions</dt>
                        <dd className="mt-1 font-mono text-base font-semibold">
                          {formatNumber(recoverySummary.copiedPositions)}
                        </dd>
                      </div>
                      <div className="rounded-md border border-border p-3">
                        <dt className="text-xs text-muted-foreground">Buffered positions</dt>
                        <dd className="mt-1 font-mono text-base font-semibold">
                          {formatNumber(recoverySummary.bufferedPositions)}
                        </dd>
                      </div>
                      <div className="rounded-md border border-border p-3">
                        <dt className="text-xs text-muted-foreground">Copy rate</dt>
                        <dd className="mt-1 font-mono text-base font-semibold">
                          {recoverySummary.averageCopiedPositionsPerSecond.toFixed(1)} pos/s
                        </dd>
                      </div>
                    </dl>

                    <dl className="grid gap-3 text-xs sm:grid-cols-2">
                      <div className="min-w-0 space-y-0.5">
                        <dt className="text-muted-foreground">Started</dt>
                        <dd className="font-mono break-all">
                          {recoverySummary.started ? formatTimestamp(recoverySummary.started) : '—'}
                        </dd>
                      </div>
                      <div className="min-w-0 space-y-0.5">
                        <dt className="text-muted-foreground">Ended</dt>
                        <dd className="font-mono break-all">
                          {normalizedEnded ? formatTimestamp(normalizedEnded) : 'Not ended'}
                        </dd>
                      </div>
                      <div className="min-w-0 space-y-0.5">
                        <dt className="text-muted-foreground">Start position</dt>
                        <dd className="font-mono break-all">{recoverySummary.startPosition ?? '—'}</dd>
                      </div>
                      <div className="min-w-0 space-y-0.5">
                        <dt className="text-muted-foreground">Current position</dt>
                        <dd className="font-mono break-all">{recoverySummary.currentPosition ?? '—'}</dd>
                      </div>
                      <div className="min-w-0 space-y-0.5 sm:col-span-2">
                        <dt className="text-muted-foreground">Last position</dt>
                        <dd className="font-mono break-all">{recoverySummary.lastPosition ?? '—'}</dd>
                      </div>
                    </dl>

                    <div className="space-y-2 border-t border-border pt-3">
                      <h3 className="text-xs font-semibold uppercase tracking-wide text-muted-foreground">
                        Post-check
                      </h3>
                      <dl className="grid gap-3 text-xs sm:grid-cols-2">
                        <div className="min-w-0 space-y-0.5">
                          <dt className="text-muted-foreground">Post-check from</dt>
                          <dd className="font-mono break-all">
                            {normalizedPostCheckTs ? formatTimestamp(normalizedPostCheckTs) : 'Not run'}
                          </dd>
                        </div>
                        <div className="min-w-0 space-y-0.5">
                          <dt className="text-muted-foreground">Post-check checked positions</dt>
                          <dd className="font-mono break-all">
                            {formatNumber(recoverySummary.postCheckCheckedPositions)}
                          </dd>
                        </div>
                        <div className="min-w-0 space-y-0.5">
                          <dt className="text-muted-foreground">Post-check start position</dt>
                          <dd className="font-mono break-all">
                            {recoverySummary.postCheckStartPosition ?? '—'}
                          </dd>
                        </div>
                        <div className="min-w-0 space-y-0.5">
                          <dt className="text-muted-foreground">Post-check last position</dt>
                          <dd className="font-mono break-all">
                            {recoverySummary.postCheckLastPosition ?? '—'}
                          </dd>
                        </div>
                      </dl>
                    </div>
                  </div>
                ) : null}
              </CardContent>
            </Card>

            {/* Start recovery form (FR-32, FR-48) */}
            <Card>
              <CardHeader>
                <CardTitle>Recover to a new topic</CardTitle>
                <CardDescription>
                  Copies each position once from <span className="font-mono">{activeTopic}</span> into a
                  brand-new target topic after a finished integrity check finds duplicates.
                </CardDescription>
              </CardHeader>
              <CardContent className="space-y-3">
                {!hasFinishedCheckWithDuplicates ? (
                  <div className="flex flex-wrap items-center justify-between gap-2 rounded-md border border-border bg-muted/40 p-3 text-xs text-muted-foreground">
                    <span>
                      Recovery is enabled only when a finished integrity check reports duplicate positions on{' '}
                      <span className="font-mono text-foreground">{activeTopic}</span>.
                    </span>
                    <Button
                      type="button"
                      variant="outline"
                      size="sm"
                      onClick={() => onOpenIntegrityChecks(activeTopic)}
                    >
                      <span>View integrity check</span>
                    </Button>
                  </div>
                ) : (
                  <p className="text-xs text-muted-foreground">
                    Finished integrity check found{' '}
                    <strong className="text-foreground">
                      {formatNumber(integritySummary?.duplicatePositions)} duplicate positions
                    </strong>{' '}
                    on <span className="font-mono text-foreground">{activeTopic}</span>.
                  </p>
                )}

                <form
                  onSubmit={(event) => {
                    event.preventDefault()
                    if (!canStartRecovery) return
                    setStartError(null)
                    setConfirmStartOpen(true)
                  }}
                  className="flex flex-col gap-3 sm:flex-row sm:items-end"
                  noValidate
                >
                  <div className="min-w-0 flex-1 space-y-1.5">
                    <Label htmlFor="recovery-target-input">New target topic name</Label>
                    <Input
                      id="recovery-target-input"
                      value={targetTopicInput}
                      onChange={(e) => {
                        setTargetTopicInput(e.target.value)
                        if (startError) setStartError(null)
                      }}
                      placeholder={`${activeTopic}-recovered`}
                      aria-invalid={Boolean(targetValidationHint)}
                      aria-describedby={targetValidationHint ? 'recovery-target-error' : undefined}
                    />
                  </div>
                  <Button type="submit" disabled={!canStartRecovery || startMutation.isPending}>
                    <Play className="h-4 w-4" aria-hidden="true" />
                    <span>Recover</span>
                  </Button>
                </form>

                {targetValidationHint ? (
                  <p id="recovery-target-error" role="alert" className="text-sm text-destructive">
                    {targetValidationHint}
                  </p>
                ) : null}

                {startError ? (
                  <StatePanel variant="error" title="Could not start recovery" description={startError} />
                ) : null}
              </CardContent>
            </Card>
          </>
        )}
      </div>

      {/* Confirm recovery start naming source and target (FR-32, FR-48) */}
      <ConfirmDialog
        open={confirmStartOpen && Boolean(activeTopic)}
        onOpenChange={setConfirmStartOpen}
        title={
          activeTopic
            ? `Start recovery from "${activeTopic}" to "${trimmedTarget}"?`
            : 'Start recovery?'
        }
        description={
          <>
            <p>
              dc will copy unique positions from{' '}
              <strong className="font-mono text-foreground">{activeTopic}</strong> into the new topic{' '}
              <strong className="font-mono text-foreground">{trimmedTarget}</strong>.
            </p>
            <p>Both topics are held while recovery runs. The target topic must be empty.</p>
          </>
        }
        confirmLabel="Confirm recovery"
        cancelLabel="Cancel"
        destructive={false}
        busy={startMutation.isPending}
        onConfirm={() => {
          if (activeTopic && trimmedTarget) {
            startMutation.mutate({ source: activeTopic, target: trimmedTarget })
          }
        }}
      />

      {/* Confirm stop recovery naming target (FR-48) */}
      <ConfirmDialog
        open={confirmStopOpen && Boolean(activeTopic)}
        onOpenChange={setConfirmStopOpen}
        title={activeTopic ? `Stop recovery of "${activeTopic}"?` : 'Stop recovery?'}
        description={
          <p>
            Stopping cancels the running recovery from{' '}
            <strong className="font-mono text-foreground">{recoverySummary?.sourceTopic ?? activeTopic}</strong> to{' '}
            <strong className="font-mono text-foreground">{recoverySummary?.targetTopic ?? 'target topic'}</strong>.
          </p>
        }
        confirmLabel="Stop recovery"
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
