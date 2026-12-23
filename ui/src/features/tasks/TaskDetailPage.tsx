import { useEffect, useState } from 'react'
import { Link } from '@tanstack/react-router'
import { useQuery } from '@tanstack/react-query'
import { ArrowLeft, ChevronDown, ChevronRight, Radio, Sparkles, Square } from 'lucide-react'
import { healthQueryOptions, POLL_MS, tasksQueryOptions } from '@/api/queries'
import { DcApiError } from '@/api/types'
import { CodeBlock } from '@/components/shared/CodeBlock'
import { StatePanel } from '@/components/shared/StatePanel'
import { StatusBadge } from '@/components/shared/StatusBadge'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card'
import { Collapsible, CollapsibleContent, CollapsibleTrigger } from '@/components/ui/collapsible'
import { aiStore, useAiAvailability } from '@/features/ai-assistant'
import { formatTimestamp } from '@/lib/duration'
import { RunAgainButton } from './RunAgainButton'
import { StopTaskDialog, type StopTaskTarget } from './StopTaskDialog'
import {
  computeTaskDuration,
  findTaskById,
  formatBytes,
  formatCount,
  formatMillis,
  formatRate,
  formatThreadDump,
  getTaskStatusTone,
} from './task-helpers'

function MetricRow({ label, value, mono = false }: { label: string; value: string; mono?: boolean }) {
  return (
    <div className="flex flex-wrap items-baseline justify-between gap-2 border-b border-border/60 py-2 last:border-b-0">
      <dt className="text-sm text-muted-foreground">{label}</dt>
      <dd className={mono ? 'font-mono text-sm font-medium break-all text-foreground' : 'text-sm font-medium text-foreground'}>
        {value}
      </dd>
    </div>
  )
}

