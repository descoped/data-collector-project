import { Link } from '@tanstack/react-router'
import { useQuery } from '@tanstack/react-query'
import {
  Activity,
  ArrowRight,
  Code2,
  Database,
  History,
  ListChecks,
  PlayCircle,
  Server,
  ShieldAlert,
} from 'lucide-react'
import {
  healthAliveQueryOptions,
  healthQueryOptions,
  healthReadyQueryOptions,
  limitsQueryOptions,
  POLL_MS,
  tasksQueryOptions,
} from '@/api/queries'
import { DcApiError } from '@/api/types'
import { StatePanel } from '@/components/shared/StatePanel'
import { StatusBadge } from '@/components/shared/StatusBadge'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card'
import { cn } from '@/lib/cn'

export function OverviewPage() {
  const healthQuery = useQuery(healthQueryOptions(undefined, POLL_MS.healthActive))
  const aliveQuery = useQuery(healthAliveQueryOptions(POLL_MS.healthActive))
  const readyQuery = useQuery(healthReadyQueryOptions(POLL_MS.healthActive))
  const tasksQuery = useQuery(tasksQueryOptions(POLL_MS.healthActive))
  const limitsQuery = useQuery(limitsQueryOptions(POLL_MS.limitsIdle))

  if (healthQuery.isLoading && !healthQuery.data) {
    return (
      <div className="space-y-4">
        <h1 className="text-2xl font-bold tracking-tight">Overview</h1>
        <StatePanel variant="loading" title="Loading server status" description="Reading health and task state from dc." />
      </div>
    )
  }

  if (healthQuery.isError) {
    const message =
      healthQuery.error instanceof DcApiError
        ? healthQuery.error.message
        : 'Server not reachable. Check that dc is running.'
    return (
      <div className="space-y-4">
        <h1 className="text-2xl font-bold tracking-tight">Overview</h1>
        <StatePanel
          variant="error"
          title="Server not reachable"
          description={message}
          action={
            <Button type="button" variant="outline" size="sm" onClick={() => void healthQuery.refetch()}>
              Retry
            </Button>
          }
        />
      </div>
    )
  }

  const health = healthQuery.data
  const isUp = health?.status === 'UP'

  const aliveLoading = aliveQuery.isLoading && !aliveQuery.data
  const isAlive = aliveQuery.data?.ok === true

  const readyLoading = readyQuery.isLoading && !readyQuery.data
  const isReady = readyQuery.data?.ok === true
  const readyStatusCode = readyQuery.data?.statusCode

  const runningTasks = tasksQuery.data ?? []
  const history = health?.['worker-history'] ?? []
  const failedHistoryCount = history.filter((item) => item.status === 'FAILED').length
  const completedHistoryCount = history.filter((item) => item.status === 'COMPLETED').length
  const canceledHistoryCount = history.filter((item) => item.status === 'CANCELED').length

  const hosts = limitsQuery.data ?? []
  const blockedHostsCount = hosts.filter((h) => h.block !== null).length
  const pausedHostsCount = hosts.filter((h) => h.pauseMillis > 0).length
  const totalInFlight = hosts.reduce((sum, h) => sum + h.inFlight, 0)

  const store = health?.['host-state-store']
  const storeUnreachable = store?.reachable === false

  return (
    <div className="space-y-6">
      <div className="flex flex-wrap items-center justify-between gap-3">
        <div className="min-w-0">
          <h1 className="text-2xl font-bold tracking-tight">Overview</h1>
          <p className="text-sm text-muted-foreground">
            Server readiness, active tasks, host limiter state, and store health.
          </p>
        </div>
        <div className="flex flex-wrap items-center gap-2">
          <Button asChild size="sm">
            <Link to="/editor">
              <Code2 className="h-4 w-4" aria-hidden="true" />
              <span>Open Editor</span>
            </Link>
          </Button>
          <Button asChild variant="outline" size="sm">
            <Link to="/tasks">
              <ListChecks className="h-4 w-4" aria-hidden="true" />
              <span>View Tasks</span>
            </Link>
          </Button>
          <Button asChild variant="outline" size="sm">
            <Link to="/hosts">
              <Activity className="h-4 w-4" aria-hidden="true" />
              <span>View Hosts</span>
            </Link>
          </Button>
          <Button asChild variant="outline" size="sm">
            <Link to="/demo">
              <PlayCircle className="h-4 w-4" aria-hidden="true" />
              <span>Guided Demo</span>
            </Link>
          </Button>
        </div>
      </div>

      {/* Status lamps (FR-02) */}
      <section aria-label="Server probes" className="grid grid-cols-1 gap-4 sm:grid-cols-3">
        <Card className="min-w-0">
          <CardHeader className="pb-2">
            <CardDescription>Server status</CardDescription>
            <CardTitle className="flex items-center justify-between gap-2">
              <span className="text-xl font-bold">{health?.status ?? 'DOWN'}</span>
              <StatusBadge tone={isUp ? 'success' : 'danger'} label={isUp ? 'UP' : 'DOWN'} />
            </CardTitle>
          </CardHeader>
          <CardContent className="text-xs text-muted-foreground">
            {health?.application ? (
              <span className="break-words">
                {health.application.host}:{health.application.port} · up {health.application.uptime}
              </span>
            ) : (
              <span>Application details unavailable</span>
            )}
          </CardContent>
        </Card>

        <Card className="min-w-0">
          <CardHeader className="pb-2">
            <CardDescription>Alive probe</CardDescription>
            <CardTitle className="flex items-center justify-between gap-2">
              <span className="text-xl font-bold">Alive</span>
              {aliveLoading ? (
                <StatusBadge tone="running" label="Checking" />
              ) : (
                <StatusBadge
                  tone={aliveQuery.isError ? 'danger' : isAlive ? 'success' : 'danger'}
                  label={aliveQuery.isError ? 'Not alive' : isAlive ? 'Alive' : 'Not alive'}
                />
              )}
            </CardTitle>
          </CardHeader>
          <CardContent className="text-xs text-muted-foreground">
            {aliveQuery.isError
              ? 'Server not reachable on /health/alive.'
              : isAlive
                ? 'Process answers 200 on /health/alive.'
                : 'Process did not confirm alive.'}
          </CardContent>
        </Card>

        <Card className="min-w-0">
          <CardHeader className="pb-2">
            <CardDescription>Ready probe</CardDescription>
            <CardTitle className="flex items-center justify-between gap-2">
              <span className="text-xl font-bold">Ready</span>
              {readyLoading ? (
                <StatusBadge tone="running" label="Checking" />
              ) : (
                <StatusBadge
                  tone={readyQuery.isError ? 'danger' : isReady ? 'success' : 'danger'}
                  label={readyQuery.isError ? 'not ready' : isReady ? 'Ready' : 'not ready'}
                />
              )}
            </CardTitle>
          </CardHeader>
          <CardContent className="text-xs text-muted-foreground">
            {readyQuery.isError
              ? 'Server not reachable on /health/ready.'
              : isReady
                ? 'Server is ready to run tasks.'
                : readyStatusCode === 503
                  ? 'Ready probe answered 503 — server is not ready.'
                  : 'Server is not ready.'}
          </CardContent>
        </Card>
      </section>

      {/* Operational summary cards */}
      <section aria-label="Operational summary" className="grid grid-cols-1 gap-4 md:grid-cols-2">
        {/* Running tasks */}
        <Card className="min-w-0">
          <CardHeader className="pb-2">
            <CardTitle className="flex items-center justify-between gap-2">
              <span className="flex items-center gap-2">
                <ListChecks className="h-4 w-4 shrink-0 text-primary" aria-hidden="true" />
                <span>Running tasks</span>
              </span>
              {tasksQuery.isError ? (
                <StatusBadge tone="danger" label="Unavailable" />
              ) : (
                <span className="text-2xl font-bold tabular-nums">{runningTasks.length}</span>
              )}
            </CardTitle>
            <CardDescription>
              {tasksQuery.isLoading && !tasksQuery.data
                ? 'Checking active tasks.'
                : tasksQuery.isError
                  ? 'Could not load running tasks.'
                  : runningTasks.length === 0
                    ? 'No task is running.'
                    : `${runningTasks.length} task${runningTasks.length === 1 ? '' : 's'} running now.`}
            </CardDescription>
          </CardHeader>
          <CardContent className="space-y-3">
            {runningTasks.length > 0 ? (
              <ul className="space-y-1.5 text-sm">
                {runningTasks.slice(0, 3).map((task) => (
                  <li key={task['task-id']} className="flex items-center justify-between gap-2">
                    <Link
                      to="/tasks/$taskId"
                      params={{ taskId: task['task-id'] }}
                      className="truncate font-medium text-primary underline-offset-4 hover:underline"
                    >
                      {task['specification-id']}
                    </Link>
                    <span className="shrink-0 font-mono text-xs text-muted-foreground">
                      {task['task-id'].slice(0, 8)}
                    </span>
                  </li>
                ))}
              </ul>
            ) : null}
            <div className="flex flex-wrap items-center justify-between gap-2 pt-1">
              <Button asChild variant="outline" size="sm">
                <Link to="/tasks">
                  <span>View Tasks</span>
                  <ArrowRight className="h-3.5 w-3.5" aria-hidden="true" />
                </Link>
              </Button>
              {runningTasks.length === 0 && !tasksQuery.isError ? (
                <Button asChild variant="ghost" size="sm">
                  <Link to="/editor">Start a task</Link>
                </Button>
              ) : null}
            </div>
          </CardContent>
        </Card>

        {/* Recent history */}
        <Card className="min-w-0">
          <CardHeader className="pb-2">
            <CardTitle className="flex items-center justify-between gap-2">
              <span className="flex items-center gap-2">
                <History className="h-4 w-4 shrink-0 text-primary" aria-hidden="true" />
                <span>Recent history</span>
              </span>
              <span className="text-2xl font-bold tabular-nums">{history.length}</span>
            </CardTitle>
            <CardDescription>
              {history.length === 0
                ? 'No ended tasks recorded since the server started.'
                : `${completedHistoryCount} completed · ${canceledHistoryCount} canceled · ${failedHistoryCount} failed`}
            </CardDescription>
          </CardHeader>
          <CardContent className="flex flex-wrap items-center justify-between gap-2">
            <span className="text-xs text-muted-foreground">
              The server keeps up to 25 ended tasks until restart.
            </span>
            <Button asChild variant="outline" size="sm">
              <Link to="/tasks">
                <span>View history</span>
                <ArrowRight className="h-3.5 w-3.5" aria-hidden="true" />
              </Link>
            </Button>
          </CardContent>
        </Card>

        {/* Hosts summary */}
        <Card className="min-w-0">
          <CardHeader className="pb-2">
            <CardTitle className="flex items-center justify-between gap-2">
              <span className="flex items-center gap-2">
                <Activity className="h-4 w-4 shrink-0 text-primary" aria-hidden="true" />
                <span>Hosts</span>
              </span>
              {limitsQuery.isError ? (
                <StatusBadge tone="danger" label="Unavailable" />
              ) : (
                <span className="text-2xl font-bold tabular-nums">{hosts.length}</span>
              )}
            </CardTitle>
            <CardDescription>
              {limitsQuery.isLoading && !limitsQuery.data
                ? 'Reading host limiter state.'
                : limitsQuery.isError
                  ? 'Could not load host limits.'
                  : hosts.length === 0
                    ? 'No hosts tracked yet. Run a task to observe host limits.'
                    : `${totalInFlight} in flight · ${pausedHostsCount} paused · ${blockedHostsCount} blocked`}
            </CardDescription>
          </CardHeader>
          <CardContent className="flex flex-wrap items-center justify-between gap-2">
            {blockedHostsCount > 0 ? (
              <StatusBadge
                tone="danger"
                label={`${blockedHostsCount} blocked host${blockedHostsCount === 1 ? '' : 's'}`}
              />
            ) : pausedHostsCount > 0 ? (
              <StatusBadge
                tone="warning"
                label={`${pausedHostsCount} paused host${pausedHostsCount === 1 ? '' : 's'}`}
              />
            ) : (
              <StatusBadge tone="success" label="No hosts blocked" />
            )}
            <Button asChild variant="outline" size="sm">
              <Link to="/hosts">
                <span>View Hosts</span>
                <ArrowRight className="h-3.5 w-3.5" aria-hidden="true" />
              </Link>
            </Button>
          </CardContent>
        </Card>

        {/* Host-state store health */}
        <Card
          className={cn(
            'min-w-0',
            storeUnreachable &&
              'border-red-700/60 bg-red-50/70 dark:border-red-400/60 dark:bg-red-950/40',
          )}
        >
          <CardHeader className="pb-2">
            <CardTitle className="flex items-center justify-between gap-2">
              <span className="flex items-center gap-2">
                <ShieldAlert className="h-4 w-4 shrink-0 text-primary" aria-hidden="true" />
                <span>Host-state store</span>
              </span>
              {store ? (
                <StatusBadge
                  tone={storeUnreachable ? 'danger' : 'success'}
                  label={storeUnreachable ? 'Unreachable' : 'Reachable'}
                />
              ) : (
                <StatusBadge tone="neutral" label="Not reported" />
              )}
            </CardTitle>
            <CardDescription>
              {store
                ? `Store: ${store.store} · ${store.hosts < 0 ? 'hosts not countable' : `${store.hosts} tracked host${store.hosts === 1 ? '' : 's'}`} · ${store.failures} failure${store.failures === 1 ? '' : 's'}`
                : 'No host-state store summary reported.'}
            </CardDescription>
          </CardHeader>
          <CardContent className="flex flex-wrap items-center justify-between gap-2">
            <span className="text-xs text-muted-foreground">
              {storeUnreachable
                ? 'Store unreachable — affected hosts fall back to one request at a time.'
                : store?.shared
                  ? `Shared store · ${store.fallback} in fallback`
                  : 'Local store'}
            </span>
            <Button asChild variant="outline" size="sm">
              <Link to="/server">
                <Server className="h-3.5 w-3.5" aria-hidden="true" />
                <span>Inspect server</span>
              </Link>
            </Button>
          </CardContent>
        </Card>
      </section>

      {/* Quick actions */}
      <Card>
        <CardHeader className="pb-3">
          <CardTitle className="flex items-center gap-2">
            <Database className="h-4 w-4 text-primary" aria-hidden="true" />
            <span>Quick actions</span>
          </CardTitle>
          <CardDescription>Jump straight to common operator and authoring screens.</CardDescription>
        </CardHeader>
        <CardContent className="flex flex-wrap gap-2">
          <Button asChild variant="outline" size="sm">
            <Link to="/editor">Write or check a specification</Link>
          </Button>
          <Button asChild variant="outline" size="sm">
            <Link to="/topics">Check topic integrity</Link>
          </Button>
          <Button asChild variant="outline" size="sm">
            <Link to="/metrics">Inspect live metrics</Link>
          </Button>
          <Button asChild variant="outline" size="sm">
            <Link to="/language">Browse language reference</Link>
          </Button>
          <Button asChild variant="outline" size="sm">
            <Link to="/server">Server health and bindings</Link>
          </Button>
          <Button asChild variant="outline" size="sm">
            <Link to="/demo">Run the 10-step Acme demo</Link>
          </Button>
        </CardContent>
      </Card>
    </div>
  )
}
