import { useEffect, useState } from 'react'
import { Link } from '@tanstack/react-router'
import { useQuery } from '@tanstack/react-query'
import { ExternalLink, Play, Square } from 'lucide-react'
import { healthQueryOptions, POLL_MS, tasksQueryOptions } from '@/api/queries'
import { DcApiError } from '@/api/types'
import { StatePanel } from '@/components/shared/StatePanel'
import { StatusBadge } from '@/components/shared/StatusBadge'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import { HistoryTable } from './HistoryTable'
import { StopTaskDialog, type StopTaskTarget } from './StopTaskDialog'
import { computeTaskDuration, getTaskStatusTone, joinRunningTasks } from './task-helpers'

export function TasksPage() {
  const tasksQuery = useQuery(tasksQueryOptions(POLL_MS.healthActive))
  const healthQuery = useQuery(healthQueryOptions(undefined, POLL_MS.healthActive))
  const [stopTarget, setStopTarget] = useState<StopTaskTarget | null>(null)
  const [feedback, setFeedback] = useState<{ tone: 'info' | 'error'; message: string } | null>(null)
  const [nowMs, setNowMs] = useState(() => Date.now())

  const runningTasks = joinRunningTasks(tasksQuery.data, healthQuery.data)
  const hasRunning = runningTasks.length > 0

  useEffect(() => {
    if (!hasRunning) return
    const timer = window.setInterval(() => {
      setNowMs(Date.now())
    }, 1_000)
    return () => window.clearInterval(timer)
  }, [hasRunning])

  const initialLoading =
    (tasksQuery.isLoading && !tasksQuery.data) || (healthQuery.isLoading && !healthQuery.data)

  if (initialLoading) {
    return (
      <div className="space-y-4">
        <div className="eyebrow">Operate</div>
        <h1 className="text-2xl font-semibold tracking-tight">Tasks</h1>
        <StatePanel variant="loading" title="Loading tasks" description="Reading running tasks and history from dc." />
      </div>
    )
  }

  const tasksError = tasksQuery.isError
    ? tasksQuery.error instanceof DcApiError
      ? tasksQuery.error.message
      : 'Server not reachable. Check that dc is running.'
    : null

  const healthError = healthQuery.isError
    ? healthQuery.error instanceof DcApiError
      ? healthQuery.error.message
      : 'Server not reachable. Check that dc is running.'
    : null

  const history = healthQuery.data?.['worker-history'] ?? []

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="min-w-0">
          <div className="eyebrow">Operate</div>
          <h1 className="text-2xl font-semibold tracking-tight">Tasks</h1>
          <p className="mt-1.5 max-w-[65ch] text-ink-muted">
            The tasks that run now, and the last 25 that ended. A task is one run of a specification into its topic.
          </p>
        </div>
        <Button asChild size="sm">
          <Link to="/author">
            <Play className="h-4 w-4" aria-hidden="true" />
            <span>Start a task</span>
          </Link>
        </Button>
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

      {/* Running tasks section (FR-03, FR-05) */}
      <Card>
        <CardHeader>
          <CardTitle>Running tasks</CardTitle>
          <CardDescription>
            Refreshed automatically every few seconds. Duration is calculated live from each task&apos;s start time.
          </CardDescription>
        </CardHeader>
        <CardContent>
          {tasksError ? (
            <StatePanel
              variant="error"
              title="Could not load running tasks"
              description={tasksError}
              action={
                <Button type="button" variant="outline" size="sm" onClick={() => void tasksQuery.refetch()}>
                  Retry
                </Button>
              }
            />
          ) : runningTasks.length === 0 ? (
            <StatePanel
              variant="empty"
              title="No task is running"
              description="Open the editor to write, check, and start a specification."
              action={
                <Button asChild size="sm">
                  <Link to="/author">
                    <Play className="h-4 w-4" aria-hidden="true" />
                    <span>Start a task</span>
                  </Link>
                </Button>
              }
            />
          ) : (
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead>Task ID</TableHead>
                  <TableHead>Specification</TableHead>
                  <TableHead>Name</TableHead>
                  <TableHead>Duration</TableHead>
                  <TableHead>Status</TableHead>
                  <TableHead className="text-right">Actions</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {runningTasks.map((task) => {
                  const duration = computeTaskDuration(task.worker, nowMs, true)
                  return (
                    <TableRow key={task.taskId}>
                      <TableCell className="whitespace-nowrap font-mono text-xs">
                        <Link
                          to="/tasks/$taskId"
                          params={{ taskId: task.taskId }}
                          className="text-primary underline-offset-4 hover:underline"
                        >
                          {task.taskId}
                        </Link>
                      </TableCell>
                      <TableCell className="font-medium">{task.specificationId}</TableCell>
                      <TableCell className="text-muted-foreground">{task.name}</TableCell>
                      <TableCell className="whitespace-nowrap font-mono text-xs tabular-nums">{duration}</TableCell>
                      <TableCell className="whitespace-nowrap">
                        <StatusBadge tone={getTaskStatusTone(task.status)} label={task.status} />
                      </TableCell>
                      <TableCell className="whitespace-nowrap text-right">
                        <div className="inline-flex items-center gap-2">
                          <Button asChild variant="outline" size="sm">
                            <Link to="/tasks/$taskId" params={{ taskId: task.taskId }}>
                              <span>Details</span>
                              <ExternalLink className="h-3.5 w-3.5" aria-hidden="true" />
                            </Link>
                          </Button>
                          <Button
                            type="button"
                            variant="destructive"
                            size="sm"
                            onClick={() =>
                              setStopTarget({
                                taskId: task.taskId,
                                specificationId: task.specificationId,
                                name: task.name,
                              })
                            }
                          >
                            <Square className="h-3.5 w-3.5" aria-hidden="true" />
                            <span>Stop</span>
                          </Button>
                        </div>
                      </TableCell>
                    </TableRow>
                  )
                })}
              </TableBody>
            </Table>
          )}
        </CardContent>
      </Card>

      {/* History section (FR-06, FR-27, FR-37) */}
      <Card>
        <CardHeader>
          <CardTitle>History</CardTitle>
          <CardDescription>Last 25 ended tasks, newest first. Click a FAILED row to read the cause.</CardDescription>
        </CardHeader>
        <CardContent>
          {healthError ? (
            <StatePanel
              variant="error"
              title="Could not load task history"
              description={healthError}
              action={
                <Button type="button" variant="outline" size="sm" onClick={() => void healthQuery.refetch()}>
                  Retry
                </Button>
              }
            />
          ) : (
            <HistoryTable history={history} nowMs={nowMs} />
          )}
        </CardContent>
      </Card>

      <StopTaskDialog
        target={stopTarget}
        onClose={() => setStopTarget(null)}
        onStopped={(stopped) => {
          setFeedback({
            tone: 'info',
            message: `Stop requested for ${stopped.specificationId} (${stopped.taskId}). It will appear in history as CANCELED.`,
          })
        }}
        onErrorMessage={(message) => {
          setFeedback({ tone: 'error', message })
        }}
      />
    </div>
  )
}