export function TaskDetailPage({ taskId }: { taskId: string }) {
  const tasksQuery = useQuery(tasksQueryOptions(POLL_MS.healthActive))
  const healthQuery = useQuery(healthQueryOptions(undefined, POLL_MS.healthActive))
  const [stopTarget, setStopTarget] = useState<StopTaskTarget | null>(null)
  const [threadDumpOpen, setThreadDumpOpen] = useState(false)
  const [feedback, setFeedback] = useState<{ tone: 'info' | 'error'; message: string } | null>(null)
  const [nowMs, setNowMs] = useState(() => Date.now())
  const { available: aiAvailable } = useAiAvailability()

  const resolved = findTaskById(taskId, tasksQuery.data, healthQuery.data)
  const isRunning = resolved?.source === 'running' && resolved.status === 'RUNNING'

  useEffect(() => {
    if (!isRunning) return
    const timer = window.setInterval(() => {
      setNowMs(Date.now())
    }, 1_000)
    return () => window.clearInterval(timer)
  }, [isRunning])

  const initialLoading =
    (tasksQuery.isLoading && !tasksQuery.data) || (healthQuery.isLoading && !healthQuery.data)

  if (initialLoading) {
    return (
      <div className="space-y-4">
        <div className="flex items-center gap-2">
          <Button asChild variant="ghost" size="sm">
            <Link to="/tasks">
              <ArrowLeft className="h-4 w-4" aria-hidden="true" />
              <span>Back to tasks</span>
            </Link>
          </Button>
        </div>
        <div className="eyebrow">Operate · Tasks</div>
        <h1 className="text-2xl font-semibold tracking-tight">Task detail</h1>
        <StatePanel variant="loading" title="Loading task metrics" description="Reading worker state from dc." />
      </div>
    )
  }

  if (healthQuery.isError && tasksQuery.isError) {
    const message =
      healthQuery.error instanceof DcApiError
        ? healthQuery.error.message
        : 'Server not reachable. Check that dc is running.'
    return (
      <div className="space-y-4">
        <Button asChild variant="ghost" size="sm">
          <Link to="/tasks">
            <ArrowLeft className="h-4 w-4" aria-hidden="true" />
            <span>Back to tasks</span>
          </Link>
        </Button>
        <div className="eyebrow">Operate · Tasks</div>
        <h1 className="text-2xl font-semibold tracking-tight">Task detail</h1>
        <StatePanel
          variant="error"
          title="Server not reachable"
          description={message}
          action={
            <Button
              type="button"
              variant="outline"
              size="sm"
              onClick={() => {
                void healthQuery.refetch()
                void tasksQuery.refetch()
              }}
            >
              Retry
            </Button>
          }
        />
      </div>
    )
  }

  if (!resolved) {
    return (
      <div className="space-y-4">
        <Button asChild variant="ghost" size="sm">
          <Link to="/tasks">
            <ArrowLeft className="h-4 w-4" aria-hidden="true" />
            <span>Back to tasks</span>
          </Link>
        </Button>
        <div className="eyebrow">Operate · Tasks</div>
        <h1 className="text-2xl font-semibold tracking-tight">Task not found</h1>
        <StatePanel
          variant="empty"
          title="Task not found"
          description={`Task ${taskId} is not running and is not in the last 25 history entries. The server retains history only until it restarts.`}
          action={
            <Button asChild variant="outline" size="sm">
              <Link to="/tasks">Return to tasks</Link>
            </Button>
          }
        />
      </div>
    )
  }

  const worker = resolved.worker
  const req = worker?.['request-info']
  const stream = worker?.['content-stream']
  const duration = computeTaskDuration(worker, nowMs, isRunning)
  const failureCause = worker?.['failure-cause']?.trim() || null
  const threadDump = formatThreadDump(worker?.['thread-dump'])

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="min-w-0 space-y-1">
          <Button asChild variant="ghost" size="sm" className="-ml-2 mb-1">
            <Link to="/tasks">
              <ArrowLeft className="h-4 w-4" aria-hidden="true" />
              <span>Back to tasks</span>
            </Link>
          </Button>
          <div className="flex flex-wrap items-center gap-2">
            <div className="eyebrow">Operate · Tasks</div>
            <h1 className="text-2xl font-semibold tracking-tight break-words">{resolved.specificationId}</h1>
            <StatusBadge tone={getTaskStatusTone(resolved.status)} label={resolved.status} />
          </div>
          {resolved.name && resolved.name !== resolved.specificationId ? (
            <p className="text-sm text-muted-foreground">{resolved.name}</p>
          ) : null}
          <p className="font-mono text-xs break-all text-muted-foreground">Task ID: {resolved.taskId}</p>
        </div>

        <div className="flex flex-wrap items-start gap-2">
          {aiAvailable && resolved.status === 'FAILED' ? (
            <Button
              type="button"
              variant="outline"
              size="sm"
              onClick={() =>
                aiStore.openWithPrompt({
                  prompt: `Diagnose why task ${resolved.specificationId} (${resolved.taskId}) failed, check server config keys and host limits if relevant, and tell me the exact fix.`,
                  contextOverride: {
                    taskFailure: {
                      taskId: resolved.taskId,
                      specificationId: resolved.specificationId,
                      status: resolved.status,
                      failureCause: failureCause ?? undefined,
                    },
                  },
                })
              }
            >
              <Sparkles className="h-3.5 w-3.5 text-primary" aria-hidden="true" />
              <span>Diagnose with AI</span>
            </Button>
          ) : null}
          <RunAgainButton
            taskId={resolved.taskId}
            specificationId={resolved.specificationId}
            name={resolved.name}
          />
          {resolved.source === 'running' ? (
            <Button
              type="button"
              variant="destructive"
              size="sm"
              onClick={() =>
                setStopTarget({
                  taskId: resolved.taskId,
                  specificationId: resolved.specificationId,
                  name: resolved.name,
                })
              }
            >
              <Square className="h-3.5 w-3.5" aria-hidden="true" />
              <span>Stop</span>
            </Button>
          ) : null}
        </div>
      </div>

      {feedback ? (
        <div
          role={feedback.tone === 'error' ? 'alert' : 'status'}
          className={
            feedback.tone === 'error'
              ? 'flex flex-wrap items-center justify-between gap-2 rounded-lg border border-red-700/40 bg-red-50 px-4 py-3 text-sm text-red-950 dark:border-red-400/40 dark:bg-red-950/40 dark:text-red-100'
              : 'flex flex-wrap items-center justify-between gap-2 rounded-lg border border-border bg-card px-4 py-3 text-sm text-card-foreground'
          }
        >
          <span>{feedback.message}</span>
          <Button type="button" variant="ghost" size="sm" onClick={() => setFeedback(null)}>
            Dismiss
          </Button>
        </div>
      ) : null}

      {/* Summary strip */}
      <div className="grid grid-cols-1 gap-4 sm:grid-cols-3">
        <Card className="min-w-0">
          <CardHeader className="pb-1">
            <CardDescription>Started</CardDescription>
            <CardTitle className="font-mono text-base" title={worker?.started}>
              {formatTimestamp(worker?.started)}
            </CardTitle>
          </CardHeader>
          <CardContent className="text-xs text-muted-foreground">
            {worker?.started ?? 'Not recorded yet'}
          </CardContent>
        </Card>

        <Card className="min-w-0">
          <CardHeader className="pb-1">
            <CardDescription>Ended</CardDescription>
            <CardTitle className="font-mono text-base" title={worker?.ended}>
              {worker?.ended ? formatTimestamp(worker.ended) : isRunning ? 'Running' : '—'}
            </CardTitle>
          </CardHeader>
          <CardContent className="text-xs text-muted-foreground">
            {worker?.ended ?? (isRunning ? 'Task is still active' : 'No end timestamp')}
          </CardContent>
        </Card>

        <Card className="min-w-0">
          <CardHeader className="pb-1">
            <CardDescription>Duration</CardDescription>
            <CardTitle className="font-mono text-base tabular-nums">{duration}</CardTitle>
          </CardHeader>
          <CardContent className="text-xs text-muted-foreground">
            {worker?.['start-function']
              ? `Start: ${worker['start-function']}${worker['start-function-id'] ? ` (${worker['start-function-id']})` : ''}`
              : resolved.source === 'running'
                ? 'Calculated live from start time'
                : 'Last recorded duration'}
          </CardContent>
        </Card>
      </div>

      {/* Request & Content stream metrics (FR-04) */}
      <div className="grid grid-cols-1 gap-4 lg:grid-cols-2">
        <Card className="min-w-0">
          <CardHeader>
            <CardTitle>Request metrics</CardTitle>
            <CardDescription>Counts, throughput, retries, and prefetch progress.</CardDescription>
          </CardHeader>
          <CardContent>
            {req ? (
              <dl>
                <MetricRow label="Requests completed" value={formatCount(req['request-count'])} mono />
                <MetricRow label="Average rate" value={formatRate(req['avg-requests-per-second'])} mono />
                <MetricRow
                  label="Last request duration"
                  value={formatMillis(req['last-request-duration-millis'])}
                  mono
                />
                <MetricRow
                  label="Average request duration"
                  value={formatMillis(req['avg-request-duration-millis'])}
                  mono
                />
                <MetricRow
                  label="Retries on failure"
                  value={formatCount(req['retry-on-failure-count'])}
                  mono
                />
                <MetricRow
                  label="Prefetch (in flight / threshold)"
                  value={`${formatCount(req['prefetch-count'])} / ${formatCount(req['prefetch-threshold'])}`}
                  mono
                />
                <MetricRow label="Expected count" value={formatCount(req['expected-count'])} mono />
                <MetricRow label="Completed count" value={formatCount(req['completed-count'])} mono />
                {req['http-connect-timeout'] ? (
                  <MetricRow label="Connect timeout" value={req['http-connect-timeout']} mono />
                ) : null}
                {req['http-request-timeout'] ? (
                  <MetricRow label="Request timeout" value={req['http-request-timeout']} mono />
                ) : null}
              </dl>
            ) : (
              <StatePanel
                variant="empty"
                title="No request metrics yet"
                description="Request counters appear once the task starts calling its source."
              />
            )}
          </CardContent>
        </Card>

        <Card className="min-w-0">
          <CardHeader>
            <CardTitle>Content stream</CardTitle>
            <CardDescription>Topic, positions, buffered entries, and write durations.</CardDescription>
          </CardHeader>
          <CardContent>
            {stream ? (
              <dl>
                <MetricRow label="Topic" value={stream.topic ?? '—'} mono />
                <MetricRow label="Start position" value={stream['start-position'] ?? '—'} mono />
                <MetricRow label="Last position" value={stream['last-position'] ?? '—'} mono />
                <MetricRow label="Last seen" value={stream['last-seen'] ?? '—'} mono />
                <MetricRow
                  label="Page documents"
                  value={
                    stream['avg-page-document-size-bytes'] !== undefined
                      ? `${formatCount(stream['page-document-count'])} (avg ${formatBytes(stream['avg-page-document-size-bytes'])})`
                      : formatCount(stream['page-document-count'])
                  }
                  mono
                />
                <MetricRow
                  label="Page entries"
                  value={
                    stream['avg-page-entry-size-bytes'] !== undefined
                      ? `${formatCount(stream['page-entry-count'])} (avg ${formatBytes(stream['avg-page-entry-size-bytes'])})`
                      : formatCount(stream['page-entry-count'])
                  }
                  mono
                />
                <MetricRow
                  label="Entry documents"
                  value={
                    stream['avg-entry-document-size-bytes'] !== undefined
                      ? `${formatCount(stream['entry-document-count'])} (avg ${formatBytes(stream['avg-entry-document-size-bytes'])})`
                      : formatCount(stream['entry-document-count'])
                  }
                  mono
                />
                <MetricRow
                  label="Published positions"
                  value={formatCount(stream['published-position-count'])}
                  mono
                />
                <MetricRow
                  label="Page write duration (last / avg)"
                  value={`${formatMillis(stream['last-page-document-write-duration-millis'])} / ${formatMillis(stream['avg-page-document-write-duration-millis'])}`}
                  mono
                />
                <MetricRow
                  label="Publish write duration (last / avg)"
                  value={`${formatMillis(stream['last-published-position-write-duration-millis'])} / ${formatMillis(stream['avg-published-position-write-duration-millis'])}`}
                  mono
                />
              </dl>
            ) : (
              <StatePanel
                variant="empty"
                title="No content-stream metrics yet"
                description="Topic and position counts appear once the task begins writing to the content store."
              />
            )}
          </CardContent>
        </Card>
      </div>

      {/* Failure details when FAILED or present (FR-06) */}
      {resolved.status === 'FAILED' || failureCause || threadDump ? (
        <Card className="border-red-700/40 dark:border-red-400/40">
          <CardHeader>
            <CardTitle>Failure details</CardTitle>
            <CardDescription>
              Reported directly by the server as plain text. Thread dumps start collapsed.
            </CardDescription>
          </CardHeader>
          <CardContent className="space-y-3">
            {failureCause ? (
              <CodeBlock label="Failure cause" text={failureCause} maxHeightClass="max-h-72" />
            ) : (
              <p className="text-sm text-muted-foreground">No failure cause was reported by the server.</p>
            )}
            {threadDump ? (
              <Collapsible open={threadDumpOpen} onOpenChange={setThreadDumpOpen}>
                <CollapsibleTrigger asChild>
                  <Button
                    type="button"
                    variant="outline"
                    size="sm"
                    aria-expanded={threadDumpOpen}
                    className="gap-1.5"
                  >
                    {threadDumpOpen ? (
                      <ChevronDown className="h-3.5 w-3.5" aria-hidden="true" />
                    ) : (
                      <ChevronRight className="h-3.5 w-3.5" aria-hidden="true" />
                    )}
                    <span>{threadDumpOpen ? 'Hide thread dump' : 'Show thread dump'}</span>
                  </Button>
                </CollapsibleTrigger>
                <CollapsibleContent className="pt-2">
                  <CodeBlock label="Thread dump" text={threadDump} maxHeightClass="max-h-96" />
                </CollapsibleContent>
              </Collapsible>
            ) : null}
          </CardContent>
        </Card>
      ) : null}

      {/* Clean absent state for live logs & SSE (FR-36) */}
      <Card>
        <CardHeader>
          <CardTitle className="flex items-center gap-2">
            <Radio className="h-4 w-4 text-muted-foreground" aria-hidden="true" />
            <span>Live logs and events</span>
          </CardTitle>
          <CardDescription>
            This server does not expose task logs or live SSE event streams yet.
          </CardDescription>
        </CardHeader>
        <CardContent>
          <StatePanel
            variant="empty"
            title="Live logs and events are not available on this server"
            description="Metrics above refresh by polling /health every few seconds. Check the server process output for masked runtime logs."
          />
        </CardContent>
      </Card>

      <StopTaskDialog
        target={stopTarget}
        onClose={() => setStopTarget(null)}
        onStopped={(stopped) => {
          setFeedback({
            tone: 'info',
            message: `Stop requested for ${stopped.specificationId}. Status will update to CANCELED in history.`,
          })
        }}
        onErrorMessage={(message) => {
          setFeedback({ tone: 'error', message })
        }}
      />
    </div>
  )
}
